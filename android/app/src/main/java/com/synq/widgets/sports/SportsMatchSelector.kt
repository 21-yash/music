package com.synq.widgets.sports

import com.synq.data.local.db.entity.FollowedTeamEntity
import com.synq.features.sports.domain.model.MatchDetails
import com.synq.features.sports.domain.model.MatchState
import com.synq.features.sports.domain.model.MatchSummary
import com.synq.features.sports.domain.model.Team
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure selection and formatting rules for [SportsGlanceWidget].
 */
object SportsMatchSelector {

    data class SelectionResult(
        val match: MatchSummary,
        val isFollowed: Boolean,
    )

    data class PickerListResult(
        val kind: String, // "LIVE", "UPCOMING", or ""
        val matches: List<SportsWidgetSnapshot>,
    )

    fun isTeamFollowed(team: Team, followedTeams: List<FollowedTeamEntity>): Boolean {
        if (followedTeams.isEmpty()) return false
        return followedTeams.any { entity ->
            (team.id.isNotBlank() && entity.teamId == team.id) ||
                (team.shortName.isNotBlank() && entity.shortName.equals(team.shortName, ignoreCase = true)) ||
                (team.name.isNotBlank() && entity.teamName.equals(team.name, ignoreCase = true))
        }
    }

    fun isFollowedMatch(match: MatchSummary, followedTeams: List<FollowedTeamEntity>): Boolean {
        return isTeamFollowed(match.team1, followedTeams) || isTeamFollowed(match.team2, followedTeams)
    }

    /**
     * Selects the featured match to display on the home screen widget:
     * 1. Followed team's LIVE match
     * 2. Followed team's nearest UPCOMING match
     * 3. Top LIVE match overall
     * 4. Nearest UPCOMING match overall
     * 5. Most recent COMPLETED match
     */
    fun selectFeaturedMatch(
        matches: List<MatchSummary>,
        followedTeams: List<FollowedTeamEntity>,
    ): SelectionResult? {
        if (matches.isEmpty()) return null

        val distinct = matches.distinctBy { it.id }

        val followedLive = distinct.firstOrNull { match ->
            isMatchLive(match) && isFollowedMatch(match, followedTeams)
        }
        if (followedLive != null) {
            return SelectionResult(followedLive, isFollowed = true)
        }

        val followedUpcoming = distinct
            .filter { it.state == MatchState.UPCOMING && isFollowedMatch(it, followedTeams) }
            .minByOrNull { if (it.startTime > 0L) it.startTime else Long.MAX_VALUE }
        if (followedUpcoming != null) {
            return SelectionResult(followedUpcoming, isFollowed = true)
        }

        val topLive = distinct.firstOrNull { isMatchLive(it) }
        if (topLive != null) {
            return SelectionResult(topLive, isFollowed = false)
        }

        val nearestUpcoming = distinct
            .filter { it.state == MatchState.UPCOMING }
            .minByOrNull { if (it.startTime > 0L) it.startTime else Long.MAX_VALUE }
        if (nearestUpcoming != null) {
            return SelectionResult(nearestUpcoming, isFollowed = false)
        }

        val latestCompleted = distinct
            .filter { it.state == MatchState.COMPLETED || it.state == MatchState.ABANDONED || it.state == MatchState.NO_RESULT }
            .maxByOrNull { it.startTime }
        return latestCompleted?.let {
            SelectionResult(it, isFollowed = isFollowedMatch(it, followedTeams))
        }
    }

    fun isMatchLive(match: MatchSummary): Boolean {
        return match.isLive || match.state == MatchState.LIVE
    }

    /**
     * Builds the selectable match list for the Sports widget:
     * - Returns LIVE matches if any exist (followed teams sorted first).
     * - Otherwise returns UPCOMING matches (followed teams sorted first, then earliest start time).
     */
    fun selectPickerMatches(
        matches: List<MatchSummary>,
        followedTeams: List<FollowedTeamEntity>,
        updatedAtMs: Long,
    ): PickerListResult {
        if (matches.isEmpty()) return PickerListResult(kind = "", matches = emptyList())

        val distinct = matches.distinctBy { it.id }
        val liveMatches = distinct.filter { isMatchLive(it) }
        if (liveMatches.isNotEmpty()) {
            val ordered = liveMatches.sortedByDescending { isFollowedMatch(it, followedTeams) }
            return PickerListResult(
                kind = "LIVE",
                matches = ordered.map { m ->
                    toSnapshot(
                        match = m,
                        isFollowed = isFollowedMatch(m, followedTeams),
                        updatedAtMs = updatedAtMs
                    )
                }
            )
        }

        val upcomingMatches = distinct
            .filter { it.state == MatchState.UPCOMING }
            .sortedWith(
                compareByDescending<MatchSummary> { isFollowedMatch(it, followedTeams) }
                    .thenBy { if (it.startTime > 0L) it.startTime else Long.MAX_VALUE }
            )
        if (upcomingMatches.isNotEmpty()) {
            return PickerListResult(
                kind = "UPCOMING",
                matches = upcomingMatches.map { m ->
                    toSnapshot(
                        match = m,
                        isFollowed = isFollowedMatch(m, followedTeams),
                        updatedAtMs = updatedAtMs
                    )
                }
            )
        }

        return PickerListResult(kind = "", matches = emptyList())
    }

    fun toSnapshot(
        match: MatchSummary,
        isFollowed: Boolean,
        updatedAtMs: Long,
    ): SportsWidgetSnapshot {
        val team1Label = match.team1.shortName.ifBlank { match.team1.name }.ifBlank { "T1" }
        val team2Label = match.team2.shortName.ifBlank { match.team2.name }.ifBlank { "T2" }
        return SportsWidgetSnapshot(
            matchId = match.id,
            seriesName = match.seriesName.ifBlank { match.series }.ifBlank { match.title },
            matchDesc = match.matchDesc,
            state = match.state.name,
            isLive = isMatchLive(match),
            isFollowedMatch = isFollowed,
            team1Short = team1Label,
            team2Short = team2Label,
            team1Id = match.team1.id,
            team2Id = match.team2.id,
            team1Name = match.team1.name,
            team2Name = match.team2.name,
            team1Score = match.team1Score?.takeIf { it.isNotBlank() },
            team2Score = match.team2Score?.takeIf { it.isNotBlank() },
            status = match.status.ifBlank {
                if (match.state == MatchState.UPCOMING && match.startTime > 0L) {
                    formatStartTime(match.startTime)
                } else {
                    match.matchDesc
                }
            },
            runRate = match.liveScore?.runRate?.takeIf { it.isNotBlank() },
            startTimeMs = match.startTime,
            updatedAtMs = updatedAtMs,
            isSportsDisabled = false,
            errorMessage = null,
        )
    }

    fun toSnapshot(
        details: MatchDetails,
        isFollowed: Boolean,
        updatedAtMs: Long,
    ): SportsWidgetSnapshot = toSnapshot(details.summary, isFollowed, updatedAtMs)

    fun formatTimeShort(timestampMs: Long): String {
        if (timestampMs <= 0L) return ""
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatStartTime(startTimeMs: Long): String {
        if (startTimeMs <= 0L) return "Upcoming"
        return SimpleDateFormat("EEE, d MMM • HH:mm", Locale.getDefault()).format(Date(startTimeMs))
    }
}
