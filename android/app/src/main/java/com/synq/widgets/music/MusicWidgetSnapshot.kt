package com.synq.widgets.music

import kotlinx.serialization.Serializable

/**
 * Serialized snapshot rendered by [MusicGlanceWidget].
 * Represents either the currently loaded track or the last-played track when idle.
 */
@Serializable
data class MusicWidgetSnapshot(
    val songId: String = "",
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String? = null,
    val artworkFilePath: String? = null,
    val isPlaying: Boolean = false,
    val isIdleResume: Boolean = true,
    val isInJam: Boolean = false,
    val updatedAtMs: Long = 0L,
) {
    val hasTrack: Boolean get() = songId.isNotBlank() && title.isNotBlank()
}
