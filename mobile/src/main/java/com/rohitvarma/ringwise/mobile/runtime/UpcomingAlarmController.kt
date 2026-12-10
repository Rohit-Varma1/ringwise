package com.rohitvarma.ringwise.mobile.runtime

import android.content.Context
import androidx.room.withTransaction
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.CheckedDelete
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.data.toOccurrence
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.sync.AlarmSyncMutationGate
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncScheduler
import com.rohitvarma.ringwise.mobile.sync.RingChangeLog
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksRefreshScheduler
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksAlarmLinker
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksAuthorization
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksAuthorizationController
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksPreferences
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksRestGateway
import java.time.Clock
import java.time.Duration
import java.time.Instant

data class UpcomingAlarmRow(
    val alarm: AlarmDefinition,
    val occurrence: AlarmOccurrence,
)

data class UpcomingAdjustmentResult(
    val changed: Boolean,
    val message: String,
    val effectiveAtEpochMilli: Long? = null,
)

internal data class OccurrenceAdjustmentKey(
    val alarmId: String,
    val scheduledAtEpochMilli: Long,
)

class UpcomingAlarmController(
    context: Context,
    private val database: AlarmDatabase,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val applicationContext = context.applicationContext

    suspend fun load(limit: Int = DEFAULT_QUEUE_SIZE): List<UpcomingAlarmRow> {
        val now = clock.instant()
        val alarms = database.alarmDao().getEnabled().map(AlarmEntityMapper::toDomain)
        val active = database.occurrenceDao().getAllActive().map(OccurrenceEntityMapper::toDomain)
        val skipped = database.occurrenceDao().getSkipped().map(OccurrenceEntityMapper::toDomain)
        val adjustmentDao = database.occurrenceAdjustmentDao()
        adjustmentDao.deleteExpired(now.minus(EXPIRED_ADJUSTMENT_GRACE).toEpochMilli())
        val adjustments = adjustmentDao.getAll()
        return planUpcomingAlarmQueue(
            alarms = alarms,
            active = active,
            skipped = skipped,
            adjustments = adjustments,
            after = now,
            limit = limit,
        )
    }

    suspend fun adjust(
        alarmId: String,
        scheduledAtEpochMilli: Long,
        deltaMinutes: Int,
        expectedRevision: Long? = null,
        /** When set, the move applies only while the alarm still rings at this time (a widget Undo). */
        expectedCurrentEpochMilli: Long? = null,
        source: ReliabilityEventSource = ReliabilityEventSource.APP,
        /**
         * False when the caller reschedules itself once its result is on screen (the widget does,
         * so a move shows without waiting on the Wear snapshot and the backup).
         */
        reconcile: Boolean = true,
    ): UpcomingAdjustmentResult {
        if (deltaMinutes == 0) return UpcomingAdjustmentResult(false, "Choose a time change.")
        val now = clock.instant()
        var historyOccurrence: AlarmOccurrence? = null
        var historyAlarmLabel: String? = null
        var historyType = ReliabilityEventType.ADJUSTED
        val startedAt = android.os.SystemClock.elapsedRealtime()
        var lockedAt = startedAt
        val result = AlarmSyncMutationGate.withLock {
            lockedAt = android.os.SystemClock.elapsedRealtime()
            database.withTransaction {
                val alarm = database.alarmDao().getById(alarmId)
                    ?.let(AlarmEntityMapper::toDomain)
                    ?.takeIf(AlarmDefinition::enabled)
                    ?: return@withTransaction UpcomingAdjustmentResult(
                        false,
                        "That alarm is no longer active.",
                    )
                val scheduledAt = Instant.ofEpochMilli(scheduledAtEpochMilli)
                val active = database.occurrenceDao().getAllActive()
                    .asSequence()
                    .map(OccurrenceEntityMapper::toDomain)
                    .firstOrNull { occurrence ->
                        occurrence.alarmId == alarmId &&
                            occurrence.alarmRevision == alarm.revision &&
                            occurrence.scheduledAt == scheduledAt &&
                        occurrence.state in ADJUSTABLE_OCCURRENCE_STATES
                    }
                val adjustmentDao = database.occurrenceAdjustmentDao()
                val stored = adjustmentDao.get(alarmId, scheduledAtEpochMilli)
                    ?.takeIf { it.scheduleFingerprint == scheduleFingerprint(alarm) }
                val currentTime = active?.effectiveAt
                    ?: stored?.adjustedAtEpochMilli?.let(Instant::ofEpochMilli)
                    ?: scheduledAt
                if (expectedRevision != null) {
                    val occurrence = database.occurrenceDao().getById(
                        OccurrencePlanner.stableId(alarmId, expectedRevision, scheduledAt),
                    )?.let(OccurrenceEntityMapper::toDomain)
                    if (!widgetOccurrenceCanAdjust(alarm, expectedRevision, scheduledAt, currentTime, occurrence, now)) {
                        return@withTransaction UpcomingAdjustmentResult(false, "That occurrence is no longer available.")
                    }
                }
                if (expectedCurrentEpochMilli != null && currentTime.toEpochMilli() != expectedCurrentEpochMilli) {
                    return@withTransaction UpcomingAdjustmentResult(false, "That alarm's time has changed since.")
                }
                val adjustedTime = currentTime.plusSeconds(deltaMinutes * 60L)
                if (adjustedTime <= now.plusSeconds(MINIMUM_LEAD_SECONDS)) {
                    return@withTransaction UpcomingAdjustmentResult(
                        false,
                        "That would move the alarm too close to now.",
                    )
                }
                val nextScheduled = NextOccurrenceCalculator.nextAfter(alarm.schedule, scheduledAt)
                if (nextScheduled != null && adjustedTime >= nextScheduled) {
                    return@withTransaction UpcomingAdjustmentResult(
                        false,
                        "That would cross this alarm's next occurrence.",
                    )
                }
                if (active != null) {
                    database.occurrenceDao().updateStateAndAdjustment(
                        occurrenceId = active.id,
                        state = OccurrenceState.SCHEDULED.name,
                        adjustedAtEpochMilli = adjustedTime
                            .takeUnless { it == scheduledAt }
                            ?.toEpochMilli(),
                        updatedAtEpochMilli = now.toEpochMilli(),
                    )
                    adjustmentDao.delete(alarmId, scheduledAtEpochMilli)
                } else if (adjustedTime == scheduledAt) {
                    adjustmentDao.delete(alarmId, scheduledAtEpochMilli)
                } else {
                    adjustmentDao.upsert(
                        OccurrenceAdjustmentEntity(
                            id = adjustmentId(alarmId, scheduledAtEpochMilli),
                            alarmId = alarmId,
                            alarmRevision = alarm.revision,
                            scheduleFingerprint = scheduleFingerprint(alarm),
                            scheduledAtEpochMilli = scheduledAtEpochMilli,
                            adjustedAtEpochMilli = adjustedTime.toEpochMilli(),
                            updatedAtEpochMilli = now.toEpochMilli(),
                        ),
                    )
                }
                historyOccurrence = active?.copy(
                    adjustedAt = adjustedTime.takeUnless { it == scheduledAt },
                    state = OccurrenceState.SCHEDULED,
                    updatedAt = now,
                ) ?: AlarmOccurrence(
                    id = OccurrencePlanner.stableId(alarm.id, alarm.revision, scheduledAt),
                    alarmId = alarm.id,
                    alarmRevision = alarm.revision,
                    scheduledAt = scheduledAt,
                    adjustedAt = adjustedTime.takeUnless { it == scheduledAt },
                    createdAt = now,
                    updatedAt = now,
                )
                RingChangeLog.recordMove(
                    database = database,
                    alarmId = alarmId,
                    scheduledAt = scheduledAt,
                    effectiveAt = adjustedTime,
                    alarmRevision = alarm.revision,
                    deviceId = InstallIdentity(applicationContext).id(),
                    now = now,
                )
                historyAlarmLabel = alarm.label
                historyType = if (adjustedTime == scheduledAt) {
                    ReliabilityEventType.RESTORED
                } else {
                    ReliabilityEventType.ADJUSTED
                }
                UpcomingAdjustmentResult(true, "Moved ${signedMinutes(deltaMinutes)}.", adjustedTime.toEpochMilli())
            }
        }
        val savedAt = android.os.SystemClock.elapsedRealtime()
        if (result.changed) {
            historyOccurrence?.let { occurrence ->
                AlarmRuntime.reliabilityHistory(applicationContext).record(
                    occurrence = occurrence,
                    type = historyType,
                    eventAt = now,
                    source = source,
                    detail = if (historyType == ReliabilityEventType.RESTORED) {
                        "Restored normal time"
                    } else {
                        "Moved ${signedMinutes(deltaMinutes)} from upcoming queue"
                    },
                    eventKey = now.toEpochMilli().toString(),
                    alarmLabel = historyAlarmLabel,
                )
            }
            AutomaticSyncScheduler.enqueueNow(applicationContext)
            android.util.Log.d("RingwiseWidget", "adjust: gate=${lockedAt - startedAt}ms " +
                "save=${savedAt - lockedAt}ms history=${android.os.SystemClock.elapsedRealtime() - savedAt}ms")
            if (reconcile) AlarmRuntime.reconciler(applicationContext, clock).reconcile()
        }
        return result
    }

    suspend fun restore(
        alarmId: String,
        scheduledAtEpochMilli: Long,
        source: ReliabilityEventSource = ReliabilityEventSource.APP,
    ): UpcomingAdjustmentResult {
        val now = clock.instant()
        var historyOccurrence: AlarmOccurrence? = null
        var historyAlarmLabel: String? = null
        val changed = AlarmSyncMutationGate.withLock {
            database.withTransaction {
                val alarm = database.alarmDao().getById(alarmId)
                    ?.let(AlarmEntityMapper::toDomain)
                val active = database.occurrenceDao().getAllActive()
                    .asSequence()
                    .map(OccurrenceEntityMapper::toDomain)
                    .firstOrNull {
                        it.alarmId == alarmId &&
                            it.scheduledAt.toEpochMilli() == scheduledAtEpochMilli &&
                            it.state in ADJUSTABLE_OCCURRENCE_STATES
                    }
                val activeChanged = active?.let {
                    database.occurrenceDao().updateStateAndAdjustment(
                        occurrenceId = it.id,
                        state = OccurrenceState.SCHEDULED.name,
                        adjustedAtEpochMilli = null,
                        updatedAtEpochMilli = now.toEpochMilli(),
                    )
                } ?: 0
                val adjustmentDao = database.occurrenceAdjustmentDao()
                val stored = adjustmentDao.get(alarmId, scheduledAtEpochMilli)
                val futureChanged = adjustmentDao.delete(alarmId, scheduledAtEpochMilli)
                if (activeChanged > 0 || futureChanged > 0) {
                    val scheduledAt = Instant.ofEpochMilli(scheduledAtEpochMilli)
                    historyOccurrence = active?.copy(adjustedAt = null, updatedAt = now)
                        ?: alarm?.let {
                            AlarmOccurrence(
                                id = OccurrencePlanner.stableId(it.id, it.revision, scheduledAt),
                                alarmId = it.id,
                                alarmRevision = it.revision,
                                scheduledAt = scheduledAt,
                                createdAt = now,
                                updatedAt = now,
                            )
                        }
                        ?: stored?.let {
                            AlarmOccurrence(
                                id = OccurrencePlanner.stableId(
                                    it.alarmId,
                                    it.alarmRevision,
                                    scheduledAt,
                                ),
                                alarmId = it.alarmId,
                                alarmRevision = it.alarmRevision,
                                scheduledAt = scheduledAt,
                                createdAt = now,
                                updatedAt = now,
                            )
                        }
                    historyAlarmLabel = alarm?.label
                    RingChangeLog.recordMove(
                        database = database,
                        alarmId = alarmId,
                        scheduledAt = scheduledAt,
                        effectiveAt = null,
                        alarmRevision = alarm?.revision ?: stored?.alarmRevision ?: active?.alarmRevision ?: 1L,
                        deviceId = InstallIdentity(applicationContext).id(),
                        now = now,
                    )
                }
                activeChanged > 0 || futureChanged > 0
            }
        }
        if (changed) {
            historyOccurrence?.let { occurrence ->
                AlarmRuntime.reliabilityHistory(applicationContext).record(
                    occurrence = occurrence,
                    type = ReliabilityEventType.RESTORED,
                    eventAt = now,
                    source = source,
                    detail = "Restored normal time from upcoming queue",
                    eventKey = now.toEpochMilli().toString(),
                    alarmLabel = historyAlarmLabel,
                )
            }
            AutomaticSyncScheduler.enqueueNow(applicationContext)
            AlarmRuntime.reconciler(applicationContext, clock).reconcile()
        }
        return UpcomingAdjustmentResult(
            changed = changed,
            message = if (changed) "Restored the normal time." else "Already at the normal time.",
        )
    }

    suspend fun skip(
        alarmId: String,
        scheduledAtEpochMilli: Long,
    ): UpcomingAdjustmentResult {
        val scheduledAt = Instant.ofEpochMilli(scheduledAtEpochMilli)
        val skipped = AlarmSkipController(applicationContext, database, clock)
            .skipOccurrence(alarmId, scheduledAt)
        if (skipped != null) {
            GoogleTasksRefreshScheduler.enqueue(applicationContext, alarmId, scheduledAt)
        }
        return UpcomingAdjustmentResult(
            changed = skipped != null,
            message = if (skipped != null) {
                "Skipped this occurrence. Undo is available on the alarm card."
            } else {
                "That occurrence is no longer available to skip."
            },
        )
    }

    /**
     * Deletes the whole alarm. With [expectedRevision] (the remote page), only while the alarm still
     * has that revision and is not ringing, checked in the same transaction as the delete.
     */
    suspend fun delete(alarmId: String, expectedRevision: Long? = null): UpcomingAdjustmentResult {
        val repository = AlarmRuntime.repository(applicationContext, clock)
        val alarm = repository.alarm(alarmId) ?: return UpcomingAdjustmentResult(
            changed = false,
            message = "That alarm was already deleted.",
        )
        val outcome = runCatching {
            if (expectedRevision == null) {
                repository.delete(alarmId)
                CheckedDelete.DELETED
            } else {
                repository.deleteIfCurrent(alarmId, expectedRevision)
            }
        }.getOrElse { error ->
            return UpcomingAdjustmentResult(
                changed = false,
                message = "Alarm could not be deleted: ${error.message ?: "Unknown error"}",
            )
        }
        when (outcome) {
            CheckedDelete.DELETED -> Unit
            CheckedDelete.GONE -> return UpcomingAdjustmentResult(false, "“${alarm.label}” was already deleted.")
            CheckedDelete.CHANGED -> return UpcomingAdjustmentResult(false,
                "“${alarm.label}” was changed on the phone since the page loaded, so it was not deleted.")
            CheckedDelete.RINGING -> return UpcomingAdjustmentResult(false,
                "“${alarm.label}” is ringing now. Dismiss it first, then delete it.")
        }
        // The alarm is gone from here on: a failure below must not be reported as "not deleted".
        return runCatching {
            AlarmRuntime.reconciler(applicationContext, clock).reconcile()
            val taskCleanupError = alarm.googleTaskLink?.let {
                runCatching {
                    val accountEmail = requireNotNull(
                        GoogleTasksPreferences(applicationContext).connectedAccountEmail(),
                    ) { "Google Tasks is not connected" }
                    when (
                        val authorization = GoogleTasksAuthorizationController().authorize(
                            context = applicationContext,
                            accountEmail = accountEmail,
                        )
                    ) {
                        is GoogleTasksAuthorization.Granted ->
                            GoogleTasksAlarmLinker(GoogleTasksRestGateway()).unlink(
                                alarm = alarm,
                                accessToken = authorization.accessToken,
                            )
                        is GoogleTasksAuthorization.ConsentRequired ->
                            error("Google Tasks permission needs to be reconnected")
                    }
                }.exceptionOrNull()
            }
            UpcomingAdjustmentResult(
                changed = true,
                message = if (taskCleanupError == null) {
                    "Deleted “${alarm.label}” permanently."
                } else {
                    "Alarm deleted, but its Google Task could not be cleaned up."
                },
            )
        }.getOrElse { error ->
            UpcomingAdjustmentResult(
                changed = true,
                message = "Deleted “${alarm.label}”, but its schedule could not be refreshed: " +
                    (error.message ?: "Unknown error"),
            )
        }
    }

    companion object {
        const val DEFAULT_QUEUE_SIZE = 5
        internal const val MINIMUM_LEAD_SECONDS = 30L
        private val EXPIRED_ADJUSTMENT_GRACE: Duration = Duration.ofMinutes(30)
    }
}

internal fun planUpcomingAlarmQueue(
    alarms: List<AlarmDefinition>,
    active: List<AlarmOccurrence>,
    skipped: List<AlarmOccurrence>,
    adjustments: List<OccurrenceAdjustmentEntity>,
    after: Instant,
    limit: Int,
): List<UpcomingAlarmRow> {
    if (limit <= 0) return emptyList()
    val enabled = alarms.filter(AlarmDefinition::enabled)
    val alarmsById = enabled.associateBy(AlarmDefinition::id)
    val validAdjustments = adjustments.mapNotNull { adjustment ->
        val alarm = alarmsById[adjustment.alarmId] ?: return@mapNotNull null
        adjustment.takeIf {
            it.alarmRevision == alarm.revision &&
                it.scheduleFingerprint == scheduleFingerprint(alarm)
        }
    }.associateBy {
        OccurrenceAdjustmentKey(it.alarmId, it.scheduledAtEpochMilli)
    }
    val candidates = linkedMapOf<OccurrenceAdjustmentKey, UpcomingAlarmRow>()
    val skippedIdsByAlarm = skipped.groupBy(AlarmOccurrence::alarmId)
    fun skippedIds(alarm: AlarmDefinition): Set<String> = skippedIdsByAlarm[alarm.id].orEmpty().asSequence()
        .filter { it.alarmRevision == alarm.revision }
        .mapTo(mutableSetOf(), AlarmOccurrence::id)
    // Each alarm's first [limit] occurrences, of which only the [limit] earliest of all are kept.
    // An alarm with a moved occurrence is planned in full, since a move can take its time out of
    // order. The rest are planned together in time order, stopping once [limit] have been found,
    // instead of planning [limit] of every alarm (2,360 for 118 alarms, ~0.4 s on a Pixel).
    val adjustedAlarmIds = validAdjustments.keys.mapTo(mutableSetOf(), OccurrenceAdjustmentKey::alarmId)
    class Stream(val alarm: AlarmDefinition, val skippedIds: Set<String>) {
        var next: AlarmOccurrence? = null
        var generated = 0
        fun advance(cursor: Instant) {
            next = if (generated < limit) OccurrencePlanner.nextExcluding(
                alarm = alarm,
                after = cursor,
                excludedOccurrenceIds = skippedIds,
                createdAt = after,
            ) else null
        }
    }
    val streams = java.util.PriorityQueue<Stream>(
        compareBy<Stream>({ it.next!!.scheduledAt }, { it.alarm.id }),
    )
    enabled.forEach { alarm ->
        if (alarm.id in adjustedAlarmIds) {
            val skippedIds = skippedIds(alarm)
            var cursor = after
            var generated = 0
            while (generated < limit) {
                val occurrence = OccurrencePlanner.nextExcluding(
                    alarm = alarm,
                    after = cursor,
                    excludedOccurrenceIds = skippedIds,
                    createdAt = after,
                ) ?: break
                val key = OccurrenceAdjustmentKey(alarm.id, occurrence.scheduledAt.toEpochMilli())
                val adjustedAt = validAdjustments[key]?.adjustedAtEpochMilli?.let(Instant::ofEpochMilli)
                candidates[key] = UpcomingAlarmRow(alarm, occurrence.copy(adjustedAt = adjustedAt))
                cursor = occurrence.scheduledAt
                generated += 1
            }
        } else {
            val stream = Stream(alarm, skippedIds(alarm)).apply { advance(after) }
            if (stream.next != null) streams.add(stream)
        }
    }
    // Rows that a later step replaces (a live occurrence) do not count towards the [limit] found.
    val replaced = active.mapTo(mutableSetOf()) {
        OccurrenceAdjustmentKey(it.alarmId, it.scheduledAt.toEpochMilli())
    }
    var found = 0
    while (found < limit) {
        val stream = streams.poll() ?: break
        val occurrence = requireNotNull(stream.next)
        stream.generated += 1
        val key = OccurrenceAdjustmentKey(stream.alarm.id, occurrence.scheduledAt.toEpochMilli())
        candidates[key] = UpcomingAlarmRow(stream.alarm,
            occurrence.copy(adjustedAt = validAdjustments[key]?.adjustedAtEpochMilli?.let(Instant::ofEpochMilli)))
        if (key !in replaced && occurrence.effectiveAt > after) found += 1
        stream.advance(occurrence.scheduledAt)
        if (stream.next != null) streams.add(stream)
    }
    validAdjustments.values.forEach { adjustment ->
        val alarm = alarmsById[adjustment.alarmId] ?: return@forEach
        val occurrence = adjustment.toOccurrence(alarm)
        val skippedOccurrence = skipped.any {
            it.id == occurrence.id &&
                it.alarmId == alarm.id &&
                it.alarmRevision == alarm.revision
        }
        if (!skippedOccurrence && occurrence.effectiveAt > after) {
            val key = OccurrenceAdjustmentKey(alarm.id, adjustment.scheduledAtEpochMilli)
            candidates[key] = UpcomingAlarmRow(alarm, occurrence)
        }
    }
    active.asSequence()
        .filter { occurrence ->
            val alarm = alarmsById[occurrence.alarmId]
            alarm != null &&
                occurrence.alarmRevision == alarm.revision &&
                occurrence.state in ADJUSTABLE_OCCURRENCE_STATES &&
                occurrence.effectiveAt > after
        }
        .forEach { occurrence ->
            val key = OccurrenceAdjustmentKey(
                occurrence.alarmId,
                occurrence.scheduledAt.toEpochMilli(),
            )
            candidates[key] = UpcomingAlarmRow(requireNotNull(alarmsById[occurrence.alarmId]), occurrence)
        }
    return candidates.values
        .asSequence()
        .filter { it.occurrence.effectiveAt > after }
        .sortedWith(
            compareBy<UpcomingAlarmRow>(
                { it.occurrence.effectiveAt },
                { it.occurrence.scheduledAt },
                { it.alarm.id },
            ),
        )
        .take(limit)
        .toList()
}

internal fun scheduleFingerprint(alarm: AlarmDefinition): String = alarm.schedule.toString()

internal fun adjustmentId(alarmId: String, scheduledAtEpochMilli: Long): String =
    "$alarmId:$scheduledAtEpochMilli"

private fun signedMinutes(minutes: Int): String =
    if (minutes > 0) "+$minutes min" else "${minutes} min"

private val ADJUSTABLE_OCCURRENCE_STATES = setOf(
    OccurrenceState.SCHEDULED,
    OccurrenceState.QUEUED,
    OccurrenceState.SNOOZED,
)

/** A stale widget tap may never resurrect a skipped, completed, or rescheduled occurrence. */
internal fun widgetOccurrenceCanAdjust(
    alarm: AlarmDefinition,
    expectedRevision: Long,
    scheduledAt: Instant,
    effectiveAt: Instant,
    storedOccurrence: AlarmOccurrence?,
    now: Instant,
): Boolean = alarm.enabled && alarm.revision == expectedRevision && effectiveAt > now &&
    (storedOccurrence == null || storedOccurrence.state in ADJUSTABLE_OCCURRENCE_STATES) &&
    (storedOccurrence != null || planExactOccurrenceToSkip(
        alarm, scheduledAt, now, emptySet(), effectiveAt,
    ) != null)
