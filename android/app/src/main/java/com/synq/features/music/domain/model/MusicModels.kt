package com.synq.features.music.domain.model

/**
 * Normalized domain models for the Music feature.
 *
 * These represent the core business logic models used by the UI and ViewModels.
 * They are agnostic to the backend API structure (which is handled by DTOs).
 */

data class Song(
    val id: String,
    val title: String,
    val artists: List<ArtistCredit>,
    val album: AlbumRef?,
    val durationSeconds: Int,
    val imageUrl: String?,
    val year: String,
    val language: String,
    val hasLyrics: Boolean,
    val playCount: Int,
    val label: String,
    val streamRef: String,
    val providerId: String,
    val addedAt: Long? = null
) {
    // Helper to get formatted duration (e.g., "3:45")
    val formattedDuration: String
        get() = String.format("%d:%02d", durationSeconds / 60, durationSeconds % 60)
        
    // Formatted artist names (e.g., "Shashwat Sachdev, Simran Choudhary")
    val primaryArtistName: String
        get() = if (artists.isNotEmpty()) artists.joinToString(", ") { it.name } else "Unknown Artist"

    // Helper to get just the lead artist if needed
    val firstArtistName: String
        get() = artists.firstOrNull()?.name ?: "Unknown Artist"
}

data class ArtistCredit(
    val id: String,
    val name: String,
    val imageUrl: String? = null
)

data class AlbumRef(
    val id: String,
    val title: String = "",
    val imageUrl: String? = null
)

data class SearchResults(
    val songs: List<Song>,
    val albums: List<AlbumRef>,
    val artists: List<ArtistCredit>,
    val totalSongs: Int,
    val query: String
)

data class Album(
    val id: String,
    val title: String,
    val artists: List<ArtistCredit>,
    val imageUrl: String?,
    val year: String,
    val language: String,
    val songCount: Int,
    val songs: List<Song>,
    val providerId: String
)

data class Artist(
    val id: String,
    val name: String,
    val imageUrl: String?,
    val bio: String,
    val followerCount: Int,
    val topSongs: List<Song>,
    val albums: List<AlbumRef>,
    val providerId: String,
    val totalSongs: Int = 0,
    val hasMoreSongs: Boolean = false,
    val nextSongPage: Int = 2
)

data class ArtistSongsPage(
    val songs: List<Song>,
    val total: Int,
    val page: Int,
    val hasMore: Boolean
)

data class ArtistRadioResult(
    val songs: List<Song>,
    val blendedSimilarArtists: Boolean
)

data class Playlist(
    val id: String,
    val title: String,
    val description: String,
    val imageUrl: String?,
    val songCount: Int,
    val followerCount: Int,
    val songs: List<Song>,
    val providerId: String
)

/**
 * Resolved stream information from the backend.
 * Uses a discriminated union to handle different streaming sources.
 */
sealed class StreamInfo {
    data class JioSaavn(
        val url: String,
        val quality: String,
        val contentType: String
    ) : StreamInfo()
    
    data class YouTube(
        val videoId: String
    ) : StreamInfo()
    
    data class None(
        val message: String
    ) : StreamInfo()
}

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class Lyrics(
    val isSynced: Boolean,
    val lines: List<LyricLine>,
    val plainLyrics: String,
    val source: String
)
