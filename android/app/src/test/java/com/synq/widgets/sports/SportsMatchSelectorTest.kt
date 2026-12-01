package com.synq.widgets.sports

import com.synq.data.local.db.entity.FollowedTeamEntity
import com.synq.features.sports.domain.model.MatchFormat
import com.synq.features.sports.domain.model.MatchState
import com.synq.features.sports.domain.model.MatchSummary
import com.synq.features.sports.domain.model.Team
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale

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
    fun `matches followed team by id, case-insensitive shortName, or name`() {
        val teamA = team("provider-99", "ind", "India")
        val teamB = team("provider-88", "AUS", "Australia")
        val m = match("m1", MatchState.LIVE, teamA, teamB)

        val followedById = listOf(followed("provider-99", "XX", "Other"))
        assertTrue(SportsMatchSelector.isFollowedMatch(m, followedById))

        val followedByShort = listOf(followed("other-id", "IND", "Team India"))
        assertTrue(SportsMatchSelector.isFollowedMatch(m, followedByShort))

        val followedByName = listOf(followed("other-id", "IN", "india"))
        assertTrue(SportsMatchSelector.isFollowedMatch(m, followedByName))
    }

    @Test
    fun `toSnapshot maps scores, team ids, names, and flags cleanly`() {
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
        assertEquals("1", snapshot.team1Id)
        assertEquals("2", snapshot.team2Id)
        assertEquals("India", snapshot.team1Name)
        assertEquals("Australia", snapshot.team2Name)
        assertEquals("182/4 (18.2)", snapshot.team1Score)
        assertNull(snapshot.team2Score)
        assertEquals("IND opt to bat", snapshot.status)
    }

    @Test
    fun `selectPickerMatches returns empty result when input is empty or only completed`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")

        val emptyPicker = SportsMatchSelector.selectPickerMatches(emptyList(), emptyList(), 100L)
        assertEquals("", emptyPicker.kind)
        assertTrue(emptyPicker.matches.isEmpty())

        val completedOnly = listOf(match("c1", MatchState.COMPLETED, aus, eng))
        val completedPicker = SportsMatchSelector.selectPickerMatches(completedOnly, emptyList(), 100L)
        assertEquals("", completedPicker.kind)
        assertTrue(completedPicker.matches.isEmpty())
    }

    @Test
    fun `selectPickerMatches deduplicates matches and prefers LIVE over UPCOMING`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")
        val ind = team("1", "IND", "India")
        val nz = team("4", "NZ", "New Zealand")

        val matches = listOf(
            match("m_live_other", MatchState.LIVE, aus, eng),
            match("m_upcoming", MatchState.UPCOMING, ind, aus, startTime = 2000L),
            match("m_live_followed", MatchState.LIVE, ind, nz),
            match("m_live_followed", MatchState.LIVE, ind, nz), // duplicate
        )
        val followedTeams = listOf(followed("1", "IND", "India"))

        val picker = SportsMatchSelector.selectPickerMatches(matches, followedTeams, 999L)
        assertEquals("LIVE", picker.kind)
        assertEquals(2, picker.matches.size)
        assertEquals("m_live_followed", picker.matches[0].matchId)
        assertTrue(picker.matches[0].isFollowedMatch)
        assertEquals("m_live_other", picker.matches[1].matchId)
        assertFalse(picker.matches[1].isFollowedMatch)
    }

    @Test
    fun `selectPickerMatches sorts upcoming matches by followed first then earliest startTime`() {
        val aus = team("2", "AUS", "Australia")
        val eng = team("3", "ENG", "England")
        val ind = team("1", "IND", "India")
        val nz = team("4", "NZ", "New Zealand")

        val matches = listOf(
            match("m_completed", MatchState.COMPLETED, aus, eng, startTime = 500L),
            match("m_up_other_late", MatchState.UPCOMING, aus, eng, startTime = 9000L),
            match("m_up_other_early", MatchState.UPCOMING, aus, nz, startTime = 1000L),
            match("m_up_followed_late", MatchState.UPCOMING, ind, aus, startTime = 8000L),
            match("m_up_followed_early", MatchState.UPCOMING, ind, eng, startTime = 4000L),
        )
        val followedTeams = listOf(followed("1", "IND", "India"))

        val picker = SportsMatchSelector.selectPickerMatches(matches, followedTeams, 999L)
        assertEquals("UPCOMING", picker.kind)
        assertEquals(
            listOf("m_up_followed_early", "m_up_followed_late", "m_up_other_early", "m_up_other_late"),
            picker.matches.map { it.matchId }
        )
    }

    @Test
    fun `formatTimeShort returns empty for non-positive and prefixes date when not today`() {
        assertEquals("", SportsMatchSelector.formatTimeShort(0L))

        val now = Calendar.getInstance(Locale.US).apply {
            set(2026, Calendar.DECEMBER, 1, 14, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val sameDay = Calendar.getInstance(Locale.US).apply {
            set(2026, Calendar.DECEMBER, 1, 9, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val yesterday = Calendar.getInstance(Locale.US).apply {
            set(2026, Calendar.NOVEMBER, 30, 21, 45, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val sameDayFormatted = SportsMatchSelector.formatTimeShort(sameDay, nowMs = now, locale = Locale.US)
        val yesterdayFormatted = SportsMatchSelector.formatTimeShort(yesterday, nowMs = now, locale = Locale.US)

        assertFalse(sameDayFormatted.contains("12/1"))
        assertTrue(yesterdayFormatted.contains("11/30"))
    }
}
