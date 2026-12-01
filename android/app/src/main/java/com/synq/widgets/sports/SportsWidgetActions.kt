package com.synq.widgets.sports

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import com.synq.widgets.WidgetEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first

object SportsWidgetActionKeys {
    val PARAM_MATCH_ID = ActionParameters.Key<String>("match_id")
}

private fun resolveWidgetKey(context: Context, glanceId: GlanceId): String {
    return try {
        GlanceAppWidgetManager(context).getAppWidgetId(glanceId).toString()
    } catch (_: Exception) {
        glanceId.toString()
    }
}

class RefreshSportsWidgetAction : ActionCallback {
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
        entryPoint.sportsWidgetSync().start()
        entryPoint.sportsWidgetSync().refreshFromNetwork(showSpinner = true)
    }
}

class SelectSportsMatchAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val matchId = parameters[SportsWidgetActionKeys.PARAM_MATCH_ID] ?: return
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            WidgetEntryPoint::class.java
        )
        entryPoint.sportsWidgetSync().start()
        entryPoint.sportsWidgetSync().selectMatch(
            widgetKey = resolveWidgetKey(context, glanceId),
            matchId = matchId,
        )
    }
}

class OpenSportsPickerAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val entryPoint = EntryPointAccessors.fromApplication(
            context.applicationContext,
            WidgetEntryPoint::class.java
        )
        entryPoint.sportsWidgetSync().start()
        entryPoint.sportsWidgetSync().openPicker(
            widgetKey = resolveWidgetKey(context, glanceId)
        )
    }
}
