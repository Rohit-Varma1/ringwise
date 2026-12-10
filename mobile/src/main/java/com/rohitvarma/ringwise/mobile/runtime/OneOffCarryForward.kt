package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import java.time.Instant

/**
 * Skips and moves are stored against one alarm revision, and every save (even a rename) bumps
 * the revision. These rules carry a skip or move over to the alarm's current revision whenever
 * the exact ring it was made for is still part of the alarm's schedule, so only an edit that
 * removes that ring (a new time, removed day, earlier end date) drops it.
 */
internal object OneOffCarryForward {

    /** True when [scheduledAt] is still one of the rings [schedule] produces. */
    fun ringStillScheduled(schedule: Schedule, scheduledAt: Instant): Boolean =
        NextOccurrenceCalculator.nextAfter(schedule, scheduledAt.minusMillis(1)) == scheduledAt

    /**
     * A move stays valid while its ring still exists and the moved time is still before the
     * alarm's following ring, the same limit Later enforces when the move is made.
     */
    fun moveStillValid(schedule: Schedule, scheduledAt: Instant, adjustedAt: Instant): Boolean {
        if (!ringStillScheduled(schedule, scheduledAt)) return false
        val following = NextOccurrenceCalculator.nextAfter(schedule, scheduledAt)
        return following == null || adjustedAt < following
    }

    /** What the reconciler does with a stored skip of an enabled alarm. */
    sealed interface SkipOutcome {
        /** Current, past, or not this alarm's: leave the row as it is. */
        data object Keep : SkipOutcome

        /** Its ring is still scheduled: store [skip] and delete the old row. */
        data class Carry(val skip: AlarmOccurrence) : SkipOutcome

        /**
         * Its ring left the schedule: delete the row now, so changing the time away and back
         * later cannot quietly bring the skip back after the editor said it was cancelled.
         */
        data object Retire : SkipOutcome
    }

    fun resolveSkip(alarm: AlarmDefinition, skipped: AlarmOccurrence, now: Instant): SkipOutcome = when {
        skipped.alarmId != alarm.id || skipped.state != OccurrenceState.SKIPPED -> SkipOutcome.Keep
        skipped.alarmRevision == alarm.revision || skipped.effectiveAt <= now -> SkipOutcome.Keep
        else -> carrySkip(alarm, skipped, now)?.let(SkipOutcome::Carry) ?: SkipOutcome.Retire
    }

    /**
     * The skip re-keyed to [alarm]'s current revision, or null when it is already current,
     * belongs to another alarm, has passed, or its ring is gone from the schedule.
     */
    fun carrySkip(alarm: AlarmDefinition, skipped: AlarmOccurrence, now: Instant): AlarmOccurrence? {
        if (skipped.alarmId != alarm.id || skipped.state != OccurrenceState.SKIPPED) return null
        if (skipped.alarmRevision == alarm.revision || skipped.effectiveAt <= now) return null
        if (!ringStillScheduled(alarm.schedule, skipped.scheduledAt)) return null
        return skipped.copy(
            id = OccurrencePlanner.stableId(alarm.id, alarm.revision, skipped.scheduledAt),
            alarmRevision = alarm.revision,
        )
    }

    /**
     * A stored move updated to [alarm]'s current revision and schedule, or null when it no longer
     * applies. A move that is already current is returned unchanged.
     */
    fun carryAdjustment(
        alarm: AlarmDefinition,
        adjustment: OccurrenceAdjustmentEntity,
        now: Instant,
    ): OccurrenceAdjustmentEntity? {
        if (adjustment.alarmId != alarm.id) return null
        val fingerprint = scheduleFingerprint(alarm)
        if (adjustment.alarmRevision == alarm.revision && adjustment.scheduleFingerprint == fingerprint) {
            return adjustment
        }
        val scheduledAt = Instant.ofEpochMilli(adjustment.scheduledAtEpochMilli)
        val adjustedAt = Instant.ofEpochMilli(adjustment.adjustedAtEpochMilli)
        if (adjustedAt <= now || !moveStillValid(alarm.schedule, scheduledAt, adjustedAt)) return null
        return adjustment.copy(alarmRevision = alarm.revision, scheduleFingerprint = fingerprint)
    }

    /**
     * Once a moved ring is next in line, its move lives on the prepared occurrence rather than in
     * the adjustments table. When that occurrence belongs to an older revision it is about to be
     * cancelled and replanned, so this turns its move back into a stored adjustment for the
     * current revision. Only scheduled rings with a future moved time qualify; a snooze or a
     * same-time-queue promotion is never mistaken for a move.
     */
    fun adjustmentFromStaleOccurrence(
        alarm: AlarmDefinition,
        occurrence: AlarmOccurrence,
        now: Instant,
    ): OccurrenceAdjustmentEntity? {
        if (occurrence.alarmId != alarm.id || occurrence.alarmRevision == alarm.revision) return null
        if (occurrence.state != OccurrenceState.SCHEDULED) return null
        val adjustedAt = occurrence.adjustedAt ?: return null
        if (adjustedAt <= now || !moveStillValid(alarm.schedule, occurrence.scheduledAt, adjustedAt)) {
            return null
        }
        return OccurrenceAdjustmentEntity(
            id = adjustmentId(alarm.id, occurrence.scheduledAt.toEpochMilli()),
            alarmId = alarm.id,
            alarmRevision = alarm.revision,
            scheduleFingerprint = scheduleFingerprint(alarm),
            scheduledAtEpochMilli = occurrence.scheduledAt.toEpochMilli(),
            adjustedAtEpochMilli = adjustedAt.toEpochMilli(),
            updatedAtEpochMilli = now.toEpochMilli(),
        )
    }
}
