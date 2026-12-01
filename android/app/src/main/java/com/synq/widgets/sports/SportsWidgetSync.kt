package com.synq.widgets.sports

import android.content.Context
import androidx.glance.appwidget.updateAll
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
                        if (current.availableMatches.isEmpty() && current.pinnedMatches.isEmpty()) {
                            current
                        } else {
                            val updatedAvailable = current.availableMatches
                                .map { it.copy(isFollowedMatch = isSnapshotFollowed(it, followed)) }
                                .sortedByDescending { it.isFollowedMatch }
                            val updatedPinned = current.pinnedMatches.mapValues { (_, snap) ->
                                snap.copy(isFollowedMatch = isSnapshotFollowed(snap, followed))
                            }
                            current.copy(
                                availableMatches = updatedAvailable,
                                pinnedMatches = updatedPinned,
                            )
                        }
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

            val followedTeams = try {
                followedTeamRepository.followedTeams.first()
            } catch (_: Exception) {
                emptyList()
            }

            val collectedMatches = mutableListOf<MatchSummary>()
            var hadError = false

            fetchFilterOnce("live").fold(
                onSuccess = { collectedMatches += it },
                onFailure = { hadError = true }
            )

            val hasLive = collectedMatches.any { SportsMatchSelector.isMatchLive(it) }
            if (!hasLive) {
                fetchFilterOnce("upcoming").fold(
                    onSuccess = { collectedMatches += it },
                    onFailure = { if (collectedMatches.isEmpty()) hadError = true }
                )
            }

            val now = System.currentTimeMillis()
            val picker = SportsMatchSelector.selectPickerMatches(collectedMatches, followedTeams, now)

            val currentState = stateStore.readSportsState()
            val updatedPinned = currentState.pinnedMatches.toMutableMap()
            picker.matches.forEach { snap -> updatedPinned[snap.matchId] = snap }

            // Keep any user-selected match up to date even if it just moved out of live/upcoming
            val activeSelectedIds = currentState.selectedMatchIds.values.toSet()
            for (selectedId in activeSelectedIds) {
                if (picker.matches.none { it.matchId == selectedId }) {
                    fetchMatchDetailsOnce(selectedId)?.let { details ->
                        val isFollowed = SportsMatchSelector.isFollowedMatch(details.summary, followedTeams)
                        updatedPinned[selectedId] = SportsMatchSelector.toSnapshot(details, isFollowed, now)
                    }
                }
            }

            // Prune stale pinned entries that are no longer selected or in the active picker list
            val keepIds = activeSelectedIds + picker.matches.map { it.matchId }
            val prunedPinned = updatedPinned.filterKeys { it in keepIds }

            stateStore.updateSportsState { state ->
                if (hadError && picker.matches.isEmpty()) {
                    state.copy(
                        isRefreshing = false,
                        isSportsDisabled = false,
                        errorMessage = "Tap refresh to retry",
                    )
                } else {
                    state.copy(
                        availableMatches = picker.matches,
                        availableListKind = picker.kind,
                        pinnedMatches = prunedPinned,
                        isRefreshing = false,
                        isSportsDisabled = false,
                        errorMessage = null,
                        updatedAtMs = now,
                    )
                }
            }
        } catch (_: Exception) {
            withContext(NonCancellable) {
                stateStore.updateSportsState {
                    it.copy(isRefreshing = false, errorMessage = "Tap refresh to retry")
                }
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

    /**
     * Opportunistically updates the widget from matches already fetched in [SportsViewModel].
     */
    fun updateFromMatchesAsync(matches: List<MatchSummary>) {
        if (!widgetPresence.hasSportsWidgetsFast()) return
        if (matches.isEmpty() || !sportsPreferences.isSportsEnabled.value) return
        scope.launch {
            if (!widgetPresence.hasSportsWidgetsFast()) return@launch
            val loggedIn = try {
                tokenStorage.isLoggedIn.first()
            } catch (_: Exception) {
                false
            }
            if (!loggedIn) return@launch

            val followedTeams = try {
                followedTeamRepository.followedTeams.first()
            } catch (_: Exception) {
                emptyList()
            }
            val now = System.currentTimeMillis()
            val incomingSnapshots = matches.associate { match ->
                val isFollowed = SportsMatchSelector.isFollowedMatch(match, followedTeams)
                match.id to SportsMatchSelector.toSnapshot(match, isFollowed, now)
            }
            val picker = SportsMatchSelector.selectPickerMatches(matches, followedTeams, now)

            stateStore.updateSportsState { current ->
                val mergedPinned = (current.pinnedMatches + incomingSnapshots)
                    .filterKeys { id -> id in current.selectedMatchIds.values || picker.matches.any { it.matchId == id } }

                // Do not replace a non-empty LIVE list with an UPCOMING-only filter click
                val shouldReplaceList = picker.matches.isNotEmpty() &&
                    (picker.kind == "LIVE" || current.availableListKind != "LIVE")

                current.copy(
                    availableMatches = if (shouldReplaceList) picker.matches else current.availableMatches,
                    availableListKind = if (shouldReplaceList) picker.kind else current.availableListKind,
                    pinnedMatches = mergedPinned,
                    updatedAtMs = now,
                    errorMessage = null,
                )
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
            } catch (_: Exception) {
                false
            }
            if (!loggedIn) return@launch

            val followedTeams = try {
                followedTeamRepository.followedTeams.first()
            } catch (_: Exception) {
                emptyList()
            }
            val now = System.currentTimeMillis()
            val isFollowed = SportsMatchSelector.isFollowedMatch(details.summary, followedTeams)
            val snap = SportsMatchSelector.toSnapshot(details, isFollowed, now)

            var didChange = false
            stateStore.updateSportsState { current ->
                val isReferenced = snap.matchId in current.selectedMatchIds.values ||
                    current.availableMatches.any { it.matchId == snap.matchId }

                if (!isReferenced) {
                    current
                } else {
                    val normalizedIncoming = snap.copy(updatedAtMs = 0L)
                    val existingAvailable = current.availableMatches.firstOrNull { it.matchId == snap.matchId }
                    val existingPinned = current.pinnedMatches[snap.matchId]
                    val availableMatchesSame = existingAvailable == null ||
                        existingAvailable.copy(updatedAtMs = 0L) == normalizedIncoming
                    val pinnedSame = existingPinned != null &&
                        existingPinned.copy(updatedAtMs = 0L) == normalizedIncoming

                    if (availableMatchesSame && pinnedSame) {
                        current
                    } else {
                        didChange = true
                        val updatedAvailable = current.availableMatches.map { existing ->
                            if (existing.matchId == snap.matchId) snap else existing
                        }
                        current.copy(
                            availableMatches = updatedAvailable,
                            pinnedMatches = current.pinnedMatches + (snap.matchId to snap),
                            updatedAtMs = now,
                            errorMessage = null,
                        )
                    }
                }
            }
            if (didChange) {
                scheduleDebouncedWidgetUiUpdate()
            }
        }
    }

    private fun isSnapshotFollowed(
        snap: SportsWidgetSnapshot,
        followedTeams: List<FollowedTeamEntity>,
    ): Boolean {
        if (followedTeams.isEmpty()) return false
        return followedTeams.any { entity ->
            entity.shortName.equals(snap.team1Short, ignoreCase = true) ||
                entity.shortName.equals(snap.team2Short, ignoreCase = true) ||
                entity.teamName.equals(snap.team1Short, ignoreCase = true) ||
                entity.teamName.equals(snap.team2Short, ignoreCase = true)
        }
    }

    private suspend fun fetchFilterOnce(filter: String): Result<List<MatchSummary>> {
        return try {
            sportsRepository.getMatches(filter).first()
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun fetchMatchDetailsOnce(matchId: String): MatchDetails? {
        return try {
            sportsRepository.getMatchDetails(matchId).first().getOrNull()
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
}
