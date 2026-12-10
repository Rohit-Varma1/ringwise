package com.rohitvarma.ringwise.mobile.runtime

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.room.withTransaction
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.data.RingingTimeoutConfiguration
import com.rohitvarma.ringwise.mobile.data.RingingTimeoutPreferences
import com.rohitvarma.ringwise.mobile.sync.AlarmSyncMutationGate
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksRefreshScheduler
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal val MISSED_ALARM_GRACE_PERIOD: Duration = RingingTimeoutConfiguration.DEFAULT.duration
internal const val MISSED_FOLLOW_UP_REMINDER_MINUTES = 10

internal fun shouldMarkOccurrenceMissed(
    occurrence: AlarmOccurrence,
    now: Instant,
    gracePeriod: Duration = MISSED_ALARM_GRACE_PERIOD,
): Boolean = occurrence.state == OccurrenceState.RINGING &&
    !now.isBefore(occurrence.updatedAt.plus(gracePeriod))

internal fun missedFollowUpReminderAt(
    now: Instant,
    minutes: Int = MISSED_FOLLOW_UP_REMINDER_MINUTES,
): Instant {
    require(minutes > 0)
    return now.plusSeconds(minutes * 60L)
}

class MissedAlarmFollowUpController(
    context: Context,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val applicationContext = context.applicationContext
    private val database = AlarmRuntime.database(applicationContext)

    suspend fun markMissedIfOverdue(
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
    ): Boolean {
        val missed = AlarmSyncMutationGate.withLock {
            database.withTransaction {
                val dao = database.occurrenceDao()
                val entity = dao.getById(occurrenceId) ?: return@withTransaction null
                if (entity.updatedAtEpochMilli != expectedUpdatedAtEpochMilli) {
                    return@withTransaction null
                }
                val occurrence = OccurrenceEntityMapper.toDomain(entity)
                val now = clock.instant()
                val timeout = RingingTimeoutPreferences(applicationContext).load()
                if (!shouldMarkOccurrenceMissed(occurrence, now, timeout.duration)) {
                    return@withTransaction null
                }
                val updated = occurrence.copy(
                    state = OccurrenceState.MISSED_UNRESOLVED,
                    updatedAt = now,
                )
                val changed = dao.updateStateAndAdjustmentIfCurrent(
                    occurrenceId = occurrence.id,
                    expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
                    state = updated.state.name,
                    adjustedAtEpochMilli = updated.adjustedAt?.toEpochMilli(),
                    updatedAtEpochMilli = updated.updatedAt.toEpochMilli(),
                )
                if (changed == 0) return@withTransaction null
                AlarmRuntime.reliabilityHistory(applicationContext).record(
                    occurrence = updated,
                    type = ReliabilityEventType.MISSED,
                    eventAt = now,
                    source = ReliabilityEventSource.ANDROID,
                    detail = "No dismiss or snooze was recorded within ${timeout.minutes} minutes",
                )
                updated
            }
        } ?: return false

        applicationContext.stopService(Intent(applicationContext, AlarmRingingService::class.java))
        AlarmNotifications.cancelRinging(applicationContext)
        showFollowUp(missed)
        AlarmRuntime.reconciler(applicationContext).reconcile()
        return true
    }

    suspend fun markDone(
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        source: ReliabilityEventSource,
    ): Boolean {
        val completed = transitionMissed(
            occurrenceId = occurrenceId,
            expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
            source = source,
            state = OccurrenceState.COMPLETED,
            adjustedAt = null,
            eventType = ReliabilityEventType.FOLLOW_UP_DONE,
            detail = "Missed alarm marked done",
        ) ?: return false
        finishResolution(completed)
        GoogleTasksRefreshScheduler.enqueue(
            context = applicationContext,
            alarmId = completed.alarmId,
            after = completed.scheduledAt,
        )
        return true
    }

    suspend fun remindInTenMinutes(
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        source: ReliabilityEventSource,
    ): Boolean {
        val now = clock.instant()
        val reminded = transitionMissed(
            occurrenceId = occurrenceId,
            expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
            source = source,
            state = OccurrenceState.SNOOZED,
            adjustedAt = missedFollowUpReminderAt(now),
            eventType = ReliabilityEventType.FOLLOW_UP_REMINDER,
            detail = "$MISSED_FOLLOW_UP_REMINDER_MINUTES minute missed-alarm reminder",
            eventAt = now,
        ) ?: return false
        finishResolution(reminded)
        return true
    }

    suspend fun showFollowUp(occurrence: AlarmOccurrence) {
        val alarm = database.alarmDao().getById(occurrence.alarmId)
            ?.let(AlarmEntityMapper::toDomain)
        AlarmNotifications.showMissedFollowUp(applicationContext, occurrence, alarm)
    }

    private suspend fun transitionMissed(
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        source: ReliabilityEventSource,
        state: OccurrenceState,
        adjustedAt: Instant?,
        eventType: ReliabilityEventType,
        detail: String,
        eventAt: Instant = clock.instant(),
    ): AlarmOccurrence? = AlarmSyncMutationGate.withLock {
        database.withTransaction {
            val dao = database.occurrenceDao()
            val entity = dao.getById(occurrenceId) ?: return@withTransaction null
            if (entity.updatedAtEpochMilli != expectedUpdatedAtEpochMilli) {
                return@withTransaction null
            }
            val occurrence = OccurrenceEntityMapper.toDomain(entity)
            if (occurrence.state != OccurrenceState.MISSED_UNRESOLVED) {
                return@withTransaction null
            }
            val updated = occurrence.copy(
                state = state,
                adjustedAt = adjustedAt,
                updatedAt = eventAt,
            )
            val changed = dao.updateStateAndAdjustmentIfCurrent(
                occurrenceId = occurrenceId,
                expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
                state = state.name,
                adjustedAtEpochMilli = adjustedAt?.toEpochMilli(),
                updatedAtEpochMilli = eventAt.toEpochMilli(),
            )
            if (changed == 0) return@withTransaction null
            AlarmRuntime.reliabilityHistory(applicationContext).record(
                occurrence = updated,
                type = eventType,
                eventAt = eventAt,
                source = source,
                detail = detail,
                eventKey = expectedUpdatedAtEpochMilli.toString(),
            )
            updated
        }
    }

    private suspend fun finishResolution(occurrence: AlarmOccurrence) {
        MissedAlarmCheckScheduler(applicationContext).cancel(occurrence.id)
        AlarmNotifications.cancelMissedFollowUp(applicationContext, occurrence.id)
        AlarmRuntime.reconciler(applicationContext).reconcile()
    }
}

class MissedAlarmCheckScheduler(private val context: Context) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    @SuppressLint("ScheduleExactAlarm")
    fun schedule(occurrence: AlarmOccurrence): Boolean {
        val canSchedule = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        if (!canSchedule) return false
        val timeout = RingingTimeoutPreferences(context).load()
        val triggerAt = occurrence.updatedAt.plus(timeout.duration).toEpochMilli()
        return try {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                requireNotNull(intent(occurrence.id, occurrence.updatedAt.toEpochMilli())),
            )
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancel(occurrenceId: String) {
        intent(occurrenceId, expectedUpdatedAtEpochMilli = null, PendingIntent.FLAG_NO_CREATE)
            ?.let(alarmManager::cancel)
    }

    private fun intent(
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long?,
        lookupFlag: Int = PendingIntent.FLAG_UPDATE_CURRENT,
    ): PendingIntent? = PendingIntent.getBroadcast(
        context,
        occurrenceId.hashCode(),
        Intent(context, MissedAlarmReceiver::class.java).apply {
            action = MissedAlarmReceiver.ACTION_CHECK_MISSED
            putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, occurrenceId)
            expectedUpdatedAtEpochMilli?.let {
                putExtra(AlarmIntents.EXTRA_EXPECTED_UPDATED_AT, it)
            }
        },
        lookupFlag or PendingIntent.FLAG_IMMUTABLE,
    )
}

class MissedAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CHECK_MISSED) return
        val occurrenceId = intent.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID) ?: return
        val expectedUpdatedAt = intent.getLongExtra(
            AlarmIntents.EXTRA_EXPECTED_UPDATED_AT,
            Long.MIN_VALUE,
        )
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                MissedAlarmFollowUpController(context).markMissedIfOverdue(
                    occurrenceId,
                    expectedUpdatedAt,
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_CHECK_MISSED = "com.rohitvarma.ringwise.action.CHECK_MISSED"
    }
}
