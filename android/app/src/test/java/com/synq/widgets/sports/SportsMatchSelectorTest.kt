package com.synq.widgets.sports

import com.synq.data.local.db.entity.FollowedTeamEntity
import com.synq.features.sports.domain.model.MatchFormat
import com.synq.features.sports.domain.model.MatchState
import com.synq.features.sports.domain.model.MatchSummary
import com.synq.features.sports.domain.model.Team
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SportsMatchSelectorTest {

    private fun team(id: String, short: String, name: String = short) = Team(
        id = id,
        name = name,
        shortName = short,
    )

    private fun match(
        id: String,
        state: MatchState,
        t1: Team,
        t2: Team,
        startTime: Long = 1000L,
        isLive: Boolean = state == MatchState.LIVE,
        t1Score: String? = null,
        t2Score: String? = null,
        status: String = "Status",
    ) = MatchSummary(
        id = id,
        title = "${t1.shortName} vs ${t2.shortName}",
        matchDesc = "1st T20I",
        series = "Test Series",
        venue = "Stadium",
        state = state,
        format = MatchFormat.T20,
        team1 = t1,
        team2 = t2,
        team1Score = t1Score,
        team2Score = t2Score,
        status = status,
        startTime = startTime,
        seriesName = "Test Series",
        isLive = isLive,
    )

    private fun followed(id: String, short: String, name: String) = FollowedTeamEntity(
        teamId = id,
        teamName = name,
        shortName = short,
        imageUrl = null,
        sport = "cricket",
    )

    @Test
    fun `prioritizes followed LIVE match over other live and upcoming matches`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")
        val ind = team("1", "IND", "India")
        val nz = team("4", "NZ", "New Zealand")

        val matches = listOf(
            match("m1", MatchState.LIVE, aus, eng),
            match("m2", MatchState.UPCOMING, ind, aus, startTime = 5000L),
            match("m3", MatchState.LIVE, ind, nz),
        )
        val followedTeams = listOf(followed("1", "IND", "India"))

        val selected = SportsMatchSelector.selectFeaturedMatch(matches, followedTeams)
        assertNotNull(selected)
        assertEquals("m3", selected!!.match.id)
        assertTrue(selected.isFollowed)
    }

    @Test
    fun `prioritizes followed nearest UPCOMING match when no followed match is live`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")
        val ind = team("1", "IND", "India")
        val pak = team("5", "PAK", "Pakistan")

        val matches = listOf(
            match("m_live_other", MatchState.LIVE, aus, eng),
            match("m_up_later", MatchState.UPCOMING, ind, pak, startTime = 9000L),
            match("m_up_soon", MatchState.UPCOMING, ind, aus, startTime = 4000L),
        )
        val followedTeams = listOf(followed("1", "IND", "India"))

        val selected = SportsMatchSelector.selectFeaturedMatch(matches, followedTeams)
        assertNotNull(selected)
        assertEquals("m_up_soon", selected!!.match.id)
        assertTrue(selected.isFollowed)
    }

    @Test
    fun `falls back to top LIVE match overall when no followed team matches exist`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")
        val sa = team("6", "SA", "South Africa")

        val matches = listOf(
            match("m_up", MatchState.UPCOMING, aus, sa, startTime = 2000L),
            match("m_live", MatchState.LIVE, aus, eng),
        )
        val followedTeams = listOf(followed("1", "IND", "India"))

        val selected = SportsMatchSelector.selectFeaturedMatch(matches, followedTeams)
        assertNotNull(selected)
        assertEquals("m_live", selected!!.match.id)
        assertFalse(selected.isFollowed)
    }

    @Test
    fun `falls back to nearest UPCOMING then latest COMPLETED match`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")

        val completedOnly = listOf(
            match("c1", MatchState.COMPLETED, aus, eng, startTime = 1000L),
            match("c2", MatchState.COMPLETED, aus, eng, startTime = 3000L),
        )
        val selectedCompleted = SportsMatchSelector.selectFeaturedMatch(completedOnly, emptyList())
        assertEquals("c2", selectedCompleted?.match?.id)

        val upcomingAndCompleted = completedOnly + match("u1", MatchState.UPCOMING, aus, eng, startTime = 5000L)
        val selectedUpcoming = SportsMatchSelector.selectFeaturedMatch(upcomingAndCompleted, emptyList())
        assertEquals("u1", selectedUpcoming?.match?.id)
    }

    @Test
    fun `matches followed team by case-insensitive shortName or name when IDs differ`() {
        val teamA = team("provider-99", "ind", "India")
        val teamB = team("provider-88", "AUS", "Australia")
        val m = match("m1", MatchState.LIVE, teamA, teamB)

        val followedByShort = listOf(followed("other-id", "IND", "Team India"))
        assertTrue(SportsMatchSelector.isFollowedMatch(m, followedByShort))

        val followedByName = listOf(followed("other-id", "IN", "india"))
        assertTrue(SportsMatchSelector.isFollowedMatch(m, followedByName))
    }

    @Test
    fun `returns null on empty match list`() {
        assertNull(SportsMatchSelector.selectFeaturedMatch(emptyList(), emptyList()))
    }

    @Test
    fun `toSnapshot maps scores and flags cleanly`() {
        val ind = team("1", "IND", "India")
        val aus = team("2", "AUS", "Australia")
        val m = match(
            id = "m42",
            state = MatchState.LIVE,
            t1 = ind,
            t2 = aus,
            t1Score = "182/4 (18.2)",
            t2Score = null,
            status = "IND opt to bat",
        )

        val snapshot = SportsMatchSelector.toSnapshot(m, isFollowed = true, updatedAtMs = 123456L)
        assertTrue(snapshot.hasMatch)
        assertEquals("m42", snapshot.matchId)
        assertTrue(snapshot.isLive)
        assertTrue(snapshot.isFollowedMatch)
        assertEquals("IND", snapshot.team1Short)
        assertEquals("AUS", snapshot.team2Short)
        assertEquals("182/4 (18.2)", snapshot.team1Score)
        assertNull(snapshot.team2Score)
        assertEquals("IND opt to bat", snapshot.status)
    }

    @Test
    fun `selectPickerMatches returns live matches when available and followed first`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")
        val ind = team("1", "IND", "India")
        val nz = team("4", "NZ", "New Zealand")

        val matches = listOf(
            match("m_live_other", MatchState.LIVE, aus, eng),
            match("m_upcoming", MatchState.UPCOMING, ind, aus, startTime = 2000L),
            match("m_live_followed", MatchState.LIVE, ind, nz),
        )
        val followedTeams = listOf(followed("1", "IND", "India"))

        val picker = SportsMatchSelector.selectPickerMatches(matches, followedTeams, 999L)
        assertEquals("LIVE", picker.kind)
        assertEquals(2, picker.matches.size)
        assertEquals("m_live_followed", picker.matches[0].matchId)
        assertEquals("m_live_other", picker.matches[1].matchId)
    }

    @Test
    fun `selectPickerMatches falls back to upcoming matches when no live matches exist`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")
        val ind = team("1", "IND", "India")

        val matches = listOf(
            match("m_completed", MatchState.COMPLETED, aus, eng, startTime = 500L),
            match("m_up_other", MatchState.UPCOMING, aus, eng, startTime = 1000L),
            match("m_up_followed", MatchState.UPCOMING, ind, aus, startTime = 5000L),
        )
        val followedTeams = listOf(followed("1", "IND", "India"))

        val picker = SportsMatchSelector.selectPickerMatches(matches, followedTeams, 999L)
        assertEquals("UPCOMING", picker.kind)
        assertEquals(2, picker.matches.size)
        assertEquals("m_up_followed", picker.matches[0].matchId)
        assertEquals("m_up_other", picker.matches[1].matchId)
    }
}
