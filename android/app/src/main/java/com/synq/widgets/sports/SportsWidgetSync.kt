package com.synq.widgets.sports

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.synq.data.local.SportsPreferences
import com.synq.data.local.ThemePreferences
import com.synq.data.local.TokenStorage
import com.synq.data.local.db.entity.FollowedTeamEntity
import com.synq.data.repository.FollowedTeamRepository
import com.synq.features.sports.domain.model.MatchDetails
import com.synq.features.sports.domain.model.MatchSummary
import com.synq.features.sports.domain.repository.SportsRepository
import com.synq.widgets.WidgetPresence
import com.synq.widgets.WidgetStateStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Synchronizes [SportsGlanceWidget] via manual refresh, FCM push notifications,
 * and opportunistic in-app Sports/MatchDetails updates (no periodic background polling).
 */
@Singleton
class SportsWidgetSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sportsRepository: SportsRepository,
    private val followedTeamRepository: FollowedTeamRepository,
    private val sportsPreferences: SportsPreferences,
    private val themePreferences: ThemePreferences,
    private val tokenStorage: TokenStorage,
    private val stateStore: WidgetStateStore,
    private val widgetPresence: WidgetPresence,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val uiUpdateMutex = Mutex()
    private var lastUiUpdateAtMs = 0L
    private var pendingUiUpdateJob: Job? = null

    private val started = AtomicBoolean(false)

    companion object {
        private const val UI_DEBOUNCE_MS = 2_000L
        private const val NETWORK_REFRESH_TIMEOUT_MS = 8_000L
        private const val UNIQUE_PUSH_REFRESH_WORK = "sports_widget_push_refresh"
    }

    fun hasActiveWidgets(): Boolean = widgetPresence.hasSportsWidgetsFast()

    fun start() {
        if (!started.compareAndSet(false, true)) return

        // Clear any stale spinner left behind by a previous process kill
        scope.launch {
            if (!widgetPresence.hasSportsWidgetsFast()) return@launch
            val current = stateStore.readSportsState()
            if (current.isRefreshing) {
                stateStore.updateSportsState { it.copy(isRefreshing = false) }
                updateWidgetUi()
            }
        }

        // Clear widget state on logout / session expiry
        scope.launch {
            tokenStorage.isLoggedIn
                .distinctUntilChanged()
                .collect { loggedIn ->
                    if (!widgetPresence.hasSportsWidgetsFast()) return@collect
                    if (!loggedIn) {
                        stateStore.clearSportsState()
                        updateWidgetUi()
                    }
                }
        }

        // Update widget immediately if user toggles Theme
        scope.launch {
            themePreferences.isDarkTheme
                .drop(1)
                .distinctUntilChanged()
                .collect {
                    if (!widgetPresence.hasSportsWidgetsFast()) return@collect
                    updateWidgetUi()
                }
        }

        // Update widget immediately when user toggles Sports feature flag
        scope.launch {
            sportsPreferences.isSportsEnabled
                .drop(1)
                .distinctUntilChanged()
                .collect { enabled ->
                    if (!widgetPresence.hasSportsWidgetsFast()) return@collect
                    stateStore.updateSportsState { current ->
                        current.copy(isSportsDisabled = !enabled, isRefreshing = false)
                    }
                    if (!enabled) {
                        updateWidgetUi()
                    } else {
                        refreshFromNetwork(showSpinner = false)
                    }
                }
        }

        // Keep FOLLOWING tags in sync when user follows/unfollows from any screen
        scope.launch {
            followedTeamRepository.followedTeams
                .drop(1)
                .distinctUntilChanged()
                .collect { followed ->
                    if (!widgetPresence.hasSportsWidgetsFast()) return@collect
                    stateStore.updateSportsState { current ->
                        SportsWidgetReducers.applyFollowUpdate(current, followed)
                    }
                    updateWidgetUi()
                }
        }
    }

    /**
     * Fetches live matches (or upcoming matches if none are live) from the backend API,
     * keeping both the selectable match list and any pinned matches fresh.
     */
    suspend fun refreshFromNetwork(showSpinner: Boolean = true) {
        if (!widgetPresence.hasSportsWidgetsFast()) return

        val loggedIn = try {
            tokenStorage.isLoggedIn.first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!loggedIn) {
            stateStore.clearSportsState()
            updateWidgetUi()
            return
        }

        if (!sportsPreferences.isSportsEnabled.value) {
            stateStore.updateSportsState { it.copy(isSportsDisabled = true, isRefreshing = false) }
            updateWidgetUi()
            return
        }

        // Drop duplicate concurrent refresh taps instead of queuing back-to-back calls
        if (!refreshMutex.tryLock()) return
        try {
            if (showSpinner) {
                stateStore.updateSportsState { it.copy(isRefreshing = true, errorMessage = null) }
                updateWidgetUi()
            }

            val initialSelectedIds = stateStore.readSportsState().selectedMatchIds.values.toSet()

            val payload = withTimeout(NETWORK_REFRESH_TIMEOUT_MS) {
                val followedTeams = try {
                    followedTeamRepository.followedTeams.first()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }

                val liveResult = fetchFilterOnce("live")
                if (liveResult.isFailure) {
                    return@withTimeout RefreshNetworkOutcome.Failed
                }

                val liveMatches = liveResult.getOrDefault(emptyList())
                val hasLive = liveMatches.any { SportsMatchSelector.isMatchLive(it) }
                val collectedMatches = if (hasLive) {
                    liveMatches
                } else {
                    val upcomingResult = fetchFilterOnce("upcoming")
                    if (upcomingResult.isFailure) {
                        return@withTimeout RefreshNetworkOutcome.Failed
                    }
                    liveMatches + upcomingResult.getOrDefault(emptyList())
                }

                val now = System.currentTimeMillis()
                val picker = SportsMatchSelector.selectPickerMatches(collectedMatches, followedTeams, now)

                // Only fetch match details for selected matches that are missing from the picker list
                val missingSelectedIds = initialSelectedIds.filter { selectedId ->
                    picker.matches.none { it.matchId == selectedId }
                }
                val fetchedSelectedSnapshots = if (missingSelectedIds.isEmpty()) {
                    emptyMap()
                } else {
                    coroutineScope {
                        missingSelectedIds.map { selectedId ->
                            async {
                                selectedId to fetchMatchDetailsOnce(selectedId)?.let { details ->
                                    val isFollowed = SportsMatchSelector.isFollowedMatch(details.summary, followedTeams)
                                    SportsMatchSelector.toSnapshot(details, isFollowed, now)
                                }
                            }
                        }.awaitAll()
                            .mapNotNull { (id, snap) -> snap?.let { id to it } }
                            .toMap()
                    }
                }

                RefreshNetworkOutcome.Success(
                    picker = picker,
                    fetchedSelectedSnapshots = fetchedSelectedSnapshots,
                    followedTeams = followedTeams,
                    nowMs = now,
                )
            }

            when (payload) {
                is RefreshNetworkOutcome.Failed -> {
                    stateStore.updateSportsState { SportsWidgetReducers.applyLiveFetchError(it) }
                }
                is RefreshNetworkOutcome.Success -> {
                    stateStore.updateSportsState { latest ->
                        SportsWidgetReducers.applyNetworkRefresh(
                            latest = latest,
                            picker = payload.picker,
                            fetchedSelectedSnapshots = payload.fetchedSelectedSnapshots,
                            followedTeams = payload.followedTeams,
                            nowMs = payload.nowMs,
                        )
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            withContext(NonCancellable) {
                stateStore.updateSportsState { SportsWidgetReducers.applyGenericRefreshError(it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            withContext(NonCancellable) {
                stateStore.updateSportsState { SportsWidgetReducers.applyGenericRefreshError(it) }
            }
        } finally {
            withContext(NonCancellable) {
                stateStore.updateSportsState { current ->
                    if (current.isRefreshing) current.copy(isRefreshing = false) else current
                }
                updateWidgetUi()
            }
            refreshMutex.unlock()
        }
    }

    suspend fun selectMatch(widgetKey: String, matchId: String) {
        stateStore.updateSportsState { current ->
            current.copy(
                selectedMatchIds = current.selectedMatchIds + (widgetKey to matchId),
                pickerOpenWidgetIds = current.pickerOpenWidgetIds - widgetKey,
                errorMessage = null,
            )
        }
        updateWidgetUi()
    }

    suspend fun openPicker(widgetKey: String) {
        val updated = stateStore.updateSportsState { current ->
            current.copy(
                pickerOpenWidgetIds = current.pickerOpenWidgetIds + widgetKey,
                errorMessage = null,
            )
        }
        updateWidgetUi()
        if (updated.availableMatches.isEmpty()) {
            refreshFromNetwork(showSpinner = true)
        }
    }

    suspend fun onWidgetsDeleted(appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val deletedKeys = appWidgetIds.map { it.toString() }.toSet()
        stateStore.updateSportsState { current ->
            val nextSelected = current.selectedMatchIds - deletedKeys
            val nextPickerOpen = current.pickerOpenWidgetIds - deletedKeys
            val keepMatchIds = nextSelected.values.toSet() + current.availableMatches.map { it.matchId }
            current.copy(
                selectedMatchIds = nextSelected,
                pickerOpenWidgetIds = nextPickerOpen,
                pinnedMatches = current.pinnedMatches.filterKeys { it in keepMatchIds },
            )
        }
    }

    fun applyPushEventAsync(
        matchId: String,
        eventType: String,
        title: String,
        body: String,
    ) {
        if (!widgetPresence.hasSportsWidgetsFast() || !sportsPreferences.isSportsEnabled.value) return
        scope.launch {
            applyPushEvent(matchId = matchId, eventType = eventType, title = title, body = body)
        }
    }

    suspend fun applyPushEvent(
        matchId: String,
        eventType: String,
        title: String,
        body: String,
    ) {
        if (!widgetPresence.hasSportsWidgetsFast() || !sportsPreferences.isSportsEnabled.value) return
        if (eventType != "match_concluded") return

        val loggedIn = try {
            tokenStorage.isLoggedIn.first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!loggedIn) return

        val now = System.currentTimeMillis()
        var changed = false
        stateStore.updateSportsState { current ->
            val next = SportsWidgetReducers.applyPushEvent(
                state = current,
                matchId = matchId,
                eventType = eventType,
                title = title,
                body = body,
                nowMs = now,
            )
            changed = next != current
            next
        }
        if (changed) {
            updateWidgetUi()
        }
    }

    fun enqueuePushRefresh() {
        if (!widgetPresence.hasSportsWidgetsFast() || !sportsPreferences.isSportsEnabled.value) return
        scope.launch {
            val loggedIn = try {
                tokenStorage.isLoggedIn.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!loggedIn) return@launch

            val request = OneTimeWorkRequestBuilder<SportsWidgetRefreshWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_PUSH_REFRESH_WORK,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }

    /**
     * Opportunistically updates the widget from matches already fetched in [SportsViewModel].
     * A successful empty `"live"` response clears the stale LIVE list and marks pinned live
     * matches as completed; `filter == null` or non-live filters ignore empty lists.
     */
    fun updateFromMatchesAsync(matches: List<MatchSummary>, filter: String?) {
        if (!widgetPresence.hasSportsWidgetsFast()) return
        if (!sportsPreferences.isSportsEnabled.value) return
        if (matches.isEmpty() && filter != "live") return

        scope.launch {
            if (!widgetPresence.hasSportsWidgetsFast()) return@launch
            val loggedIn = try {
                tokenStorage.isLoggedIn.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!loggedIn) return@launch

            val now = System.currentTimeMillis()
            if (matches.isEmpty() && filter == "live") {
                stateStore.updateSportsState { current ->
                    SportsWidgetReducers.applyEmptyLiveResponse(current, now)
                }
                updateWidgetUi()
                return@launch
            }

            val followedTeams = try {
                followedTeamRepository.followedTeams.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val incomingSnapshots = matches.associate { match ->
                val isFollowed = SportsMatchSelector.isFollowedMatch(match, followedTeams)
                match.id to SportsMatchSelector.toSnapshot(match, isFollowed, now)
            }
            val picker = SportsMatchSelector.selectPickerMatches(matches, followedTeams, now)

            stateStore.updateSportsState { current ->
                SportsWidgetReducers.applyMatchesList(current, picker, incomingSnapshots, now)
            }
            updateWidgetUi()
        }
    }

    /**
     * Opportunistically updates the widget when [MatchDetailsViewModel] receives
     * fresh REST or Socket.IO match details.
     */
    fun updateFromMatchDetailsAsync(details: MatchDetails) {
        if (!widgetPresence.hasSportsWidgetsFast() || !sportsPreferences.isSportsEnabled.value) return
        scope.launch {
            if (!widgetPresence.hasSportsWidgetsFast()) return@launch
            val loggedIn = try {
                tokenStorage.isLoggedIn.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!loggedIn) return@launch

            val followedTeams = try {
                followedTeamRepository.followedTeams.first()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val now = System.currentTimeMillis()
            val isFollowed = SportsMatchSelector.isFollowedMatch(details.summary, followedTeams)
            val snap = SportsMatchSelector.toSnapshot(details, isFollowed, now)

            var didChange = false
            stateStore.updateSportsState { current ->
                val (next, changed) = SportsWidgetReducers.applyMatchDetails(current, snap, now)
                didChange = changed
                next
            }
            if (didChange) {
                scheduleDebouncedWidgetUiUpdate()
            }
        }
    }

    private suspend fun fetchFilterOnce(filter: String): Result<List<MatchSummary>> {
        return try {
            sportsRepository.getMatches(filter).first()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun fetchMatchDetailsOnce(matchId: String): MatchDetails? {
        return try {
            sportsRepository.getMatchDetails(matchId).first().getOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun scheduleDebouncedWidgetUiUpdate() {
        uiUpdateMutex.withLock {
            val now = System.currentTimeMillis()
            val elapsed = now - lastUiUpdateAtMs
            if (elapsed >= UI_DEBOUNCE_MS && pendingUiUpdateJob?.isActive != true) {
                lastUiUpdateAtMs = now
                performWidgetUpdateAll()
            } else if (pendingUiUpdateJob?.isActive != true) {
                val waitMs = (UI_DEBOUNCE_MS - elapsed).coerceAtLeast(100L)
                pendingUiUpdateJob = scope.launch {
                    delay(waitMs)
                    uiUpdateMutex.withLock {
                        lastUiUpdateAtMs = System.currentTimeMillis()
                    }
                    performWidgetUpdateAll()
                }
            }
        }
    }

    private suspend fun updateWidgetUi() {
        uiUpdateMutex.withLock {
            pendingUiUpdateJob?.cancel()
            pendingUiUpdateJob = null
            lastUiUpdateAtMs = System.currentTimeMillis()
        }
        performWidgetUpdateAll()
    }

    private suspend fun performWidgetUpdateAll() {
        try {
            SportsGlanceWidget().updateAll(context)
        } catch (_: Exception) {
        }
    }

    private sealed interface RefreshNetworkOutcome {
        data object Failed : RefreshNetworkOutcome
        data class Success(
            val picker: SportsMatchSelector.PickerListResult,
            val fetchedSelectedSnapshots: Map<String, SportsWidgetSnapshot>,
            val followedTeams: List<FollowedTeamEntity>,
            val nowMs: Long,
        ) : RefreshNetworkOutcome
    }
}
