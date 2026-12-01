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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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

    private val started = AtomicBoolean(false)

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
                .collect { key ->
                    if (!widgetPresence.hasMusicWidgetsFast()) return@collect
                    val loggedIn = try {
                        tokenStorage.isLoggedIn.first()
                    } catch (_: Exception) {
                        false
                    }
                    if (!loggedIn) return@collect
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
                        stateStore.clearMusicSnapshot()
                        try {
                            MusicGlanceWidget().updateAll(context)
                        } catch (_: Exception) {
                        }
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
                    try {
                        MusicGlanceWidget().updateAll(context)
                    } catch (_: Exception) {
                    }
                }
        }
    }

    suspend fun refreshFromCurrentState() {
        if (!widgetPresence.hasMusicWidgetsFast()) return
        val isLoggedIn = try {
            tokenStorage.isLoggedIn.first()
        } catch (_: Exception) {
            false
        }
        if (!isLoggedIn) {
            stateStore.clearMusicSnapshot()
            try {
                MusicGlanceWidget().updateAll(context)
            } catch (_: Exception) {
            }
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

    private suspend fun syncActiveSong(key: PlaybackRenderKey) {
        val existing = stateStore.readMusicSnapshot()
        val cachedArtworkPath = resolveArtworkFile(
            songId = key.songId,
            artworkUrl = key.artworkUrl,
            existing = existing
        )
        val snapshot = MusicWidgetSnapshot(
            songId = key.songId,
            title = key.title,
            artist = key.artist.ifBlank { "Synq" },
            artworkUrl = key.artworkUrl,
            artworkFilePath = cachedArtworkPath,
            isPlaying = key.isPlaying,
            isIdleResume = false,
            isInJam = key.isInJam,
            updatedAtMs = System.currentTimeMillis(),
        )
        stateStore.writeMusicSnapshot(snapshot)
        try {
            MusicGlanceWidget().updateAll(context)
        } catch (_: Exception) {
        }
    }

    private suspend fun syncIdleFromHistory(isInJam: Boolean) {
        val lastSong: Song? = try {
            recentlyPlayedRepository.getRecentSongsList().firstOrNull()
        } catch (_: Exception) {
            null
        }
        val existing = stateStore.readMusicSnapshot()
        val snapshot = if (lastSong != null) {
            val cachedArtworkPath = resolveArtworkFile(
                songId = lastSong.id,
                artworkUrl = lastSong.imageUrl,
                existing = existing
            )
            MusicWidgetSnapshot(
                songId = lastSong.id,
                title = lastSong.title,
                artist = lastSong.primaryArtistName.ifBlank { "Synq" },
                artworkUrl = lastSong.imageUrl,
                artworkFilePath = cachedArtworkPath,
                isPlaying = false,
                isIdleResume = true,
                isInJam = isInJam,
                updatedAtMs = System.currentTimeMillis(),
            )
        } else {
            MusicWidgetSnapshot(isPlaying = false, isIdleResume = true, isInJam = isInJam)
        }
        stateStore.writeMusicSnapshot(snapshot)
        try {
            MusicGlanceWidget().updateAll(context)
        } catch (_: Exception) {
        }
    }

    private suspend fun resolveArtworkFile(
        songId: String,
        artworkUrl: String?,
        existing: MusicWidgetSnapshot,
    ): String? {
        if (existing.songId == songId &&
            !existing.artworkFilePath.isNullOrBlank() &&
            stateStore.loadArtworkBitmap(existing.artworkFilePath) != null
        ) {
            return existing.artworkFilePath
        }
        if (artworkUrl.isNullOrBlank()) return null

        val bitmap = fetchSmallBitmap(artworkUrl) ?: return null
        return stateStore.saveArtworkBitmap(songId, bitmap)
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
        } catch (_: Exception) {
            null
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
