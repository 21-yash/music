package com.synq.features.music.data.dto

import com.synq.features.music.domain.model.Album
import com.synq.features.music.domain.model.AlbumRef
import com.synq.features.music.domain.model.Artist
import com.synq.features.music.domain.model.ArtistCredit
import com.synq.features.music.domain.model.ArtistRadioResult
import com.synq.features.music.domain.model.ArtistSongsPage
import com.synq.features.music.domain.model.Playlist
import com.synq.features.music.domain.model.SearchResults
import com.synq.features.music.domain.model.Song
import kotlinx.serialization.Serializable

@Serializable
data class SongDto(
    val id: String,
    val title: String,
    val artists: List<ArtistCreditDto> = emptyList(),
    val album: AlbumRefDto? = null,
    val duration: Int = 0,
    val imageUrl: String? = null,
    val year: String = "",
    val language: String = "",
    val hasLyrics: Boolean = false,
    val playCount: Int = 0,
    val label: String = "",
    val streamRef: String = "",
    val providerId: String = ""
) {
    fun toDomain() = Song(
        id = id,
        title = title,
        artists = artists.map { it.toDomain() },
        album = album?.toDomain(),
        durationSeconds = duration,
        imageUrl = imageUrl,
        year = year,
        language = language,
        hasLyrics = hasLyrics,
        playCount = playCount,
        label = label,
        streamRef = streamRef,
        providerId = providerId
    )
}

@Serializable
data class ArtistCreditDto(
    val id: String,
    val name: String,
    val imageUrl: String? = null
) {
    fun toDomain() = ArtistCredit(
        id = id,
        name = name,
        imageUrl = imageUrl
    )
}

@Serializable
data class AlbumRefDto(
    val id: String,
    val title: String,
    val imageUrl: String? = null
) {
    fun toDomain() = AlbumRef(
        id = id,
        title = title,
        imageUrl = imageUrl
    )
}

@Serializable
data class SearchResultsDto(
    val songs: List<SongDto> = emptyList(),
    val albums: List<AlbumRefDto> = emptyList(),
    val artists: List<ArtistCreditDto> = emptyList(),
    val totalSongs: Int = 0,
    val query: String = ""
) {
    fun toDomain() = SearchResults(
        songs = songs.map { it.toDomain() },
        albums = albums.map { it.toDomain() },
        artists = artists.map { it.toDomain() },
        totalSongs = totalSongs,
        query = query
    )
}

@Serializable
data class AlbumDto(
    val id: String,
    val title: String,
    val artists: List<ArtistCreditDto> = emptyList(),
    val imageUrl: String? = null,
    val year: String = "",
    val language: String = "",
    val songCount: Int = 0,
    val songs: List<SongDto> = emptyList(),
    val providerId: String = ""
) {
    fun toDomain() = Album(
        id = id,
        title = title,
        artists = artists.map { it.toDomain() },
        imageUrl = imageUrl,
        year = year,
        language = language,
        songCount = songCount,
        songs = songs.map { it.toDomain() },
        providerId = providerId
    )
}

@Serializable
data class ArtistDto(
    val id: String,
    val name: String,
    val imageUrl: String? = null,
    val bio: String = "",
    val followerCount: Int = 0,
    val topSongs: List<SongDto> = emptyList(),
    val albums: List<AlbumRefDto> = emptyList(),
    val providerId: String = "",
    val totalSongs: Int = 0,
    val hasMoreSongs: Boolean = false,
    val nextSongPage: Int = 2
) {
    fun toDomain() = Artist(
        id = id,
        name = name,
        imageUrl = imageUrl,
        bio = bio,
        followerCount = followerCount,
        topSongs = topSongs.map { it.toDomain() },
        albums = albums.map { it.toDomain() },
        providerId = providerId,
        totalSongs = totalSongs,
        hasMoreSongs = hasMoreSongs,
        nextSongPage = nextSongPage
    )
}

@Serializable
data class ArtistSongsPageDto(
    val songs: List<SongDto> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val hasMore: Boolean = false
) {
    fun toDomain() = ArtistSongsPage(
        songs = songs.map { it.toDomain() },
        total = total,
        page = page,
        hasMore = hasMore
    )
}

@Serializable
data class ArtistRadioResponseDto(
    val songs: List<SongDto> = emptyList(),
    val blendedSimilarArtists: Boolean = false
) {
    fun toDomain() = ArtistRadioResult(
        songs = songs.map { it.toDomain() },
        blendedSimilarArtists = blendedSimilarArtists
    )
}

@Serializable
data class PlaylistDto(
    val id: String,
    val title: String,
    val description: String = "",
    val imageUrl: String? = null,
    val songCount: Int = 0,
    val followerCount: Int = 0,
    val songs: List<SongDto> = emptyList(),
    val providerId: String = ""
) {
    fun toDomain() = Playlist(
        id = id,
        title = title,
        description = description,
        imageUrl = imageUrl,
        songCount = songCount,
        followerCount = followerCount,
        songs = songs.map { it.toDomain() },
        providerId = providerId
    )
}

@Serializable
data class TrendingResponseDto(
    val songs: List<SongDto> = emptyList()
)

@Serializable
sealed class StreamInfoDto {
    abstract fun toDomain(): com.synq.features.music.domain.model.StreamInfo

    @Serializable
    @kotlinx.serialization.SerialName("jiosaavn")
    data class JioSaavnDto(
        val url: String,
        val quality: String,
        val contentType: String
    ) : StreamInfoDto() {
        override fun toDomain() = com.synq.features.music.domain.model.StreamInfo.JioSaavn(
            url = url,
            quality = quality,
            contentType = contentType
        )
    }

    @Serializable
    @kotlinx.serialization.SerialName("youtube")
    data class YouTubeDto(
        val videoId: String
    ) : StreamInfoDto() {
        override fun toDomain() = com.synq.features.music.domain.model.StreamInfo.YouTube(
            videoId = videoId
        )
    }

    @Serializable
    @kotlinx.serialization.SerialName("none")
    data class NoneDto(
        val message: String
    ) : StreamInfoDto() {
        override fun toDomain() = com.synq.features.music.domain.model.StreamInfo.None(
            message = message
        )
    }
}

@Serializable
data class RelatedSongsResponseDto(
    val songs: List<SongDto> = emptyList()
)

@Serializable
data class LyricLineDto(
    val timeMs: Long = 0L,
    val text: String = ""
) {
    fun toDomain() = com.synq.features.music.domain.model.LyricLine(
        timeMs = timeMs,
        text = text
    )
}

@Serializable
data class LyricsResponseDto(
    val isSynced: Boolean = false,
    val lines: List<LyricLineDto> = emptyList(),
    val plainLyrics: String = "",
    val source: String = "none"
) {
    fun toDomain() = com.synq.features.music.domain.model.Lyrics(
        isSynced = isSynced,
        lines = lines.map { it.toDomain() },
        plainLyrics = plainLyrics,
        source = source
    )
}

