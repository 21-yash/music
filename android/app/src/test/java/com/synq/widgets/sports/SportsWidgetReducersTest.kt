package com.synq.widgets.sports

import com.synq.data.local.db.entity.FollowedTeamEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsWidgetReducersTest {

    private fun snapshot(
        matchId: String,
        state: String = "LIVE",
        isLive: Boolean = state == "LIVE",
        team1Id: String = "t1",
        team2Id: String = "t2",
        team1Short: String = "IND",
        team2Short: String = "AUS",
        team1Name: String = "India",
        team2Name: String = "Australia",
        team1Score: String? = "150/2",
        team2Score: String? = null,
        status: String = "IND batting",
        updatedAtMs: Long = 1_000L,
        isFollowed: Boolean = false,
    ) = SportsWidgetSnapshot(
        matchId = matchId,
        seriesName = "Series",
        matchDesc = "1st T20I",
        state = state,
        isLive = isLive,
        isFollowedMatch = isFollowed,
        team1Short = team1Short,
        team2Short = team2Short,
        team1Id = team1Id,
        team2Id = team2Id,
        team1Name = team1Name,
        team2Name = team2Name,
        team1Score = team1Score,
        team2Score = team2Score,
        status = status,
        updatedAtMs = updatedAtMs,
    )

    private fun followed(id: String, short: String, name: String) = FollowedTeamEntity(
        teamId = id,
        teamName = name,
        shortName = short,
        imageUrl = null,
        sport = "cricket",
    )

    @Test
    fun `C1 live fetch failure keeps previous LIVE list and sets error`() {
        val liveMatch = snapshot("m_live")
        val state = SportsWidgetState(
            availableMatches = listOf(liveMatch),
            availableListKind = "LIVE",
            selectedMatchIds = mapOf("10" to "m_live"),
            pinnedMatches = mapOf("m_live" to liveMatch),
            isRefreshing = true,
            updatedAtMs = 500L,
        )

        val next = SportsWidgetReducers.applyLiveFetchError(state)

        assertEquals(listOf(liveMatch), next.availableMatches)
        assertEquals("LIVE", next.availableListKind)
        assertEquals(mapOf("m_live" to liveMatch), next.pinnedMatches)
        assertFalse(next.isRefreshing)
        assertEquals("Tap refresh to retry", next.errorMessage)
    }

    @Test
    fun `C2 selection made mid-refresh survives network merge against latest state`() {
        val oldMatch = snapshot("m_old", updatedAtMs = 100L)
        val userSelectedMidRefresh = snapshot("m_mid", updatedAtMs = 200L)
        val freshLive = snapshot("m_new", updatedAtMs = 500L)

        // Latest state in store now has widget 7 selecting m_mid (which is not in picker)
        // plus a newer socket update for m_new that happened after picker ran.
        val socketNewerFresh = freshLive.copy(team1Score = "188/3", updatedAtMs = 600L)
        val latest = SportsWidgetState(
            availableMatches = listOf(oldMatch),
            availableListKind = "LIVE",
            selectedMatchIds = mapOf("7" to "m_mid"),
            pickerOpenWidgetIds = emptySet(),
            pinnedMatches = mapOf(
                "m_mid" to userSelectedMidRefresh,
                "m_new" to socketNewerFresh,
            ),
            isRefreshing = true,
        )

        val next = SportsWidgetReducers.applyNetworkRefresh(
            latest = latest,
            picker = SportsMatchSelector.PickerListResult(kind = "LIVE", matches = listOf(freshLive)),
            fetchedSelectedSnapshots = emptyMap(),
            followedTeams = emptyList(),
            nowMs = 500L,
        )

        assertEquals(mapOf("7" to "m_mid"), next.selectedMatchIds)
        assertEquals(userSelectedMidRefresh, next.pinnedMatches["m_mid"])
        assertEquals("188/3", next.pinnedMatches["m_new"]?.team1Score)
        assertEquals("188/3", next.availableMatches.first().team1Score)
        assertFalse(next.isRefreshing)
    }

    @Test
    fun `C5 isSnapshotFollowed matches by team id and avoids teamName-vs-short mismatch`() {
        val snap = snapshot(
            matchId = "m1",
            team1Id = "team-99",
            team2Id = "team-88",
            team1Short = "MI",
            team2Short = "CSK",
            team1Name = "Mumbai Indians",
            team2Name = "Chennai Super Kings",
        )

        // Matches by ID even when short/name differ
        assertTrue(
            SportsWidgetReducers.isSnapshotFollowed(
                snap,
                listOf(followed("team-99", "XX", "Other Name"))
            )
        )

        // Does NOT falsely match entity.teamName ("MI") against snap.team1Short ("MI") when id & name differ
        assertFalse(
            SportsWidgetReducers.isSnapshotFollowed(
                snap,
                listOf(followed("other-id", "OTHER", "MI"))
            )
        )
    }

    @Test
    fun `C6 applyPushEvent match_concluded removes from LIVE list and completes pinned snapshot`() {
        val live1 = snapshot("m1", state = "LIVE", isLive = true, team1Score = "200/4")
        val state = SportsWidgetState(
            availableMatches = listOf(live1),
            availableListKind = "LIVE",
            selectedMatchIds = mapOf("1" to "m1"),
            pinnedMatches = mapOf("m1" to live1),
        )

        val next = SportsWidgetReducers.applyPushEvent(
            state = state,
            matchId = "m1",
            eventType = "match_concluded",
            title = "Match Over",
            body = "IND won by 6 wickets",
            nowMs = 9_999L,
        )

        assertTrue(next.availableMatches.isEmpty())
        assertEquals("", next.availableListKind)
        val pinned = next.pinnedMatches["m1"]!!
        assertEquals("COMPLETED", pinned.state)
        assertFalse(pinned.isLive)
        assertEquals("IND won by 6 wickets", pinned.status)
        assertEquals("200/4", pinned.team1Score)

        // Other event types make no local change
        val untouched = SportsWidgetReducers.applyPushEvent(
            state = state,
            matchId = "m1",
            eventType = "milestone",
            title = "50",
            body = "Player reached 50",
            nowMs = 9_999L,
        )
        assertEquals(state, untouched)
    }

    @Test
    fun `C7 empty live response clears LIVE list and demotes pinned live snapshots`() {
        val live1 = snapshot("m1", state = "LIVE", isLive = true, team1Score = "190/5", status = "IND 190/5")
        val upcoming1 = snapshot("m2", state = "UPCOMING", isLive = false, team1Score = null, status = "Starts at 7 PM")
        val state = SportsWidgetState(
            availableMatches = listOf(live1),
            availableListKind = "LIVE",
            selectedMatchIds = mapOf("1" to "m1"),
            pinnedMatches = mapOf("m1" to live1, "m2" to upcoming1),
        )

        val cleared = SportsWidgetReducers.applyEmptyLiveResponse(state, nowMs = 5_000L)

        assertTrue(cleared.availableMatches.isEmpty())
        assertEquals("", cleared.availableListKind)
        val demoted = cleared.pinnedMatches["m1"]!!
        assertFalse(demoted.isLive)
        assertEquals("COMPLETED", demoted.state)
        assertEquals("190/5", demoted.team1Score)
        assertEquals("IND 190/5", demoted.status)

        // Non-live pinned match stays UPCOMING
        assertEquals("UPCOMING", cleared.pinnedMatches["m2"]?.state)

        // Empty picker from upcoming/recent does not clear existing LIVE list
        val nonLiveAttempt = SportsWidgetReducers.applyMatchesList(
            state = state,
            picker = SportsMatchSelector.PickerListResult(kind = "", matches = emptyList()),
            incomingSnapshots = emptyMap(),
            nowMs = 6_000L,
        )
        assertEquals(listOf(live1), nonLiveAttempt.availableMatches)
        assertEquals("LIVE", nonLiveAttempt.availableListKind)

        // Error preserves existing LIVE list and pinned live state
        val afterError = SportsWidgetReducers.applyLiveFetchError(state)
        assertEquals(listOf(live1), afterError.availableMatches)
        assertEquals("LIVE", afterError.availableListKind)
        assertTrue(afterError.pinnedMatches["m1"]!!.isLive)
    }

    @Test
    fun `A2 applyMatchDetails ignores timestamps-only ticks and updates on score change`() {
        val existing = snapshot("m1", team1Score = "100/1", updatedAtMs = 1_000L)
        val state = SportsWidgetState(
            availableMatches = listOf(existing),
            availableListKind = "LIVE",
            selectedMatchIds = mapOf("1" to "m1"),
            pinnedMatches = mapOf("m1" to existing),
        )

        val sameContentNewTs = existing.copy(updatedAtMs = 2_000L)
        val (unchangedState, changed1) = SportsWidgetReducers.applyMatchDetails(state, sameContentNewTs, 2_000L)
        assertFalse(changed1)
        assertEquals(state, unchangedState)

        val newScore = existing.copy(team1Score = "106/1", updatedAtMs = 3_000L)
        val (updatedState, changed2) = SportsWidgetReducers.applyMatchDetails(state, newScore, 3_000L)
        assertTrue(changed2)
        assertEquals("106/1", updatedState.pinnedMatches["m1"]?.team1Score)
        assertEquals("106/1", updatedState.availableMatches.first().team1Score)
    }
}
