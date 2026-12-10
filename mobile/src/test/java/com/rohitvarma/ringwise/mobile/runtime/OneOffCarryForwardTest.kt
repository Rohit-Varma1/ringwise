package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import com.rohitvarma.ringwise.mobile.data.nextOccurrenceForAlarm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.THURSDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class OneOffCarryForwardTest {
    // Sunday 2026-08-09 noon UTC; the Mon–Thu 06:30 alarm's next ring is Monday 2026-08-10.
    private val now = Instant.parse("2026-08-09T12:00:00Z")
    private val monday = Instant.parse("2026-08-10T06:30:00Z")
    private val mondayMoved = Instant.parse("2026-08-10T07:00:00Z")
    private val tuesday = Instant.parse("2026-08-11T06:30:00Z")
    private val weekdays = setOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY)

    // Skips

    @Test
    fun renameKeepsSkip_andTheSkippedRingStaysSilent() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Wake up – gym", revision = 2)
        val skip = skipped(saved, monday)

        val carried = OneOffCarryForward.carrySkip(renamed, skip, now)

        assertNotNull(carried)
        assertEquals(OccurrencePlanner.stableId(renamed.id, 2, monday), carried!!.id)
        assertEquals(2L, carried.alarmRevision)
        assertEquals(OccurrenceState.SKIPPED, carried.state)
        assertEquals(monday, carried.scheduledAt)
        // With the carried skip the planner moves on to Tuesday; with only the stale one it
        // would plan Monday again, which is the bug being fixed.
        assertEquals(tuesday, nextRing(renamed, skipped = listOf(carried)))
        assertEquals(monday, nextRing(renamed, skipped = listOf(skip)))
    }

    @Test
    fun addingADayKeepsSkip() {
        val saved = wakeUp(revision = 1)
        val withFriday = saved.withRule(RecurrenceRule.Weekly(LocalTime.of(6, 30), weekdays + FRIDAY), revision = 2)

        assertNotNull(OneOffCarryForward.carrySkip(withFriday, skipped(saved, monday), now))
    }

    @Test
    fun changingTheTimeDropsSkip() {
        val saved = wakeUp(revision = 1)
        val later = saved.withRule(RecurrenceRule.Weekly(LocalTime.of(7, 0), weekdays), revision = 2)

        assertNull(OneOffCarryForward.carrySkip(later, skipped(saved, monday), now))
    }

    @Test
    fun removingTheSkippedDayDropsSkip() {
        val saved = wakeUp(revision = 1)
        val noMonday = saved.withRule(RecurrenceRule.Weekly(LocalTime.of(6, 30), weekdays - MONDAY), revision = 2)

        assertNull(OneOffCarryForward.carrySkip(noMonday, skipped(saved, monday), now))
    }

    @Test
    fun endingTheScheduleBeforeTheRingDropsSkip() {
        val saved = wakeUp(revision = 1)
        val ended = saved.copy(
            revision = 2,
            schedule = saved.schedule.copy(endDateInclusive = LocalDate.of(2026, 8, 9)),
        )

        assertNull(OneOffCarryForward.carrySkip(ended, skipped(saved, monday), now))
    }

    @Test
    fun excludingTheRingsDateDropsSkip() {
        val saved = wakeUp(revision = 1)
        val excluded = saved.copy(
            revision = 2,
            schedule = saved.schedule.copy(excludedDates = setOf(LocalDate.of(2026, 8, 10))),
        )

        assertNull(OneOffCarryForward.carrySkip(excluded, skipped(saved, monday), now))
    }

    @Test
    fun pastSkipIsNotCarried() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)

        assertNull(OneOffCarryForward.carrySkip(renamed, skipped(saved, monday), monday.plusSeconds(60)))
    }

    @Test
    fun currentRevisionSkipIsLeftAlone() {
        val saved = wakeUp(revision = 3)

        assertNull(OneOffCarryForward.carrySkip(saved, skipped(saved, monday), now))
    }

    @Test
    fun anotherAlarmsSkipIsIgnored() {
        val saved = wakeUp(revision = 2)
        val other = wakeUp(revision = 1).copy(id = "other")

        assertNull(OneOffCarryForward.carrySkip(saved, skipped(other, monday), now))
    }

    @Test
    fun onlySkippedRowsAreCarriedAsSkips() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)
        val scheduled = skipped(saved, monday).copy(state = OccurrenceState.SCHEDULED)

        assertNull(OneOffCarryForward.carrySkip(renamed, scheduled, now))
    }

    @Test
    fun skippingAMovedRingKeepsItsMovedTime() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)
        val skip = skipped(saved, monday).copy(adjustedAt = mondayMoved)

        assertEquals(mondayMoved, OneOffCarryForward.carrySkip(renamed, skip, now)?.adjustedAt)
    }

    @Test
    fun oneTimeAlarmKeepsSkipOnRenameButNotOnNewDate() {
        val saved = wakeUp(revision = 1).withRule(RecurrenceRule.Once(LocalDate.of(2026, 8, 10), LocalTime.of(6, 30)), revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)
        val moved = saved.withRule(RecurrenceRule.Once(LocalDate.of(2026, 8, 11), LocalTime.of(6, 30)), revision = 2)

        assertNotNull(OneOffCarryForward.carrySkip(renamed, skipped(saved, monday), now))
        assertNull(OneOffCarryForward.carrySkip(moved, skipped(saved, monday), now))
    }

    @Test
    fun resolveSkip_carriesWhenTheRingRemains() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)

        val outcome = OneOffCarryForward.resolveSkip(renamed, skipped(saved, monday), now)

        assertTrue(outcome is OneOffCarryForward.SkipOutcome.Carry)
        assertEquals(2L, (outcome as OneOffCarryForward.SkipOutcome.Carry).skip.alarmRevision)
    }

    @Test
    fun resolveSkip_retiresAtOnceWhenTheRingIsGone_soChangingTheTimeBackCannotReviveIt() {
        val saved = wakeUp(revision = 1)
        val later = saved.withRule(RecurrenceRule.Weekly(LocalTime.of(7, 30), weekdays), revision = 2)
        val backAgain = saved.copy(revision = 3)
        val skip = skipped(saved, monday)

        assertEquals(OneOffCarryForward.SkipOutcome.Retire, OneOffCarryForward.resolveSkip(later, skip, now))
        // Had the row been kept, the 06:30 schedule would match it again and carry it: the
        // editor had already told the user the skip was cancelled, so it must be gone by now.
        assertTrue(OneOffCarryForward.resolveSkip(backAgain, skip, now) is OneOffCarryForward.SkipOutcome.Carry)
    }

    @Test
    fun resolveSkip_keepsCurrentPastAndOtherAlarmsRows() {
        val saved = wakeUp(revision = 2)
        val other = wakeUp(revision = 1).copy(id = "other")
        val keep = OneOffCarryForward.SkipOutcome.Keep

        assertEquals(keep, OneOffCarryForward.resolveSkip(saved, skipped(saved, monday), now))
        assertEquals(keep, OneOffCarryForward.resolveSkip(saved, skipped(wakeUp(revision = 1), monday), monday))
        assertEquals(keep, OneOffCarryForward.resolveSkip(saved, skipped(other, monday), now))
        assertEquals(
            keep,
            OneOffCarryForward.resolveSkip(saved, skipped(wakeUp(revision = 1), monday).copy(state = OccurrenceState.SCHEDULED), now),
        )
    }

    // Moves still waiting in the adjustments table

    @Test
    fun renameKeepsStoredMove_andTheRingStillRingsAtTheMovedTime() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Wake up – gym", revision = 2)
        val move = storedMove(saved, monday, mondayMoved)

        val carried = OneOffCarryForward.carryAdjustment(renamed, move, now)

        assertNotNull(carried)
        assertEquals(2L, carried!!.alarmRevision)
        assertEquals(scheduleFingerprint(renamed), carried.scheduleFingerprint)
        assertEquals(move.id, carried.id)
        assertEquals(mondayMoved, nextRing(renamed, adjustments = listOf(carried)))
        assertEquals(monday, nextRing(renamed, adjustments = listOf(move)))
    }

    @Test
    fun addingADayUpdatesTheMovesFingerprint() {
        val saved = wakeUp(revision = 1)
        val withFriday = saved.withRule(RecurrenceRule.Weekly(LocalTime.of(6, 30), weekdays + FRIDAY), revision = 2)

        val carried = OneOffCarryForward.carryAdjustment(withFriday, storedMove(saved, monday, mondayMoved), now)

        assertEquals(scheduleFingerprint(withFriday), carried?.scheduleFingerprint)
        assertEquals(mondayMoved, nextRing(withFriday, adjustments = listOfNotNull(carried)))
    }

    @Test
    fun currentMoveIsReturnedUnchanged() {
        val saved = wakeUp(revision = 4)
        val move = storedMove(saved, monday, mondayMoved)

        assertSame(move, OneOffCarryForward.carryAdjustment(saved, move, now))
    }

    @Test
    fun changingTheTimeDropsStoredMove() {
        val saved = wakeUp(revision = 1)
        val later = saved.withRule(RecurrenceRule.Weekly(LocalTime.of(7, 15), weekdays), revision = 2)

        assertNull(OneOffCarryForward.carryAdjustment(later, storedMove(saved, monday, mondayMoved), now))
    }

    @Test
    fun moveThatWouldCrossANewRingIsDropped() {
        val saved = wakeUp(revision = 1)
        // Every 15 minutes from 06:30 keeps the 06:30 ring but adds one at 06:45, before 07:00.
        val frequent = saved.withRule(RecurrenceRule.FixedInterval(LocalTime.of(6, 30), everyMinutes = 15), revision = 2)

        assertTrue(OneOffCarryForward.ringStillScheduled(frequent.schedule, monday))
        assertNull(OneOffCarryForward.carryAdjustment(frequent, storedMove(saved, monday, mondayMoved), now))
    }

    @Test
    fun staleMoveWhoseTimeHasPassedIsDropped() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)

        assertNull(
            OneOffCarryForward.carryAdjustment(renamed, storedMove(saved, monday, mondayMoved), mondayMoved.plusSeconds(1)),
        )
    }

    @Test
    fun anotherAlarmsMoveIsIgnored() {
        val saved = wakeUp(revision = 2)
        val other = wakeUp(revision = 1).copy(id = "other")

        assertNull(OneOffCarryForward.carryAdjustment(saved, storedMove(other, monday, mondayMoved), now))
    }

    // Moves already on the prepared (next-in-line) ring

    @Test
    fun renameKeepsMoveOnThePreparedRing() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Wake up – gym", revision = 2)
        val prepared = active(saved, monday, adjustedAt = mondayMoved)

        val adjustment = OneOffCarryForward.adjustmentFromStaleOccurrence(renamed, prepared, now)

        assertNotNull(adjustment)
        assertEquals("${renamed.id}:${monday.toEpochMilli()}", adjustment!!.id)
        assertEquals(2L, adjustment.alarmRevision)
        assertEquals(scheduleFingerprint(renamed), adjustment.scheduleFingerprint)
        assertEquals(monday.toEpochMilli(), adjustment.scheduledAtEpochMilli)
        assertEquals(mondayMoved.toEpochMilli(), adjustment.adjustedAtEpochMilli)
        // The stale ring is cancelled by the reconciler, so the new revision plans from the move.
        assertEquals(mondayMoved, nextRing(renamed, adjustments = listOf(adjustment)))
    }

    @Test
    fun preparedMoveSurvivesARenameAfterItsUsualTimeHasPassed() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)
        val between = Instant.parse("2026-08-10T06:45:00Z")

        val adjustment = OneOffCarryForward.adjustmentFromStaleOccurrence(
            renamed,
            active(saved, monday, adjustedAt = mondayMoved),
            between,
        )

        assertNotNull(adjustment)
        assertEquals(mondayMoved, nextRing(renamed, after = between, adjustments = listOf(adjustment!!)))
    }

    @Test
    fun snoozedOrQueuedRingsAreNeverTreatedAsMoves() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)

        listOf(OccurrenceState.SNOOZED, OccurrenceState.QUEUED, OccurrenceState.RINGING).forEach { state ->
            assertNull(
                state.name,
                OneOffCarryForward.adjustmentFromStaleOccurrence(
                    renamed,
                    active(saved, monday, adjustedAt = mondayMoved, state = state),
                    now,
                ),
            )
        }
    }

    @Test
    fun preparedRingWithoutAMoveOrWithAPastMoveIsIgnored() {
        val saved = wakeUp(revision = 1)
        val renamed = saved.copy(label = "Renamed", revision = 2)

        assertNull(OneOffCarryForward.adjustmentFromStaleOccurrence(renamed, active(saved, monday), now))
        assertNull(
            OneOffCarryForward.adjustmentFromStaleOccurrence(
                renamed,
                active(saved, monday, adjustedAt = mondayMoved),
                mondayMoved,
            ),
        )
    }

    @Test
    fun currentRevisionPreparedRingIsLeftAlone() {
        val saved = wakeUp(revision = 2)

        assertNull(OneOffCarryForward.adjustmentFromStaleOccurrence(saved, active(saved, monday, mondayMoved), now))
    }

    @Test
    fun changingTheTimeDropsMoveOnThePreparedRing() {
        val saved = wakeUp(revision = 1)
        val later = saved.withRule(RecurrenceRule.Weekly(LocalTime.of(5, 0), weekdays), revision = 2)

        assertNull(
            OneOffCarryForward.adjustmentFromStaleOccurrence(later, active(saved, monday, adjustedAt = mondayMoved), now),
        )
    }

    // Ring membership

    @Test
    fun ringMembershipRespectsTheOccurrenceLimit() {
        val limited = wakeUp(revision = 1).copy(
            schedule = Schedule(
                zoneId = ZoneId.of("UTC"),
                startDate = LocalDate.of(2026, 8, 3),
                rule = RecurrenceRule.Daily(LocalTime.of(6, 30)),
                maxOccurrences = 5,
            ),
        )

        assertTrue(OneOffCarryForward.ringStillScheduled(limited.schedule, Instant.parse("2026-08-07T06:30:00Z")))
        assertFalse(OneOffCarryForward.ringStillScheduled(limited.schedule, monday))
    }

    @Test
    fun ringMembershipIsExactToTheMinute() {
        val schedule = wakeUp(revision = 1).schedule

        assertTrue(OneOffCarryForward.ringStillScheduled(schedule, monday))
        assertFalse(OneOffCarryForward.ringStillScheduled(schedule, monday.plusSeconds(60)))
        assertFalse(OneOffCarryForward.ringStillScheduled(schedule, Instant.parse("2026-08-09T06:30:00Z")))
    }

    // Fixtures

    private fun wakeUp(revision: Long): AlarmDefinition = AlarmDefinition(
        id = "wake-up",
        label = "Wake up",
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 3),
            rule = RecurrenceRule.Weekly(LocalTime.of(6, 30), weekdays),
        ),
        revision = revision,
        createdAt = now,
        updatedAt = now,
    )

    private fun AlarmDefinition.withRule(rule: RecurrenceRule, revision: Long) =
        copy(revision = revision, schedule = schedule.copy(rule = rule))

    private fun skipped(alarm: AlarmDefinition, scheduledAt: Instant) = AlarmOccurrence(
        id = OccurrencePlanner.stableId(alarm.id, alarm.revision, scheduledAt),
        alarmId = alarm.id,
        alarmRevision = alarm.revision,
        scheduledAt = scheduledAt,
        state = OccurrenceState.SKIPPED,
        createdAt = now,
        updatedAt = now,
    )

    private fun active(
        alarm: AlarmDefinition,
        scheduledAt: Instant,
        adjustedAt: Instant? = null,
        state: OccurrenceState = OccurrenceState.SCHEDULED,
    ) = AlarmOccurrence(
        id = OccurrencePlanner.stableId(alarm.id, alarm.revision, scheduledAt),
        alarmId = alarm.id,
        alarmRevision = alarm.revision,
        scheduledAt = scheduledAt,
        adjustedAt = adjustedAt,
        state = state,
        createdAt = now,
        updatedAt = now,
    )

    private fun storedMove(alarm: AlarmDefinition, scheduledAt: Instant, adjustedAt: Instant) =
        OccurrenceAdjustmentEntity(
            id = "${alarm.id}:${scheduledAt.toEpochMilli()}",
            alarmId = alarm.id,
            alarmRevision = alarm.revision,
            scheduleFingerprint = scheduleFingerprint(alarm),
            scheduledAtEpochMilli = scheduledAt.toEpochMilli(),
            adjustedAtEpochMilli = adjustedAt.toEpochMilli(),
            updatedAtEpochMilli = now.toEpochMilli(),
        )

    private fun nextRing(
        alarm: AlarmDefinition,
        after: Instant = now,
        skipped: List<AlarmOccurrence> = emptyList(),
        adjustments: List<OccurrenceAdjustmentEntity> = emptyList(),
    ): Instant? = nextOccurrenceForAlarm(
        alarm = alarm,
        after = after,
        skippedOccurrences = skipped,
        adjustments = adjustments,
    )?.effectiveAt
}
