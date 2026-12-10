package com.rohitvarma.ringwise.mobile.runtime

import android.content.Context
import androidx.room.withTransaction
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.AutomaticAlarmBackup
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.data.RingingTimeoutPreferences
import com.rohitvarma.ringwise.mobile.data.nextOccurrenceForAlarm
import com.rohitvarma.ringwise.mobile.sync.AlarmSyncMutationGate
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncScheduler
import com.rohitvarma.ringwise.mobile.sync.RingChangeLog
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import com.rohitvarma.ringwise.mobile.widget.RingwiseWidgetUpdater

private val EXPIRED_OCCURRENCE_ADJUSTMENT_RETENTION: Duration = Duration.ofMinutes(30)

class AlarmReconciler(
    private val context: Context,
    private val database: AlarmDatabase,
    private val clock: Clock = Clock.systemUTC(),
    private val scheduler: AndroidExactAlarmScheduler = AndroidExactAlarmScheduler(context, clock),
) {
    /**
     * [onScheduleSettled] is called once this run has finished with Android's alarm: the next one
     * is registered, there is none to register, or registering was refused for want of the exact
     * alarm permission. The Wear snapshot and the backup are written after it. It must not throw.
     */
    suspend fun reconcile(onScheduleSettled: () -> Unit = {}): ReconcileResult {
        WakeConfirmationController(context, clock).restorePending()
        return AlarmSyncMutationGate.withLock {
            reconcileLocked(onScheduleSettled)
        }
    }

    /**
     * Keeps skips and moves through edits that leave their ring in the schedule (see
     * [OneOffCarryForward]). Runs before stale adjustments are pruned and stale active rings are
     * cancelled, which would otherwise drop them.
     */
    private suspend fun carryForwardOneOffChanges(
        alarmsById: Map<String, AlarmDefinition>,
        now: Instant,
    ) {
        val occurrenceDao = database.occurrenceDao()
        val adjustmentDao = database.occurrenceAdjustmentDao()
        database.withTransaction {
            occurrenceDao.getAllActive().map(OccurrenceEntityMapper::toDomain).forEach { occurrence ->
                val alarm = alarmsById[occurrence.alarmId] ?: return@forEach
                OneOffCarryForward.adjustmentFromStaleOccurrence(alarm, occurrence, now)?.let { adjustment ->
                    adjustmentDao.upsert(adjustment)
                    android.util.Log.d(
                        "RingwiseWidget",
                        "carried move alarm=${alarm.id} ${occurrence.alarmRevision}->${alarm.revision} " +
                            "at=${occurrence.scheduledAt} to=${occurrence.adjustedAt}",
                    )
                }
            }
            occurrenceDao.getSkipped().map(OccurrenceEntityMapper::toDomain).forEach { skipped ->
                // Skips of a turned-off alarm wait until it is back on, then get carried or retired.
                val alarm = alarmsById[skipped.alarmId] ?: return@forEach
                val outcome = OneOffCarryForward.resolveSkip(alarm, skipped, now)
                if (outcome == OneOffCarryForward.SkipOutcome.Keep) return@forEach
                // A ring the current revision already holds wins. The old skip is deleted either
                // way, so neither Undo-then-edit nor changing the time away and back revives it.
                if (outcome is OneOffCarryForward.SkipOutcome.Carry &&
                    occurrenceDao.getById(outcome.skip.id) == null
                ) {
                    occurrenceDao.upsert(OccurrenceEntityMapper.toEntity(outcome.skip))
                }
                occurrenceDao.deleteById(skipped.id)
                if (outcome is OneOffCarryForward.SkipOutcome.Retire) {
                    RingChangeLog.recordRetired(database, alarm.id, skipped.scheduledAt, alarm.revision,
                        InstallIdentity(context).id(), now)
                }
                android.util.Log.d(
                    "RingwiseWidget",
                    (if (outcome is OneOffCarryForward.SkipOutcome.Carry) "carried" else "retired") +
                        " skip alarm=${alarm.id} ${skipped.alarmRevision}->${alarm.revision} at=${skipped.scheduledAt}",
                )
            }
        }
    }

    /**
     * The watch rings from its own copy of the schedule when the phone is out of reach, so a copy
     * that did not go out is retried on its own (the phone's alarm is already right by now). A copy
     * that did go out makes any pending retry needless.
     */
    private suspend fun publishToWear(ringingEnabledOnPhone: Boolean) {
        // The web remote control's copy follows every change too (debounced; ring-off phones skip it).
        com.rohitvarma.ringwise.mobile.remote.RemoteControl.requestPublish(context, "change")
        // The watch's copy of the questions still waiting ("Have you done it?", missed alarms).
        // Not awaited: this runs inside the lock every alarm change and every ring takes.
        WearPendingCheckPublisher(context, database).request()
        if (WearOfflineSchedulePublisher(context, database, clock).publishCurrentSnapshot(ringingEnabledOnPhone)) {
            WearScheduleRetry.clear(context)
        } else {
            WearScheduleRetry.startCycle(context)
        }
    }

    private suspend fun reconcileLocked(onScheduleSettled: () -> Unit): ReconcileResult {
        var phaseStart = android.os.SystemClock.elapsedRealtime()
        val phaseLog = StringBuilder()
        fun phase(label: String) {
            val mark = android.os.SystemClock.elapsedRealtime()
            phaseLog.append(label).append('=').append(mark - phaseStart).append("ms ")
            phaseStart = mark
        }
        scheduler.cancel()
        phase("cancel")
        val now = clock.instant()
        val ringingTimeout = RingingTimeoutPreferences(context).load()
        val missedAlarmGracePeriod = ringingTimeout.duration
        val syncDao = database.syncDao()
        syncDao.bindInstallation(InstallIdentity(context).id())
        if (!syncDao.isRingEnabledOnThisDevice()) {
            AlarmNotifications.cancelUpcoming(context)
            // Refresh widgets first: the Wear snapshot and the backup are independent side effects
            // that used to sit in front of this, delaying every visible widget update by ~460ms.
            phase("load")
            onScheduleSettled()
            RingwiseWidgetUpdater.updateAllWidgets(context, afterReschedule = true)
            phase("widgets")
            publishToWear(ringingEnabledOnPhone = false)
            phase("wear")
            AutomaticAlarmBackup.writeSafely(context)
            phase("backup")
            android.util.Log.d("RingwiseWidget", "reconcile(ring-off): $phaseLog")
            return ReconcileResult.RINGING_DISABLED_ON_DEVICE
        }
        val enabledAlarms = database.alarmDao().getEnabled().map(AlarmEntityMapper::toDomain)
        val alarmsById = enabledAlarms.associateBy { it.id }
        val occurrenceDao = database.occurrenceDao()
        val occurrenceAdjustmentDao = database.occurrenceAdjustmentDao()
        occurrenceAdjustmentDao.deleteExpired(
            now.minus(EXPIRED_OCCURRENCE_ADJUSTMENT_RETENTION).toEpochMilli(),
        )
        carryForwardOneOffChanges(alarmsById, now)
        val adjustmentEntities = occurrenceAdjustmentDao.getAll()
        val validAdjustments = buildList {
            adjustmentEntities.forEach { adjustment ->
                val carried = alarmsById[adjustment.alarmId]?.let { alarm ->
                    OneOffCarryForward.carryAdjustment(alarm, adjustment, now)
                }
                when {
                    carried == null -> {
                        occurrenceAdjustmentDao.deleteById(adjustment.id)
                        // Its ring left the schedule (not a turned-off or deleted alarm).
                        alarmsById[adjustment.alarmId]?.let { alarm ->
                            RingChangeLog.recordRetired(database, alarm.id,
                                Instant.ofEpochMilli(adjustment.scheduledAtEpochMilli), alarm.revision,
                                InstallIdentity(context).id(), now)
                        }
                    }
                    carried != adjustment -> {
                        occurrenceAdjustmentDao.upsert(carried)
                        add(carried)
                        android.util.Log.d(
                            "RingwiseWidget",
                            "carried move alarm=${carried.alarmId} ${adjustment.alarmRevision}->${carried.alarmRevision} " +
                                "at=${Instant.ofEpochMilli(carried.scheduledAtEpochMilli)}",
                        )
                    }
                    else -> add(adjustment)
                }
            }
        }

        occurrenceDao.getCancelledSnoozesAfter(now.toEpochMilli())
            .map(OccurrenceEntityMapper::toDomain)
            .filter { occurrence ->
                alarmsById[occurrence.alarmId]?.revision == occurrence.alarmRevision
            }
            .forEach { occurrence ->
                occurrenceDao.updateStateAndAdjustment(
                    occurrenceId = occurrence.id,
                    state = OccurrenceState.SNOOZED.name,
                    adjustedAtEpochMilli = occurrence.adjustedAt?.toEpochMilli(),
                    updatedAtEpochMilli = now.toEpochMilli(),
                )
            }

        val usableActive = mutableListOf<AlarmOccurrence>()
        var stoppedStaleRinging = false
        occurrenceDao.getAllActive()
            .map(OccurrenceEntityMapper::toDomain)
            .forEach { occurrence ->
                val alarm = alarmsById[occurrence.alarmId]
                val isCurrent = alarm != null && occurrence.alarmRevision == alarm.revision
                val timeoutAnchor = if (occurrence.state == OccurrenceState.RINGING) {
                    occurrence.updatedAt
                } else {
                    occurrence.effectiveAt
                }
                val overdueBy = Duration.between(timeoutAnchor, now)
                if (
                    isCurrent &&
                    (
                        occurrence.state == OccurrenceState.QUEUED ||
                            overdueBy < missedAlarmGracePeriod
                    )
                ) {
                    usableActive += occurrence
                } else {
                    val terminalState = if (isCurrent && occurrence.effectiveAt < now) {
                        OccurrenceState.MISSED_UNRESOLVED
                    } else {
                        OccurrenceState.CANCELLED
                    }
                    database.withTransaction {
                        val changed = occurrenceDao.updateStateAndAdjustmentIfCurrent(
                            occurrenceId = occurrence.id,
                            expectedUpdatedAtEpochMilli = occurrence.updatedAt.toEpochMilli(),
                            state = terminalState.name,
                            adjustedAtEpochMilli = occurrence.adjustedAt?.toEpochMilli(),
                            updatedAtEpochMilli = now.toEpochMilli(),
                        )
                        if (changed > 0 && terminalState == OccurrenceState.MISSED_UNRESOLVED) {
                            stoppedStaleRinging = stoppedStaleRinging ||
                                occurrence.state == OccurrenceState.RINGING
                            AlarmRuntime.reliabilityHistory(context).record(
                                occurrence = occurrence.copy(
                                    state = terminalState,
                                    updatedAt = now,
                                ),
                                type = ReliabilityEventType.MISSED,
                                eventAt = now,
                                source = ReliabilityEventSource.ANDROID,
                                detail = if (occurrence.state == OccurrenceState.RINGING) {
                                    "No dismiss or snooze was recorded within " +
                                        "${ringingTimeout.minutes} minutes"
                                } else {
                                    "No exact-alarm delivery was recorded within " +
                                        "${ringingTimeout.minutes} minutes"
                                },
                            )
                        }
                    }
                }
            }

        if (stoppedStaleRinging) {
            context.stopService(android.content.Intent(context, AlarmRingingService::class.java))
            AlarmNotifications.cancelRinging(context)
        }
        val missedFollowUpController = MissedAlarmFollowUpController(context, clock)
        occurrenceDao.getMissed()
            .map(OccurrenceEntityMapper::toDomain)
            .forEach { occurrence ->
                MissedAlarmCheckScheduler(context).cancel(occurrence.id)
                missedFollowUpController.showFollowUp(occurrence)
            }

        val skippedOccurrences = occurrenceDao.getSkipped()
            .map(OccurrenceEntityMapper::toDomain)
            .filter { occurrence ->
                alarmsById[occurrence.alarmId]?.revision == occurrence.alarmRevision
            }

        val plannedCohort = planCompetingOccurrences(
            alarms = enabledAlarms,
            active = usableActive,
            skipped = skippedOccurrences,
            adjustments = validAdjustments,
            after = now,
        )
        val earliestActive = usableActive.minWithOrNull(
            compareBy<AlarmOccurrence>({ it.effectiveAt }, { it.alarmId }, { it.id }),
        )
        val shouldPreparePlannedCohort = plannedCohort.firstOrNull()?.let { planned ->
            earliestActive == null || !planned.effectiveAt.isAfter(earliestActive.effectiveAt)
        } == true
        val preparedCohort = mutableListOf<AlarmOccurrence>()
        var rotationAdvanced = false
        if (shouldPreparePlannedCohort) {
            database.withTransaction {
                plannedCohort.forEach { plannedOccurrence ->
                    val alarm = requireNotNull(alarmsById[plannedOccurrence.alarmId])
                    var preparedOccurrence = plannedOccurrence
                    if (alarm.rotationPlan?.advanceMode == RotationAdvanceMode.EACH_OCCURRENCE) {
                        val advanced = database.alarmDao().advanceRotationPositionLocal(
                            alarmId = alarm.id,
                            expectedRevision = alarm.revision,
                            deviceId = InstallIdentity(context).id(),
                            commandId = UUID.randomUUID().toString(),
                            changedAtEpochMilli = now.toEpochMilli(),
                        )
                        check(advanced) {
                            "Alarm changed while its rotating occurrence was being prepared"
                        }
                        rotationAdvanced = true
                        val nextRevision = alarm.revision + 1
                        preparedOccurrence = plannedOccurrence.copy(
                            id = OccurrencePlanner.stableId(
                                alarmId = alarm.id,
                                alarmRevision = nextRevision,
                                trigger = plannedOccurrence.scheduledAt,
                            ),
                            alarmRevision = nextRevision,
                        )
                    }
                    occurrenceDao.upsert(OccurrenceEntityMapper.toEntity(preparedOccurrence))
                    occurrenceAdjustmentDao.delete(
                        alarmId = preparedOccurrence.alarmId,
                        scheduledAtEpochMilli = preparedOccurrence.scheduledAt.toEpochMilli(),
                    )
                    preparedCohort += preparedOccurrence
                }
            }
            if (rotationAdvanced) {
                AutomaticSyncScheduler.enqueueNow(context)
            }
        }

        val normalizedCandidates = normalizeSameTimeQueue(
            occurrences = (usableActive + preparedCohort).distinctBy(AlarmOccurrence::id),
            now = now,
        )
        val changedCandidates = normalizedCandidates.filter { normalized ->
            (usableActive + preparedCohort).firstOrNull { it.id == normalized.id } != normalized
        }
        if (changedCandidates.isNotEmpty()) {
            database.withTransaction {
                changedCandidates.forEach { occurrence ->
                    occurrenceDao.upsert(OccurrenceEntityMapper.toEntity(occurrence))
                }
            }
        }

        val nextOccurrence = chooseNextOccurrence(normalizedCandidates, planned = null)
            ?: run {
                AlarmNotifications.cancelUpcoming(context)
                phase("load")
                onScheduleSettled()
                // Widgets first, so the side effects below cannot delay visible feedback.
                RingwiseWidgetUpdater.updateAllWidgets(context, afterReschedule = true)
                phase("widgets")
                publishToWear(ringingEnabledOnPhone = true)
                phase("wear")
                AutomaticAlarmBackup.writeSafely(context)
                phase("backup")
                android.util.Log.d("RingwiseWidget", "reconcile(empty): $phaseLog")
                return ReconcileResult.NOTHING_SCHEDULED
            }
        phase("load")

        val nextAlarm = requireNotNull(alarmsById[nextOccurrence.alarmId])
        val scheduled = scheduler.schedule(nextOccurrence)
        if (scheduled) {
            AlarmNotifications.showUpcoming(context, nextOccurrence, nextAlarm)
            val sameTimeQueue = normalizedCandidates
                .filter { it.effectiveAt == nextOccurrence.effectiveAt }
                .distinctBy(AlarmOccurrence::id)
                .sortedWith(
                    compareBy<AlarmOccurrence>(
                        { if (it.id == nextOccurrence.id) 0 else 1 },
                        { it.alarmId },
                        { it.id },
                    ),
                )
            sameTimeQueue.forEachIndexed { index, occurrence ->
                val alarm = requireNotNull(alarmsById[occurrence.alarmId])
                val detail = if (sameTimeQueue.size == 1) {
                    "Exact alarm registered with Android"
                } else if (occurrence.id == nextOccurrence.id) {
                    "Exact alarm registered with Android · same-time queue 1 of " +
                        sameTimeQueue.size
                } else {
                    "Same-time queue ${index + 1} of ${sameTimeQueue.size} prepared; " +
                        "will ring after earlier alarm(s) are handled"
                }
                AlarmRuntime.reliabilityHistory(context).record(
                    occurrence = occurrence,
                    type = ReliabilityEventType.SCHEDULED,
                    eventAt = now,
                    source = ReliabilityEventSource.ANDROID,
                    detail = detail,
                    eventKey = occurrence.effectiveAt.toEpochMilli().toString(),
                    alarmLabel = alarm.label,
                )
            }
        }
        phase("schedule")
        onScheduleSettled()
        // Kick the widget refresh off before the two independent side effects so the card repaints
        // as soon as the schedule is settled instead of waiting on Wear and the backup file.
        RingwiseWidgetUpdater.updateAllWidgets(context, afterReschedule = true)
        phase("widgets")
        publishToWear(ringingEnabledOnPhone = true)
        phase("wear")
        AutomaticAlarmBackup.writeSafely(context)
        phase("backup")
        android.util.Log.d("RingwiseWidget", "reconcile: $phaseLog")
        return if (scheduled) ReconcileResult.SCHEDULED else ReconcileResult.PERMISSION_REQUIRED
    }
}

enum class ReconcileResult {
    SCHEDULED,
    NOTHING_SCHEDULED,
    PERMISSION_REQUIRED,
    RINGING_DISABLED_ON_DEVICE,
}

internal fun planCompetingOccurrence(
    alarms: List<AlarmDefinition>,
    active: List<AlarmOccurrence>,
    after: Instant,
    skipped: List<AlarmOccurrence> = emptyList(),
    adjustments: List<OccurrenceAdjustmentEntity> = emptyList(),
): AlarmOccurrence? = planCompetingOccurrences(
    alarms = alarms,
    active = active,
    after = after,
    skipped = skipped,
    adjustments = adjustments,
).firstOrNull()

internal fun planCompetingOccurrences(
    alarms: List<AlarmDefinition>,
    active: List<AlarmOccurrence>,
    after: Instant,
    skipped: List<AlarmOccurrence> = emptyList(),
    adjustments: List<OccurrenceAdjustmentEntity> = emptyList(),
): List<AlarmOccurrence> {
    val ordered = alarms.asSequence()
        .mapNotNull { alarm ->
            nextOccurrenceForAlarm(
                alarm = alarm,
                after = after,
                skippedOccurrences = skipped,
                activeOccurrences = active,
                adjustments = adjustments,
                includeActive = false,
            )
        }
        .sortedWith(compareBy<AlarmOccurrence>({ it.effectiveAt }, { it.alarmId }, { it.id }))
        .toList()
    val earliest = ordered.firstOrNull()?.effectiveAt ?: return emptyList()
    return ordered.takeWhile { it.effectiveAt == earliest }
}

internal fun planCompetingOccurrence(
    alarms: List<AlarmDefinition>,
    active: AlarmOccurrence?,
    after: Instant,
): AlarmOccurrence? = planCompetingOccurrence(
    alarms = alarms,
    active = listOfNotNull(active),
    after = after,
)

internal fun chooseNextOccurrence(
    active: List<AlarmOccurrence>,
    planned: AlarmOccurrence?,
): AlarmOccurrence? = (active.asSequence() + listOfNotNull(planned).asSequence())
    .minWithOrNull(
        compareBy<AlarmOccurrence>(
            { it.effectiveAt },
            { if (it.state == OccurrenceState.RINGING) 0 else 1 },
            { it.alarmId },
            { it.id },
        ),
    )

internal fun normalizeSameTimeQueue(
    occurrences: List<AlarmOccurrence>,
    now: Instant,
): List<AlarmOccurrence> {
    val next = chooseNextOccurrence(occurrences, planned = null) ?: return emptyList()
    val cohort = occurrences.filter { it.effectiveAt == next.effectiveAt }
    if (cohort.isEmpty()) return occurrences
    val cohortIds = cohort.mapTo(mutableSetOf(), AlarmOccurrence::id)
    if (next.state == OccurrenceState.RINGING) {
        return occurrences.map { occurrence ->
            if (
                occurrence.id !in cohortIds ||
                occurrence.id == next.id ||
                occurrence.state == OccurrenceState.QUEUED
            ) {
                occurrence
            } else {
                occurrence.copy(
                    state = OccurrenceState.QUEUED,
                    updatedAt = maxOf(now, occurrence.updatedAt),
                )
            }
        }
    }
    val head = chooseNextOccurrence(cohort, planned = null) ?: return occurrences
    val promotedAt = now.plusSeconds(1).takeIf {
        head.state == OccurrenceState.QUEUED && !head.effectiveAt.isAfter(now)
    }
    return occurrences.map { occurrence ->
        if (occurrence.id !in cohortIds) return@map occurrence
        val desiredState = if (occurrence.id == head.id) {
            if (occurrence.state == OccurrenceState.SNOOZED) {
                OccurrenceState.SNOOZED
            } else {
                OccurrenceState.SCHEDULED
            }
        } else {
            OccurrenceState.QUEUED
        }
        val desiredAdjustedAt = promotedAt ?: occurrence.adjustedAt
        if (occurrence.state == desiredState && occurrence.adjustedAt == desiredAdjustedAt) {
            occurrence
        } else {
            occurrence.copy(
                state = desiredState,
                adjustedAt = desiredAdjustedAt,
                updatedAt = maxOf(now, occurrence.updatedAt),
            )
        }
    }
}
