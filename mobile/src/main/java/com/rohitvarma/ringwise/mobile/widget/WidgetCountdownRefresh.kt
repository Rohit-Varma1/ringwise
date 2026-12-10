package com.rohitvarma.ringwise.mobile.widget

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

internal fun nextWidgetMinuteDelay(nowMillis: Long): Long =
    60_000L - Math.floorMod(nowMillis, 60_000L) + 25L

/** One non-waking minute callback for all widgets, including after provider process death. */
internal object WidgetCountdownRefresh {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val refreshing = Mutex()
    private var lastRefreshElapsed = Long.MIN_VALUE
    private const val ACTION = "com.rohitvarma.ringwise.widget.REFRESH_COUNTDOWNS"

    fun ensureScheduled(context: Context) {
        scope.launch { scheduleNext(context.applicationContext) }
    }

    fun refresh(context: Context): Job = scope.launch {
        val app = context.applicationContext
        if (!refreshing.tryLock()) return@launch
        try {
            val now = SystemClock.elapsedRealtime()
            // SCREEN_ON, USER_PRESENT and an overdue OS callback can arrive together.
            if (app.getSystemService(PowerManager::class.java).isInteractive &&
                (lastRefreshElapsed == Long.MIN_VALUE || now - lastRefreshElapsed >= 1_000L)) {
                RingwiseWidgetUpdater.refreshVisibleCountdowns(app)
                lastRefreshElapsed = SystemClock.elapsedRealtime()
            }
        } catch (error: Exception) {
            android.util.Log.e("RingwiseWidget", "Countdown refresh failed", error)
        } finally {
            try { scheduleNext(app) } finally { refreshing.unlock() }
        }
    }

    @Synchronized
    @SuppressLint("ScheduleExactAlarm")
    private fun scheduleNext(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = RingwiseWidgetKinds.collectionWidgetIds(context, manager) +
            manager.getAppWidgetIds(ComponentName(context, RingwiseHeroWidgetProvider::class.java))
        val prefs = WidgetPreferences(context)
        val alarms = context.getSystemService(AlarmManager::class.java)
        val needed = ids.any { id -> prefs.load(id).let { it.showCountdown || it.timeAware } }
        val callback = PendingIntent.getBroadcast(context, 0,
            Intent(context, WidgetCountdownRefreshReceiver::class.java).setAction(ACTION),
            (if (needed) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE) or
                PendingIntent.FLAG_IMMUTABLE)
        if (callback == null) return
        if (!needed) {
            alarms.cancel(callback)
            callback.cancel()
            return
        }
        val next = SystemClock.elapsedRealtime() + nextWidgetMinuteDelay(System.currentTimeMillis())
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                // Never use WAKEUP or allow-while-idle for a visual countdown. A sleeping phone
                // keeps this single callback pending until Android next wakes it.
                alarms.setExact(AlarmManager.ELAPSED_REALTIME, next, callback)
            } else {
                alarms.set(AlarmManager.ELAPSED_REALTIME, next, callback)
            }
        } catch (_: SecurityException) {
            alarms.set(AlarmManager.ELAPSED_REALTIME, next, callback)
        }
    }
}

class WidgetCountdownRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pending = goAsync()
        // Keep the receiver alive until RemoteViews are delivered, rather than launching work
        // that a cached/frozen provider process may not finish.
        WidgetCountdownRefresh.refresh(context).invokeOnCompletion { pending.finish() }
    }
}
