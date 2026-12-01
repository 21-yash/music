package com.synq.widgets.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.glance.appwidget.updateAll
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.synq.data.local.ThemePreferences
import com.synq.data.local.TokenStorage
import com.synq.data.repository.RecentlyPlayedRepository
import com.synq.features.music.domain.model.Song
import com.synq.features.music.playback.MusicPlayerManager
import com.synq.widgets.WidgetPresence
import com.synq.widgets.WidgetStateStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps [MusicGlanceWidget] synchronized with active playback state, Jam session status,
 * and—when idle—the most recently played track for quick resume.
 */
@Singleton
class MusicWidgetSync @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playerManager: MusicPlayerManager,
    private val recentlyPlayedRepository: RecentlyPlayedRepository,
    private val themePreferences: ThemePreferences,
    private val tokenStorage: TokenStorage,
    private val stateStore: WidgetStateStore,
    private val widgetPresence: WidgetPresence,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val imageLoader by lazy { ImageLoader(context) }
    private val syncMutex = Mutex()

    private val started = AtomicBoolean(false)

    companion object {
        private const val ARTWORK_TIMEOUT_MS = 5_000L
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return

        // Observe track, play/pause, or Jam-session transitions only (ignore 250ms position ticks)
        scope.launch {
            combine(
                playerManager.playbackState,
                playerManager.isInJamSession
            ) { state, isInJam ->
                val s = state.currentSong
                PlaybackRenderKey(
                    songId = s?.id.orEmpty(),
                    title = s?.title.orEmpty(),
                    artist = s?.primaryArtistName.orEmpty(),
                    artworkUrl = s?.imageUrl,
                    isPlaying = state.isPlaying,
                    isInJam = isInJam,
                )
            }
                .distinctUntilChanged()
                .collectLatest { key ->
                    if (!widgetPresence.hasMusicWidgetsFast()) return@collectLatest
                    val loggedIn = try {
                        tokenStorage.isLoggedIn.first()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    if (!loggedIn) return@collectLatest
                    if (key.songId.isNotBlank()) {
                        syncActiveSong(key)
                    } else {
                        syncIdleFromHistory(isInJam = key.isInJam)
                    }
                }
        }

        // Clear widget state on logout / session expiry; refresh on login
        scope.launch {
            tokenStorage.isLoggedIn
                .distinctUntilChanged()
                .collect { loggedIn ->
                    if (!widgetPresence.hasMusicWidgetsFast()) return@collect
                    if (!loggedIn) {
                        clearMusicSnapshot()
                    } else {
                        refreshFromCurrentState()
                    }
                }
        }

        // Refresh widget immediately when user switches Light/Dark theme
        scope.launch {
            themePreferences.isDarkTheme
                .drop(1)
                .distinctUntilChanged()
                .collect {
                    if (!widgetPresence.hasMusicWidgetsFast()) return@collect
                    updateWidgetUi()
                }
        }
    }

    suspend fun refreshFromCurrentState() {
        if (!widgetPresence.hasMusicWidgetsFast()) return
        val isLoggedIn = try {
            tokenStorage.isLoggedIn.first()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!isLoggedIn) {
            clearMusicSnapshot()
            return
        }
        val state = playerManager.playbackState.value
        val isInJam = playerManager.isInJamSession.value
        val s = state.currentSong
        if (s != null) {
            syncActiveSong(
                PlaybackRenderKey(
                    songId = s.id,
                    title = s.title,
                    artist = s.primaryArtistName,
                    artworkUrl = s.imageUrl,
                    isPlaying = state.isPlaying,
                    isInJam = isInJam,
                )
            )
        } else {
            syncIdleFromHistory(isInJam = isInJam)
        }
    }

    suspend fun clearMusicSnapshot() {
        syncMutex.withLock {
            stateStore.clearMusicSnapshot()
        }
        updateWidgetUi()
    }

    private suspend fun syncActiveSong(key: PlaybackRenderKey) {
        syncSnapshotWithArtwork(
            songId = key.songId,
            title = key.title,
            artist = key.artist,
            artworkUrl = key.artworkUrl,
            isPlaying = key.isPlaying,
            isIdleResume = false,
            isInJam = key.isInJam,
        )
    }

    private suspend fun syncIdleFromHistory(isInJam: Boolean) {
        val lastSong: Song? = try {
            recentlyPlayedRepository.getRecentSongsList().firstOrNull()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (lastSong != null) {
            syncSnapshotWithArtwork(
                songId = lastSong.id,
                title = lastSong.title,
                artist = lastSong.primaryArtistName,
                artworkUrl = lastSong.imageUrl,
                isPlaying = false,
                isIdleResume = true,
                isInJam = isInJam,
            )
        } else {
            syncMutex.withLock {
                stateStore.writeMusicSnapshot(
                    MusicWidgetSnapshot(isPlaying = false, isIdleResume = true, isInJam = isInJam)
                )
            }
            updateWidgetUi()
        }
    }

    private suspend fun syncSnapshotWithArtwork(
        songId: String,
        title: String,
        artist: String,
        artworkUrl: String?,
        isPlaying: Boolean,
        isIdleResume: Boolean,
        isInJam: Boolean,
    ) {
        var cachedArtworkPath: String? = null
        syncMutex.withLock {
            val existing = stateStore.readMusicSnapshot()
            cachedArtworkPath = if (
                existing.songId == songId &&
                !existing.artworkFilePath.isNullOrBlank() &&
                stateStore.loadArtworkBitmap(existing.artworkFilePath) != null
            ) {
                existing.artworkFilePath
            } else {
                null
            }
            val textSnapshot = MusicWidgetSnapshot(
                songId = songId,
                title = title,
                artist = artist.ifBlank { "Synq" },
                artworkUrl = artworkUrl,
                artworkFilePath = cachedArtworkPath,
                isPlaying = isPlaying,
                isIdleResume = isIdleResume,
                isInJam = isInJam,
                updatedAtMs = System.currentTimeMillis(),
            )
            stateStore.writeMusicSnapshot(textSnapshot)
        }
        updateWidgetUi()

        if (cachedArtworkPath == null && !artworkUrl.isNullOrBlank()) {
            val bitmap = try {
                withTimeout(ARTWORK_TIMEOUT_MS) {
                    fetchSmallBitmap(artworkUrl)
                }
            } catch (_: TimeoutCancellationException) {
                null
            }
            if (bitmap != null) {
                var wroteArtwork = false
                syncMutex.withLock {
                    val latest = stateStore.readMusicSnapshot()
                    if (latest.songId == songId && latest.isIdleResume == isIdleResume) {
                        val savedPath = stateStore.saveArtworkBitmap(songId, bitmap)
                        if (savedPath != null) {
                            stateStore.writeMusicSnapshot(
                                latest.copy(
                                    artworkFilePath = savedPath,
                                    updatedAtMs = System.currentTimeMillis(),
                                )
                            )
                            wroteArtwork = true
                        }
                    }
                }
                if (wroteArtwork) {
                    updateWidgetUi()
                }
            }
        }
    }

    private suspend fun fetchSmallBitmap(url: String): Bitmap? {
        return try {
            val request = ImageRequest.Builder(context)
                .data(url)
                .size(192, 192)
                .allowHardware(false)
                .build()
            val result = imageLoader.execute(request)
            if (result is SuccessResult) {
                (result.drawable as? BitmapDrawable)?.bitmap
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun updateWidgetUi() {
        try {
            MusicGlanceWidget().updateAll(context)
        } catch (_: Exception) {
        }
    }

    private data class PlaybackRenderKey(
        val songId: String,
        val title: String,
        val artist: String,
        val artworkUrl: String?,
        val isPlaying: Boolean,
        val isInJam: Boolean,
    )
}
