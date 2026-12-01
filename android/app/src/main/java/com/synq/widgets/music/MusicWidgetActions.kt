package com.synq.widgets.music

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.synq.widgets.WidgetEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first

class TogglePlayPauseAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            WidgetEntryPoint::class.java
        )
        val loggedIn = try {
            entryPoint.tokenStorage().isLoggedIn.first()
        } catch (_: Exception) {
            false
        }
        if (!loggedIn) return
        val playerManager = entryPoint.musicPlayerManager()
        if (playerManager.isInJamSession.value) return
        val snapshot = entryPoint.widgetStateStore().readMusicSnapshot()
        entryPoint.musicWidgetSync().start()
        playerManager.resumeOrToggleFromWidget(
            allowIdleResume = snapshot.isIdleResume && !snapshot.isPlaying
        )
        entryPoint.musicWidgetSync().refreshFromCurrentState()
    }
}

class NextTrackAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            WidgetEntryPoint::class.java
        )
        val loggedIn = try {
            entryPoint.tokenStorage().isLoggedIn.first()
        } catch (_: Exception) {
            false
        }
        if (!loggedIn) return
        val playerManager = entryPoint.musicPlayerManager()
        if (playerManager.isInJamSession.value) return
        entryPoint.musicWidgetSync().start()
        playerManager.skipToNextFromWidget()
        entryPoint.musicWidgetSync().refreshFromCurrentState()
    }
}

class PreviousTrackAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            WidgetEntryPoint::class.java
        )
        val loggedIn = try {
            entryPoint.tokenStorage().isLoggedIn.first()
        } catch (_: Exception) {
            false
        }
        if (!loggedIn) return
        val playerManager = entryPoint.musicPlayerManager()
        if (playerManager.isInJamSession.value) return
        entryPoint.musicWidgetSync().start()
        playerManager.skipToPreviousFromWidget()
        entryPoint.musicWidgetSync().refreshFromCurrentState()
    }
}
