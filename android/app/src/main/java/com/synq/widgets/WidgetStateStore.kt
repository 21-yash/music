package com.synq.widgets

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.synq.widgets.music.MusicWidgetSnapshot
import com.synq.widgets.sports.SportsWidgetState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

private val Context.widgetDataStore: DataStore<Preferences> by preferencesDataStore(name = "synq_widgets")

/**
 * Lightweight persistent snapshot store for Glance widgets so home screen
 * widgets render immediately after process death without waiting for network
 * or MediaController initialization.
 */
@Singleton
class WidgetStateStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val json: Json,
) {
    companion object {
        private val KEY_MUSIC_SNAPSHOT = stringPreferencesKey("music_snapshot_json")
        private val KEY_SPORTS_STATE = stringPreferencesKey("sports_state_json")
        private const val ARTWORK_DIR = "widget_artwork"
    }

    private val artworkMutex = Mutex()

    val musicSnapshotFlow: Flow<MusicWidgetSnapshot> = context.widgetDataStore.data.map { prefs ->
        decodeMusicSnapshot(prefs[KEY_MUSIC_SNAPSHOT])
    }

    val sportsStateFlow: Flow<SportsWidgetState> = context.widgetDataStore.data.map { prefs ->
        decodeSportsState(prefs[KEY_SPORTS_STATE])
    }

    suspend fun readMusicSnapshot(): MusicWidgetSnapshot = musicSnapshotFlow.first()

    suspend fun writeMusicSnapshot(snapshot: MusicWidgetSnapshot) {
        val encoded = encodeMusicSnapshot(snapshot)
        context.widgetDataStore.edit { prefs ->
            prefs[KEY_MUSIC_SNAPSHOT] = encoded
        }
    }

    suspend fun readSportsState(): SportsWidgetState = sportsStateFlow.first()

    suspend fun writeSportsState(state: SportsWidgetState) {
        val encoded = encodeSportsState(state)
        context.widgetDataStore.edit { prefs ->
            prefs[KEY_SPORTS_STATE] = encoded
        }
    }

    suspend fun clearMusicSnapshot() {
        artworkMutex.withLock {
            context.widgetDataStore.edit { prefs ->
                prefs.remove(KEY_MUSIC_SNAPSHOT)
            }
            withContext(Dispatchers.IO) {
                try {
                    File(context.filesDir, ARTWORK_DIR).deleteRecursively()
                } catch (_: Exception) {
                }
            }
        }
    }

    suspend fun clearSportsState() {
        context.widgetDataStore.edit { prefs ->
            prefs.remove(KEY_SPORTS_STATE)
        }
    }

    suspend fun updateSportsState(transform: (SportsWidgetState) -> SportsWidgetState): SportsWidgetState {
        var updated = SportsWidgetState()
        context.widgetDataStore.edit { prefs ->
            val current = decodeSportsState(prefs[KEY_SPORTS_STATE])
            updated = transform(current)
            if (updated != current) {
                prefs[KEY_SPORTS_STATE] = encodeSportsState(updated)
            }
        }
        return updated
    }

    suspend fun saveArtworkBitmap(songId: String, bitmap: Bitmap): String? = artworkMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val dir = File(context.filesDir, ARTWORK_DIR).apply { mkdirs() }
                val safeName = songId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64).ifBlank { "art" }
                val target = File(dir, "$safeName.jpg")
                // Keep only the active/last track artwork to avoid unbounded file growth
                dir.listFiles()?.forEach { file ->
                    if (file.name != target.name) {
                        file.delete()
                    }
                }
                val scaled = scaleDownIfNeeded(bitmap, maxPx = 192)
                try {
                    FileOutputStream(target).use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
                    }
                } finally {
                    if (scaled !== bitmap) {
                        scaled.recycle()
                    }
                }
                target.absolutePath
            } catch (_: Exception) {
                null
            }
        }
    }

    suspend fun clearAll() {
        artworkMutex.withLock {
            context.widgetDataStore.edit { it.clear() }
            withContext(Dispatchers.IO) {
                try {
                    File(context.filesDir, ARTWORK_DIR).deleteRecursively()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxPx: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxPx && h <= maxPx) return bitmap
        val ratio = minOf(maxPx.toFloat() / w.coerceAtLeast(1), maxPx.toFloat() / h.coerceAtLeast(1))
        val targetW = (w * ratio).toInt().coerceAtLeast(1)
        val targetH = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    fun loadArtworkBitmap(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        return try {
            val file = File(path)
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        } catch (_: Exception) {
            null
        }
    }

    internal fun encodeMusicSnapshot(snapshot: MusicWidgetSnapshot): String =
        json.encodeToString(snapshot)

    internal fun decodeMusicSnapshot(raw: String?): MusicWidgetSnapshot {
        if (raw.isNullOrBlank()) return MusicWidgetSnapshot()
        return try {
            json.decodeFromString<MusicWidgetSnapshot>(raw)
        } catch (_: Exception) {
            MusicWidgetSnapshot()
        }
    }

    internal fun encodeSportsState(state: SportsWidgetState): String =
        json.encodeToString(state)

    internal fun decodeSportsState(raw: String?): SportsWidgetState {
        if (raw.isNullOrBlank()) return SportsWidgetState()
        return try {
            json.decodeFromString<SportsWidgetState>(raw)
        } catch (_: Exception) {
            SportsWidgetState()
        }
    }
}
