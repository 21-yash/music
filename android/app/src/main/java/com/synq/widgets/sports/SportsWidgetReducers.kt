package com.synq.widgets.sports

import com.synq.data.local.db.entity.FollowedTeamEntity
import com.synq.features.sports.domain.model.Team

/**
 * Pure state transformation functions for [SportsWidgetState] so all widget
 * state transitions can be unit-tested without Android framework dependencies.
 */
object SportsWidgetReducers {

    private const val ERROR_TAP_REFRESH = "Tap refresh to retry"

    fun isSnapshotFollowed(
        snap: SportsWidgetSnapshot,
        followedTeams: List<FollowedTeamEntity>,
    ): Boolean {
        if (followedTeams.isEmpty()) return false
        val team1 = Team(id = snap.team1Id, name = snap.team1Name, shortName = snap.team1Short)
        val team2 = Team(id = snap.team2Id, name = snap.team2Name, shortName = snap.team2Short)
        return SportsMatchSelector.isTeamFollowed(team1, followedTeams) ||
            SportsMatchSelector.isTeamFollowed(team2, followedTeams)
    }

    fun applyFollowUpdate(
        state: SportsWidgetState,
        followedTeams: List<FollowedTeamEntity>,
    ): SportsWidgetState {
        if (state.availableMatches.isEmpty() && state.pinnedMatches.isEmpty()) {
            return state
        }
        val updatedAvailable = state.availableMatches
            .map { it.copy(isFollowedMatch = isSnapshotFollowed(it, followedTeams)) }
            .sortedByDescending { it.isFollowedMatch }
        val updatedPinned = state.pinnedMatches.mapValues { (_, snap) ->
            snap.copy(isFollowedMatch = isSnapshotFollowed(snap, followedTeams))
        }
        return state.copy(
            availableMatches = updatedAvailable,
            pinnedMatches = updatedPinned,
        )
    }

    fun applyLiveFetchError(state: SportsWidgetState): SportsWidgetState {
        return state.copy(
            isRefreshing = false,
            isSportsDisabled = false,
            errorMessage = ERROR_TAP_REFRESH,
        )
    }

    fun applyGenericRefreshError(state: SportsWidgetState): SportsWidgetState {
        val hasContent = state.availableMatches.isNotEmpty() ||
            state.pinnedMatches.isNotEmpty() ||
            state.selectedMatchIds.isNotEmpty()
        return state.copy(
            isRefreshing = false,
            isSportsDisabled = false,
            errorMessage = if (hasContent) state.errorMessage else ERROR_TAP_REFRESH,
        )
    }

    fun applyNetworkRefresh(
        latest: SportsWidgetState,
        picker: SportsMatchSelector.PickerListResult,
        fetchedSelectedSnapshots: Map<String, SportsWidgetSnapshot>,
        followedTeams: List<FollowedTeamEntity>,
        nowMs: Long,
    ): SportsWidgetState {
        val updatedPinned = latest.pinnedMatches.toMutableMap()

        // Apply fetched details for selected matches that were missing from picker
        fetchedSelectedSnapshots.forEach { (id, snap) ->
            val existing = updatedPinned[id]
            if (existing == null || existing.updatedAtMs <= snap.updatedAtMs) {
                updatedPinned[id] = snap.copy(isFollowedMatch = isSnapshotFollowed(snap, followedTeams))
            }
        }

        // Apply picker snapshots, preserving newer socket updates made mid-refresh
        picker.matches.forEach { snap ->
            val existing = updatedPinned[snap.matchId]
            if (existing == null || existing.updatedAtMs <= snap.updatedAtMs) {
                updatedPinned[snap.matchId] = snap
            }
        }

        // Compute keepIds from LATEST state so mid-refresh selections survive
        val keepIds = latest.selectedMatchIds.values.toSet() + picker.matches.map { it.matchId }
        val prunedPinned = updatedPinned.filterKeys { it in keepIds }

        val mergedAvailable = picker.matches.map { snap ->
            val newer = prunedPinned[snap.matchId]
            if (newer != null && newer.updatedAtMs > snap.updatedAtMs) newer else snap
        }

        return latest.copy(
            availableMatches = mergedAvailable,
            availableListKind = picker.kind,
            pinnedMatches = prunedPinned,
            isRefreshing = false,
            isSportsDisabled = false,
            errorMessage = null,
            updatedAtMs = nowMs,
        )
    }

    fun applyPushEvent(
        state: SportsWidgetState,
        matchId: String,
        eventType: String,
        title: String,
        body: String,
        nowMs: Long,
    ): SportsWidgetState {
        if (eventType != "match_concluded" || matchId.isBlank()) {
            return state
        }
        val wasInLiveList = state.availableListKind == "LIVE" &&
            state.availableMatches.any { it.matchId == matchId }
        val nextAvailable = if (state.availableListKind == "LIVE") {
            state.availableMatches.filterNot { it.matchId == matchId }
        } else {
            state.availableMatches
        }
        val nextKind = if (state.availableListKind == "LIVE" && nextAvailable.isEmpty()) {
            ""
        } else {
            state.availableListKind
        }

        val existingPinned = state.pinnedMatches[matchId]
            ?: state.availableMatches.firstOrNull { it.matchId == matchId }

        val nextPinned = if (existingPinned != null) {
            val resolvedStatus = body.ifBlank { title.ifBlank { existingPinned.status } }
            state.pinnedMatches + (
                matchId to existingPinned.copy(
                    state = "COMPLETED",
                    isLive = false,
                    status = resolvedStatus,
                    updatedAtMs = nowMs,
                )
            )
        } else {
            state.pinnedMatches
        }

        if (!wasInLiveList && existingPinned == null) {
            return state
        }

        return state.copy(
            availableMatches = nextAvailable,
            availableListKind = nextKind,
            pinnedMatches = nextPinned,
            updatedAtMs = nowMs,
        )
    }

    fun applyEmptyLiveResponse(
        state: SportsWidgetState,
        nowMs: Long,
    ): SportsWidgetState {
        val demotedPinned = state.pinnedMatches.mapValues { (_, snap) ->
            if (snap.isLive) {
                snap.copy(isLive = false, state = "COMPLETED")
            } else {
                snap
            }
        }
        return state.copy(
            availableMatches = emptyList(),
            availableListKind = "",
            pinnedMatches = demotedPinned,
            updatedAtMs = nowMs,
            errorMessage = null,
        )
    }

    fun applyMatchesList(
        state: SportsWidgetState,
        picker: SportsMatchSelector.PickerListResult,
        incomingSnapshots: Map<String, SportsWidgetSnapshot>,
        nowMs: Long,
    ): SportsWidgetState {
        val keepIds = state.selectedMatchIds.values.toSet() + picker.matches.map { it.matchId }
        val mergedPinned = (state.pinnedMatches + incomingSnapshots)
            .filterKeys { it in keepIds }

        // Do not replace a non-empty LIVE list with an UPCOMING-only filter click
        val shouldReplaceList = picker.matches.isNotEmpty() &&
            (picker.kind == "LIVE" || state.availableListKind != "LIVE")

        return state.copy(
            availableMatches = if (shouldReplaceList) picker.matches else state.availableMatches,
            availableListKind = if (shouldReplaceList) picker.kind else state.availableListKind,
            pinnedMatches = mergedPinned,
            updatedAtMs = nowMs,
            errorMessage = null,
        )
    }

    fun applyMatchDetails(
        state: SportsWidgetState,
        snap: SportsWidgetSnapshot,
        nowMs: Long,
    ): Pair<SportsWidgetState, Boolean> {
        val isReferenced = snap.matchId in state.selectedMatchIds.values ||
            state.availableMatches.any { it.matchId == snap.matchId }

        if (!isReferenced) {
            return state to false
        }

        val normalizedIncoming = snap.copy(updatedAtMs = 0L)
        val existingAvailable = state.availableMatches.firstOrNull { it.matchId == snap.matchId }
        val existingPinned = state.pinnedMatches[snap.matchId]
        val availableSame = existingAvailable == null ||
            existingAvailable.copy(updatedAtMs = 0L) == normalizedIncoming
        val pinnedSame = existingPinned != null &&
            existingPinned.copy(updatedAtMs = 0L) == normalizedIncoming

        if (availableSame && pinnedSame) {
            return state to false
        }

        val updatedAvailable = state.availableMatches.map { existing ->
            if (existing.matchId == snap.matchId) snap else existing
        }
        val nextState = state.copy(
            availableMatches = updatedAvailable,
            pinnedMatches = state.pinnedMatches + (snap.matchId to snap),
            updatedAtMs = nowMs,
            errorMessage = null,
        )
        return nextState to true
    }
}
