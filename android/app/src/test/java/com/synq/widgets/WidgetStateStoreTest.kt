package com.synq.widgets

import android.content.Context
import com.synq.widgets.music.MusicWidgetSnapshot
import com.synq.widgets.sports.SportsWidgetSnapshot
import com.synq.widgets.sports.SportsWidgetState
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetStateStoreTest {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
    }

    private fun createStore(): WidgetStateStore {
        val context = mockk<Context>(relaxed = true)
        return WidgetStateStore(context = context, json = json)
    }

    @Test
    fun `music snapshot round-trips cleanly and falls back on corrupt json`() {
        val store = createStore()
        val snapshot = MusicWidgetSnapshot(
            songId = "s_1",
            title = "Midnight",
            artist = "Synq Artist",
            artworkUrl = "https://example.com/art.jpg",
            artworkFilePath = "/data/user/0/com.synq/files/widget_artwork/s_1.jpg",
            isPlaying = true,
            isIdleResume = false,
            isInJam = false,
            updatedAtMs = 123456789L,
        )

        val encoded = store.encodeMusicSnapshot(snapshot)
        val decoded = store.decodeMusicSnapshot(encoded)
        assertEquals(snapshot, decoded)

        assertEquals(MusicWidgetSnapshot(), store.decodeMusicSnapshot("{bad json"))
        assertEquals(MusicWidgetSnapshot(), store.decodeMusicSnapshot(null))
    }

    @Test
    fun `sports state round-trips cleanly and decodes legacy snapshots without team ids`() {
        val store = createStore()
        val match = SportsWidgetSnapshot(
            matchId = "m1",
            seriesName = "World Cup",
            matchDesc = "Final",
            state = "LIVE",
            isLive = true,
            isFollowedMatch = true,
            team1Short = "IND",
            team2Short = "AUS",
            team1Id = "1",
            team2Id = "2",
            team1Name = "India",
            team2Name = "Australia",
            team1Score = "210/3",
            status = "IND 210/3",
            updatedAtMs = 999L,
        )
        val state = SportsWidgetState(
            availableMatches = listOf(match),
            availableListKind = "LIVE",
            selectedMatchIds = mapOf("42" to "m1"),
            pickerOpenWidgetIds = setOf("43"),
            pinnedMatches = mapOf("m1" to match),
            isRefreshing = false,
            isSportsDisabled = false,
            errorMessage = null,
            updatedAtMs = 999L,
        )

        val encoded = store.encodeSportsState(state)
        val decoded = store.decodeSportsState(encoded)
        assertEquals(state, decoded)

        // Legacy payload missing team1Id/team2Id/team1Name/team2Name
        val legacyJson = """
            {
              "availableMatches": [
                {
                  "matchId": "m_old",
                  "seriesName": "Series",
                  "matchDesc": "1st ODI",
                  "state": "LIVE",
                  "isLive": true,
                  "team1Short": "IND",
                  "team2Short": "ENG",
                  "status": "Live"
                }
              ],
              "availableListKind": "LIVE"
            }
        """.trimIndent()
        val legacyDecoded = store.decodeSportsState(legacyJson)
        assertEquals(1, legacyDecoded.availableMatches.size)
        val legacySnap = legacyDecoded.availableMatches.first()
        assertEquals("m_old", legacySnap.matchId)
        assertEquals("", legacySnap.team1Id)
        assertEquals("", legacySnap.team2Id)
        assertEquals("", legacySnap.team1Name)
        assertEquals("", legacySnap.team2Name)
        assertTrue(legacySnap.hasMatch)
        assertFalse(legacySnap.isFollowedMatch)
    }
}
