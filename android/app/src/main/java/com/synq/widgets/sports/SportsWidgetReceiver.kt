package com.synq.widgets.sports

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import com.synq.widgets.WidgetEntryPoint
import com.synq.widgets.runGoAsync
import dagger.hilt.android.EntryPointAccessors

class SportsWidgetReceiver : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = SportsGlanceWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        runGoAsync {
            val entryPoint = EntryPointAccessors.fromApplication(
                context.applicationContext,
                WidgetEntryPoint::class.java
            )
            entryPoint.widgetPresence().setSportsActive(true)
            val sync = entryPoint.sportsWidgetSync()
            sync.start()
            sync.refreshFromNetwork()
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
            val hasWidgets = appWidgetIds.isNotEmpty() || entryPoint.widgetPresence().hasSportsWidgets()
            entryPoint.widgetPresence().setSportsActive(hasWidgets)
            if (hasWidgets) {
                entryPoint.sportsWidgetSync().start()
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
            entryPoint.sportsWidgetSync().onWidgetsDeleted(appWidgetIds)
            if (!entryPoint.widgetPresence().hasSportsWidgets()) {
                entryPoint.widgetStateStore().clearSportsState()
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
            entryPoint.widgetPresence().setSportsActive(false)
            entryPoint.widgetStateStore().clearSportsState()
        }
    }
}
