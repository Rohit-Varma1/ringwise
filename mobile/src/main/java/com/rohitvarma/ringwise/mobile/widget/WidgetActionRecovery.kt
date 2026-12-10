package com.rohitvarma.ringwise.mobile.widget

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

/**
 * One OS callback per operation, so that a process that dies part-way cannot strand a host's
 * spinner or leave the alarm schedule, the Watch's copy of it or the backup behind the change.
 *
 * It wakes the phone and is allowed while the phone idles. An action hands its tap back before
 * the Watch has its new schedule (see [WidgetActionReceiver]), so the phone may be asleep by the
 * time this is due, and a callback that waited for the next wake could leave the Watch ringing a
 * skipped alarm. It is cancelled when the operation completes, so it only fires after a failure.
 * It does not survive a force stop or a restart; a restart reconciles by itself.
 */
internal object WidgetActionRecovery {
    @SuppressLint("ScheduleExactAlarm")
    fun schedule(context: Context, operation: WidgetPendingOperation) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val callback = requireNotNull(callback(context, operation, PendingIntent.FLAG_UPDATE_CURRENT))
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, operation.expiresAt, callback)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, operation.expiresAt, callback)
            }
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, operation.expiresAt, callback)
        }
    }

    fun cancel(context: Context, operation: WidgetPendingOperation) {
        callback(context, operation, PendingIntent.FLAG_NO_CREATE)?.let {
            context.getSystemService(AlarmManager::class.java).cancel(it)
            it.cancel()
        }
    }

    private fun callback(context: Context, operation: WidgetPendingOperation, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(context, 0,
            Intent(context, WidgetActionReceiver::class.java)
                .setAction(WidgetActionReceiver.ACTION_RECOVER_ACTION_FEEDBACK)
                .setData(Uri.parse("ringwise-widget://action-recovery/${operation.token}"))
                .putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, operation.widgetId),
            flags or PendingIntent.FLAG_IMMUTABLE)
}
