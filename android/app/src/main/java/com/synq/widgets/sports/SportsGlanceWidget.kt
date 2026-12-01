package com.synq.widgets.sports

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.CircularProgressIndicator
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.itemsIndexed
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.synq.MainActivity
import com.synq.R
import com.synq.features.sports.notifications.SynqFirebaseMessagingService
import com.synq.widgets.SynqWidgetTheme
import com.synq.widgets.WidgetEntryPoint
import com.synq.widgets.WidgetPalette
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first

class SportsGlanceWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            WidgetEntryPoint::class.java
        )
        val store = entryPoint.widgetStateStore()
        val themePrefs = entryPoint.themePreferences()
        val tokenStorage = entryPoint.tokenStorage()

        val widgetKey = try {
            GlanceAppWidgetManager(context).getAppWidgetId(id).toString()
        } catch (_: Exception) {
            id.toString()
        }

        val initialState = store.readSportsState()
        val initialIsDark = themePrefs.isDarkTheme.value
        val initialIsLoggedIn = try {
            tokenStorage.isLoggedIn.first()
        } catch (_: Exception) {
            false
        }

        provideContent {
            val state by store.sportsStateFlow.collectAsState(initial = initialState)
            val isDark by themePrefs.isDarkTheme.collectAsState(initial = initialIsDark)
            val isLoggedIn by tokenStorage.isLoggedIn.collectAsState(initial = initialIsLoggedIn)
            val palette = SynqWidgetTheme.palette(isDark)

            val selectedMatch = state.resolveSelectedMatch(widgetKey)
            val showPicker = selectedMatch == null || widgetKey in state.pickerOpenWidgetIds

            val openAppAction = openAppAction(context)
            val openMatchAction = selectedMatch?.takeIf { it.hasMatch }?.let {
                openMatchAction(context, it.matchId)
            } ?: openAppAction

            SportsWidgetContent(
                state = state,
                selectedMatch = selectedMatch,
                showPicker = showPicker,
                isLoggedIn = isLoggedIn,
                palette = palette,
                openMatchAction = openMatchAction,
                openAppAction = openAppAction,
            )
        }
    }

    private fun openMatchAction(context: Context, matchId: String): Action {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("synq://sports/match/$matchId")
            putExtra(SynqFirebaseMessagingService.EXTRA_MATCH_ID, matchId)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return actionStartActivity(intent)
    }

    private fun openAppAction(context: Context): Action {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return actionStartActivity(intent)
    }
}

@Composable
private fun SportsWidgetContent(
    state: SportsWidgetState,
    selectedMatch: SportsWidgetSnapshot?,
    showPicker: Boolean,
    isLoggedIn: Boolean,
    palette: WidgetPalette,
    openMatchAction: Action,
    openAppAction: Action,
) {
    val size = LocalSize.current
    val isExpanded = size.height >= 145.dp
    val showFollowingBadge = size.width >= 220.dp

    val containerModifier = GlanceModifier
        .fillMaxSize()
        .cornerRadius(20.dp)
        .background(palette.surfaceProvider)
        .padding(
            horizontal = 14.dp,
            vertical = if (showPicker && state.availableMatches.isNotEmpty()) 8.dp else 10.dp
        )

    when {
        state.isSportsDisabled -> {
            Box(modifier = containerModifier.clickable(openAppAction)) {
                SportsDisabledContent(palette = palette)
            }
        }
        showPicker && state.availableMatches.isNotEmpty() -> {
            Box(modifier = containerModifier) {
                MatchPickerContent(
                    state = state,
                    palette = palette,
                )
            }
        }
        selectedMatch != null && selectedMatch.hasMatch -> {
            Box(modifier = containerModifier) {
                MatchScoreContent(
                    snapshot = selectedMatch,
                    isRefreshing = state.isRefreshing,
                    globalError = state.errorMessage,
                    palette = palette,
                    isExpanded = isExpanded,
                    showFollowingBadge = showFollowingBadge,
                    openMatchAction = openMatchAction,
                )
            }
        }
        else -> {
            Box(modifier = containerModifier.clickable(openAppAction)) {
                EmptySportsContent(
                    palette = palette,
                    isLoggedIn = isLoggedIn,
                    isRefreshing = state.isRefreshing,
                    updatedAtMs = state.updatedAtMs,
                    errorMessage = state.errorMessage,
                )
            }
        }
    }
}

@Composable
private fun MatchPickerContent(
    state: SportsWidgetState,
    palette: WidgetPalette,
) {
    val isLiveList = state.availableListKind == "LIVE"
    Column(modifier = GlanceModifier.fillMaxSize()) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = GlanceModifier
                    .cornerRadius(6.dp)
                    .background(if (isLiveList) palette.liveBadgeProvider else palette.surfaceChipProvider)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (isLiveList) "LIVE" else "UPCOMING",
                    style = TextStyle(
                        color = if (isLiveList) ColorProvider(Color.White) else palette.onSurfaceVariantProvider,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = if (isLiveList) "Select a live match" else "Select upcoming match",
                modifier = GlanceModifier.defaultWeight(),
                style = TextStyle(
                    color = palette.onSurfaceProvider,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            RefreshIconButton(
                isRefreshing = state.isRefreshing,
                palette = palette,
            )
        }

        Spacer(modifier = GlanceModifier.height(4.dp))

        LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
            itemsIndexed(state.availableMatches) { _, match ->
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    MatchPickerRow(match = match, palette = palette)
                    Spacer(modifier = GlanceModifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun MatchPickerRow(
    match: SportsWidgetSnapshot,
    palette: WidgetPalette,
) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .cornerRadius(10.dp)
            .background(palette.surfaceElevatedProvider)
            .clickable(
                actionRunCallback<SelectSportsMatchAction>(
                    actionParametersOf(SportsWidgetActionKeys.PARAM_MATCH_ID to match.matchId)
                )
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = GlanceModifier.defaultWeight()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${match.team1Short} vs ${match.team2Short}",
                    style = TextStyle(
                        color = palette.onSurfaceProvider,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                if (match.isFollowedMatch) {
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Text(
                        text = "• FOLLOWING",
                        style = TextStyle(
                            color = palette.sportsAccentProvider,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }
            Spacer(modifier = GlanceModifier.height(2.dp))
            val subtitle = when {
                match.team1Score != null || match.team2Score != null -> {
                    listOfNotNull(
                        match.team1Score?.let { "${match.team1Short} $it" },
                        match.team2Score?.let { "${match.team2Short} $it" }
                    ).joinToString("  •  ")
                }
                else -> match.status
            }
            Text(
                text = subtitle,
                style = TextStyle(
                    color = palette.onSurfaceVariantProvider,
                    fontSize = 11.sp,
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MatchScoreContent(
    snapshot: SportsWidgetSnapshot,
    isRefreshing: Boolean,
    globalError: String?,
    palette: WidgetPalette,
    isExpanded: Boolean,
    showFollowingBadge: Boolean,
    openMatchAction: Action,
) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
    ) {
        // Header row: status badge + following tag + series + switch match + spinning refresh button
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = GlanceModifier
                    .defaultWeight()
                    .clickable(openMatchAction),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusBadge(snapshot = snapshot, palette = palette)

                if (snapshot.isFollowedMatch && showFollowingBadge) {
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Box(
                        modifier = GlanceModifier
                            .cornerRadius(6.dp)
                            .background(palette.surfaceElevatedProvider)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "FOLLOWING",
                            style = TextStyle(
                                color = palette.sportsAccentProvider,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                    }
                }

                Spacer(modifier = GlanceModifier.width(6.dp))

                Text(
                    text = snapshot.seriesName,
                    modifier = GlanceModifier.defaultWeight(),
                    style = TextStyle(
                        color = palette.onSurfaceVariantProvider,
                        fontSize = 11.sp,
                    ),
                    maxLines = 1,
                )
            }

            Spacer(modifier = GlanceModifier.width(6.dp))

            SwitchMatchButton(palette = palette)

            Spacer(modifier = GlanceModifier.width(6.dp))

            RefreshIconButton(
                isRefreshing = isRefreshing,
                palette = palette,
            )
        }

        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .defaultWeight()
                .clickable(openMatchAction),
        ) {
            Spacer(modifier = GlanceModifier.height(8.dp))

            TeamScoreRow(
                teamName = snapshot.team1Short,
                score = snapshot.team1Score,
                isUpcoming = snapshot.state == "UPCOMING",
                palette = palette,
            )

            Spacer(modifier = GlanceModifier.height(4.dp))

            TeamScoreRow(
                teamName = snapshot.team2Short,
                score = snapshot.team2Score,
                isUpcoming = snapshot.state == "UPCOMING",
                palette = palette,
            )

            Spacer(modifier = GlanceModifier.defaultWeight())

            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val footerStatus = if (isRefreshing) {
                    "Refreshing scores..."
                } else {
                    snapshot.status
                }
                Text(
                    text = footerStatus,
                    modifier = GlanceModifier.defaultWeight(),
                    style = TextStyle(
                        color = if (snapshot.isLive && !isRefreshing) {
                            palette.warningTextProvider
                        } else {
                            palette.onSurfaceVariantProvider
                        },
                        fontSize = if (isExpanded) 12.sp else 11.sp,
                        fontWeight = if (snapshot.isLive) FontWeight.Medium else FontWeight.Normal,
                    ),
                    maxLines = if (isExpanded) 2 else 1,
                )

                val timeLabel = SportsMatchSelector.formatTimeShort(snapshot.updatedAtMs)
                if (timeLabel.isNotBlank() && !isRefreshing) {
                    Spacer(modifier = GlanceModifier.width(6.dp))
                    Text(
                        text = timeLabel,
                        style = TextStyle(
                            color = palette.onSurfaceVariantProvider,
                            fontSize = 10.sp,
                        ),
                        maxLines = 1,
                    )
                }
            }
            val secondaryError = if (!isRefreshing) globalError ?: snapshot.errorMessage else null
            if (!secondaryError.isNullOrBlank()) {
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = secondaryError,
                    style = TextStyle(
                        color = palette.onSurfaceVariantProvider,
                        fontSize = 10.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun TeamScoreRow(
    teamName: String,
    score: String?,
    isUpcoming: Boolean,
    palette: WidgetPalette,
) {
    Row(
        modifier = GlanceModifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = teamName,
            modifier = GlanceModifier.defaultWeight(),
            style = TextStyle(
                color = palette.onSurfaceProvider,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
        Text(
            text = score ?: if (isUpcoming) "—" else "Yet to bat",
            style = TextStyle(
                color = if (score != null) palette.onSurfaceProvider else palette.onSurfaceVariantProvider,
                fontSize = if (score != null) 14.sp else 12.sp,
                fontWeight = if (score != null) FontWeight.Bold else FontWeight.Normal,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun StatusBadge(
    snapshot: SportsWidgetSnapshot,
    palette: WidgetPalette,
) {
    val label = when {
        snapshot.isLive -> "LIVE"
        snapshot.state == "UPCOMING" -> "UPCOMING"
        snapshot.state == "COMPLETED" -> "FINAL"
        else -> snapshot.state.ifBlank { "CRICKET" }
    }
    val bgProvider = when {
        snapshot.isLive -> palette.liveBadgeProvider
        snapshot.state == "COMPLETED" -> palette.successBadgeProvider
        else -> palette.surfaceChipProvider
    }
    val textColorProvider = if (snapshot.isLive || snapshot.state == "COMPLETED") {
        ColorProvider(Color.White)
    } else {
        palette.onSurfaceVariantProvider
    }

    Box(
        modifier = GlanceModifier
            .cornerRadius(6.dp)
            .background(bgProvider)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = TextStyle(
                color = textColorProvider,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun SwitchMatchButton(palette: WidgetPalette) {
    Box(
        modifier = GlanceModifier
            .size(26.dp)
            .cornerRadius(13.dp)
            .background(palette.surfaceElevatedProvider)
            .clickable(actionRunCallback<OpenSportsPickerAction>()),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(R.drawable.ic_widget_list),
            contentDescription = "Switch cricket match",
            modifier = GlanceModifier.size(15.dp),
            colorFilter = ColorFilter.tint(palette.onSurfaceProvider),
        )
    }
}

@Composable
private fun RefreshIconButton(
    isRefreshing: Boolean,
    palette: WidgetPalette,
) {
    Box(
        modifier = GlanceModifier
            .size(26.dp)
            .cornerRadius(13.dp)
            .background(palette.surfaceElevatedProvider)
            .clickable(actionRunCallback<RefreshSportsWidgetAction>()),
        contentAlignment = Alignment.Center,
    ) {
        if (isRefreshing) {
            CircularProgressIndicator(
                modifier = GlanceModifier.size(14.dp),
                color = palette.sportsAccentProvider,
            )
        } else {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_refresh),
                contentDescription = "Refresh cricket scores",
                modifier = GlanceModifier.size(15.dp),
                colorFilter = ColorFilter.tint(palette.onSurfaceProvider),
            )
        }
    }
}

@Composable
private fun EmptySportsContent(
    palette: WidgetPalette,
    isLoggedIn: Boolean,
    isRefreshing: Boolean,
    updatedAtMs: Long,
    errorMessage: String?,
) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_cricket),
                contentDescription = "Cricket",
                modifier = GlanceModifier.size(16.dp),
                colorFilter = ColorFilter.tint(palette.sportsAccentProvider),
            )
            Spacer(modifier = GlanceModifier.width(6.dp))
            Text(
                text = "Synq Live Cricket",
                modifier = GlanceModifier.defaultWeight(),
                style = TextStyle(
                    color = palette.onSurfaceProvider,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
            RefreshIconButton(
                isRefreshing = isRefreshing,
                palette = palette,
            )
        }
        Spacer(modifier = GlanceModifier.defaultWeight())
        Text(
            text = when {
                isRefreshing -> "Checking live and upcoming matches..."
                !isLoggedIn -> "Sign in to Synq to see live scores"
                errorMessage != null -> errorMessage
                updatedAtMs == 0L -> "Tap refresh to load matches"
                else -> "No live or upcoming matches right now"
            },
            style = TextStyle(
                color = palette.onSurfaceVariantProvider,
                fontSize = 12.sp,
            ),
            maxLines = 2,
        )
        Spacer(modifier = GlanceModifier.height(2.dp))
        Text(
            text = when {
                isRefreshing -> "Refreshing..."
                !isLoggedIn -> "Tap to sign in"
                else -> "Tap refresh to check scores"
            },
            style = TextStyle(
                color = palette.sportsAccentProvider,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
        )
    }
}

@Composable
private fun SportsDisabledContent(palette: WidgetPalette) {
    Column(
        modifier = GlanceModifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Sports Disabled",
            style = TextStyle(
                color = palette.onSurfaceProvider,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
        Spacer(modifier = GlanceModifier.height(4.dp))
        Text(
            text = "Enable Cricket in Synq Profile to see live scores.",
            style = TextStyle(
                color = palette.onSurfaceVariantProvider,
                fontSize = 12.sp,
            ),
            maxLines = 2,
        )
    }
}
