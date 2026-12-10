package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AlarmSkipControllerTest {
    private val now = Instant.parse("2026-08-14T12:00:00Z")
    private val alarm = AlarmDefinition(
        id = "daily",
        label = "Daily alarm",
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 14),
            rule = RecurrenceRule.Daily(LocalTime.of(13, 0)),
        ),
        createdAt = now,
        updatedAt = now,
    )

    @Test
    fun selectedFutureOccurrenceIsReturnedInsteadOfTheAlarmsFirstOccurrence() {
        val selected = Instant.parse("2026-08-16T13:00:00Z")

        val occurrence = planExactOccurrenceToSkip(
            alarm = alarm,
            scheduledAt = selected,
            now = now,
            skippedIds = emptySet(),
            adjustedAt = null,
        )

        assertEquals(selected, occurrence?.scheduledAt)
    }

    @Test
    fun selectedOccurrenceKeepsItsUpcomingAdjustment() {
        val selected = Instant.parse("2026-08-16T13:00:00Z")
        val adjusted = Instant.parse("2026-08-16T13:20:00Z")

        val occurrence = planExactOccurrenceToSkip(
            alarm = alarm,
            scheduledAt = selected,
            now = now,
            skippedIds = emptySet(),
            adjustedAt = adjusted,
        )

        assertEquals(adjusted, occurrence?.effectiveAt)
    }

    @Test
    fun alreadySkippedOrOffScheduleSelectionIsRejected() {
        val selected = Instant.parse("2026-08-16T13:00:00Z")
        val selectedId = OccurrencePlanner.stableId(alarm.id, alarm.revision, selected)

        assertNull(
            planExactOccurrenceToSkip(
                alarm = alarm,
                scheduledAt = selected,
                now = now,
                skippedIds = setOf(selectedId),
                adjustedAt = null,
            ),
        )
        assertNull(
            planExactOccurrenceToSkip(
                alarm = alarm,
                scheduledAt = Instant.parse("2026-08-16T13:05:00Z"),
                now = now,
                skippedIds = emptySet(),
                adjustedAt = null,
            ),
        )
    }
}
