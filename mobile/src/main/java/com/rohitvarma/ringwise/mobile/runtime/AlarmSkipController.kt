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
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.data.RingChangeEntity
import com.rohitvarma.ringwise.mobile.sync.AlarmSyncMutationGate
import com.rohitvarma.ringwise.mobile.sync.RingChangeLog
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncScheduler
import java.time.Clock
import java.time.Instant
import java.util.UUID

class AlarmSkipController(
    context: Context,
    private val database: AlarmDatabase,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val applicationContext = context.applicationContext

    suspend fun skipNext(alarmId: String): AlarmOccurrence? = skip(
        alarmId = alarmId,
        requestedScheduledAt = null,
        historyDetail = "Next occurrence skipped from alarm list",
    )

    /** Skips the exact occurrence selected in the upcoming queue, not merely this alarm's next row. */
    /**
     * [reconcile] false lets a caller show the committed skip first and reconcile right after;
     * it must then call [AlarmReconciler.reconcile] itself.
     */
    suspend fun skipOccurrence(
        alarmId: String,
        scheduledAt: Instant,
        expectedRevision: Long? = null,
        reconcile: Boolean = true,
        source: ReliabilityEventSource = ReliabilityEventSource.APP,
    ): AlarmOccurrence? = skip(
        alarmId = alarmId,
        requestedScheduledAt = scheduledAt,
        historyDetail = "Occurrence skipped from upcoming queue",
        expectedRevision = expectedRevision,
        reconcile = reconcile,
        source = source,
    )

    private suspend fun skip(
        alarmId: String,
        requestedScheduledAt: Instant?,
        historyDetail: String,
        expectedRevision: Long? = null,
        reconcile: Boolean = true,
        source: ReliabilityEventSource = ReliabilityEventSource.APP,
    ): AlarmOccurrence? {
        val now = clock.instant()
        val result = AlarmSyncMutationGate.withLock { database.withTransaction {
            val alarm = database.alarmDao().getById(alarmId)
                ?.let(AlarmEntityMapper::toDomain)
                ?.takeIf { it.enabled }
                ?: return@withTransaction SkipResult(null, false)
            if (expectedRevision != null && alarm.revision != expectedRevision) {
                return@withTransaction SkipResult(null, false)
            }
            val occurrenceDao = database.occurrenceDao()
            if (expectedRevision != null && requestedScheduledAt != null) {
                val stored = occurrenceDao.getById(
                    OccurrencePlanner.stableId(alarm.id, expectedRevision, requestedScheduledAt),
                )
                if (stored != null && stored.state !in setOf("SCHEDULED", "QUEUED", "SNOOZED")) {
                    return@withTransaction SkipResult(null, false)
                }
            }
            val active = occurrenceDao.getAllActive()
                .asSequence()
                .map(OccurrenceEntityMapper::toDomain)
                .firstOrNull {
                    it.alarmId == alarm.id &&
                        it.alarmRevision == alarm.revision &&
                        (requestedScheduledAt == null || it.scheduledAt == requestedScheduledAt)
                }
            if (expectedRevision != null && active != null &&
                (active.state == OccurrenceState.RINGING || active.effectiveAt <= now)
            ) return@withTransaction SkipResult(null, false)
            val skippedIds = occurrenceDao.getSkipped()
                .asSequence()
                .map(OccurrenceEntityMapper::toDomain)
                .filter {
                    it.alarmId == alarm.id && it.alarmRevision == alarm.revision
                }
                .mapTo(mutableSetOf(), AlarmOccurrence::id)
            val occurrence = active ?: if (requestedScheduledAt == null) {
                OccurrencePlanner.nextExcluding(
                    alarm = alarm,
                    after = now,
                    excludedOccurrenceIds = skippedIds,
                    createdAt = now,
                )
            } else {
                val adjustment = database.occurrenceAdjustmentDao()
                    .get(alarm.id, requestedScheduledAt.toEpochMilli())
                    ?.takeIf { it.scheduleFingerprint == scheduleFingerprint(alarm) }
                planExactOccurrenceToSkip(
                    alarm = alarm,
                    scheduledAt = requestedScheduledAt,
                    now = now,
                    skippedIds = skippedIds,
                    adjustedAt = adjustment?.adjustedAtEpochMilli?.let(Instant::ofEpochMilli),
                )
            } ?: return@withTransaction SkipResult(null, false)

            if (
                active == null &&
                requestedScheduledAt != null &&
                alarm.rotationPlan?.advanceMode == RotationAdvanceMode.EACH_OCCURRENCE
            ) {
                val next = OccurrencePlanner.nextExcluding(
                    alarm = alarm,
                    after = now,
                    excludedOccurrenceIds = skippedIds,
                    createdAt = now,
                )
                if (next?.scheduledAt != requestedScheduledAt) {
                    return@withTransaction SkipResult(null, false)
                }
            }

            var storedOccurrence = occurrence
            var rotationAdvanced = false
            if (active != null) {
                occurrenceDao.updateStateAndAdjustment(
                    occurrenceId = occurrence.id,
                    state = OccurrenceState.SKIPPED.name,
                    adjustedAtEpochMilli = occurrence.adjustedAt?.toEpochMilli(),
                    updatedAtEpochMilli = now.toEpochMilli(),
                )
            } else {
                if (alarm.rotationPlan?.advanceMode == RotationAdvanceMode.EACH_OCCURRENCE) {
                    rotationAdvanced = database.alarmDao().advanceRotationPositionLocal(
                        alarmId = alarm.id,
                        expectedRevision = alarm.revision,
                        deviceId = InstallIdentity(applicationContext).id(),
                        commandId = UUID.randomUUID().toString(),
                        changedAtEpochMilli = now.toEpochMilli(),
                    )
                    check(rotationAdvanced) {
                        "Alarm changed while its skipped rotating occurrence was being prepared"
                    }
                    val nextRevision = alarm.revision + 1
                    storedOccurrence = storedOccurrence.copy(
                        id = OccurrencePlanner.stableId(
                            alarmId = alarm.id,
                            alarmRevision = nextRevision,
                            trigger = storedOccurrence.scheduledAt,
                        ),
                        alarmRevision = nextRevision,
                    )
                }
                occurrenceDao.upsert(
                    OccurrenceEntityMapper.toEntity(
                        storedOccurrence.copy(
                            state = OccurrenceState.SKIPPED,
                            updatedAt = now,
                        ),
                    ),
                )
                database.occurrenceAdjustmentDao().delete(
                    alarmId = storedOccurrence.alarmId,
                    scheduledAtEpochMilli = storedOccurrence.scheduledAt.toEpochMilli(),
                )
            }
            RingChangeLog.record(
                database = database,
                alarmId = storedOccurrence.alarmId,
                scheduledAt = storedOccurrence.scheduledAt,
                kind = RingChangeEntity.SKIP,
                effectiveAt = storedOccurrence.adjustedAt,
                alarmRevision = storedOccurrence.alarmRevision,
                deviceId = InstallIdentity(applicationContext).id(),
                now = now,
            )
            SkipResult(
                occurrence = storedOccurrence.copy(
                    state = OccurrenceState.SKIPPED,
                    updatedAt = now,
                ),
                rotationAdvanced = rotationAdvanced,
            )
        } }
        val skipped = result.occurrence
        if (skipped != null) {
            AlarmRuntime.reliabilityHistory(applicationContext).record(
                occurrence = skipped,
                type = ReliabilityEventType.SKIPPED,
                eventAt = now,
                source = source,
                detail = historyDetail,
                eventKey = now.toEpochMilli().toString(),
            )
            // Tells the other phones (and sends a rotation's advance).
            AutomaticSyncScheduler.enqueueNow(applicationContext)
            AlarmNotifications.cancelUpcoming(applicationContext)
            if (reconcile) AlarmRuntime.reconciler(applicationContext, clock).reconcile()
        }
        return skipped
    }

    suspend fun undoNextSkip(alarmId: String): AlarmOccurrence? = undoSkip(alarmId)

    suspend fun undoSkipOccurrence(
        alarmId: String,
        scheduledAt: Instant,
        expectedRevision: Long,
        reconcile: Boolean = true,
        source: ReliabilityEventSource = ReliabilityEventSource.APP,
    ): AlarmOccurrence? = undoSkip(alarmId, scheduledAt, expectedRevision, reconcile, source)

    private suspend fun undoSkip(
        alarmId: String,
        scheduledAt: Instant? = null,
        expectedRevision: Long? = null,
        reconcile: Boolean = true,
        source: ReliabilityEventSource = ReliabilityEventSource.APP,
    ): AlarmOccurrence? {
        val now = clock.instant()
        val restored = AlarmSyncMutationGate.withLock { database.withTransaction {
            val alarm = database.alarmDao().getById(alarmId)
                ?.let(AlarmEntityMapper::toDomain)
                ?: return@withTransaction null
            if (expectedRevision != null && alarm.revision != expectedRevision) return@withTransaction null
            val occurrenceDao = database.occurrenceDao()
            val skipped = OccurrencePlanner.nextRestorableSkip(
                alarm = alarm,
                occurrences = occurrenceDao.getSkipped().map(OccurrenceEntityMapper::toDomain)
                    .filter { scheduledAt == null || it.scheduledAt == scheduledAt },
                after = now,
            ) ?: return@withTransaction null
            val updated = occurrenceDao.updateStateAndAdjustment(
                occurrenceId = skipped.id,
                state = OccurrenceState.SCHEDULED.name,
                adjustedAtEpochMilli = skipped.adjustedAt?.toEpochMilli(),
                updatedAtEpochMilli = now.toEpochMilli(),
            )
            if (updated > 0) {
                RingChangeLog.recordMove(
                    database = database,
                    alarmId = skipped.alarmId,
                    scheduledAt = skipped.scheduledAt,
                    effectiveAt = skipped.adjustedAt,
                    alarmRevision = skipped.alarmRevision,
                    deviceId = InstallIdentity(applicationContext).id(),
                    now = now,
                )
            }
            skipped
                .takeIf { updated > 0 }
                ?.copy(state = OccurrenceState.SCHEDULED, updatedAt = now)
        } }
        if (restored != null) {
            AlarmRuntime.reliabilityHistory(applicationContext).record(
                occurrence = restored,
                type = ReliabilityEventType.RESTORED,
                eventAt = now,
                source = source,
                detail = "Skipped occurrence restored",
                eventKey = now.toEpochMilli().toString(),
            )
            AutomaticSyncScheduler.enqueueNow(applicationContext)
            AlarmNotifications.cancelUpcoming(applicationContext)
            if (reconcile) AlarmRuntime.reconciler(applicationContext, clock).reconcile()
        }
        return restored
    }

    private data class SkipResult(
        val occurrence: AlarmOccurrence?,
        val rotationAdvanced: Boolean,
    )
}

internal fun planExactOccurrenceToSkip(
    alarm: AlarmDefinition,
    scheduledAt: Instant,
    now: Instant,
    skippedIds: Set<String>,
    adjustedAt: Instant?,
): AlarmOccurrence? = OccurrencePlanner.next(
    alarms = listOf(alarm),
    after = scheduledAt.minusNanos(1),
    createdAt = now,
)
    ?.takeIf { it.scheduledAt == scheduledAt && it.id !in skippedIds }
    ?.copy(adjustedAt = adjustedAt)
    ?.takeIf { it.effectiveAt > now }
