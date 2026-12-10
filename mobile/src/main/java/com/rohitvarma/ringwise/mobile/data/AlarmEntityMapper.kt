package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.DateOverflowPolicy
import com.rohitvarma.ringwise.core.GoogleTaskLink
import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.core.RotationPlan
import com.rohitvarma.ringwise.core.RotationStep
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId

internal object AlarmEntityMapper {
    private const val ONCE = "ONCE"
    private const val DAILY = "DAILY"
    private const val WEEKLY = "WEEKLY"
    private const val MONTHLY = "MONTHLY"
    private const val YEARLY = "YEARLY"
    private const val SPECIFIC_DATES = "SPECIFIC_DATES"
    private const val HOURLY_WINDOW = "HOURLY_WINDOW"
    private const val FIXED_INTERVAL = "FIXED_INTERVAL"
    private const val ON_OFF_CYCLE = "ON_OFF_CYCLE"
    private const val DAY_OF_MONTH = "DAY_OF_MONTH"
    private const val DAYS_OF_MONTH = "DAYS_OF_MONTH"
    private const val NTH_WEEKDAY = "NTH_WEEKDAY"
    // An Nth weekday moved by a few days (the day after the 2nd Saturday). The shift is kept in
    // calendarDayOfMonth, which an unshifted Nth weekday leaves empty.
    private const val NTH_WEEKDAY_SHIFTED = "NTH_WEEKDAY_SHIFTED"

    fun toEntities(alarm: AlarmDefinition): Pair<AlarmEntity, List<RotationStepEntity>> {
        val rule = alarm.schedule.rule
        val entity = AlarmEntity(
            id = alarm.id,
            label = alarm.label,
            enabled = alarm.enabled,
            zoneId = alarm.schedule.zoneId.id,
            startDateEpochDay = alarm.schedule.startDate.toEpochDay(),
            endDateEpochDay = alarm.schedule.endDateInclusive?.toEpochDay(),
            maxOccurrences = alarm.schedule.maxOccurrences,
            excludedDatesEpochDays = encodeDates(alarm.schedule.excludedDates),
            ruleType = when (rule) {
                is RecurrenceRule.Once -> ONCE
                is RecurrenceRule.Daily -> DAILY
                is RecurrenceRule.Weekly -> WEEKLY
                is RecurrenceRule.Monthly -> MONTHLY
                is RecurrenceRule.Yearly -> YEARLY
                is RecurrenceRule.SpecificDates -> SPECIFIC_DATES
                is RecurrenceRule.HourlyWindow -> HOURLY_WINDOW
                is RecurrenceRule.FixedInterval -> FIXED_INTERVAL
                is RecurrenceRule.OnOffCycle -> ON_OFF_CYCLE
            },
            timeMinuteOfDay = when (rule) {
                is RecurrenceRule.Once -> rule.time.toMinuteOfDay()
                is RecurrenceRule.Daily -> rule.time.toMinuteOfDay()
                is RecurrenceRule.Weekly -> rule.time.toMinuteOfDay()
                is RecurrenceRule.Monthly -> rule.time.toMinuteOfDay()
                is RecurrenceRule.Yearly -> rule.time.toMinuteOfDay()
                is RecurrenceRule.SpecificDates -> rule.time.toMinuteOfDay()
                is RecurrenceRule.HourlyWindow -> rule.startTime.toMinuteOfDay()
                is RecurrenceRule.FixedInterval -> rule.startTime.toMinuteOfDay()
                is RecurrenceRule.OnOffCycle -> rule.time.toMinuteOfDay()
            },
            ruleDateEpochDay = (rule as? RecurrenceRule.Once)?.date?.toEpochDay(),
            intervalCount = when (rule) {
                is RecurrenceRule.Daily -> rule.everyDays
                is RecurrenceRule.Weekly -> rule.everyWeeks
                is RecurrenceRule.Monthly -> rule.everyMonths
                is RecurrenceRule.Yearly -> rule.everyYears
                is RecurrenceRule.HourlyWindow -> rule.everyHours
                is RecurrenceRule.FixedInterval -> rule.everyMinutes
                else -> null
            },
            daysOfWeekMask = when (rule) {
                is RecurrenceRule.Weekly -> encodeDays(rule.days)
                is RecurrenceRule.HourlyWindow -> encodeDays(rule.days)
                else -> null
            },
            specificDatesEpochDays = (rule as? RecurrenceRule.SpecificDates)?.dates?.let(::encodeDates),
            hourlyEndMinuteOfDay = (rule as? RecurrenceRule.HourlyWindow)
                ?.endTimeInclusive
                ?.toMinuteOfDay(),
            onDays = (rule as? RecurrenceRule.OnOffCycle)?.onDays,
            offDays = (rule as? RecurrenceRule.OnOffCycle)?.offDays,
            calendarPatternType = when (rule) {
                is RecurrenceRule.Monthly -> when (val pattern = rule.pattern) {
                    is MonthlyPattern.DayOfMonth -> DAY_OF_MONTH
                    is MonthlyPattern.DaysOfMonth -> DAYS_OF_MONTH
                    is MonthlyPattern.NthWeekday ->
                        if (pattern.dayOffset == 0) NTH_WEEKDAY else NTH_WEEKDAY_SHIFTED
                }
                is RecurrenceRule.Yearly -> if (rule.daysOfMonth.size == 1) {
                    DAY_OF_MONTH
                } else {
                    DAYS_OF_MONTH
                }
                else -> null
            },
            calendarMonth = (rule as? RecurrenceRule.Yearly)?.month?.value,
            calendarDayOfMonth = when (rule) {
                is RecurrenceRule.Monthly -> when (val pattern = rule.pattern) {
                    is MonthlyPattern.DayOfMonth -> pattern.day
                    is MonthlyPattern.DaysOfMonth -> encodeMonthDays(pattern.days)
                    is MonthlyPattern.NthWeekday -> pattern.dayOffset.takeIf { it != 0 }
                }
                is RecurrenceRule.Yearly -> if (rule.daysOfMonth.size == 1) {
                    rule.dayOfMonth
                } else {
                    encodeMonthDays(rule.daysOfMonth)
                }
                else -> null
            },
            calendarWeekOrdinal = (rule as? RecurrenceRule.Monthly)
                ?.pattern
                ?.let { it as? MonthlyPattern.NthWeekday }
                ?.ordinal,
            calendarDayOfWeek = (rule as? RecurrenceRule.Monthly)
                ?.pattern
                ?.let { it as? MonthlyPattern.NthWeekday }
                ?.dayOfWeek
                ?.value,
            dateOverflowPolicy = when (rule) {
                is RecurrenceRule.Monthly -> when (val pattern = rule.pattern) {
                    is MonthlyPattern.DayOfMonth -> pattern.overflowPolicy.name
                    is MonthlyPattern.DaysOfMonth -> pattern.overflowPolicy.name
                    is MonthlyPattern.NthWeekday -> null
                }
                is RecurrenceRule.Yearly -> rule.overflowPolicy.name
                else -> null
            },
            rotationAdvanceMode = alarm.rotationPlan?.advanceMode?.name,
            rotationPosition = alarm.rotationPosition,
            googleTaskListId = alarm.googleTaskLink?.taskListId,
            googleTaskId = alarm.googleTaskLink?.taskId,
            wakeConfirmationMode = alarm.wakeConfirmationMode.name,
            revision = alarm.revision,
            createdAtEpochMilli = alarm.createdAt.toEpochMilli(),
            updatedAtEpochMilli = alarm.updatedAt.toEpochMilli(),
        )
        val steps = alarm.rotationPlan?.steps.orEmpty().mapIndexed { index, step ->
            RotationStepEntity(
                alarmId = alarm.id,
                stepId = step.id,
                position = index,
                title = step.title,
                details = step.details,
                repeatCount = step.repeatCount,
            )
        }
        return entity to steps
    }

    fun toDomain(value: AlarmWithSteps): AlarmDefinition {
        val entity = value.alarm
        val minute = requireNotNull(entity.timeMinuteOfDay) {
            "Alarm ${entity.id} has no rule time"
        }.toLocalTime()
        val rule = when (entity.ruleType) {
            ONCE -> RecurrenceRule.Once(
                date = LocalDate.ofEpochDay(requireNotNull(entity.ruleDateEpochDay)),
                time = minute,
            )
            DAILY -> RecurrenceRule.Daily(
                time = minute,
                everyDays = requireNotNull(entity.intervalCount),
            )
            WEEKLY -> RecurrenceRule.Weekly(
                time = minute,
                days = decodeDays(requireNotNull(entity.daysOfWeekMask)),
                everyWeeks = requireNotNull(entity.intervalCount),
            )
            MONTHLY -> RecurrenceRule.Monthly(
                time = minute,
                pattern = when (requireNotNull(entity.calendarPatternType)) {
                    DAY_OF_MONTH -> MonthlyPattern.DayOfMonth(
                        day = requireNotNull(entity.calendarDayOfMonth),
                        overflowPolicy = DateOverflowPolicy.valueOf(
                            requireNotNull(entity.dateOverflowPolicy),
                        ),
                    )
                    DAYS_OF_MONTH -> MonthlyPattern.DaysOfMonth(
                        days = decodeMonthDays(requireNotNull(entity.calendarDayOfMonth)),
                        overflowPolicy = DateOverflowPolicy.valueOf(
                            requireNotNull(entity.dateOverflowPolicy),
                        ),
                    )
                    NTH_WEEKDAY -> MonthlyPattern.NthWeekday(
                        ordinal = requireNotNull(entity.calendarWeekOrdinal),
                        dayOfWeek = DayOfWeek.of(requireNotNull(entity.calendarDayOfWeek)),
                    )
                    NTH_WEEKDAY_SHIFTED -> MonthlyPattern.NthWeekday(
                        ordinal = requireNotNull(entity.calendarWeekOrdinal),
                        dayOfWeek = DayOfWeek.of(requireNotNull(entity.calendarDayOfWeek)),
                        dayOffset = requireNotNull(entity.calendarDayOfMonth),
                    )
                    else -> error("Unknown monthly pattern ${entity.calendarPatternType}")
                },
                everyMonths = requireNotNull(entity.intervalCount),
            )
            YEARLY -> RecurrenceRule.Yearly(
                time = minute,
                month = Month.of(requireNotNull(entity.calendarMonth)),
                daysOfMonth = when (entity.calendarPatternType) {
                    DAYS_OF_MONTH -> decodeMonthDays(requireNotNull(entity.calendarDayOfMonth))
                    else -> setOf(requireNotNull(entity.calendarDayOfMonth))
                },
                everyYears = requireNotNull(entity.intervalCount),
                overflowPolicy = DateOverflowPolicy.valueOf(
                    requireNotNull(entity.dateOverflowPolicy),
                ),
            )
            SPECIFIC_DATES -> RecurrenceRule.SpecificDates(
                time = minute,
                dates = decodeDates(requireNotNull(entity.specificDatesEpochDays)),
            )
            HOURLY_WINDOW -> RecurrenceRule.HourlyWindow(
                startTime = minute,
                endTimeInclusive = requireNotNull(entity.hourlyEndMinuteOfDay).toLocalTime(),
                everyHours = requireNotNull(entity.intervalCount),
                days = decodeDays(requireNotNull(entity.daysOfWeekMask)),
            )
            FIXED_INTERVAL -> RecurrenceRule.FixedInterval(
                startTime = minute,
                everyMinutes = requireNotNull(entity.intervalCount),
            )
            ON_OFF_CYCLE -> RecurrenceRule.OnOffCycle(
                time = minute,
                onDays = requireNotNull(entity.onDays),
                offDays = requireNotNull(entity.offDays),
            )
            else -> error("Unknown alarm rule type ${entity.ruleType}")
        }
        val sortedSteps = value.rotationSteps.sortedBy(RotationStepEntity::position)
        val rotationPlan = if (sortedSteps.isEmpty()) {
            null
        } else {
            RotationPlan(
                steps = sortedSteps.map { step ->
                    RotationStep(
                        id = step.stepId,
                        title = step.title,
                        details = step.details,
                        repeatCount = step.repeatCount,
                    )
                },
                advanceMode = RotationAdvanceMode.valueOf(
                    requireNotNull(entity.rotationAdvanceMode),
                ),
            )
        }
        return AlarmDefinition(
            id = entity.id,
            label = entity.label,
            enabled = entity.enabled,
            schedule = Schedule(
                zoneId = ZoneId.of(entity.zoneId),
                startDate = LocalDate.ofEpochDay(entity.startDateEpochDay),
                rule = rule,
                endDateInclusive = entity.endDateEpochDay?.let(LocalDate::ofEpochDay),
                maxOccurrences = entity.maxOccurrences,
                excludedDates = decodeDates(entity.excludedDatesEpochDays),
            ),
            rotationPlan = rotationPlan,
            rotationPosition = entity.rotationPosition,
            googleTaskLink = entity.googleTaskListId?.let { taskListId ->
                GoogleTaskLink(
                    taskListId = taskListId,
                    taskId = entity.googleTaskId,
                )
            },
            wakeConfirmationMode = WakeConfirmationMode.valueOf(entity.wakeConfirmationMode),
            revision = entity.revision,
            createdAt = Instant.ofEpochMilli(entity.createdAtEpochMilli),
            updatedAt = Instant.ofEpochMilli(entity.updatedAtEpochMilli),
        )
    }

    private fun LocalTime.toMinuteOfDay(): Int = hour * 60 + minute

    private fun Int.toLocalTime(): LocalTime = LocalTime.of(this / 60, this % 60)

    private fun encodeMonthDays(days: Set<Int>): Int =
        days.fold(0) { mask, day -> mask or (1 shl (day - 1)) }

    private fun decodeMonthDays(mask: Int): Set<Int> =
        (1..31).filterTo(linkedSetOf()) { day -> mask and (1 shl (day - 1)) != 0 }
            .also { require(it.isNotEmpty()) { "Monthly calendar-day mask is empty" } }

    private fun encodeDates(dates: Set<LocalDate>): String =
        dates.asSequence().map(LocalDate::toEpochDay).sorted().joinToString(",")

    private fun decodeDates(value: String): Set<LocalDate> =
        if (value.isBlank()) emptySet()
        else value.split(',').mapTo(linkedSetOf()) { LocalDate.ofEpochDay(it.toLong()) }

    private fun encodeDays(days: Set<DayOfWeek>): Int =
        days.fold(0) { mask, day -> mask or (1 shl (day.value - 1)) }

    private fun decodeDays(mask: Int): Set<DayOfWeek> =
        DayOfWeek.entries.filterTo(linkedSetOf()) { day ->
            mask and (1 shl (day.value - 1)) != 0
        }
}
