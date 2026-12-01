package com.synq.widgets.music

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.synq.widgets.WidgetEntryPoint
import com.synq.widgets.runGoAsync
import dagger.hilt.android.EntryPointAccessors

class MusicWidgetReceiver : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = MusicGlanceWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        runGoAsync {
            val entryPoint = EntryPointAccessors.fromApplication(
                context.applicationContext,
                WidgetEntryPoint::class.java
            )
            entryPoint.widgetPresence().setMusicActive(true)
            val sync = entryPoint.musicWidgetSync()
            sync.start()
            sync.refreshFromCurrentState()
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        runGoAsync {
            val entryPoint = EntryPointAccessors.fromApplication(
                context.applicationContext,
                WidgetEntryPoint::class.java
            )
            val hasWidgets = appWidgetIds.isNotEmpty() || entryPoint.widgetPresence().hasMusicWidgets()
            entryPoint.widgetPresence().setMusicActive(hasWidgets)
            if (hasWidgets) {
                entryPoint.musicWidgetSync().start()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        runGoAsync {
            val entryPoint = EntryPointAccessors.fromApplication(
                context.applicationContext,
                WidgetEntryPoint::class.java
            )
            if (!entryPoint.widgetPresence().hasMusicWidgets()) {
                entryPoint.widgetStateStore().clearMusicSnapshot()
            }
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        runGoAsync {
            val entryPoint = EntryPointAccessors.fromApplication(
                context.applicationContext,
                WidgetEntryPoint::class.java
            )
            entryPoint.widgetPresence().setMusicActive(false)
            entryPoint.widgetStateStore().clearMusicSnapshot()
        }
    }
}
