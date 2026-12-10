package com.rohitvarma.ringwise.mobile.widget

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/** One deadline per launcher widget, with an OS callback that survives provider process death. */
internal object WidgetHomeSessionExpiry {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val jobs = ConcurrentHashMap<Int, Job>()

    @SuppressLint("ScheduleExactAlarm")
    fun schedule(context: Context, widgetId: Int, deadline: Long) {
        cancel(context, widgetId)
        if (deadline <= 0L) return
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java)
        val callback = requireNotNull(callback(app, widgetId, PendingIntent.FLAG_UPDATE_CURRENT))
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                // This visual refresh should not wake a sleeping phone.
                alarms.setExact(AlarmManager.RTC, deadline, callback)
            } else {
                alarms.set(AlarmManager.RTC, deadline, callback)
            }
        } catch (_: SecurityException) {
            alarms.set(AlarmManager.RTC, deadline, callback)
        }
        jobs[widgetId] = scope.launch {
            delay((deadline - System.currentTimeMillis() + 1L).coerceAtLeast(1L))
            jobs.remove(widgetId, coroutineContext[Job])
            expire(app, widgetId)
        }
    }

    fun cancel(context: Context, widgetId: Int) {
        jobs.remove(widgetId)?.cancel()
        callback(context, widgetId, PendingIntent.FLAG_NO_CREATE)?.let {
            context.getSystemService(AlarmManager::class.java).cancel(it)
            it.cancel()
        }
    }

    suspend fun expire(context: Context, widgetId: Int) {
        if (WidgetCardSessions.expireHomeSession(context, widgetId)) {
            RingwiseWidgetUpdater.updateWidget(context, AppWidgetManager.getInstance(context),
                widgetId, isCompact = true).join()
        }
    }

    private fun callback(context: Context, widgetId: Int, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, widgetId,
            Intent(context, WidgetActionReceiver::class.java)
                .setAction(WidgetActionReceiver.ACTION_EXPIRE_HOME_SESSION)
                .putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, widgetId),
            flags or PendingIntent.FLAG_IMMUTABLE)
}
