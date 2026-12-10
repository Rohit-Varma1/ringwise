package com.rohitvarma.ringwise.mobile

import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.DateOverflowPolicy
import com.rohitvarma.ringwise.core.MonthlyPattern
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

class AlarmDraftTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = Instant.parse("2026-08-09T16:00:00Z")

    @Test
    fun rotatingDailyDraft_createsOneAlarmWithAlternatingSteps() {
        val alarm = draft(
            scheduleKind = ScheduleKind.DAILY,
            interval = 1,
            rotationEnabled = true,
        ).toAlarmDefinition(now, zone)

        assertEquals("Vacuuming", alarm.label)
        assertEquals(RecurrenceRule.Daily(java.time.LocalTime.of(8, 0)), alarm.schedule.rule)
        assertEquals(
            listOf("Vacuum upstairs", "Vacuum downstairs"),
            requireNotNull(alarm.rotationPlan).steps.map { it.title },
        )
    }

    @Test
    fun oneTimeDraft_usesTomorrowWhenSelectedTimeAlreadyPassed() {
        val alarm = draft(scheduleKind = ScheduleKind.ONCE)
            .toAlarmDefinition(now, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.Once
        assertEquals(LocalDate.of(2026, 8, 10), rule.date)
    }

    @Test
    fun weeklyDraft_preservesIntervalAndSelectedDays() {
        val alarm = draft(
            scheduleKind = ScheduleKind.WEEKLY,
            interval = 2,
            selectedDays = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
        ).toAlarmDefinition(now, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.Weekly
        assertEquals(2, rule.everyWeeks)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), rule.days)
    }

    @Test
    fun monthlyDraft_preservesNthWeekdayAndOccurrenceLimit() {
        val alarm = draft(
            scheduleKind = ScheduleKind.MONTHLY,
            interval = 2,
            startDate = LocalDate.of(2026, 9, 1),
            endMode = ScheduleEndMode.AFTER_COUNT,
            maxOccurrences = 6,
            monthlyPatternKind = MonthlyPatternKind.NTH_WEEKDAY,
            monthlyWeekOrdinal = -1,
            monthlyDayOfWeek = DayOfWeek.FRIDAY,
        ).toAlarmDefinition(now, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.Monthly
        assertEquals(2, rule.everyMonths)
        assertEquals(MonthlyPattern.NthWeekday(-1, DayOfWeek.FRIDAY), rule.pattern)
        assertEquals(6, alarm.schedule.maxOccurrences)
        assertEquals(null, alarm.schedule.endDateInclusive)
    }

    @Test
    fun monthlyDraft_keepsTheDayShiftThroughAnEdit() {
        val alarm = draft(
            scheduleKind = ScheduleKind.MONTHLY,
            monthlyPatternKind = MonthlyPatternKind.NTH_WEEKDAY,
            monthlyWeekOrdinal = 2,
            monthlyDayOfWeek = DayOfWeek.SATURDAY,
        ).copy(monthlyDayOffset = 1).toAlarmDefinition(now, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.Monthly
        assertEquals(MonthlyPattern.NthWeekday(2, DayOfWeek.SATURDAY, dayOffset = 1), rule.pattern)
        val reopened = AlarmDraft.fromAlarmDefinition(alarm)
        assertEquals(1, reopened.monthlyDayOffset)
        assertEquals(rule, (reopened.toAlarmDefinition(now, zone).schedule.rule as RecurrenceRule.Monthly))
    }

    @Test
    fun monthlyDraft_preservesSeveralCalendarDates() {
        val alarm = draft(
            scheduleKind = ScheduleKind.MONTHLY,
            monthlyDaysOfMonth = setOf(1, 2, 3),
        ).toAlarmDefinition(now, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.Monthly
        assertEquals(MonthlyPattern.DaysOfMonth(setOf(1, 2, 3)), rule.pattern)
        assertEquals(
            setOf(1, 2, 3),
            AlarmDraft.fromAlarmDefinition(alarm).monthlyDaysOfMonth,
        )
    }

    @Test
    fun yearlyDraft_preservesEndDateAndLeapPolicy() {
        val alarm = draft(
            scheduleKind = ScheduleKind.YEARLY,
            interval = 4,
            startDate = LocalDate.of(2028, 2, 29),
            endMode = ScheduleEndMode.ON_DATE,
            endDate = LocalDate.of(2040, 12, 31),
            yearlyMonth = Month.FEBRUARY,
            yearlyDayOfMonth = 29,
            yearlyDaysOfMonth = setOf(28, 29),
            overflowPolicy = DateOverflowPolicy.SKIP,
        ).toAlarmDefinition(now, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.Yearly
        assertEquals(4, rule.everyYears)
        assertEquals(Month.FEBRUARY, rule.month)
        assertEquals(28, rule.dayOfMonth)
        assertEquals(setOf(28, 29), rule.daysOfMonth)
        assertEquals(DateOverflowPolicy.SKIP, rule.overflowPolicy)
        assertEquals(LocalDate.of(2040, 12, 31), alarm.schedule.endDateInclusive)
    }

    @Test
    fun specificDateDraft_keepsSeveralDatesInsideOneAlarm() {
        val dates = setOf(
            LocalDate.of(2026, 9, 1),
            LocalDate.of(2026, 9, 4),
            LocalDate.of(2026, 10, 12),
        )

        val alarm = draft(
            scheduleKind = ScheduleKind.SPECIFIC_DATES,
            specificDates = dates,
        ).toAlarmDefinition(now, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.SpecificDates
        assertEquals(dates, rule.dates)
        assertEquals(LocalTime.of(8, 0), rule.time)
    }

    @Test
    fun hourlyDraft_preservesWindowIntervalAndActiveDays() {
        val alarm = draft(
            scheduleKind = ScheduleKind.HOURLY,
            interval = 3,
            selectedDays = setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY),
            hourlyEndHour = 20,
            hourlyEndMinute = 30,
        ).toAlarmDefinition(now, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.HourlyWindow
        assertEquals(3, rule.everyHours)
        assertEquals(LocalTime.of(8, 0), rule.startTime)
        assertEquals(LocalTime.of(20, 30), rule.endTimeInclusive)
        assertEquals(setOf(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY), rule.days)
    }

    @Test
    fun fixedIntervalDraft_preservesMinuteIntervalAndOccurrenceLimit() {
        val alarm = draft(
            scheduleKind = ScheduleKind.FIXED_INTERVAL,
            fixedIntervalMinutes = 15,
            endMode = ScheduleEndMode.AFTER_COUNT,
            maxOccurrences = 4,
        ).toAlarmDefinition(now, zone)

        assertEquals(
            RecurrenceRule.FixedInterval(LocalTime.of(8, 0), everyMinutes = 15),
            alarm.schedule.rule,
        )
        assertEquals(4, alarm.schedule.maxOccurrences)
        val restoredDraft = AlarmDraft.fromAlarmDefinition(alarm)
        assertEquals(ScheduleKind.FIXED_INTERVAL, restoredDraft.scheduleKind)
        assertEquals(15, restoredDraft.fixedIntervalMinutes)
        assertEquals(ScheduleEndMode.AFTER_COUNT, restoredDraft.endMode)
    }

    @Test
    fun countdownDraft_roundsUpSoItNeverRingsEarlierThanRequested() {
        val nowWithSeconds = Instant.parse("2026-08-09T16:00:30Z")

        val alarm = draft(
            scheduleKind = ScheduleKind.COUNTDOWN,
            countdownMinutes = 10,
        ).toAlarmDefinition(nowWithSeconds, zone)

        val rule = alarm.schedule.rule as RecurrenceRule.Once
        assertEquals(LocalDate.of(2026, 8, 9), rule.date)
        assertEquals(LocalTime.of(12, 11), rule.time)
        assertEquals(rule.date, alarm.schedule.startDate)
    }

    @Test
    fun editingAlarm_preservesIdentityStateAndFullRotationPlan() {
        val createdAt = Instant.parse("2026-01-01T00:00:00Z")
        val excludedDate = LocalDate.of(2026, 8, 15)
        val existing = AlarmDefinition(
            id = "existing-alarm",
            label = "Original label",
            enabled = false,
            schedule = Schedule(
                zoneId = zone,
                startDate = LocalDate.of(2026, 1, 1),
                rule = RecurrenceRule.Daily(LocalTime.of(8, 0), everyDays = 2),
                excludedDates = setOf(excludedDate),
            ),
            rotationPlan = RotationPlan(
                steps = listOf(
                    RotationStep("up", "Vacuum upstairs", details = "Bedrooms first"),
                    RotationStep("down", "Vacuum downstairs", repeatCount = 2),
                    RotationStep("rest", "No vacuuming"),
                ),
                advanceMode = RotationAdvanceMode.MANUAL,
            ),
            rotationPosition = 7,
            revision = 4,
            createdAt = createdAt,
            updatedAt = Instant.parse("2026-08-01T00:00:00Z"),
        )

        val editDraft = AlarmDraft.fromAlarmDefinition(existing)
        val updated = editDraft
            .copy(
                label = "Updated label",
                hour = 9,
                minute = 30,
                rotationSteps = editDraft.rotationSteps.mapIndexed { index, step ->
                    if (index == 0) step.copy(title = "Vacuum the stairs") else step
                },
            )
            .toUpdatedAlarmDefinition(existing, now)

        assertEquals(existing.id, updated.id)
        assertEquals(false, updated.enabled)
        assertEquals(createdAt, updated.createdAt)
        assertEquals(5, updated.revision)
        assertEquals(now, updated.updatedAt)
        assertEquals(7, updated.rotationPosition)
        assertEquals(setOf(excludedDate), updated.schedule.excludedDates)
        assertEquals(RecurrenceRule.Daily(LocalTime.of(9, 30), everyDays = 2), updated.schedule.rule)
        val updatedRotationPlan = requireNotNull(updated.rotationPlan)
        assertEquals(
            listOf("Vacuum the stairs", "Vacuum downstairs", "No vacuuming"),
            updatedRotationPlan.steps.map(RotationStep::title),
        )
        assertEquals("Bedrooms first", updatedRotationPlan.steps.first().details)
        assertEquals(2, updatedRotationPlan.steps[1].repeatCount)
        assertEquals(RotationAdvanceMode.MANUAL, updatedRotationPlan.advanceMode)

        val resetToFirstStep = AlarmDraft.fromAlarmDefinition(existing)
            .copy(nextRotationStepIdOverride = "up")
            .toUpdatedAlarmDefinition(
                existing = existing,
                now = now,
                pendingRotationStepId = "down",
            )
        assertEquals(0, resetToFirstStep.rotationPosition)
        assertEquals("up", requireNotNull(resetToFirstStep.rotationPlan).stepAt(0).id)
    }

    @Test
    fun rotationRepeatCounts_supportFourFourEightEightCycle() {
        val alarm = draft(
            scheduleKind = ScheduleKind.DAILY,
            rotationEnabled = true,
        ).copy(
            rotationSteps = listOf(
                RotationStepDraft("up", "Vacuum upstairs", repeatCount = 2),
                RotationStepDraft("down", "Vacuum downstairs", repeatCount = 2),
            ),
        ).toAlarmDefinition(now, zone)

        val plan = requireNotNull(alarm.rotationPlan)
        assertEquals(
            listOf("Vacuum upstairs", "Vacuum upstairs", "Vacuum downstairs", "Vacuum downstairs", "Vacuum upstairs"),
            (0L..4L).map { plan.stepAt(it).title },
        )
        assertEquals(
            "Vacuum upstairs  →  Vacuum upstairs  →  Vacuum downstairs  →  Vacuum downstairs  →  repeat",
            rotationCyclePreview(
                listOf(
                    RotationStepDraft("up", "Vacuum upstairs", repeatCount = 2),
                    RotationStepDraft("down", "Vacuum downstairs", repeatCount = 2),
                ),
            ),
        )
    }

    @Test
    fun existingWeeklyAlarm_populatesEveryEditableScheduleField() {
        val existing = AlarmDefinition(
            id = "weekly",
            label = "Weekly medicine",
            enabled = true,
            schedule = Schedule(
                zoneId = zone,
                startDate = LocalDate.of(2026, 9, 1),
                rule = RecurrenceRule.Weekly(
                    time = LocalTime.of(21, 45),
                    days = setOf(DayOfWeek.TUESDAY, DayOfWeek.FRIDAY),
                    everyWeeks = 3,
                ),
                maxOccurrences = 12,
            ),
            createdAt = now,
            updatedAt = now,
        )

        val draft = AlarmDraft.fromAlarmDefinition(existing)

        assertEquals(ScheduleKind.WEEKLY, draft.scheduleKind)
        assertEquals(21, draft.hour)
        assertEquals(45, draft.minute)
        assertEquals(3, draft.interval)
        assertEquals(setOf(DayOfWeek.TUESDAY, DayOfWeek.FRIDAY), draft.selectedDays)
        assertEquals(ScheduleEndMode.AFTER_COUNT, draft.endMode)
        assertEquals(12, draft.maxOccurrences)
    }

    private fun draft(
        scheduleKind: ScheduleKind,
        interval: Int = 1,
        selectedDays: Set<DayOfWeek> = setOf(DayOfWeek.SUNDAY),
        rotationEnabled: Boolean = false,
        startDate: LocalDate = LocalDate.of(2026, 8, 9),
        endMode: ScheduleEndMode = ScheduleEndMode.FOREVER,
        endDate: LocalDate? = null,
        maxOccurrences: Int? = null,
        monthlyPatternKind: MonthlyPatternKind = MonthlyPatternKind.DAY_OF_MONTH,
        monthlyDaysOfMonth: Set<Int> = setOf(startDate.dayOfMonth),
        monthlyWeekOrdinal: Int = 1,
        monthlyDayOfWeek: DayOfWeek = DayOfWeek.SUNDAY,
        yearlyMonth: Month = Month.AUGUST,
        yearlyDayOfMonth: Int = 9,
        yearlyDaysOfMonth: Set<Int> = setOf(yearlyDayOfMonth),
        overflowPolicy: DateOverflowPolicy = DateOverflowPolicy.CLAMP_TO_LAST_DAY,
        specificDates: Set<LocalDate> = setOf(startDate),
        hourlyEndHour: Int = 23,
        hourlyEndMinute: Int = 59,
        fixedIntervalMinutes: Int = 15,
        countdownMinutes: Int = 10,
    ) = AlarmDraft(
        label = "Vacuuming",
        hour = 8,
        minute = 0,
        scheduleKind = scheduleKind,
        interval = interval,
        selectedDays = selectedDays,
        onDays = 1,
        offDays = 1,
        rotationEnabled = rotationEnabled,
        firstStep = "Vacuum upstairs",
        secondStep = "Vacuum downstairs",
        startDate = startDate,
        endMode = endMode,
        endDateInclusive = endDate,
        maxOccurrences = maxOccurrences,
        monthlyPatternKind = monthlyPatternKind,
        monthlyDaysOfMonth = monthlyDaysOfMonth,
        monthlyWeekOrdinal = monthlyWeekOrdinal,
        monthlyDayOfWeek = monthlyDayOfWeek,
        yearlyMonth = yearlyMonth,
        yearlyDayOfMonth = yearlyDayOfMonth,
        yearlyDaysOfMonth = yearlyDaysOfMonth,
        overflowPolicy = overflowPolicy,
        specificDates = specificDates,
        hourlyEndHour = hourlyEndHour,
        hourlyEndMinute = hourlyEndMinute,
        fixedIntervalMinutes = fixedIntervalMinutes,
        countdownMinutes = countdownMinutes,
    )
}
