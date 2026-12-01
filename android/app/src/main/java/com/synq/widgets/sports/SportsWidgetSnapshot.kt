package com.synq.widgets.sports

import kotlinx.serialization.Serializable

/**
 * Serialized snapshot for a single match card rendered by [SportsGlanceWidget].
 */
@Serializable
data class SportsWidgetSnapshot(
    val matchId: String = "",
    val seriesName: String = "",
    val matchDesc: String = "",
    val state: String = "",
    val isLive: Boolean = false,
    val isFollowedMatch: Boolean = false,
    val team1Short: String = "",
    val team2Short: String = "",
    val team1Id: String = "",
    val team2Id: String = "",
    val team1Name: String = "",
    val team2Name: String = "",
    val team1Score: String? = null,
    val team2Score: String? = null,
    val status: String = "",
    val runRate: String? = null,
    val startTimeMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val isSportsDisabled: Boolean = false,
    val errorMessage: String? = null,
) {
    val hasMatch: Boolean
        get() = matchId.isNotBlank() && team1Short.isNotBlank() && team2Short.isNotBlank()
}

/**
 * Persistent state for all [SportsGlanceWidget] instances:
 * - [availableMatches]: live matches if any exist, otherwise upcoming matches.
 * - [selectedMatchIds]: per-widget selected matchId keyed by AppWidgetId string.
 * - [pickerOpenWidgetIds]: widget IDs currently showing the selectable match list.
 * - [pinnedMatches]: latest snapshots keyed by matchId for fast lookup of selected matches.
 */
@Serializable
data class SportsWidgetState(
    val availableMatches: List<SportsWidgetSnapshot> = emptyList(),
    val availableListKind: String = "", // "LIVE", "UPCOMING", or ""
    val selectedMatchIds: Map<String, String> = emptyMap(),
    val pickerOpenWidgetIds: Set<String> = emptySet(),
    val pinnedMatches: Map<String, SportsWidgetSnapshot> = emptyMap(),
    val isRefreshing: Boolean = false,
    val isSportsDisabled: Boolean = false,
    val errorMessage: String? = null,
    val updatedAtMs: Long = 0L,
) {
    fun resolveSelectedMatch(widgetKey: String): SportsWidgetSnapshot? {
        val selectedId = selectedMatchIds[widgetKey] ?: return null
        return availableMatches.firstOrNull { it.matchId == selectedId }
            ?: pinnedMatches[selectedId]
    }
}
