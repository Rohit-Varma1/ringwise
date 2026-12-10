package com.rohitvarma.ringwise.wear

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

object WearOfflineAlarmScheduler {
    fun reschedule(context: Context): Boolean {
        val applicationContext = context.applicationContext
        cancel(applicationContext)
        val occurrence = WearOfflineScheduleStore.next(applicationContext) ?: return true
        val alarmManager = applicationContext.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            Log.w(TAG, "Exact alarm access is unavailable on the watch")
            return false
        }
        // On time, or as soon as possible; a ring found late first asks the phone (briefly).
        val now = System.currentTimeMillis()
        val triggerAt = WearBackupRingCheck.ringTime(applicationContext, occurrence, now)
        // Every other ring found late with it starts its own wait and question now too, so each
        // is kept until its own answer or deadline, whatever happens to the first.
        WearOfflineScheduleStore.othersFoundLate(applicationContext, occurrence.backupId, now)
            .forEach { WearBackupRingCheck.ringTime(applicationContext, it, now) }
        val operation = alarmIntent(applicationContext, occurrence.backupId)
        val showIntent = PendingIntent.getActivity(
            applicationContext,
            SHOW_REQUEST_CODE,
            Intent(applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setAlarmClock(
            AlarmManager.AlarmClockInfo(triggerAt, showIntent),
            operation,
        )
        Log.i(TAG, "Offline watch backup scheduled for $triggerAt (${occurrence.title})")
        return true
    }

    fun cancel(context: Context) {
        context.applicationContext.getSystemService(AlarmManager::class.java)
            .cancel(alarmIntent(context.applicationContext, backupId = null))
    }

    private fun alarmIntent(context: Context, backupId: String?): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            Intent(context, WearOfflineAlarmReceiver::class.java).apply {
                action = ACTION_RING_OFFLINE
                backupId?.let { putExtra(EXTRA_BACKUP_ID, it) }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /**
     * Rings [backupId] from the watch's own copy now, unless the phone has cleared it or is
     * already ringing something here. Called when its alarm clock fires, and directly when the
     * phone answers that a late ring is due (an alarm clock cannot be set less than 5 s ahead).
     * Call inside [WearAlarmStateTransition].
     */
    internal fun ring(context: Context, backupId: String) {
        val queued = WearOfflineScheduleStore.get(context, backupId)
        if (queued == null) {
            WearOfflineAlarmScheduler.reschedule(context)
            return
        }
        val current = WearRingingStore.state.value
        val clearedThroughExpectedUpdatedAt = WearPhoneClearStore.blockingExpectedUpdatedAt(
            context = context,
            occurrenceId = queued.occurrenceId,
            candidateExpectedUpdatedAtEpochMilli = queued.expectedUpdatedAtEpochMilli,
        )
        if (clearedThroughExpectedUpdatedAt != null) {
            WearOfflineScheduleStore.removeClearedFromPhone(
                context = context,
                occurrenceId = queued.occurrenceId,
                expectedUpdatedAtEpochMilli = clearedThroughExpectedUpdatedAt,
            )
            val cleared = WearRingingStore.clearMatchingPhoneOccurrence(
                context = context,
                occurrenceId = queued.occurrenceId,
                expectedUpdatedAtEpochMilli = clearedThroughExpectedUpdatedAt,
                changedAtEpochMilli = System.currentTimeMillis(),
            )
            if (cleared || current == null) WearAlarmNotifications.cancelRinging(context)
            WearOfflineAlarmScheduler.reschedule(context)
            return
        }
        if (current != null) {
            // Phone-live ringing wins. Its action/clear path will publish a new
            // schedule and decide which occurrence should follow.
            return
        }
        val sameTimeQueue = WearOfflineScheduleStore.occurrencesAt(
            context,
            queued.effectiveAtEpochMilli,
        )
        val occurrence = WearOfflineScheduleStore.takeForRinging(context, backupId)
        if (occurrence == null) {
            WearOfflineAlarmScheduler.reschedule(context)
            return
        }
        val configuration = WearOfflineScheduleStore.configuration(context)
        val state = WearRingingState(
            occurrenceId = occurrence.occurrenceId,
            backupId = occurrence.backupId,
            alarmId = occurrence.alarmId,
            alarmRevision = occurrence.alarmRevision,
            scheduledAtEpochMilli = occurrence.scheduledAtEpochMilli,
            expectedUpdatedAtEpochMilli = occurrence.expectedUpdatedAtEpochMilli,
            effectiveAtEpochMilli = occurrence.effectiveAtEpochMilli,
            title = occurrence.title,
            sameTimeTotal = sameTimeQueue.size.coerceAtLeast(1),
            sameTimeOtherTitles = sameTimeQueue
                .filterNot { it.backupId == occurrence.backupId }
                .map(WearOfflineOccurrence::title),
            snoozeChoicesMinutes = configuration.snoozeChoicesMinutes,
            snoozeCount = occurrence.snoozeCount,
            maxSnoozes = configuration.maxSnoozes,
            snoozeAllowed = configuration.maxSnoozes == null ||
                occurrence.snoozeCount < configuration.maxSnoozes,
            offlineBackup = true,
            changedAtEpochMilli = System.currentTimeMillis(),
        )
        if (WearRingingStore.update(context, state)) {
            // Whether this ring can show its screen without the phone depends on these two.
            com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(context).record(
                "Watch backup alarm ringing; ${WearFullScreenAccess.describe(context)}; " +
                    "occurrence=${state.occurrenceId}",
            )
            WearAlarmNotifications.showRinging(context, state)
            WearAlarmNotifications.openRingingScreen(context)
            // The wrist buzzes first; the phone, if it is in reach, may still say this ring was
            // skipped or answered there, and then it stops.
            WearBackupRingCheck.askAboutRing(context, state)
        }
    }

    internal const val ACTION_RING_OFFLINE = "com.rohitvarma.ringwise.wear.RING_OFFLINE"
    internal const val EXTRA_BACKUP_ID = "backup_id"
    private const val ALARM_REQUEST_CODE = 7201
    private const val SHOW_REQUEST_CODE = 7202
    private const val TAG = "WearOfflineScheduler"
}

class WearOfflineAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WearRingingStore.initialize(context)
        WearOfflineScheduleStore.initialize(context)
        WearAlarmStateTransition.run {
            handleRingIntent(context, intent)
        }
    }

    private fun handleRingIntent(context: Context, intent: Intent) {
        if (intent.action != WearOfflineAlarmScheduler.ACTION_RING_OFFLINE) {
            WearOfflineAlarmScheduler.reschedule(context)
            return
        }
        val backupId = intent.getStringExtra(WearOfflineAlarmScheduler.EXTRA_BACKUP_ID)
            ?.takeIf(String::isNotBlank)
        if (backupId == null) {
            WearOfflineAlarmScheduler.reschedule(context)
            return
        }
        WearOfflineAlarmScheduler.ring(context, backupId)
    }
}
