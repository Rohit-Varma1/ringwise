package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

open class RingwiseCompactWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        appWidgetIds.forEach { id ->
            RingwiseWidgetUpdater.updateWidget(
                context = context,
                appWidgetManager = appWidgetManager,
                appWidgetId = id,
                isCompact = true,
            )
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val sessionId = newOptions?.getLong(WidgetCardSessions.HOST_SESSION_ID, 0L) ?: 0L
        if (sessionId != 0L) {
            val prefs = context.getSharedPreferences(WidgetCardSessions.HOST_SESSION_PREFS, Context.MODE_PRIVATE)
            if (prefs.getLong("widget_$appWidgetId", 0L) != sessionId) {
                prefs.edit().putLong("widget_$appWidgetId", sessionId).apply()
                WidgetCardSessions.end(context, appWidgetId)
            }
        }
        RingwiseWidgetUpdater.updateWidget(
            context = context,
            appWidgetManager = appWidgetManager,
            appWidgetId = appWidgetId,
            isCompact = true,
        )
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val prefs = WidgetPreferences(context)
        appWidgetIds.forEach {
            WidgetCardSessions.end(context, it)
            context.getSharedPreferences(WidgetCardSessions.HOST_SESSION_PREFS, Context.MODE_PRIVATE)
                .edit().remove("widget_$it").apply()
            RingwiseWidgetUpdater.cancelFlipReturn(context, it)
            RingwiseWidgetUpdater.forgetSentPages(it)
            prefs.delete(it)
        }
        WidgetCountdownRefresh.ensureScheduled(context)
    }
}
