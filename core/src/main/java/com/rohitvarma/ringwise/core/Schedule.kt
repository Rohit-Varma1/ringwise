package com.rohitvarma.ringwise.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId

/**
 * User-facing recurrence intent. Android scheduling concerns deliberately do
 * not leak into this model, which lets the phone and watch calculate the same
 * next occurrence.
 */
data class Schedule(
    val zoneId: ZoneId,
    val startDate: LocalDate,
    val rule: RecurrenceRule,
    val endDateInclusive: LocalDate? = null,
    val maxOccurrences: Int? = null,
    val excludedDates: Set<LocalDate> = emptySet(),
) {
    init {
        require(endDateInclusive == null || endDateInclusive >= startDate) {
            "Schedule end date must not precede its start date"
        }
        require(maxOccurrences == null || maxOccurrences > 0) {
            "Maximum occurrence count must be positive"
        }
    }
}

sealed interface RecurrenceRule {
    data class Once(
        val date: LocalDate,
        val time: LocalTime,
    ) : RecurrenceRule

    data class Daily(
        val time: LocalTime,
        val everyDays: Int = 1,
    ) : RecurrenceRule {
        init {
            require(everyDays > 0) { "Daily interval must be positive" }
        }
    }

    data class Weekly(
        val time: LocalTime,
        val days: Set<DayOfWeek>,
        val everyWeeks: Int = 1,
    ) : RecurrenceRule {
        init {
            require(days.isNotEmpty()) { "Weekly recurrence needs at least one day" }
            require(everyWeeks > 0) { "Weekly interval must be positive" }
        }
    }

    data class Monthly(
        val time: LocalTime,
        val pattern: MonthlyPattern,
        val everyMonths: Int = 1,
    ) : RecurrenceRule {
        init {
            require(everyMonths > 0) { "Monthly interval must be positive" }
        }
    }

    data class Yearly(
        val time: LocalTime,
        val month: Month,
        val daysOfMonth: Set<Int>,
        val everyYears: Int = 1,
        val overflowPolicy: DateOverflowPolicy = DateOverflowPolicy.CLAMP_TO_LAST_DAY,
    ) : RecurrenceRule {
        constructor(
            time: LocalTime,
            month: Month,
            dayOfMonth: Int,
            everyYears: Int = 1,
            overflowPolicy: DateOverflowPolicy = DateOverflowPolicy.CLAMP_TO_LAST_DAY,
        ) : this(time, month, setOf(dayOfMonth), everyYears, overflowPolicy)

        val dayOfMonth: Int
            get() = daysOfMonth.min()

        init {
            require(daysOfMonth.isNotEmpty()) { "Yearly recurrence needs at least one calendar day" }
            require(daysOfMonth.all { it in 1..31 }) {
                "Yearly days of month must be between 1 and 31"
            }
            require(everyYears > 0) { "Yearly interval must be positive" }
        }
    }

    data class SpecificDates(
        val time: LocalTime,
        val dates: Set<LocalDate>,
    ) : RecurrenceRule {
        init {
            require(dates.isNotEmpty()) { "Specific-date recurrence needs a date" }
        }
    }

    data class HourlyWindow(
        val startTime: LocalTime,
        val endTimeInclusive: LocalTime,
        val everyHours: Int = 1,
        val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    ) : RecurrenceRule {
        init {
            require(everyHours > 0) { "Hourly interval must be positive" }
            require(endTimeInclusive >= startTime) {
                "An hourly window cannot cross midnight; use two windows"
            }
            require(days.isNotEmpty()) { "Hourly recurrence needs at least one day" }
        }
    }

    /**
     * Repeats from [startTime] at a fixed minute interval. [Schedule.maxOccurrences] can turn
     * this into a bounded sequence such as four reminders fifteen minutes apart.
     */
    data class FixedInterval(
        val startTime: LocalTime,
        val everyMinutes: Int,
    ) : RecurrenceRule {
        init {
            require(everyMinutes > 0) { "Fixed interval must be positive" }
        }
    }

    data class OnOffCycle(
        val time: LocalTime,
        val onDays: Int,
        val offDays: Int,
    ) : RecurrenceRule {
        init {
            require(onDays > 0) { "On-day count must be positive" }
            require(offDays > 0) { "Off-day count must be positive" }
        }
    }
}

sealed interface MonthlyPattern {
    data class DayOfMonth(
        val day: Int,
        val overflowPolicy: DateOverflowPolicy = DateOverflowPolicy.CLAMP_TO_LAST_DAY,
    ) : MonthlyPattern {
        init {
            require(day in 1..31) { "Monthly day must be between 1 and 31" }
        }
    }

    /** Several calendar dates in the same repeating month, such as rent on the 1st–3rd. */
    data class DaysOfMonth(
        val days: Set<Int>,
        val overflowPolicy: DateOverflowPolicy = DateOverflowPolicy.CLAMP_TO_LAST_DAY,
    ) : MonthlyPattern {
        init {
            require(days.isNotEmpty()) { "Monthly recurrence needs at least one calendar day" }
            require(days.all { it in 1..31 }) {
                "Monthly days must be between 1 and 31"
            }
        }
    }

    /**
     * The [ordinal] [dayOfWeek] of each month, moved by [dayOffset] days: offset 1 from the second
     * Saturday is the Sunday right after it (the second weekend), even in months where that is
     * the third Sunday.
     */
    data class NthWeekday(
        val ordinal: Int,
        val dayOfWeek: DayOfWeek,
        val dayOffset: Int = 0,
    ) : MonthlyPattern {
        init {
            require(ordinal in 1..5 || ordinal == -1) {
                "Monthly weekday ordinal must be first through fifth, or last"
            }
            require(dayOffset in -6..6) { "Monthly weekday shift must be within a week" }
        }

        /** The weekday the alarm actually rings on. */
        val ringingDay: DayOfWeek
            get() = dayOfWeek.plus(dayOffset.toLong())
    }
}

enum class DateOverflowPolicy {
    /** Use the final valid day, such as February 28 for a February 31 rule. */
    CLAMP_TO_LAST_DAY,

    /** Omit months or years in which the requested calendar date does not exist. */
    SKIP,
}
