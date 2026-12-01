package com.synq.widgets.music

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicWidgetSnapshotTest {

    @Test
    fun `hasTrack is false when songId or title is blank`() {
        assertFalse(MusicWidgetSnapshot().hasTrack)
        assertFalse(MusicWidgetSnapshot(songId = "123", title = "").hasTrack)
        assertFalse(MusicWidgetSnapshot(songId = "", title = "Song").hasTrack)
    }

    @Test
    fun `hasTrack is true when songId and title are present`() {
        val snapshot = MusicWidgetSnapshot(
            songId = "song_1",
            title = "Kesariya",
            artist = "Arijit Singh",
            isPlaying = true,
            isIdleResume = false,
        )
        assertTrue(snapshot.hasTrack)
        assertTrue(snapshot.isPlaying)
        assertFalse(snapshot.isIdleResume)
    }
}
