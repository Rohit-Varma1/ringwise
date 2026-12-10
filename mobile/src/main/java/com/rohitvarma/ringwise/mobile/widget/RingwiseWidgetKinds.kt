package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/** Which widget types show the alarm collection, and which of those is Up Next. */
internal object RingwiseWidgetKinds {
    /** Glance and Up Next render the same card collection; Hero Hub has its own single layout. */
    private val collectionProviders = listOf(
        RingwiseCompactWidgetProvider::class.java,
        RingwiseUpNextWidgetProvider::class.java,
    )
    private val collectionProviderNames = collectionProviders.map { it.name }.toSet()

    /** A widget id never changes provider, so answers are cached once the host knows the id. */
    private val upNextById = ConcurrentHashMap<Int, Boolean>()

    fun collectionWidgetIds(context: Context, manager: AppWidgetManager = AppWidgetManager.getInstance(context)): IntArray =
        collectionProviders.flatMap { manager.getAppWidgetIds(ComponentName(context, it)).asIterable() }.toIntArray()

    fun isCollection(manager: AppWidgetManager, appWidgetId: Int): Boolean =
        manager.getAppWidgetInfo(appWidgetId)?.provider?.className in collectionProviderNames

    /**
     * True for a widget on the launcher itself, false for one inside another app's panel (such as
     * GestureControl's freeform panel), whose look is chosen for that panel.
     */
    fun isOnHomeScreen(context: Context, appWidgetId: Int): Boolean {
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)
        if (options.getBoolean(WidgetHeightPolicy.FREEFORM_HOST_OPTION, false)) return false
        return !context.getSharedPreferences(WidgetCardSessions.HOST_SESSION_PREFS, Context.MODE_PRIVATE)
            .contains("widget_$appWidgetId")
    }

    fun isUpNext(context: Context, appWidgetId: Int): Boolean {
        upNextById[appWidgetId]?.let { return it }
        val provider = runCatching {
            AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId)?.provider
        }.getOrNull() ?: return false
        return (provider.className == RingwiseUpNextWidgetProvider::class.java.name)
            .also { upNextById[appWidgetId] = it }
    }
}
