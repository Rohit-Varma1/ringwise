package com.rohitvarma.ringwise.mobile.runtime

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationConfiguration
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationEntity
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationPreferences
import com.rohitvarma.ringwise.mobile.sync.AlarmSyncMutationGate
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal fun shouldUseWakeConfirmation(
    mode: WakeConfirmationMode,
    appSettingEnabled: Boolean,
): Boolean = when (mode) {
    WakeConfirmationMode.USE_APP_SETTING -> appSettingEnabled
    WakeConfirmationMode.ALWAYS -> true
    WakeConfirmationMode.NEVER -> false
}

internal data class ActiveWakeConfirmation(
    val delayMinutes: Int,
    val maxReringAttempts: Int,
) {
    val dismissLabel: String
        get() = "Dismiss · follow-up check in $delayMinutes min"

    val explanation: String
        get() = "Confirm “Yes, done” from the notification or Ringwise can re-ring " +
            "up to $maxReringAttempts ${if (maxReringAttempts == 1) "time" else "times"}."
}

internal fun activeWakeConfirmation(
    alarm: AlarmDefinition?,
    configuration: WakeConfirmationConfiguration,
): ActiveWakeConfirmation? = alarm
    ?.takeIf { shouldUseWakeConfirmation(it.wakeConfirmationMode, configuration.enabled) }
    ?.let {
        ActiveWakeConfirmation(
            delayMinutes = configuration.delayMinutes,
            maxReringAttempts = configuration.maxReringAttempts,
        )
    }

/**
 * True while [check] still waits for "Yes, done" on this dismiss: the occurrence is the one it was
 * made for (unchanged since) and is done or verifying, and a re-ring is left. A check whose alarm
 * is ringing again, or was answered some other way, has nothing to confirm.
 */
internal fun isWaitingWakeCheck(check: WakeConfirmationEntity, occurrence: AlarmOccurrence): Boolean =
    check.attemptsRemaining > 0 &&
        occurrence.updatedAt.toEpochMilli() == check.expectedOccurrenceUpdatedAtEpochMilli &&
        occurrence.state in setOf(OccurrenceState.COMPLETED, OccurrenceState.VERIFYING)

internal fun wakeConfirmationDueAt(dismissedAt: Instant, delayMinutes: Int): Instant {
    require(delayMinutes in WakeConfirmationConfiguration.SUPPORTED_DELAY_MINUTES)
    return dismissedAt.plusSeconds(delayMinutes * 60L)
}

class WakeConfirmationController(
    context: Context,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val applicationContext = context.applicationContext
    private val database = AlarmRuntime.database(applicationContext)
    private val scheduler = WakeConfirmationScheduler(applicationContext)

    suspend fun afterDismiss(
        occurrence: AlarmOccurrence,
        alarm: AlarmDefinition?,
    ): Boolean {
        val configuration = WakeConfirmationPreferences(applicationContext).load()
        if (
            alarm == null ||
            !shouldUseWakeConfirmation(alarm.wakeConfirmationMode, configuration.enabled)
        ) {
            clear(occurrence.id)
            return false
        }
        val existing = database.wakeConfirmationDao().getByOccurrenceId(occurrence.id)
        val attemptsRemaining = existing?.attemptsRemaining ?: configuration.maxReringAttempts
        if (attemptsRemaining <= 0) {
            clear(occurrence.id)
            return false
        }
        val now = clock.instant()
        val dueAt = wakeConfirmationDueAt(now, configuration.delayMinutes)
        val confirmation = WakeConfirmationEntity(
            occurrenceId = occurrence.id,
            alarmId = occurrence.alarmId,
            expectedOccurrenceUpdatedAtEpochMilli = occurrence.updatedAt.toEpochMilli(),
            dueAtEpochMilli = dueAt.toEpochMilli(),
            attemptsRemaining = attemptsRemaining,
            createdAtEpochMilli = existing?.createdAtEpochMilli ?: now.toEpochMilli(),
            updatedAtEpochMilli = now.toEpochMilli(),
        )
        database.wakeConfirmationDao().upsert(confirmation)
        scheduler.schedule(confirmation)
        AlarmNotifications.showWakeConfirmation(
            context = applicationContext,
            confirmation = confirmation,
            occurrence = occurrence,
            alarm = alarm,
        )
        remoteChanged()
        return true
    }

    suspend fun confirmAwake(
        occurrenceId: String,
        expectedOccurrenceUpdatedAtEpochMilli: Long,
        source: ReliabilityEventSource,
    ): Boolean {
        val confirmed = AlarmSyncMutationGate.withLock {
            database.withTransaction {
                val confirmation = database.wakeConfirmationDao()
                    .getByOccurrenceId(occurrenceId)
                    ?: return@withTransaction null
                if (
                    confirmation.expectedOccurrenceUpdatedAtEpochMilli !=
                    expectedOccurrenceUpdatedAtEpochMilli
                ) {
                    return@withTransaction null
                }
                val entity = database.occurrenceDao().getById(occurrenceId)
                    ?: return@withTransaction null
                if (entity.updatedAtEpochMilli != expectedOccurrenceUpdatedAtEpochMilli) {
                    return@withTransaction null
                }
                val occurrence = OccurrenceEntityMapper.toDomain(entity)
                if (occurrence.state !in CONFIRMABLE_STATES) return@withTransaction null
                database.wakeConfirmationDao().delete(occurrenceId)
                AlarmRuntime.reliabilityHistory(applicationContext).record(
                    occurrence = occurrence,
                    type = ReliabilityEventType.WAKE_CONFIRMED,
                    eventAt = clock.instant(),
                    source = source,
                    detail = "User confirmed the task is done",
                    eventKey = expectedOccurrenceUpdatedAtEpochMilli.toString(),
                )
                occurrence
            }
        } ?: return false
        scheduler.cancel(confirmed.id)
        AlarmNotifications.cancelWakeConfirmation(applicationContext, confirmed.id)
        remoteChanged()
        return true
    }

    /**
     * "Yes, done" given on the ring itself while a check rings again: [dismissed] is that ring,
     * already dismissed, so the check ends here instead of being set up for another round.
     */
    suspend fun confirmOnRering(
        dismissed: AlarmOccurrence,
        source: ReliabilityEventSource,
    ) {
        database.wakeConfirmationDao().delete(dismissed.id)
        scheduler.cancel(dismissed.id)
        AlarmNotifications.cancelWakeConfirmation(applicationContext, dismissed.id)
        AlarmRuntime.reliabilityHistory(applicationContext).record(
            occurrence = dismissed,
            type = ReliabilityEventType.WAKE_CONFIRMED,
            eventAt = clock.instant(),
            source = source,
            detail = "User confirmed the task is done while it rang again",
            eventKey = dismissed.updatedAt.toEpochMilli().toString(),
        )
        remoteChanged()
    }

    /**
     * True when [occurrenceId] has rung again because its check went unanswered, so a ring of it
     * is the question itself. Read from the history, not from the check's own row: that row is
     * cleared by any reconcile while the alarm rings (and by a snooze of that ring).
     */
    suspend fun hasRungAgain(occurrenceId: String): Boolean =
        database.reliabilityEventDao()
            .countForOccurrence(occurrenceId, ReliabilityEventType.WAKE_RERING.name) > 0

    suspend fun ringNow(
        occurrenceId: String,
        expectedOccurrenceUpdatedAtEpochMilli: Long,
        source: ReliabilityEventSource,
    ): Boolean {
        val initialConfirmation = database.wakeConfirmationDao()
            .getByOccurrenceId(occurrenceId)
            ?: return false
        val alarmExists = database.alarmDao().getById(initialConfirmation.alarmId) != null
        val anotherAlarmIsRinging = database.occurrenceDao().getAllActive().any {
            it.id != occurrenceId && it.state == OccurrenceState.RINGING.name
        }
        if (!alarmExists || anotherAlarmIsRinging) {
            clear(occurrenceId)
            return false
        }
        val ringing = AlarmSyncMutationGate.withLock {
            database.withTransaction {
                val confirmation = database.wakeConfirmationDao()
                    .getByOccurrenceId(occurrenceId)
                    ?: return@withTransaction null
                if (
                    confirmation.expectedOccurrenceUpdatedAtEpochMilli !=
                    expectedOccurrenceUpdatedAtEpochMilli ||
                    confirmation.attemptsRemaining <= 0
                ) {
                    return@withTransaction null
                }
                val entity = database.occurrenceDao().getById(occurrenceId)
                    ?: return@withTransaction null
                if (entity.updatedAtEpochMilli != expectedOccurrenceUpdatedAtEpochMilli) {
                    return@withTransaction null
                }
                val occurrence = OccurrenceEntityMapper.toDomain(entity)
                if (occurrence.state !in CONFIRMABLE_STATES) return@withTransaction null
                val now = clock.instant()
                val updated = occurrence.copy(
                    state = OccurrenceState.RINGING,
                    adjustedAt = now,
                    updatedAt = now,
                )
                val changed = database.occurrenceDao().updateStateAndAdjustmentIfCurrent(
                    occurrenceId = occurrenceId,
                    expectedUpdatedAtEpochMilli = expectedOccurrenceUpdatedAtEpochMilli,
                    state = updated.state.name,
                    adjustedAtEpochMilli = updated.adjustedAt?.toEpochMilli(),
                    updatedAtEpochMilli = updated.updatedAt.toEpochMilli(),
                )
                if (changed == 0) return@withTransaction null
                database.wakeConfirmationDao().upsert(
                    confirmation.copy(
                        expectedOccurrenceUpdatedAtEpochMilli = updated.updatedAt.toEpochMilli(),
                        attemptsRemaining = confirmation.attemptsRemaining - 1,
                        updatedAtEpochMilli = now.toEpochMilli(),
                    ),
                )
                AlarmRuntime.reliabilityHistory(applicationContext).record(
                    occurrence = updated,
                    type = ReliabilityEventType.WAKE_RERING,
                    eventAt = now,
                    source = source,
                    detail = "Follow-up check was not acknowledged; alarm rang again",
                    eventKey = expectedOccurrenceUpdatedAtEpochMilli.toString(),
                )
                updated
            }
        } ?: return false

        scheduler.cancel(ringing.id)
        AlarmNotifications.cancelWakeConfirmation(applicationContext, ringing.id)
        MissedAlarmCheckScheduler(applicationContext).schedule(ringing)
        ContextCompat.startForegroundService(
            applicationContext,
            AlarmRingingService.intent(applicationContext, ringing.id),
        )
        AlarmNotifications.openRingingScreen(applicationContext, ringing.id)
        remoteChanged()
        return true
    }

    suspend fun restorePending() {
        database.wakeConfirmationDao().getAll().forEach { confirmation ->
            val occurrenceEntity = database.occurrenceDao()
                .getById(confirmation.occurrenceId)
            val stillCurrent = occurrenceEntity?.updatedAtEpochMilli ==
                confirmation.expectedOccurrenceUpdatedAtEpochMilli
            val state = occurrenceEntity?.state?.let {
                runCatching { OccurrenceState.valueOf(it) }.getOrNull()
            }
            if (!stillCurrent || state !in CONFIRMABLE_STATES || confirmation.attemptsRemaining <= 0) {
                clearStale(confirmation)
            } else {
                val occurrence = OccurrenceEntityMapper.toDomain(requireNotNull(occurrenceEntity))
                val alarm = database.alarmDao().getById(confirmation.alarmId)
                    ?.let(com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper::toDomain)
                if (alarm == null) {
                    clearStale(confirmation)
                } else {
                    scheduler.schedule(confirmation)
                    AlarmNotifications.showWakeConfirmation(
                        applicationContext,
                        confirmation,
                        occurrence,
                        alarm,
                    )
                }
            }
        }
    }

    /**
     * Removes a check found to be over, but only if it is still the one that was read. A dismiss
     * can set up the next check between the read and this delete; deleting by occurrence alone
     * would remove that new check, and the alarm would never ask again (the likely cause of a
     * check lost in one test run on 2026-11-28).
     */
    private suspend fun clearStale(confirmation: WakeConfirmationEntity) {
        val removed = database.wakeConfirmationDao()
            .deleteIfUnchanged(confirmation.occurrenceId, confirmation.updatedAtEpochMilli)
        if (removed == 0) return
        scheduler.cancel(confirmation.occurrenceId)
        AlarmNotifications.cancelWakeConfirmation(applicationContext, confirmation.occurrenceId)
        remoteChanged()
    }

    private suspend fun clear(occurrenceId: String) {
        val existed = database.wakeConfirmationDao().getByOccurrenceId(occurrenceId) != null
        database.wakeConfirmationDao().delete(occurrenceId)
        scheduler.cancel(occurrenceId)
        AlarmNotifications.cancelWakeConfirmation(applicationContext, occurrenceId)
        if (existed) remoteChanged()
    }

    /**
     * The remote page, browser alerts and the watch follow checks: a new one, "Yes, done" from
     * anywhere and a re-ring republish the phone's state, which also settles the browser alerts.
     */
    private fun remoteChanged() {
        com.rohitvarma.ringwise.mobile.remote.RemoteControl.requestPublish(applicationContext, "wake-check")
        WearPendingCheckPublisher(applicationContext, database).request()
    }

    private companion object {
        val CONFIRMABLE_STATES = setOf(OccurrenceState.COMPLETED, OccurrenceState.VERIFYING)
    }
}

class WakeConfirmationScheduler(private val context: Context) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    @SuppressLint("ScheduleExactAlarm")
    fun schedule(confirmation: WakeConfirmationEntity): Boolean = try {
        val pendingIntent = requireNotNull(intent(confirmation))
        if (
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        ) {
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                confirmation.dueAtEpochMilli,
                pendingIntent,
            )
        } else {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                confirmation.dueAtEpochMilli,
                pendingIntent,
            )
        }
        true
    } catch (_: SecurityException) {
        false
    }

    fun cancel(occurrenceId: String) {
        intent(
            occurrenceId = occurrenceId,
            expectedOccurrenceUpdatedAtEpochMilli = null,
            lookupFlag = PendingIntent.FLAG_NO_CREATE,
        )?.let(alarmManager::cancel)
    }

    private fun intent(confirmation: WakeConfirmationEntity): PendingIntent? = intent(
        occurrenceId = confirmation.occurrenceId,
        expectedOccurrenceUpdatedAtEpochMilli =
            confirmation.expectedOccurrenceUpdatedAtEpochMilli,
    )

    private fun intent(
        occurrenceId: String,
        expectedOccurrenceUpdatedAtEpochMilli: Long?,
        lookupFlag: Int = PendingIntent.FLAG_UPDATE_CURRENT,
    ): PendingIntent? = PendingIntent.getBroadcast(
        context,
        ("wake-confirmation:$occurrenceId").hashCode(),
        Intent(context, WakeConfirmationReceiver::class.java).apply {
            action = WakeConfirmationReceiver.ACTION_WAKE_CONFIRMATION_DUE
            putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, occurrenceId)
            expectedOccurrenceUpdatedAtEpochMilli?.let {
                putExtra(AlarmIntents.EXTRA_EXPECTED_UPDATED_AT, it)
            }
        },
        lookupFlag or PendingIntent.FLAG_IMMUTABLE,
    )
}

class WakeConfirmationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_WAKE_CONFIRMATION_DUE) return
        val occurrenceId = intent.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID) ?: return
        val expectedUpdatedAt = intent.getLongExtra(
            AlarmIntents.EXTRA_EXPECTED_UPDATED_AT,
            Long.MIN_VALUE,
        )
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                WakeConfirmationController(context).ringNow(
                    occurrenceId = occurrenceId,
                    expectedOccurrenceUpdatedAtEpochMilli = expectedUpdatedAt,
                    source = ReliabilityEventSource.ANDROID,
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_WAKE_CONFIRMATION_DUE =
            "com.rohitvarma.ringwise.action.WAKE_CONFIRMATION_DUE"
    }
}
