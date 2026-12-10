package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.DateOverflowPolicy
import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.core.RotationPlan
import com.rohitvarma.ringwise.core.RotationStep
import com.rohitvarma.ringwise.core.Schedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId

class AlarmEntityMapperTest {
    @Test
    fun weeklyRotatingAlarm_roundTripsWithoutLosingSemantics() {
        val alarm = AlarmDefinition(
            id = "alarm-1",
            label = "Vacuuming",
            enabled = true,
            schedule = Schedule(
                zoneId = ZoneId.of("America/New_York"),
                startDate = LocalDate.of(2026, 8, 10),
                endDateInclusive = LocalDate.of(2027, 1, 1),
                maxOccurrences = 40,
                excludedDates = setOf(LocalDate.of(2026, 12, 25)),
                rule = RecurrenceRule.Weekly(
                    time = LocalTime.of(8, 15),
                    days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
                    everyWeeks = 2,
                ),
            ),
            rotationPlan = RotationPlan(
                steps = listOf(
                    RotationStep("up", "Vacuum upstairs"),
                    RotationStep("down", "Vacuum downstairs", repeatCount = 2),
                ),
                advanceMode = RotationAdvanceMode.ON_CONFIRMED_COMPLETION,
            ),
            rotationPosition = 7,
            revision = 3,
            createdAt = Instant.parse("2026-08-09T12:00:00Z"),
            updatedAt = Instant.parse("2026-08-09T13:00:00Z"),
        )

        val (entity, steps) = AlarmEntityMapper.toEntities(alarm)
        val restored = AlarmEntityMapper.toDomain(AlarmWithSteps(entity, steps.reversed()))

        assertEquals(alarm, restored)
    }

    @Test
    fun everyRuleType_roundTrips() {
        val rules = listOf(
            RecurrenceRule.Once(LocalDate.of(2026, 8, 20), LocalTime.of(7, 0)),
            RecurrenceRule.Daily(LocalTime.of(7, 5), everyDays = 3),
            RecurrenceRule.Monthly(
                LocalTime.of(8, 10),
                MonthlyPattern.DayOfMonth(31, DateOverflowPolicy.SKIP),
                everyMonths = 2,
            ),
            RecurrenceRule.Monthly(
                LocalTime.of(8, 15),
                MonthlyPattern.DaysOfMonth(setOf(1, 2, 3)),
            ),
            RecurrenceRule.Monthly(
                LocalTime.of(8, 20),
                MonthlyPattern.NthWeekday(-1, DayOfWeek.FRIDAY),
            ),
            // The second weekend's Sunday and the Saturday before the last Sunday.
            RecurrenceRule.Monthly(
                LocalTime.of(9, 0),
                MonthlyPattern.NthWeekday(2, DayOfWeek.SATURDAY, dayOffset = 1),
            ),
            RecurrenceRule.Monthly(
                LocalTime.of(9, 0),
                MonthlyPattern.NthWeekday(-1, DayOfWeek.SUNDAY, dayOffset = -1),
            ),
            RecurrenceRule.Yearly(
                LocalTime.of(6, 30),
                Month.FEBRUARY,
                daysOfMonth = setOf(28, 29),
                everyYears = 4,
                overflowPolicy = DateOverflowPolicy.SKIP,
            ),
            RecurrenceRule.SpecificDates(
                LocalTime.of(9, 30),
                setOf(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 2)),
            ),
            RecurrenceRule.HourlyWindow(
                LocalTime.of(8, 0),
                LocalTime.of(18, 0),
                everyHours = 2,
                days = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            ),
            RecurrenceRule.FixedInterval(LocalTime.of(20, 30), everyMinutes = 15),
            RecurrenceRule.OnOffCycle(LocalTime.of(5, 45), onDays = 4, offDays = 4),
        )

        rules.forEachIndexed { index, rule ->
            val instant = Instant.parse("2026-08-09T12:00:00Z")
            val alarm = AlarmDefinition(
                id = "alarm-$index",
                label = "Alarm $index",
                enabled = index % 2 == 0,
                schedule = Schedule(
                    zoneId = ZoneId.of("UTC"),
                    startDate = LocalDate.of(2026, 8, 9),
                    rule = rule,
                ),
                createdAt = instant,
                updatedAt = instant,
            )
            val (entity, steps) = AlarmEntityMapper.toEntities(alarm)
            assertEquals(alarm, AlarmEntityMapper.toDomain(AlarmWithSteps(entity, steps)))
        }
    }

    @Test
    fun legacySingleDateYearlyRow_withoutPatternTypeStillRestores() {
        val instant = Instant.parse("2026-08-09T12:00:00Z")
        val alarm = AlarmDefinition(
            id = "legacy-yearly",
            label = "Birthday",
            enabled = true,
            schedule = Schedule(
                zoneId = ZoneId.of("UTC"),
                startDate = LocalDate.of(2026, 8, 1),
                rule = RecurrenceRule.Yearly(
                    time = LocalTime.of(8, 0),
                    month = Month.AUGUST,
                    dayOfMonth = 16,
                ),
            ),
            createdAt = instant,
            updatedAt = instant,
        )
        val (stored, steps) = AlarmEntityMapper.toEntities(alarm)

        val restored = AlarmEntityMapper.toDomain(
            AlarmWithSteps(stored.copy(calendarPatternType = null), steps),
        )

        assertEquals(alarm, restored)
    }
}
