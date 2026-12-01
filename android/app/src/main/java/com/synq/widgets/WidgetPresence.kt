package com.synq.widgets

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.synq.widgets.music.MusicGlanceWidget
import com.synq.widgets.music.MusicWidgetReceiver
import com.synq.widgets.sports.SportsGlanceWidget
import com.synq.widgets.sports.SportsWidgetReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks whether any home-screen widget instances exist for each widget type so
 * background observers, process-start hooks, and ViewModel/FCM feeds become no-ops
 * when the user has no active widgets placed.
 */
@Singleton
class WidgetPresence @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val musicActive = AtomicReference<Boolean?>(null)
    private val sportsActive = AtomicReference<Boolean?>(null)

    fun setMusicActive(active: Boolean) {
        musicActive.set(active)
    }

    fun setSportsActive(active: Boolean) {
        sportsActive.set(active)
    }

    fun hasMusicWidgetsFast(): Boolean {
        musicActive.get()?.let { return it }
        val active = checkAppWidgetIds(MusicWidgetReceiver::class.java)
        musicActive.compareAndSet(null, active)
        return active
    }

    fun hasSportsWidgetsFast(): Boolean {
        sportsActive.get()?.let { return it }
        val active = checkAppWidgetIds(SportsWidgetReceiver::class.java)
        sportsActive.compareAndSet(null, active)
        return active
    }

    suspend fun hasMusicWidgets(): Boolean {
        val active = try {
            GlanceAppWidgetManager(context).getGlanceIds(MusicGlanceWidget::class.java).isNotEmpty()
        } catch (_: Exception) {
            checkAppWidgetIds(MusicWidgetReceiver::class.java)
        }
        musicActive.set(active)
        return active
    }

    suspend fun hasSportsWidgets(): Boolean {
        val active = try {
            GlanceAppWidgetManager(context).getGlanceIds(SportsGlanceWidget::class.java).isNotEmpty()
        } catch (_: Exception) {
            checkAppWidgetIds(SportsWidgetReceiver::class.java)
        }
        sportsActive.set(active)
        return active
    }

    private fun checkAppWidgetIds(receiverClass: Class<*>): Boolean {
        return try {
            val manager = AppWidgetManager.getInstance(context) ?: return false
            manager.getAppWidgetIds(ComponentName(context, receiverClass)).isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Runs [block] on an IO coroutine while holding a [BroadcastReceiver.PendingResult] from [goAsync]
 * when available, always calling `finish()` in a `finally` block.
 */
internal fun BroadcastReceiver.runGoAsync(block: suspend () -> Unit) {
    val pendingResult: BroadcastReceiver.PendingResult? = try {
        goAsync()
    } catch (_: Exception) {
        null
    }
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        try {
            block()
        } catch (_: Exception) {
        } finally {
            try {
                pendingResult?.finish()
            } catch (_: Exception) {
            }
        }
    }
}
