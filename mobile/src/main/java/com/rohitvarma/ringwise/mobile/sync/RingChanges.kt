package com.rohitvarma.ringwise.mobile.sync

import android.util.Log
import androidx.room.withTransaction
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.RingChangeEntity
import com.rohitvarma.ringwise.mobile.runtime.OneOffCarryForward
import com.rohitvarma.ringwise.mobile.runtime.adjustmentId
import com.rohitvarma.ringwise.mobile.runtime.scheduleFingerprint
import java.time.Instant
import java.util.UUID

/**
 * Records a skip, move, undo or restore made on this phone, at the moment it is made, so the
 * account's other phones get it (see [RingChangeEntity]). Called inside the same transaction as
 * the change itself; changes applied from another phone ([RingChangeImporter]) never come here.
 */
internal object RingChangeLog {
    suspend fun record(
        database: AlarmDatabase,
        alarmId: String,
        scheduledAt: Instant,
        kind: String,
        effectiveAt: Instant?,
        alarmRevision: Long,
        deviceId: String,
        now: Instant,
        /** When the tap happened, if not [now] (an existing skip shared after the update). */
        madeAt: Instant = now,
    ) {
        val dao = database.ringChangeDao()
        val key = RingChangeEntity.keyOf(alarmId, scheduledAt.toEpochMilli())
        val existing = dao.get(key)
        // Restoring a ring nobody else knows was changed has nothing to tell them.
        if (kind == RingChangeEntity.NORMAL && existing == null) return
        dao.upsert(
            RingChangeEntity(
                key = key,
                alarmId = alarmId,
                scheduledAtEpochMilli = scheduledAt.toEpochMilli(),
                kind = kind,
                effectiveAtEpochMilli = effectiveAt?.takeUnless { it == scheduledAt }?.toEpochMilli()
                    ?.takeIf { kind != RingChangeEntity.NORMAL },
                alarmRevision = alarmRevision,
                serverVersion = existing?.serverVersion ?: 0,
                pendingPush = true,
                applied = true,
                // Strictly later than the change it replaces, so a push in flight sees it moved on.
                changedAtEpochMilli = maxOf(madeAt.toEpochMilli(), (existing?.changedAtEpochMilli ?: 0) + 1),
                deviceId = deviceId,
            ),
        )
    }

    /** A move to [effectiveAt], or back to the normal time when it equals [scheduledAt]. */
    suspend fun recordMove(
        database: AlarmDatabase,
        alarmId: String,
        scheduledAt: Instant,
        effectiveAt: Instant?,
        alarmRevision: Long,
        deviceId: String,
        now: Instant,
        madeAt: Instant = now,
    ) = record(
        database = database,
        alarmId = alarmId,
        scheduledAt = scheduledAt,
        kind = if (effectiveAt == null || effectiveAt == scheduledAt) RingChangeEntity.NORMAL else RingChangeEntity.MOVE,
        effectiveAt = effectiveAt,
        alarmRevision = alarmRevision,
        deviceId = deviceId,
        now = now,
        madeAt = madeAt,
    )

    /**
     * An edit took this ring out of the alarm's schedule and the local skip or move was retired:
     * tell the other phones too, so changing the time back later can't revive it on a phone that
     * was offline meanwhile.
     */
    suspend fun recordRetired(
        database: AlarmDatabase,
        alarmId: String,
        scheduledAt: Instant,
        alarmRevision: Long,
        deviceId: String,
        now: Instant,
    ) {
        val existing = database.ringChangeDao().get(RingChangeEntity.keyOf(alarmId, scheduledAt.toEpochMilli()))
            ?: return
        if (existing.kind == RingChangeEntity.NORMAL) return
        record(database, alarmId, scheduledAt, RingChangeEntity.NORMAL, null, alarmRevision, deviceId, now)
    }
}

/** What applying another phone's change here came to. */
internal enum class RingChangeOutcome {
    /** This phone now has it. */
    APPLIED,

    /**
     * It can't apply any more (its ring passed, rang or left the schedule, or it is a move whose
     * time passed while this phone's own ring is still ahead): nothing to do.
     */
    SETTLED,

    /** Not yet: its alarm (or the edit it was made on) hasn't reached this phone. Tried again later. */
    WAIT,
}

/**
 * Applies a skip or move made on another phone straight to this phone's own rows, the way the
 * phone stores its own: a SKIPPED row for the ring, an adjustment for a moved ring not yet
 * prepared, or the prepared ring's moved time. It never rings, never advances a rotation (the
 * phone that skipped did that, and its alarm reaches here as its own revision) and never records
 * the change again.
 */
internal object RingChangeImporter {
    private val ADJUSTABLE = setOf(OccurrenceState.SCHEDULED.name, OccurrenceState.QUEUED.name, OccurrenceState.SNOOZED.name)

    /**
     * Applies [change] if it is still the phone's copy of it (a tap here meanwhile wins) and marks it
     * applied, in one transaction under the alarm lock, so nothing can come in between.
     */
    suspend fun applyIfCurrent(database: AlarmDatabase, change: RingChangeEntity, now: Instant): RingChangeOutcome? =
        AlarmSyncMutationGate.withLock {
            database.withTransaction {
                val dao = database.ringChangeDao()
                val current = dao.get(change.key)
                if (current == null || current.applied || current.pendingPush ||
                    current.changedAtEpochMilli != change.changedAtEpochMilli || current.serverVersion != change.serverVersion
                ) return@withTransaction null
                val outcome = applyLocked(database, current, now)
                if (outcome != RingChangeOutcome.WAIT) dao.upsert(current.copy(applied = true))
                // Android's alarm is only re-armed by the reconcile after all the applies. Until it
                // has run, this says so durably: if the process dies first, the next sync (or the
                // next start of one) re-arms it, though nothing is left to apply.
                if (outcome == RingChangeOutcome.APPLIED) {
                    database.syncDao().setRingChangesReconcileToken(UUID.randomUUID().toString())
                }
                outcome
            }
        }

    private suspend fun applyLocked(database: AlarmDatabase, change: RingChangeEntity, now: Instant): RingChangeOutcome {
        val scheduledAt = Instant.ofEpochMilli(change.scheduledAtEpochMilli)
        val alarm = database.alarmDao().getById(change.alarmId)?.let(AlarmEntityMapper::toDomain)
            ?: return RingChangeOutcome.WAIT
        if (alarm.revision < change.alarmRevision) return RingChangeOutcome.WAIT
        if (!OneOffCarryForward.ringStillScheduled(alarm.schedule, scheduledAt)) return RingChangeOutcome.SETTLED
        // A turned-off alarm keeps its own skips until it is back on; another phone's wait too.
        if (!alarm.enabled) return RingChangeOutcome.WAIT

        val occurrenceDao = database.occurrenceDao()
        val adjustmentDao = database.occurrenceAdjustmentDao()
        val nowMs = now.toEpochMilli()
        // This ring's row as this phone has it, whichever revision prepared it.
        val rows = (occurrenceDao.getAllActive() + occurrenceDao.getSkipped())
            .filter { it.alarmId == alarm.id && it.scheduledAtEpochMilli == change.scheduledAtEpochMilli }
        var row = rows.firstOrNull { it.alarmRevision == alarm.revision } ?: rows.firstOrNull()
        val finished = occurrenceDao.getById(OccurrencePlanner.stableId(alarm.id, alarm.revision, scheduledAt))
            ?.takeIf { it.state !in ADJUSTABLE && it.state != OccurrenceState.SKIPPED.name }
        // Rang, done or missed here already; a ring or a snooze in progress stays this phone's own.
        if (finished != null) return RingChangeOutcome.SETTLED
        if (row != null && (row.state == OccurrenceState.RINGING.name || row.state == OccurrenceState.SNOOZED.name)) {
            return RingChangeOutcome.SETTLED
        }
        if (change.kind != RingChangeEntity.SKIP && row != null && row.state == OccurrenceState.SKIPPED.name &&
            row.alarmRevision != alarm.revision
        ) {
            // An older version's skip: gone, so the next reconcile can't carry it forward again.
            occurrenceDao.deleteById(row.id)
            row = null
        }
        val adjustment = adjustmentDao.get(alarm.id, change.scheduledAtEpochMilli)
            ?.takeIf { it.scheduleFingerprint == scheduleFingerprint(alarm) }
        // When this phone would ring for it now (nothing if it is skipped here).
        val localRing: Long? = when {
            row?.state == OccurrenceState.SKIPPED.name -> null
            row != null -> row.adjustedAtEpochMilli ?: row.scheduledAtEpochMilli
            else -> adjustment?.adjustedAtEpochMilli ?: change.scheduledAtEpochMilli
        }
        val target: Long? = when (change.kind) {
            RingChangeEntity.SKIP -> null
            RingChangeEntity.MOVE -> change.effectiveAtEpochMilli ?: return RingChangeOutcome.SETTLED
            RingChangeEntity.NORMAL -> change.scheduledAtEpochMilli
            else -> return RingChangeOutcome.SETTLED
        }

        // A move or a return to the normal time that has already passed (it rang, if at all, where
        // the change was made) never silences a ring this phone still has ahead: the phone that
        // made it may not ring (an iPhone, a view-only phone), and then nobody would. This phone
        // keeps its own time for it. Only a skip silences a ring late.
        if (target != null && target <= nowMs && localRing != null && localRing > nowMs) {
            Log.i(TAG, "late ${change.kind} of ${change.key} (to $target, read at $nowMs): " +
                "kept this phone's ring at $localRing")
            return RingChangeOutcome.SETTLED
        }

        // Skipped, or its new time has passed and so has this phone's own: this phone stays quiet
        // for it (an unfired, overdue ring here included).
        if (target == null || target <= nowMs) {
            if (row?.state == OccurrenceState.SKIPPED.name) {
                if (target == null && row.adjustedAtEpochMilli != change.effectiveAtEpochMilli) {
                    occurrenceDao.updateStateAndAdjustment(row.id, OccurrenceState.SKIPPED.name, change.effectiveAtEpochMilli, nowMs)
                }
                return RingChangeOutcome.APPLIED
            }
            // A ring whose time has passed here but that hasn't fired yet (queued behind another
            // alarm at the same time, or overdue: Doze, or not yet queued) would still ring later:
            // it is skipped here too. Only a ring that is over here is left alone.
            val unfired = row != null &&
                (row.state == OccurrenceState.SCHEDULED.name || row.state == OccurrenceState.QUEUED.name)
            if (localRing == null || (localRing <= nowMs && !unfired)) return RingChangeOutcome.SETTLED
            // A late move or normal time never silences an unfired ring here either (queued behind
            // another alarm, or overdue): it still rings at its own time. Only a skip does.
            if (target != null && unfired) {
                Log.i(TAG, "late ${change.kind} of ${change.key}: kept this phone's unfired ring")
                return RingChangeOutcome.SETTLED
            }
            val keep = if (target == null) change.effectiveAtEpochMilli else target.takeUnless { it == change.scheduledAtEpochMilli }
            if (row != null) {
                occurrenceDao.updateStateAndAdjustment(row.id, OccurrenceState.SKIPPED.name, keep, nowMs)
            } else {
                // The same row a skip made here would store (rotation step included).
                val planned = OccurrencePlanner.next(alarms = listOf(alarm), after = scheduledAt.minusNanos(1), createdAt = now)
                    ?.takeIf { it.scheduledAt == scheduledAt } ?: return RingChangeOutcome.SETTLED
                occurrenceDao.upsert(OccurrenceEntityMapper.toEntity(
                    planned.copy(adjustedAt = keep?.let(Instant::ofEpochMilli), state = OccurrenceState.SKIPPED)))
            }
            adjustmentDao.delete(alarm.id, change.scheduledAtEpochMilli)
            return RingChangeOutcome.APPLIED
        }

        // A time still ahead: the normal time, or a move that stays before the alarm's next ring.
        val moved = target != change.scheduledAtEpochMilli
        if (moved && !OneOffCarryForward.moveStillValid(alarm.schedule, scheduledAt, Instant.ofEpochMilli(target))) {
            return RingChangeOutcome.SETTLED
        }
        val adjustedAt = target.takeIf { moved }
        if (row != null) {
            if (row.state != OccurrenceState.SKIPPED.name && row.adjustedAtEpochMilli == adjustedAt) {
                adjustmentDao.delete(alarm.id, change.scheduledAtEpochMilli)
                return RingChangeOutcome.APPLIED
            }
            occurrenceDao.updateStateAndAdjustment(row.id, OccurrenceState.SCHEDULED.name, adjustedAt, nowMs)
            adjustmentDao.delete(alarm.id, change.scheduledAtEpochMilli)
        } else if (adjustedAt != null) {
            adjustmentDao.upsert(
                OccurrenceAdjustmentEntity(
                    id = adjustmentId(alarm.id, change.scheduledAtEpochMilli),
                    alarmId = alarm.id,
                    alarmRevision = alarm.revision,
                    scheduleFingerprint = scheduleFingerprint(alarm),
                    scheduledAtEpochMilli = change.scheduledAtEpochMilli,
                    adjustedAtEpochMilli = adjustedAt,
                    updatedAtEpochMilli = nowMs,
                ),
            )
        } else {
            adjustmentDao.delete(alarm.id, change.scheduledAtEpochMilli)
        }
        return RingChangeOutcome.APPLIED
    }

    private const val TAG = "RingwiseRingChanges"
}

/** The ring a change is about is still ahead (moved or not), with a day's grace for clean-up. */
internal fun RingChangeEntity.longPast(now: Instant): Boolean =
    maxOf(scheduledAtEpochMilli, effectiveAtEpochMilli ?: 0) < now.minusSeconds(2 * 24 * 3600L).toEpochMilli()
