package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AlarmReconciliationTest {
    private val now = Instant.parse("2026-08-09T12:00:00Z")

    @Test
    fun newlyEnabledEarlierAlarm_competesWithExistingActiveAlarm() {
        val existing = alarm("existing", LocalTime.of(15, 0))
        val earlier = alarm("earlier", LocalTime.of(14, 0))
        val active = occurrence(existing, scheduledAt = "2026-08-09T15:00:00Z")

        val competing = planCompetingOccurrence(listOf(existing, earlier), active, now)

        assertEquals("earlier", competing?.alarmId)
        assertEquals(Instant.parse("2026-08-09T14:00:00Z"), competing?.scheduledAt)
    }

    @Test
    fun adjustedActiveAlarm_doesNotCompeteAgainstItsOriginalScheduleSlot() {
        val existing = alarm("existing", LocalTime.of(15, 0))
        val active = occurrence(
            existing,
            scheduledAt = "2026-08-09T15:00:00Z",
            adjustedAt = "2026-08-09T16:00:00Z",
        )

        val competing = planCompetingOccurrence(listOf(existing), active, now)

        assertNotEquals(active.id, competing?.id)
        assertEquals(Instant.parse("2026-08-10T15:00:00Z"), competing?.scheduledAt)
    }

    @Test
    fun earlierAlarmCanRunWithoutDiscardingExistingSnooze() {
        val snoozedAlarm = alarm("snoozed", LocalTime.of(15, 0))
        val earlierAlarm = alarm("earlier", LocalTime.of(14, 0))
        val snoozed = occurrence(
            snoozedAlarm,
            scheduledAt = "2026-08-09T15:00:00Z",
            adjustedAt = "2026-08-09T16:00:00Z",
        )
        val earlier = occurrence(earlierAlarm, scheduledAt = "2026-08-09T14:00:00Z")

        assertEquals(earlier.id, chooseNextOccurrence(listOf(snoozed), earlier)?.id)
        assertEquals(snoozed.id, chooseNextOccurrence(listOf(snoozed), planned = null)?.id)
    }

    @Test
    fun planningWithMultipleActiveAlarmsAdvancesEachPastItsOwnSlot() {
        val first = alarm("first", LocalTime.of(14, 0))
        val second = alarm("second", LocalTime.of(15, 0))
        val active = listOf(
            occurrence(first, scheduledAt = "2026-08-09T14:00:00Z"),
            occurrence(second, scheduledAt = "2026-08-09T15:00:00Z"),
        )

        val competing = planCompetingOccurrence(listOf(first, second), active, now)

        assertEquals("first", competing?.alarmId)
        assertEquals(Instant.parse("2026-08-10T14:00:00Z"), competing?.scheduledAt)
    }

    @Test
    fun skippedOccurrence_isNotImmediatelyRecreated() {
        val alarm = alarm("skipped", LocalTime.of(14, 0))
        val skipped = requireNotNull(OccurrencePlanner.next(listOf(alarm), now))

        val competing = planCompetingOccurrence(
            alarms = listOf(alarm),
            active = emptyList(),
            after = now,
            skipped = listOf(skipped),
        )

        assertEquals(Instant.parse("2026-08-10T14:00:00Z"), competing?.scheduledAt)
    }

    @Test
    fun futureOccurrenceAdjustmentCompetesAtItsMovedTime() {
        val alarm = alarm("adjusted", LocalTime.of(14, 0))
        val scheduled = Instant.parse("2026-08-09T14:00:00Z")
        val moved = Instant.parse("2026-08-09T13:30:00Z")

        val competing = planCompetingOccurrence(
            alarms = listOf(alarm),
            active = emptyList(),
            after = now,
            adjustments = listOf(
                adjustment(alarm, scheduled, moved),
            ),
        )

        assertEquals(scheduled, competing?.scheduledAt)
        assertEquals(moved, competing?.effectiveAt)
    }

    @Test
    fun movedOccurrenceRemainsPlannedAfterItsNormalTimeHasPassed() {
        val alarm = alarm("birthday", LocalTime.of(9, 19))
        val scheduled = Instant.parse("2026-08-09T09:19:00Z")
        val moved = Instant.parse("2026-08-09T19:10:00Z")

        val competing = planCompetingOccurrence(
            alarms = listOf(alarm),
            active = emptyList(),
            after = now,
            adjustments = listOf(adjustment(alarm, scheduled, moved)),
        )

        assertEquals(scheduled, competing?.scheduledAt)
        assertEquals(moved, competing?.effectiveAt)
    }

    @Test
    fun sameTimeAlarms_areAllPreparedAsOneDeterministicCohort() {
        val third = alarm("third", LocalTime.of(17, 0))
        val first = alarm("first", LocalTime.of(17, 0))
        val second = alarm("second", LocalTime.of(17, 0))

        val cohort = planCompetingOccurrences(
            alarms = listOf(third, first, second),
            active = emptyList(),
            after = now,
        )

        assertEquals(listOf("first", "second", "third"), cohort.map { it.alarmId })
        assertEquals(
            List(3) { Instant.parse("2026-08-09T17:00:00Z") },
            cohort.map { it.effectiveAt },
        )
    }

    @Test
    fun laterAlarm_isNotIncludedInEarliestSameTimeCohort() {
        val first = alarm("first", LocalTime.of(17, 0))
        val tied = alarm("tied", LocalTime.of(17, 0))
        val later = alarm("later", LocalTime.of(17, 1))

        val cohort = planCompetingOccurrences(
            alarms = listOf(later, tied, first),
            active = emptyList(),
            after = now,
        )

        assertEquals(listOf("first", "tied"), cohort.map { it.alarmId })
    }

    @Test
    fun ringingOccurrenceWinsOverScheduledSiblingAtSameTime() {
        val scheduledAlarm = alarm("a-scheduled", LocalTime.of(17, 0))
        val ringingAlarm = alarm("z-ringing", LocalTime.of(17, 0))
        val scheduled = occurrence(scheduledAlarm, "2026-08-09T17:00:00Z")
        val ringing = occurrence(
            ringingAlarm,
            "2026-08-09T17:00:00Z",
            state = OccurrenceState.RINGING,
        )

        assertEquals(ringing.id, chooseNextOccurrence(listOf(scheduled, ringing), null)?.id)
    }

    @Test
    fun sameTimeQueue_keepsOneScheduledHeadAndDurablyQueuesSiblings() {
        val first = occurrence(alarm("first", LocalTime.of(17, 0)), "2026-08-09T17:00:00Z")
        val second = occurrence(alarm("second", LocalTime.of(17, 0)), "2026-08-09T17:00:00Z")
        val third = occurrence(alarm("third", LocalTime.of(17, 0)), "2026-08-09T17:00:00Z")

        val normalized = normalizeSameTimeQueue(listOf(third, second, first), now)
            .associateBy(AlarmOccurrence::alarmId)

        assertEquals(OccurrenceState.SCHEDULED, normalized.getValue("first").state)
        assertEquals(OccurrenceState.QUEUED, normalized.getValue("second").state)
        assertEquals(OccurrenceState.QUEUED, normalized.getValue("third").state)
    }

    @Test
    fun overdueQueuedSiblings_arePromotedInsteadOfBeingLostAsMissed() {
        val first = occurrence(
            alarm("first", LocalTime.of(11, 0)),
            "2026-08-09T11:00:00Z",
            state = OccurrenceState.QUEUED,
        )
        val second = occurrence(
            alarm("second", LocalTime.of(11, 0)),
            "2026-08-09T11:00:00Z",
            state = OccurrenceState.QUEUED,
        )

        val normalized = normalizeSameTimeQueue(listOf(second, first), now)
            .associateBy(AlarmOccurrence::alarmId)
        val promotedAt = now.plusSeconds(1)

        assertEquals(OccurrenceState.SCHEDULED, normalized.getValue("first").state)
        assertEquals(OccurrenceState.QUEUED, normalized.getValue("second").state)
        assertEquals(promotedAt, normalized.getValue("first").effectiveAt)
        assertEquals(promotedAt, normalized.getValue("second").effectiveAt)
    }

    @Test
    fun ringingHead_isPreservedWhileSameTimeSiblingBecomesQueued() {
        val scheduled = occurrence(
            alarm("a-scheduled", LocalTime.of(17, 0)),
            "2026-08-09T17:00:00Z",
        )
        val ringing = occurrence(
            alarm("z-ringing", LocalTime.of(17, 0)),
            "2026-08-09T17:00:00Z",
            state = OccurrenceState.RINGING,
        )

        val normalized = normalizeSameTimeQueue(listOf(scheduled, ringing), now)
            .associateBy(AlarmOccurrence::alarmId)

        assertEquals(OccurrenceState.RINGING, normalized.getValue("z-ringing").state)
        assertEquals(OccurrenceState.QUEUED, normalized.getValue("a-scheduled").state)
    }

    private fun alarm(id: String, time: LocalTime): AlarmDefinition = AlarmDefinition(
        id = id,
        label = id,
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 9),
            rule = RecurrenceRule.Daily(time),
        ),
        createdAt = now,
        updatedAt = now,
    )

    private fun occurrence(
        alarm: AlarmDefinition,
        scheduledAt: String,
        adjustedAt: String? = null,
        state: OccurrenceState = OccurrenceState.SCHEDULED,
    ): AlarmOccurrence = AlarmOccurrence(
        id = "${alarm.id}-occurrence",
        alarmId = alarm.id,
        alarmRevision = alarm.revision,
        scheduledAt = Instant.parse(scheduledAt),
        adjustedAt = adjustedAt?.let(Instant::parse),
        state = state,
        createdAt = now,
        updatedAt = now,
    )

    private fun adjustment(
        alarm: AlarmDefinition,
        scheduledAt: Instant,
        adjustedAt: Instant,
    ) = OccurrenceAdjustmentEntity(
        id = "${alarm.id}:${scheduledAt.toEpochMilli()}",
        alarmId = alarm.id,
        alarmRevision = alarm.revision,
        scheduleFingerprint = alarm.schedule.toString(),
        scheduledAtEpochMilli = scheduledAt.toEpochMilli(),
        adjustedAtEpochMilli = adjustedAt.toEpochMilli(),
        updatedAtEpochMilli = now.toEpochMilli(),
    )
}
