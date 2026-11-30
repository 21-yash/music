package com.synq.features.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synq.core.domain.AppError
import com.synq.core.domain.AppResult
import com.synq.core.network.NetworkMonitor
import com.synq.features.music.data.repository.MusicRepository
import com.synq.features.music.domain.model.Artist
import com.synq.features.music.domain.model.HomeData
import com.synq.features.music.domain.model.Song
import com.synq.features.music.playback.MusicPlayerManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class MusicErrorType {
    NETWORK,  // No internet / unreachable
    SERVER    // API returned an error or empty upstream response
}

data class MusicUiState(
    val trendingSongs: List<Song> = emptyList(),
    val homeData: HomeData? = null,
    val isLoading: Boolean = false,
    val error: String? = null,
    val errorType: MusicErrorType? = null,
    val trendingError: String? = null,
    val trendingErrorType: MusicErrorType? = null,
    val homeError: String? = null,
    val homeErrorType: MusicErrorType? = null
)

@HiltViewModel
class MusicViewModel @Inject constructor(
    private val repository: MusicRepository,
    val playerManager: MusicPlayerManager,
    private val networkMonitor: NetworkMonitor
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        MusicUiState(
            trendingSongs = repository.getCachedTrending() ?: emptyList(),
            homeData = repository.getCachedHomeData(),
            isLoading = repository.getCachedHomeData() == null || repository.getCachedTrending().isNullOrEmpty()
        )
    )
    val uiState: StateFlow<MusicUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    private fun hasHomeContent(home: HomeData): Boolean =
        home.featuredReleases.isNotEmpty() ||
            home.topPlaylists.isNotEmpty() ||
            home.charts.isNotEmpty() ||
            home.bestOf.isNotEmpty()

    private fun classifyError(appError: AppError?): Pair<String, MusicErrorType> {
        if (networkMonitor.isUserInternetIssue(appError)) {
            return "No internet connection" to MusicErrorType.NETWORK
        }
        val msg = appError?.message?.takeIf { it.isNotBlank() } ?: "Music API is down"
        return msg to MusicErrorType.SERVER
    }

    fun loadData(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            val prevTrending = _uiState.value.trendingSongs
            val prevHome = _uiState.value.homeData
            val hasData = prevHome != null && prevTrending.isNotEmpty()
            if (!hasData || forceRefresh) {
                _uiState.update {
                    it.copy(
                        isLoading = true,
                        error = null,
                        errorType = null,
                        trendingError = null,
                        trendingErrorType = null,
                        homeError = null,
                        homeErrorType = null
                    )
                }
            }

            val trendingDeferred = async { repository.getTrending(forceRefresh = forceRefresh) }
            val homeDataDeferred = async { repository.getHomeData(forceRefresh = forceRefresh) }

            val trendingResult = trendingDeferred.await()
            val homeDataResult = homeDataDeferred.await()

            var trending = prevTrending
            var trendingErr: String? = null
            var trendingErrType: MusicErrorType? = null
            when (trendingResult) {
                is AppResult.Success -> {
                    if (trendingResult.data.isNotEmpty()) {
                        trending = trendingResult.data
                    } else if (trending.isEmpty()) {
                        val (msg, type) = classifyError(null)
                        trendingErr = msg
                        trendingErrType = type
                    }
                }
                is AppResult.Error -> {
                    if (trending.isEmpty()) {
                        val (msg, type) = classifyError(trendingResult.error)
                        trendingErr = msg
                        trendingErrType = type
                    }
                }
            }

            var home = prevHome
            var homeErr: String? = null
            var homeErrType: MusicErrorType? = null
            when (homeDataResult) {
                is AppResult.Success -> {
                    if (hasHomeContent(homeDataResult.data)) {
                        home = homeDataResult.data
                    } else if (home == null) {
                        val (msg, type) = classifyError(null)
                        homeErr = msg
                        homeErrType = type
                    }
                }
                is AppResult.Error -> {
                    if (home == null) {
                        val (msg, type) = classifyError(homeDataResult.error)
                        homeErr = msg
                        homeErrType = type
                    }
                }
            }

            val overallError = homeErr ?: trendingErr
            val overallErrorType = when {
                homeErrType == MusicErrorType.NETWORK || trendingErrType == MusicErrorType.NETWORK -> MusicErrorType.NETWORK
                homeErrType != null -> homeErrType
                else -> trendingErrType
            }

            _uiState.update {
                it.copy(
                    trendingSongs = trending,
                    homeData = home,
                    isLoading = false,
                    error = overallError,
                    errorType = overallErrorType,
                    trendingError = trendingErr,
                    trendingErrorType = trendingErrType,
                    homeError = homeErr,
                    homeErrorType = homeErrType
                )
            }
        }
    }

    fun playSong(song: Song) {
        playerManager.playSong(song)
    }

    fun playQueue(songs: List<Song>, startIndex: Int = 0) {
        playerManager.setQueue(songs, startIndex)
    }

    fun startArtistRadio(artist: Artist) {
        playerManager.startArtistRadio(artist)
    }

    fun playNext(song: Song) {
        playerManager.playNext(song)
    }

    fun addToQueue(song: Song) {
        playerManager.addToQueue(song)
    }

    fun togglePlayPause() {
        playerManager.togglePlayPause()
    }

    fun toggleShuffle() {
        playerManager.toggleShuffle()
    }

    fun setShuffle(enabled: Boolean) {
        playerManager.setShuffle(enabled)
    }
}
