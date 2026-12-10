package com.rohitvarma.ringwise.mobile.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.room.withTransaction
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationPreferences
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.data.RingChangeEntity
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncScheduler
import com.rohitvarma.ringwise.mobile.sync.RingChangeLog
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksRefreshScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant

class AlarmActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val occurrenceId = intent.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID) ?: return
        if (intent.action == ACTION_SKIP) AlarmNotifications.cancelUpcoming(context)
        val expectedUpdatedAt = intent.getLongExtra(
            AlarmIntents.EXTRA_EXPECTED_UPDATED_AT,
            Long.MIN_VALUE,
        )
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handle(context, intent, occurrenceId, expectedUpdatedAt)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun handle(
        context: Context,
        intent: Intent,
        occurrenceId: String,
        expectedUpdatedAt: Long,
    ) {
        val source = intent.reliabilitySource()
        if (intent.action == ACTION_WAKE_CONFIRMED || intent.action == ACTION_WAKE_RING_NOW) {
            val controller = WakeConfirmationController(context)
            if (intent.action == ACTION_WAKE_CONFIRMED) {
                controller.confirmAwake(occurrenceId, expectedUpdatedAt, source)
            } else {
                controller.ringNow(occurrenceId, expectedUpdatedAt, source)
            }
            return
        }
        if (intent.action == ACTION_MISSED_DONE || intent.action == ACTION_MISSED_REMIND) {
            val controller = MissedAlarmFollowUpController(context)
            if (intent.action == ACTION_MISSED_DONE) {
                controller.markDone(occurrenceId, expectedUpdatedAt, source)
            } else {
                controller.remindInTenMinutes(occurrenceId, expectedUpdatedAt, source)
            }
            return
        }
        val database = AlarmRuntime.database(context)
        val entity = database.occurrenceDao().getById(occurrenceId) ?: return
        val offlineWearAction = intent.offlineWearActionIdentity()
        val verifiedOfflineDelete = if (intent.action == ACTION_DELETE) {
            val currentAlarmRevision = database.alarmDao().getById(entity.alarmId)
                ?.let(AlarmEntityMapper::toDomain)
                ?.revision
            isVerifiedOfflineDelete(
                entity = entity,
                requestedUpdatedAt = expectedUpdatedAt,
                identity = offlineWearAction,
                currentAlarmRevision = currentAlarmRevision,
            )
        } else {
            false
        }
        val actionableUpdatedAt = resolveActionableUpdatedAt(
            entity = entity,
            requestedUpdatedAt = expectedUpdatedAt,
            offlineWearAction = offlineWearAction,
        ) ?: entity.updatedAtEpochMilli.takeIf { verifiedOfflineDelete }
            // A live alarm must always be stoppable: if this action silences a ring and the
            // occurrence is ringing right now, honour it even though the revision it carries is
            // stale. Otherwise every button on screen quietly does nothing.
            ?: entity.updatedAtEpochMilli.takeIf {
                intent.action.stopsRinging() && entity.state == OccurrenceState.RINGING.name
            }
        if (actionableUpdatedAt == null) {
            AlarmRuntime.reconciler(context).reconcile()
            return
        }
        val occurrence = OccurrenceEntityMapper.toDomain(entity)
        val now = Instant.now()
        val history = AlarmRuntime.reliabilityHistory(context)
        when (intent.action) {
            ACTION_ADJUST -> {
                if (occurrence.state !in setOf(
                        OccurrenceState.SCHEDULED,
                        OccurrenceState.QUEUED,
                        OccurrenceState.SNOOZED,
                    )
                ) return
                val minutes = intent.getIntExtra(AlarmIntents.EXTRA_MINUTES, 0)
                val adjusted = occurrence.effectiveAt.plusSeconds(minutes * 60L)
                if (adjusted <= now.plusSeconds(30)) return
                val nextScheduled = database.alarmDao().getById(occurrence.alarmId)
                    ?.let(AlarmEntityMapper::toDomain)
                    ?.let { alarm ->
                        NextOccurrenceCalculator.nextAfter(
                            alarm.schedule,
                            occurrence.scheduledAt,
                        )
                    }
                if (nextScheduled != null && adjusted >= nextScheduled) return
                val moved = database.withTransaction {
                    val updated = database.occurrenceDao().updateStateAndAdjustmentIfCurrent(
                        occurrenceId = occurrenceId,
                        expectedUpdatedAtEpochMilli = actionableUpdatedAt,
                        state = OccurrenceState.SCHEDULED.name,
                        adjustedAtEpochMilli = adjusted.toEpochMilli(),
                        updatedAtEpochMilli = now.toEpochMilli(),
                    )
                    if (updated > 0) history.record(
                        occurrence = occurrence.copy(adjustedAt = adjusted, updatedAt = now),
                        type = ReliabilityEventType.ADJUSTED,
                        eventAt = now,
                        source = source,
                        detail = "Moved ${if (minutes > 0) "+" else ""}$minutes min",
                        eventKey = "$actionableUpdatedAt:$minutes",
                    )
                    if (updated > 0) RingChangeLog.recordMove(
                        database = database,
                        alarmId = occurrence.alarmId,
                        scheduledAt = occurrence.scheduledAt,
                        effectiveAt = adjusted,
                        alarmRevision = occurrence.alarmRevision,
                        deviceId = InstallIdentity(context).id(),
                        now = now,
                    )
                    updated
                }
                // The move reaches the account's other phones on this sync, once it is saved.
                if (moved > 0) AutomaticSyncScheduler.enqueueNow(context)
            }
            ACTION_SKIP -> {
                if (occurrence.state !in setOf(
                        OccurrenceState.SCHEDULED,
                        OccurrenceState.QUEUED,
                        OccurrenceState.SNOOZED,
                    )
                ) return
                val skipped = database.withTransaction {
                    val updated = database.occurrenceDao().updateStateAndAdjustmentIfCurrent(
                        occurrenceId = occurrenceId,
                        expectedUpdatedAtEpochMilli = actionableUpdatedAt,
                        state = OccurrenceState.SKIPPED.name,
                        adjustedAtEpochMilli = occurrence.adjustedAt?.toEpochMilli(),
                        updatedAtEpochMilli = now.toEpochMilli(),
                    )
                    if (updated > 0) history.record(
                        occurrence = occurrence.copy(state = OccurrenceState.SKIPPED, updatedAt = now),
                        type = ReliabilityEventType.SKIPPED,
                        eventAt = now,
                        source = source,
                        detail = "Next occurrence skipped",
                        eventKey = "$actionableUpdatedAt",
                    )
                    if (updated > 0) RingChangeLog.record(
                        database = database,
                        alarmId = occurrence.alarmId,
                        scheduledAt = occurrence.scheduledAt,
                        kind = RingChangeEntity.SKIP,
                        effectiveAt = occurrence.adjustedAt,
                        alarmRevision = occurrence.alarmRevision,
                        deviceId = InstallIdentity(context).id(),
                        now = now,
                    )
                    updated
                }
                // The skip reaches the account's other phones on this sync, once it is saved.
                if (skipped > 0) AutomaticSyncScheduler.enqueueNow(context)
            }
            ACTION_SNOOZE -> {
                val snoozeConfiguration = SnoozePreferences(context).load()
                if (!snoozeConfiguration.canSnooze(occurrence.snoozeCount)) {
                    AlarmRuntime.reconciler(context).reconcile()
                    return
                }
                val minutes = intent.getIntExtra(AlarmIntents.EXTRA_MINUTES, 10)
                val snoozedUntil = now.plusSeconds(minutes * 60L)
                val changed = WearRingingTransitionGate.withLock {
                    val updated = database.withTransaction {
                        val changedRows = database.occurrenceDao().snoozeIfCurrent(
                            occurrenceId = occurrenceId,
                            expectedUpdatedAtEpochMilli = actionableUpdatedAt,
                            expectedSnoozeCount = occurrence.snoozeCount,
                            adjustedAtEpochMilli = snoozedUntil.toEpochMilli(),
                            updatedAtEpochMilli = now.toEpochMilli(),
                        )
                        if (changedRows > 0) history.record(
                            occurrence = occurrence.copy(
                                adjustedAt = snoozedUntil,
                                state = OccurrenceState.SNOOZED,
                                updatedAt = now,
                                snoozeCount = occurrence.snoozeCount + 1,
                            ),
                            type = ReliabilityEventType.SNOOZED,
                            eventAt = now,
                            source = source,
                            detail = "$minutes minute snooze",
                            eventKey = "$actionableUpdatedAt:$minutes",
                        )
                        changedRows
                    }
                    if (updated > 0) {
                        WearAlarmPublisher(context).clearRinging(
                            occurrenceId = occurrenceId,
                            expectedUpdatedAtEpochMilli = actionableUpdatedAt,
                        )
                    }
                    updated
                }
                if (changed > 0) {
                    SnoozePreferences(context).recordUsed(minutes)
                    stopRinging(context)
                }
            }
            ACTION_DISMISS, ACTION_DISMISS_DONE -> {
                // "Yes, done" counts only on a check that is ringing again. On any other ring it
                // is a plain dismiss, so a first ring can never skip its own check.
                // It must also name this very ring: a tap left over from an earlier round of the
                // same alarm still stops the ring (any ring can be stopped) but answers nothing.
                val confirmsCheck = intent.action == ACTION_DISMISS_DONE &&
                    occurrence.state == OccurrenceState.RINGING &&
                    expectedUpdatedAt == entity.updatedAtEpochMilli &&
                    WakeConfirmationController(context).hasRungAgain(occurrenceId)
                val alarm = database.alarmDao().getById(occurrence.alarmId)
                    ?.let(AlarmEntityMapper::toDomain)
                val state = if (
                    alarm?.rotationPlan?.advanceMode == RotationAdvanceMode.ON_CONFIRMED_COMPLETION
                ) {
                    OccurrenceState.VERIFYING
                } else {
                    OccurrenceState.COMPLETED
                }
                val dismissed = WearRingingTransitionGate.withLock {
                    val dismissedOccurrence = database.withTransaction {
                        val updated = database.occurrenceDao().updateStateAndAdjustmentIfCurrent(
                            occurrenceId = occurrenceId,
                            expectedUpdatedAtEpochMilli = actionableUpdatedAt,
                            state = state.name,
                            adjustedAtEpochMilli = occurrence.adjustedAt?.toEpochMilli(),
                            updatedAtEpochMilli = now.toEpochMilli(),
                        )
                        val handledOccurrence = occurrence.copy(state = state, updatedAt = now)
                        if (updated > 0) history.record(
                            occurrence = handledOccurrence,
                            type = ReliabilityEventType.DISMISSED,
                            eventAt = now,
                            source = source,
                            detail = if (state == OccurrenceState.VERIFYING) {
                                "Dismissed; completion confirmation pending"
                            } else {
                                "Alarm dismissed"
                            },
                        )
                        handledOccurrence.takeIf { updated > 0 }
                    }
                    if (dismissedOccurrence != null) {
                        WearAlarmPublisher(context).clearRinging(
                            occurrenceId = occurrenceId,
                            expectedUpdatedAtEpochMilli = actionableUpdatedAt,
                        )
                    }
                    dismissedOccurrence
                }
                if (dismissed != null) {
                    stopRinging(context)
                    val wakeCheck = activeWakeConfirmation(
                        alarm = alarm,
                        configuration = WakeConfirmationPreferences(context).load(),
                    )
                    val scheduled = if (confirmsCheck) {
                        WakeConfirmationController(context).confirmOnRering(dismissed, source)
                        false
                    } else {
                        WakeConfirmationController(context).afterDismiss(dismissed, alarm)
                    }
                    if (scheduled && wakeCheck != null) {
                        Handler(Looper.getMainLooper()).post {
                            Toast.makeText(
                                context,
                                "Follow-up check active · confirm “Yes, done” or Ringwise re-rings " +
                                    "in ${wakeCheck.delayMinutes} min.",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }
            ACTION_DELETE -> {
                if (occurrence.state != OccurrenceState.RINGING && !verifiedOfflineDelete) return
                val stoppedOccurrence = WearRingingTransitionGate.withLock {
                    val cancelledOccurrence = database.withTransaction {
                        val updated = database.occurrenceDao().updateStateAndAdjustmentIfCurrent(
                            occurrenceId = occurrenceId,
                            expectedUpdatedAtEpochMilli = actionableUpdatedAt,
                            state = OccurrenceState.CANCELLED.name,
                            adjustedAtEpochMilli = occurrence.adjustedAt?.toEpochMilli(),
                            updatedAtEpochMilli = now.toEpochMilli(),
                        )
                        val handledOccurrence = occurrence.copy(
                            state = OccurrenceState.CANCELLED,
                            updatedAt = now,
                        )
                        if (updated > 0) history.record(
                            occurrence = handledOccurrence,
                            type = ReliabilityEventType.DISMISSED,
                            eventAt = now,
                            source = source,
                            detail = "Alarm permanently deleted while ringing",
                            eventKey = "delete:$actionableUpdatedAt",
                        )
                        handledOccurrence.takeIf { updated > 0 }
                    }
                    if (cancelledOccurrence != null) {
                        WearAlarmPublisher(context).clearRinging(
                            occurrenceId = occurrenceId,
                            expectedUpdatedAtEpochMilli = actionableUpdatedAt,
                        )
                    }
                    cancelledOccurrence
                }
                if (stoppedOccurrence != null) {
                    stopRinging(context)
                    MissedAlarmCheckScheduler(context).cancel(occurrenceId)
                    val result = AlarmRuntime.upcomingAlarmController(context)
                        .delete(occurrence.alarmId)
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                    }
                }
            }
            else -> return
        }
        AlarmRuntime.reconciler(context).reconcile()
        if (
            intent.action == ACTION_SNOOZE ||
            intent.action == ACTION_DISMISS ||
            intent.action == ACTION_DISMISS_DONE ||
            intent.action == ACTION_DELETE
        ) {
            MissedAlarmCheckScheduler(context).cancel(occurrenceId)
        }
        if (intent.action == ACTION_SKIP || intent.action == ACTION_DISMISS || intent.action == ACTION_DISMISS_DONE) {
            GoogleTasksRefreshScheduler.enqueue(
                context = context,
                alarmId = occurrence.alarmId,
                after = occurrence.scheduledAt,
            )
        }
    }

    private fun stopRinging(context: Context) {
        context.stopService(Intent(context, AlarmRingingService::class.java))
        AlarmNotifications.cancelRinging(context)
    }

    companion object {
        const val ACTION_ADJUST = "com.rohitvarma.ringwise.action.ADJUST"
        const val ACTION_SKIP = "com.rohitvarma.ringwise.action.SKIP"
        const val ACTION_SNOOZE = "com.rohitvarma.ringwise.action.SNOOZE"
        const val ACTION_DISMISS = "com.rohitvarma.ringwise.action.DISMISS"
        /** Dismiss and "Yes, done" in one, from the watch, for a check that is ringing again. */
        const val ACTION_DISMISS_DONE = "com.rohitvarma.ringwise.action.DISMISS_DONE"
        const val ACTION_DELETE = "com.rohitvarma.ringwise.action.DELETE"
        const val ACTION_MISSED_DONE = "com.rohitvarma.ringwise.action.MISSED_DONE"
        const val ACTION_MISSED_REMIND = "com.rohitvarma.ringwise.action.MISSED_REMIND"
        const val ACTION_WAKE_CONFIRMED = "com.rohitvarma.ringwise.action.WAKE_CONFIRMED"
        const val ACTION_WAKE_RING_NOW = "com.rohitvarma.ringwise.action.WAKE_RING_NOW"
    }
}

internal fun isVerifiedOfflineDelete(
    entity: OccurrenceEntity,
    requestedUpdatedAt: Long,
    identity: OfflineWearActionIdentity?,
    currentAlarmRevision: Long?,
): Boolean {
    val proof = identity ?: return false
    return requestedUpdatedAt != Long.MIN_VALUE &&
        currentAlarmRevision == proof.alarmRevision &&
        proof.alarmId == entity.alarmId &&
        proof.alarmRevision == entity.alarmRevision &&
        proof.scheduledAtEpochMilli == entity.scheduledAtEpochMilli &&
        proof.actionAtEpochMilli >= requestedUpdatedAt
}

internal data class OfflineWearActionIdentity(
    val alarmId: String,
    val alarmRevision: Long,
    val scheduledAtEpochMilli: Long,
    val actionAtEpochMilli: Long,
)

/**
 * The actions that silence a ringing alarm. These are honoured on a ringing occurrence regardless
 * of the revision they carry, because "stop the alarm that is ringing now" is unambiguous and the
 * occurrence id is already validated.
 */
private fun String?.stopsRinging(): Boolean =
    this == AlarmActionReceiver.ACTION_DISMISS ||
        this == AlarmActionReceiver.ACTION_DISMISS_DONE ||
        this == AlarmActionReceiver.ACTION_SNOOZE ||
        this == AlarmActionReceiver.ACTION_DELETE

internal fun resolveActionableUpdatedAt(
    entity: OccurrenceEntity,
    requestedUpdatedAt: Long,
    offlineWearAction: OfflineWearActionIdentity?,
): Long? {
    if (entity.updatedAtEpochMilli == requestedUpdatedAt) return requestedUpdatedAt
    val identity = offlineWearAction ?: return null
    return entity.updatedAtEpochMilli.takeIf {
        entity.state == OccurrenceState.RINGING.name &&
            requestedUpdatedAt < entity.updatedAtEpochMilli &&
            identity.alarmId == entity.alarmId &&
            identity.alarmRevision == entity.alarmRevision &&
            identity.scheduledAtEpochMilli == entity.scheduledAtEpochMilli &&
            identity.actionAtEpochMilli >= entity.updatedAtEpochMilli
    }
}

private fun Intent.offlineWearActionIdentity(): OfflineWearActionIdentity? {
    if (!getBooleanExtra(AlarmIntents.EXTRA_OFFLINE_WEAR_ACTION, false)) return null
    val alarmId = getStringExtra(AlarmIntents.EXTRA_ALARM_ID)?.takeIf(String::isNotBlank)
        ?: return null
    val alarmRevision = getLongExtra(AlarmIntents.EXTRA_ALARM_REVISION, Long.MIN_VALUE)
    val scheduledAt = getLongExtra(AlarmIntents.EXTRA_SCHEDULED_AT, Long.MIN_VALUE)
    val actionAt = getLongExtra(AlarmIntents.EXTRA_ACTION_AT, Long.MIN_VALUE)
    if (
        alarmRevision == Long.MIN_VALUE ||
        scheduledAt == Long.MIN_VALUE ||
        actionAt == Long.MIN_VALUE
    ) {
        return null
    }
    return OfflineWearActionIdentity(
        alarmId = alarmId,
        alarmRevision = alarmRevision,
        scheduledAtEpochMilli = scheduledAt,
        actionAtEpochMilli = actionAt,
    )
}

private fun Intent.reliabilitySource(): ReliabilityEventSource =
    getStringExtra(AlarmIntents.EXTRA_ACTION_SOURCE)
        ?.let { runCatching { ReliabilityEventSource.valueOf(it) }.getOrNull() }
        ?: ReliabilityEventSource.PHONE
