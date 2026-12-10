package com.rohitvarma.ringwise.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class OccurrencePlannerTest {
    private val now = Instant.parse("2026-08-09T12:00:00Z")

    @Test
    fun choosesEarliestEnabledAlarm() {
        val later = alarm("later", LocalTime.of(14, 0))
        val earlier = alarm("earlier", LocalTime.of(13, 0))
        val disabled = alarm("disabled", LocalTime.of(12, 30), enabled = false)

        val occurrence = OccurrencePlanner.next(listOf(later, disabled, earlier), now)

        assertEquals("earlier", occurrence?.alarmId)
        assertEquals(Instant.parse("2026-08-09T13:00:00Z"), occurrence?.scheduledAt)
    }

    @Test
    fun snapshotsCurrentRotationStep() {
        val alarm = alarm("vacuum", LocalTime.of(13, 0)).copy(
            rotationPlan = RotationPlan(
                listOf(
                    RotationStep("up", "Vacuum upstairs"),
                    RotationStep("down", "Vacuum downstairs"),
                ),
            ),
            rotationPosition = 1,
        )

        val occurrence = requireNotNull(OccurrencePlanner.next(listOf(alarm), now))

        assertEquals(1L, occurrence.rotationPosition)
        assertEquals("down", occurrence.rotationStep?.id)
    }

    @Test
    fun sameInputProducesStableOccurrenceId() {
        val alarm = alarm("stable", LocalTime.of(13, 0))

        val first = OccurrencePlanner.next(listOf(alarm), now)
        val second = OccurrencePlanner.next(listOf(alarm), now, createdAt = now.plusSeconds(10))

        assertNotNull(first)
        assertEquals(first?.id, second?.id)
        assertFalse(first?.id.isNullOrBlank())
    }

    @Test
    fun stableIdCanBeRebuiltAfterRotationAdvancesAlarmRevision() {
        val advanced = alarm("rotating", LocalTime.of(13, 0)).copy(revision = 2)
        val occurrence = requireNotNull(OccurrencePlanner.next(listOf(advanced), now))

        assertEquals(
            occurrence.id,
            OccurrencePlanner.stableId(
                alarmId = advanced.id,
                alarmRevision = advanced.revision,
                trigger = occurrence.scheduledAt,
            ),
        )
    }

    @Test
    fun excludedOccurrenceId_advancesToFollowingScheduleSlot() {
        val alarm = alarm("medicine", LocalTime.of(13, 0))
        val first = requireNotNull(OccurrencePlanner.next(listOf(alarm), now))

        val following = OccurrencePlanner.nextExcluding(
            alarm = alarm,
            after = now,
            excludedOccurrenceIds = setOf(first.id),
        )

        assertEquals(Instant.parse("2026-08-10T13:00:00Z"), following?.scheduledAt)
    }

    @Test
    fun restorableSkip_isEarliestFutureSkipForCurrentAlarmRevision() {
        val alarm = alarm("medicine", LocalTime.of(13, 0)).copy(revision = 3)
        val past = occurrence(alarm, "past", "2026-08-09T11:00:00Z")
        val later = occurrence(alarm, "later", "2026-08-10T13:00:00Z")
        val earlier = occurrence(alarm, "earlier", "2026-08-09T13:00:00Z")
        val oldRevision = occurrence(
            alarm.copy(revision = 2),
            "old-revision",
            "2026-08-09T12:30:00Z",
        )
        val otherAlarm = occurrence(
            alarm("other", LocalTime.of(12, 15)),
            "other",
            "2026-08-09T12:15:00Z",
        )

        val result = OccurrencePlanner.nextRestorableSkip(
            alarm = alarm,
            occurrences = listOf(past, later, oldRevision, otherAlarm, earlier),
            after = now,
        )

        assertEquals("earlier", result?.id)
    }

    @Test
    fun restorableSkip_ignoresNonSkippedAndDisabledAlarm() {
        val enabled = alarm("medicine", LocalTime.of(13, 0))
        val scheduled = occurrence(enabled, "scheduled", "2026-08-09T13:00:00Z")
            .copy(state = OccurrenceState.SCHEDULED)

        assertEquals(
            null,
            OccurrencePlanner.nextRestorableSkip(enabled, listOf(scheduled), now),
        )
        assertEquals(
            null,
            OccurrencePlanner.nextRestorableSkip(
                enabled.copy(enabled = false),
                listOf(scheduled.copy(state = OccurrenceState.SKIPPED)),
                now,
            ),
        )
    }

    private fun occurrence(
        alarm: AlarmDefinition,
        id: String,
        scheduledAt: String,
    ): AlarmOccurrence = AlarmOccurrence(
        id = id,
        alarmId = alarm.id,
        alarmRevision = alarm.revision,
        scheduledAt = Instant.parse(scheduledAt),
        state = OccurrenceState.SKIPPED,
        createdAt = now.minusSeconds(60),
        updatedAt = now,
    )

    private fun alarm(
        id: String,
        time: LocalTime,
        enabled: Boolean = true,
    ): AlarmDefinition = AlarmDefinition(
        id = id,
        label = id,
        enabled = enabled,
        schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 1),
            rule = RecurrenceRule.Daily(time),
        ),
        createdAt = now.minusSeconds(60),
        updatedAt = now,
    )
}
