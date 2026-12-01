package com.synq.features.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.synq.core.domain.AppResult
import com.synq.features.music.data.repository.MusicRepository
import com.synq.features.music.domain.model.Artist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ArtistUiState(
    val artist: Artist? = null,
    val isLoading: Boolean = true,
    val isLoadingMoreSongs: Boolean = false,
    val nextSongPage: Int = 2,
    val hasMoreSongs: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class ArtistViewModel @Inject constructor(
    private val repository: MusicRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ArtistUiState())
    val uiState: StateFlow<ArtistUiState> = _uiState.asStateFlow()

    private var loadArtistJob: Job? = null
    private var loadMoreJob: Job? = null

    fun loadArtist(artistId: String) {
        if (artistId.isBlank()) return
        loadArtistJob?.cancel()
        loadMoreJob?.cancel()
        loadArtistJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, isLoadingMoreSongs = false, error = null) }
            when (val result = repository.getArtist(artistId)) {
                is AppResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            artist = result.data,
                            nextSongPage = result.data.nextSongPage.coerceAtLeast(2),
                            hasMoreSongs = result.data.hasMoreSongs
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoading = false, error = result.error.message) }
                }
            }
        }
    }

    fun loadMoreSongs() {
        val state = _uiState.value
        val artist = state.artist ?: return
        if (state.isLoadingMoreSongs || !state.hasMoreSongs) return

        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreSongs = true) }
            val targetPage = state.nextSongPage
            when (val result = repository.getArtistSongs(artist.id, page = targetPage, limit = 30, provider = artist.providerId)) {
                is AppResult.Success -> {
                    val pageData = result.data
                    _uiState.update { current ->
                        val currentArtist = current.artist ?: return@update current.copy(isLoadingMoreSongs = false)
                        if (currentArtist.id != artist.id) return@update current.copy(isLoadingMoreSongs = false)
                        val existingIds = currentArtist.topSongs.map { it.id }.toSet()
                        val newSongs = pageData.songs.filterNot { it.id in existingIds }
                        current.copy(
                            isLoadingMoreSongs = false,
                            artist = currentArtist.copy(topSongs = currentArtist.topSongs + newSongs),
                            nextSongPage = pageData.page + 1,
                            hasMoreSongs = pageData.hasMore && newSongs.isNotEmpty()
                        )
                    }
                }
                is AppResult.Error -> {
                    _uiState.update { it.copy(isLoadingMoreSongs = false) }
                }
            }
        }
    }
}
