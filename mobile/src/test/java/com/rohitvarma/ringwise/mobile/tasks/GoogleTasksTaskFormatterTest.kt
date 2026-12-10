package com.rohitvarma.ringwise.mobile.tasks

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleTasksTaskFormatterTest {
    @Test
    fun `monthly task notes list every selected calendar date`() {
        val alarm = AlarmDefinition(
            id = "rent",
            label = "Pay rent",
            enabled = true,
            schedule = Schedule(
                zoneId = ZoneId.of("UTC"),
                startDate = LocalDate.of(2026, 8, 1),
                rule = RecurrenceRule.Monthly(
                    time = LocalTime.of(9, 0),
                    pattern = MonthlyPattern.DaysOfMonth(setOf(1, 2, 3)),
                ),
            ),
            createdAt = Instant.parse("2026-08-01T00:00:00Z"),
            updatedAt = Instant.parse("2026-08-01T00:00:00Z"),
        )

        val task = GoogleTasksTaskFormatter.draft(
            alarm,
            Instant.parse("2026-09-01T09:00:00Z"),
        )

        assertTrue(task.notes.contains("Schedule: Monthly, days 1, 2, 3 · forever"))
    }
}
