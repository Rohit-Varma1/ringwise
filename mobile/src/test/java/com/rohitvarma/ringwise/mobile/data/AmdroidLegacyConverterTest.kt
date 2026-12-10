package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class AmdroidLegacyConverterTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = Instant.parse("2026-08-09T16:00:00Z")

    @Test
    fun conversion_mapsCurrentRowsAndMergesComplementaryAlternateDayPair() {
        val rows = listOf(
            record(
                id = 4,
                label = "Wake up",
                recurrence = 0,
                days = setOf(
                    DayOfWeek.MONDAY,
                    DayOfWeek.TUESDAY,
                    DayOfWeek.WEDNESDAY,
                    DayOfWeek.THURSDAY,
                    DayOfWeek.FRIDAY,
                ),
            ),
            record(
                id = 512,
                label = "Water front garden plants",
                hour = 19,
                minute = 20,
                recurrence = 1,
                rule = "FREQ=DAILY;INTERVAL=2;WKST=SU",
                startDate = LocalDate.of(2026, 7, 3),
            ),
            record(
                id = 513,
                label = "Water back garden plants",
                hour = 19,
                minute = 20,
                recurrence = 1,
                rule = "FREQ=DAILY;INTERVAL=2;WKST=SU",
                startDate = LocalDate.of(2026, 7, 4),
            ),
            record(
                id = 76,
                label = "Pay monthly bill",
                recurrence = 1,
                rule = "FREQ=MONTHLY;COUNT=2;WKST=SU",
                startDate = LocalDate.of(2026, 8, 27),
                enabled = false,
            ),
            record(
                id = 354,
                label = "Future one time",
                recurrence = 2,
                legacyDate = LocalDate.of(2026, 8, 12),
            ),
            record(
                id = 311,
                label = "Expired one time",
                recurrence = 2,
                legacyDate = LocalDate.of(2026, 7, 13),
            ),
            record(
                id = 400,
                label = "Two appointment dates",
                recurrence = 3,
                legacyDate = LocalDate.of(2026, 8, 10),
            ),
            record(
                id = 401,
                label = "Two appointment dates",
                recurrence = 3,
                legacyDate = LocalDate.of(2026, 8, 12),
            ),
            record(id = 234, label = "", recurrence = 4),
        )
        val snapshot = AmdroidLegacySnapshot(
            alarms = rows,
            snoozeChoices = listOf(45, 15, 5, 60, 30, 20, 10),
            usualSnoozeMinutes = 20,
        )

        val result = AmdroidLegacyConverter.convert(snapshot, now, zone)

        assertEquals(5, result.alarms.size)
        assertEquals(1, result.report.mergedRotatingPairCount)
        assertEquals(1, result.report.skippedExpiredCount)
        assertEquals(1, result.report.skippedUnsupportedCount)
        assertEquals(listOf(5, 10, 15, 20, 30, 45, 60), result.settings.snoozeChoices)
        assertEquals(20, result.settings.lastUsedSnoozeMinutes)

        val rotating = result.alarms.single { it.rotationPlan != null }
        assertEquals("Garden plants · alternating", rotating.label)
        assertEquals(
            "Water back garden plants",
            requireNotNull(rotating.rotationPlan).stepAt(rotating.rotationPosition).title,
        )
        assertEquals(RecurrenceRule.Daily(java.time.LocalTime.of(19, 20)), rotating.schedule.rule)

        val monthly = result.alarms.single { it.label == "Pay monthly bill" }
        val monthlyRule = monthly.schedule.rule as RecurrenceRule.Monthly
        assertEquals(MonthlyPattern.DayOfMonth(27), monthlyRule.pattern)
        assertEquals(2, monthly.schedule.maxOccurrences)
        assertTrue(!monthly.enabled)

        val specific = result.alarms.single { it.label == "Two appointment dates" }
        assertEquals(
            setOf(LocalDate.of(2026, 8, 10), LocalDate.of(2026, 8, 12)),
            (specific.schedule.rule as RecurrenceRule.SpecificDates).dates,
        )
    }

    @Test
    fun conversion_doesNotMergeUnrelatedAlternateDayAlarmsAtTheSameTime() {
        val snapshot = AmdroidLegacySnapshot(
            alarms = listOf(
                record(
                    id = 10,
                    label = "Water the plants",
                    recurrence = 1,
                    rule = "FREQ=DAILY;INTERVAL=2",
                    startDate = LocalDate.of(2026, 8, 9),
                ),
                record(
                    id = 11,
                    label = "Call the pharmacy",
                    recurrence = 1,
                    rule = "FREQ=DAILY;INTERVAL=2",
                    startDate = LocalDate.of(2026, 8, 10),
                ),
            ),
            snoozeChoices = SnoozeConfiguration.DEFAULT_CHOICES,
            usualSnoozeMinutes = null,
        )

        val result = AmdroidLegacyConverter.convert(snapshot, now, zone)

        assertEquals(2, result.alarms.size)
        assertEquals(0, result.report.mergedRotatingPairCount)
        assertTrue(result.alarms.all { it.rotationPlan == null })
    }

    private fun record(
        id: Long,
        label: String,
        hour: Int = 8,
        minute: Int = 0,
        recurrence: Int,
        days: Set<DayOfWeek> = emptySet(),
        rule: String? = null,
        startDate: LocalDate = LocalDate.of(2026, 8, 9),
        legacyDate: LocalDate = startDate,
        enabled: Boolean = true,
    ) = AmdroidAlarmRecord(
        sourceId = id,
        label = label,
        hour = hour,
        minute = minute,
        days = days,
        enabled = enabled,
        recurrenceCode = recurrence,
        advancedRule = rule,
        advancedStartDateEpochMilli = startDate.atStartOfDay(zone).toInstant().toEpochMilli(),
        year = legacyDate.year,
        zeroBasedMonth = legacyDate.monthValue - 1,
        dayOfMonth = legacyDate.dayOfMonth,
        interval = 1_800,
        intervalFrom = 0,
        intervalTo = 2_359,
    )
}
