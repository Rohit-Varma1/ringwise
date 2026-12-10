package com.rohitvarma.ringwise.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId

class NextOccurrenceCalculatorTest {
    private val newYork = ZoneId.of("America/New_York")

    @Test
    fun daily_returnsTodayWhenTimeIsStillAhead() {
        val schedule = Schedule(
            zoneId = newYork,
            startDate = LocalDate.of(2026, 8, 1),
            rule = RecurrenceRule.Daily(LocalTime.of(7, 30)),
        )

        assertEquals(
            Instant.parse("2026-08-09T11:30:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-09T10:00:00Z"),
            ),
        )
    }

    @Test
    fun everyTwoDays_usesScheduleStartAsAnchor() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 1),
            rule = RecurrenceRule.Daily(LocalTime.of(8, 0), everyDays = 2),
        )

        assertEquals(
            Instant.parse("2026-08-03T08:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-02T12:00:00Z"),
            ),
        )
    }

    @Test
    fun everyTwoWeeks_honorsSelectedWeekdays() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 3), // Monday, anchor week
            rule = RecurrenceRule.Weekly(
                time = LocalTime.of(6, 45),
                days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
                everyWeeks = 2,
            ),
        )

        assertEquals(
            Instant.parse("2026-08-17T06:45:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-05T07:00:00Z"),
            ),
        )
    }

    @Test
    fun specificDates_skipsExcludedDates() {
        val first = LocalDate.of(2026, 8, 10)
        val second = LocalDate.of(2026, 8, 12)
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = first,
            rule = RecurrenceRule.SpecificDates(
                time = LocalTime.of(9, 0),
                dates = setOf(first, second),
            ),
            excludedDates = setOf(first),
        )

        assertEquals(
            Instant.parse("2026-08-12T09:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-09T00:00:00Z"),
            ),
        )
    }

    @Test
    fun hourlyWindow_returnsNextSlotWithinTheWindow() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 1),
            rule = RecurrenceRule.HourlyWindow(
                startTime = LocalTime.of(8, 0),
                endTimeInclusive = LocalTime.of(16, 0),
                everyHours = 2,
                days = setOf(DayOfWeek.MONDAY),
            ),
        )

        assertEquals(
            Instant.parse("2026-08-10T12:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-10T10:00:00Z"),
            ),
        )
    }

    @Test
    fun onOffCycle_repeatsFromItsAnchor() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 1),
            rule = RecurrenceRule.OnOffCycle(
                time = LocalTime.of(5, 30),
                onDays = 2,
                offDays = 2,
            ),
        )

        assertEquals(
            Instant.parse("2026-08-05T05:30:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-02T06:00:00Z"),
            ),
        )
    }

    @Test
    fun springDstGap_movesToFirstValidWallTime() {
        val date = LocalDate.of(2026, 3, 8)
        val schedule = Schedule(
            zoneId = newYork,
            startDate = date,
            rule = RecurrenceRule.Once(date, LocalTime.of(2, 30)),
        )

        assertEquals(
            Instant.parse("2026-03-08T07:30:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-03-08T05:00:00Z"),
            ),
        )
    }

    @Test
    fun fallDstOverlap_usesEarlierOffset() {
        val date = LocalDate.of(2026, 11, 1)
        val schedule = Schedule(
            zoneId = newYork,
            startDate = date,
            rule = RecurrenceRule.Once(date, LocalTime.of(1, 30)),
        )

        assertEquals(
            Instant.parse("2026-11-01T05:30:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-11-01T04:00:00Z"),
            ),
        )
    }

    @Test
    fun expiredSchedule_hasNoNextOccurrence() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 1),
            endDateInclusive = LocalDate.of(2026, 8, 2),
            rule = RecurrenceRule.Daily(LocalTime.of(7, 0)),
        )

        assertNull(
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-02T08:00:00Z"),
            ),
        )
    }

    @Test
    fun monthlyDay_clampsToLastDayOfShortMonth() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 1, 31),
            rule = RecurrenceRule.Monthly(
                time = LocalTime.of(8, 0),
                pattern = MonthlyPattern.DayOfMonth(31),
            ),
        )

        assertEquals(
            Instant.parse("2026-02-28T08:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-01-31T09:00:00Z"),
            ),
        )
    }

    @Test
    fun monthlyDays_supportSeveralDatesInsideOneAlarm() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 1, 1),
            rule = RecurrenceRule.Monthly(
                time = LocalTime.of(8, 0),
                pattern = MonthlyPattern.DaysOfMonth(setOf(1, 2, 3)),
            ),
        )

        assertEquals(
            Instant.parse("2026-01-02T08:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-01-01T09:00:00Z"),
            ),
        )
        assertEquals(
            Instant.parse("2026-02-01T08:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-01-03T09:00:00Z"),
            ),
        )
    }

    @Test
    fun monthlyDays_clampInvalidDatesToOneLastDayOccurrence() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 1, 30),
            rule = RecurrenceRule.Monthly(
                time = LocalTime.of(8, 0),
                pattern = MonthlyPattern.DaysOfMonth(setOf(30, 31)),
            ),
        )

        assertEquals(
            Instant.parse("2026-02-28T08:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-01-31T09:00:00Z"),
            ),
        )
    }

    private fun monthlyDates(pattern: MonthlyPattern, count: Int): List<LocalDate> {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 10, 1),
            rule = RecurrenceRule.Monthly(time = LocalTime.of(9, 0), pattern = pattern),
        )
        var after = Instant.parse("2026-10-01T00:00:00Z")
        return List(count) {
            val next = requireNotNull(NextOccurrenceCalculator.nextAfter(schedule, after))
            after = next
            next.atZone(ZoneId.of("UTC")).toLocalDate()
        }
    }

    @Test
    fun monthlyNthWeekday_dayAfterSecondSaturdayIsTheSecondWeekendSunday() {
        // November 2026 starts on a Sunday: its second Saturday is the 14th, so the Sunday after
        // it is the 15th (the third Sunday), not the second Sunday (the 8th).
        assertEquals(
            listOf(
                LocalDate.of(2026, 10, 11),
                LocalDate.of(2026, 11, 15),
                LocalDate.of(2026, 12, 13),
                LocalDate.of(2027, 1, 10),
                LocalDate.of(2027, 2, 14),
            ),
            monthlyDates(MonthlyPattern.NthWeekday(2, DayOfWeek.SATURDAY, dayOffset = 1), 5),
        )
        assertEquals(
            listOf(
                LocalDate.of(2026, 10, 10),
                LocalDate.of(2026, 11, 14),
                LocalDate.of(2026, 12, 12),
            ),
            monthlyDates(MonthlyPattern.NthWeekday(2, DayOfWeek.SATURDAY), 3),
        )
    }

    @Test
    fun monthlyNthWeekday_shiftCanCrossIntoTheNextMonth() {
        // The fifth Saturday of October 2026 is the 31st; the day after it is November 1. Months
        // without a fifth Saturday have no occurrence.
        val dates = monthlyDates(MonthlyPattern.NthWeekday(5, DayOfWeek.SATURDAY, dayOffset = 1), 2)
        assertEquals(LocalDate.of(2026, 11, 1), dates[0])
        assertEquals(DayOfWeek.SUNDAY, dates[1].dayOfWeek)
        assertEquals(LocalDate.of(2027, 1, 31), dates[1])
    }

    @Test
    fun monthlyNthWeekday_dayBeforeLastSunday() {
        assertEquals(
            listOf(LocalDate.of(2026, 10, 24), LocalDate.of(2026, 11, 28), LocalDate.of(2026, 12, 26)),
            monthlyDates(MonthlyPattern.NthWeekday(-1, DayOfWeek.SUNDAY, dayOffset = -1), 3),
        )
    }

    @Test
    fun monthlyNthWeekday_supportsLastAndEveryNMonths() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 1, 1),
            rule = RecurrenceRule.Monthly(
                time = LocalTime.of(9, 30),
                pattern = MonthlyPattern.NthWeekday(-1, DayOfWeek.FRIDAY),
                everyMonths = 2,
            ),
        )

        assertEquals(
            Instant.parse("2026-03-27T09:30:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-01-31T00:00:00Z"),
            ),
        )
    }

    @Test
    fun yearlyLeapDay_canClampOrSkip() {
        val clampSchedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2024, 2, 29),
            rule = RecurrenceRule.Yearly(
                time = LocalTime.of(7, 0),
                month = Month.FEBRUARY,
                dayOfMonth = 29,
                overflowPolicy = DateOverflowPolicy.CLAMP_TO_LAST_DAY,
            ),
        )
        val skipSchedule = clampSchedule.copy(
            rule = (clampSchedule.rule as RecurrenceRule.Yearly).copy(
                overflowPolicy = DateOverflowPolicy.SKIP,
            ),
        )

        assertEquals(
            Instant.parse("2025-02-28T07:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                clampSchedule,
                Instant.parse("2024-03-01T00:00:00Z"),
            ),
        )
        assertEquals(
            Instant.parse("2028-02-29T07:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                skipSchedule,
                Instant.parse("2024-03-01T00:00:00Z"),
            ),
        )
    }

    @Test
    fun yearlySeveralDates_ringInsideOneAnnualMonth() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 1),
            rule = RecurrenceRule.Yearly(
                time = LocalTime.of(7, 0),
                month = Month.AUGUST,
                daysOfMonth = setOf(15, 16),
            ),
        )

        assertEquals(
            Instant.parse("2026-08-15T07:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-14T12:00:00Z"),
            ),
        )
        assertEquals(
            Instant.parse("2026-08-16T07:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-15T07:00:00Z"),
            ),
        )
        assertEquals(
            Instant.parse("2027-08-15T07:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-16T07:00:00Z"),
            ),
        )
    }

    @Test
    fun afterNOccurrences_stopsWithoutAnEndDate() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 1),
            rule = RecurrenceRule.Daily(LocalTime.of(7, 0)),
            maxOccurrences = 3,
        )

        assertEquals(
            Instant.parse("2026-08-03T07:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-02T07:00:00Z"),
            ),
        )
        assertNull(
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-03T07:00:00Z"),
            ),
        )
    }

    @Test
    fun fixedMinuteInterval_repeatsAcrossMidnightAndStopsAfterCount() {
        val schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 15),
            rule = RecurrenceRule.FixedInterval(
                startTime = LocalTime.of(23, 45),
                everyMinutes = 15,
            ),
            maxOccurrences = 4,
        )

        assertEquals(
            Instant.parse("2026-08-16T00:00:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-15T23:45:00Z"),
            ),
        )
        assertEquals(
            Instant.parse("2026-08-16T00:30:00Z"),
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-16T00:15:00Z"),
            ),
        )
        assertNull(
            NextOccurrenceCalculator.nextAfter(
                schedule,
                Instant.parse("2026-08-16T00:30:00Z"),
            ),
        )
    }
}
