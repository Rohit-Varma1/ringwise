package com.rohitvarma.ringwise.mobile

import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AlarmSummaryTest {
    private val today = LocalDate.of(2026, 8, 9)

    @Test
    fun activeSchedule_omitsOldStartDate() {
        val schedule = dailySchedule(startDate = LocalDate.of(2025, 2, 24))

        assertEquals("Every day · Forever", scheduleSummary(schedule, today))
    }

    @Test
    fun futureSchedule_keepsMeaningfulStartDate() {
        val schedule = dailySchedule(startDate = LocalDate.of(2026, 8, 20))

        val summary = scheduleSummary(schedule, today)
        assertTrue(summary.startsWith("Every day · starts "))
        assertTrue(summary.endsWith(" · Forever"))
    }

    @Test
    fun monthlySchedule_listsAllSelectedCalendarDates() {
        val schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = today,
            rule = RecurrenceRule.Monthly(
                LocalTime.of(9, 50),
                MonthlyPattern.DaysOfMonth(setOf(1, 2, 3)),
            ),
        )

        assertEquals("Monthly · days 1, 2, 3 · Forever", scheduleSummary(schedule, today))
    }

    @Test
    fun nextAlarmPreview_marksContinuingSchedule() {
        val preview = nextOccurrencePreview(
            schedule = dailySchedule(startDate = today),
            after = Instant.parse("2026-08-09T00:00:00Z"),
        )

        assertEquals(3, preview.occurrences.size)
        assertTrue(preview.hasMore)
    }

    @Test
    fun nextAlarmPreview_doesNotMarkScheduleThatEndsAtThirdOccurrence() {
        val preview = nextOccurrencePreview(
            schedule = dailySchedule(startDate = today).copy(maxOccurrences = 3),
            after = Instant.parse("2026-08-09T00:00:00Z"),
        )

        assertEquals(3, preview.occurrences.size)
        assertFalse(preview.hasMore)
    }

    private fun dailySchedule(startDate: LocalDate): Schedule = Schedule(
        zoneId = ZoneId.of("America/New_York"),
        startDate = startDate,
        rule = RecurrenceRule.Daily(LocalTime.of(9, 50)),
    )
}
