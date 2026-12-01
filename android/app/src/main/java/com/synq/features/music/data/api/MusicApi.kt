package com.synq.features.music.data.api

import com.synq.data.remote.dto.ApiResponse
import com.synq.features.music.data.dto.AlbumDto
import com.synq.features.music.data.dto.ArtistDto
import com.synq.features.music.data.dto.PlaylistDto
import com.synq.features.music.data.dto.SearchResultsDto
import com.synq.features.music.data.dto.SongDto
import com.synq.features.music.data.dto.TrendingResponseDto
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

import com.synq.features.music.data.dto.StreamInfoDto

/**
 * Retrofit interface for the Music API.
 */
interface MusicApi {

    @GET("music/stream")
    suspend fun getStream(
        @Query("ref") ref: String,
        @Query("quality") quality: String = "high",
        @Query("provider") provider: String? = null
    ): ApiResponse<StreamInfoDto>

    @GET("music/search")
    suspend fun search(
        @Query("q") query: String,
        @Query("page") page: Int = 1,
        @Query("limit") limit: Int = 20,
        @Query("provider") provider: String? = null
    ): ApiResponse<SearchResultsDto>

    @GET("music/trending")
    suspend fun getTrending(
        @Query("provider") provider: String? = null
    ): ApiResponse<TrendingResponseDto>

    @GET("music/songs/{id}")
    suspend fun getSong(
        @Path("id") id: String,
        @Query("provider") provider: String? = null
    ): ApiResponse<SongDto>

    @GET("music/albums/{id}")
    suspend fun getAlbum(
        @Path("id") id: String,
        @Query("provider") provider: String? = null
    ): ApiResponse<AlbumDto>

    @GET("music/artists/{id}")
    suspend fun getArtist(
        @Path("id") id: String,
        @Query("provider") provider: String? = null
    ): ApiResponse<ArtistDto>

    @GET("music/artists/{id}/songs")
    suspend fun getArtistSongs(
        @Path("id") id: String,
        @Query("page") page: Int = 1,
        @Query("limit") limit: Int = 30,
        @Query("provider") provider: String? = null
    ): ApiResponse<com.synq.features.music.data.dto.ArtistSongsPageDto>

    @GET("music/artists/{id}/radio")
    suspend fun getArtistRadio(
        @Path("id") id: String,
        @Query("name") name: String? = null,
        @Query("limit") limit: Int = 20,
        @Query("excludeIds") excludeIds: String? = null,
        @Query("provider") provider: String? = null
    ): ApiResponse<com.synq.features.music.data.dto.ArtistRadioResponseDto>

    @GET("music/playlists/{id}")
    suspend fun getPlaylist(
        @Path("id") id: String,
        @Query("provider") provider: String? = null
    ): ApiResponse<PlaylistDto>

    @GET("music/home")
    suspend fun getHomeData(
        @Query("provider") provider: String? = null
    ): ApiResponse<com.synq.features.music.data.dto.HomeDataDto>

    @GET("music/related")
    suspend fun getRelated(
        @Query("songId") songId: String,
        @Query("provider") provider: String? = null,
        @Query("title") title: String? = null,
        @Query("artist") artist: String? = null,
        @Query("limit") limit: Int = 10,
        @Query("excludeIds") excludeIds: String? = null
    ): ApiResponse<com.synq.features.music.data.dto.RelatedSongsResponseDto>

    @GET("music/lyrics")
    suspend fun getLyrics(
        @Query("title") title: String,
        @Query("artist") artist: String,
        @Query("duration") duration: Int? = null,
        @Query("songId") songId: String? = null,
        @Query("provider") provider: String? = null
    ): ApiResponse<com.synq.features.music.data.dto.LyricsResponseDto>
}
