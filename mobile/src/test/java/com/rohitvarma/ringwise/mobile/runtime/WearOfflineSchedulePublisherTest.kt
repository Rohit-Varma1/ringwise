package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.RotationPlan
import com.rohitvarma.ringwise.core.RotationStep
import com.rohitvarma.ringwise.core.Schedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class WearOfflineSchedulePublisherTest {
    private val now = Instant.parse("2026-08-15T12:00:00Z")
    private val upstairs = RotationStep("up", "Vacuum upstairs")
    private val downstairs = RotationStep("down", "Vacuum downstairs")

    @Test
    fun persistedRotationStepIsKeptThenFutureStepsAdvance() {
        val alarm = rotatingAlarm(rotationPosition = 1, revision = 2)
        val active = occurrence(
            id = "active",
            alarm = alarm,
            day = 15,
            rotationPosition = 0,
            rotationStep = upstairs,
        )
        val generatedTomorrow = occurrence(
            id = "tomorrow",
            alarm = alarm,
            day = 16,
            rotationPosition = 1,
            rotationStep = downstairs,
        )
        // The generic upcoming preview uses the same persisted cursor again. The
        // offline snapshot builder must simulate the following advancement.
        val generatedDayAfter = occurrence(
            id = "day-after",
            alarm = alarm,
            day = 17,
            rotationPosition = 1,
            rotationStep = downstairs,
        )

        val snapshots = buildWearOfflineSnapshots(
            rows = listOf(active, generatedTomorrow, generatedDayAfter).map {
                UpcomingAlarmRow(alarm, it)
            },
            activeOccurrenceIds = setOf(active.id),
        )

        assertEquals(listOf("Vacuum upstairs", "Vacuum downstairs", "Vacuum upstairs"), snapshots.map { it.title })
    }

    @Test
    fun unscheduledAlarmStartsAtItsCurrentRotationCursor() {
        val alarm = rotatingAlarm(rotationPosition = 0, revision = 1)
        val first = occurrence("first", alarm, 15, 0, upstairs)
        val second = occurrence("second", alarm, 16, 0, upstairs)

        val snapshots = buildWearOfflineSnapshots(
            rows = listOf(first, second).map { UpcomingAlarmRow(alarm, it) },
            activeOccurrenceIds = emptySet(),
        )

        assertEquals(listOf("Vacuum upstairs", "Vacuum downstairs"), snapshots.map { it.title })
    }

    @Test
    fun eachOccurrenceCarriesWhenItsAlarmRingsNext() {
        // The watch shows it as ↻1d and stops its move-later dial short of it.
        val alarm = rotatingAlarm(rotationPosition = 0, revision = 1)
        val today = occurrence("today", alarm, 15, 0, upstairs)

        val snapshot = buildWearOfflineSnapshots(listOf(UpcomingAlarmRow(alarm, today)), emptySet()).single()

        assertEquals(Instant.parse("2026-08-16T13:00:00Z"), snapshot.nextScheduledAt)
    }

    @Test
    fun nextAlarmSummaryIsKeptBeyondOfflineRingingHorizon() {
        val alarm = rotatingAlarm(rotationPosition = 1, revision = 3)
        val scheduledAt = Instant.parse("2026-08-29T13:00:00Z")
        val adjustedAt = scheduledAt.plusSeconds(20 * 60L)
        val nextOccurrence = occurrence(
            id = "next-future",
            alarm = alarm,
            day = 29,
            rotationPosition = 1,
            rotationStep = downstairs,
        ).copy(adjustedAt = adjustedAt)
        val laterOccurrence = occurrence(
            id = "later-future",
            alarm = alarm,
            day = 30,
            rotationPosition = 0,
            rotationStep = upstairs,
        )

        val payload = buildWearOfflineSchedulePayload(
            // The builder itself guarantees chronological output rather than
            // depending on a caller to preserve queue ordering.
            rows = listOf(laterOccurrence, nextOccurrence).map { UpcomingAlarmRow(alarm, it) },
            activeOccurrenceIds = emptySet(),
            horizonThrough = now.plusSeconds(7 * 24 * 60 * 60L),
        )

        assertEquals("Vacuum downstairs", payload.nextAlarm?.title)
        assertEquals(scheduledAt, payload.nextAlarm?.scheduledAt)
        assertEquals(adjustedAt, payload.nextAlarm?.effectiveAt)
        assertEquals(emptyList<WearOfflineOccurrenceSnapshot>(), payload.offlineOccurrences)
    }

    private fun rotatingAlarm(rotationPosition: Long, revision: Long): AlarmDefinition =
        AlarmDefinition(
            id = "vacuum",
            label = "Vacuuming",
            enabled = true,
            schedule = Schedule(
                zoneId = ZoneId.of("UTC"),
                startDate = LocalDate.of(2026, 8, 15),
                rule = RecurrenceRule.Daily(LocalTime.of(13, 0)),
            ),
            rotationPlan = RotationPlan(listOf(upstairs, downstairs)),
            rotationPosition = rotationPosition,
            revision = revision,
            createdAt = now,
            updatedAt = now,
        )

    private fun occurrence(
        id: String,
        alarm: AlarmDefinition,
        day: Int,
        rotationPosition: Long,
        rotationStep: RotationStep,
    ): AlarmOccurrence = AlarmOccurrence(
        id = id,
        alarmId = alarm.id,
        alarmRevision = alarm.revision,
        scheduledAt = Instant.parse("2026-08-${day.toString().padStart(2, '0')}T13:00:00Z"),
        rotationPosition = rotationPosition,
        rotationStep = rotationStep,
        createdAt = now,
        updatedAt = now,
    )
}
