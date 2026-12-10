package com.rohitvarma.ringwise.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Calculates the first schedule occurrence strictly after [after]. */
object NextOccurrenceCalculator {
    private const val MAX_LOOKAHEAD_DAYS = 36_525L

    fun nextAfter(schedule: Schedule, after: Instant): Instant? = nextAfter(schedule, after, stopAtLastRuleDate = true)

    /**
     * [stopAtLastRuleDate] ends the search at the last date a one-off or specific-dates rule can
     * ring on: no later day can match, and scanning a century of them took ~2 ms per such alarm
     * whose dates have passed. False scans the whole lookahead, as before (kept for tests).
     */
    internal fun nextAfter(schedule: Schedule, after: Instant, stopAtLastRuleDate: Boolean): Instant? {
        val localAfter = after.atZone(schedule.zoneId)
        var date = if (schedule.maxOccurrences == null) {
            maxOf(schedule.startDate, localAfter.toLocalDate())
        } else {
            schedule.startDate
        }
        val lastRuleDate = if (!stopAtLastRuleDate) null else when (val rule = schedule.rule) {
            is RecurrenceRule.Once -> rule.date
            is RecurrenceRule.SpecificDates -> rule.dates.max()
            else -> null
        }
        val finalDate = minOf(schedule.endDateInclusive ?: date.plusDays(MAX_LOOKAHEAD_DAYS),
            lastRuleDate ?: LocalDate.MAX)
        var occurrenceCount = 0

        while (date <= finalDate) {
            if (date !in schedule.excludedDates) {
                for (time in candidateTimes(schedule, date)) {
                    if (
                        schedule.maxOccurrences != null &&
                        occurrenceCount >= schedule.maxOccurrences
                    ) {
                        return null
                    }
                    // LocalDateTime.atZone resolves a DST gap forward and uses
                    // the earlier offset during an overlap. This is the product's
                    // documented wall-clock policy.
                    val candidate = date.atTime(time).atZone(schedule.zoneId).toInstant()
                    if (candidate > after) return candidate
                    occurrenceCount += 1
                }
            }
            date = date.plusDays(1)
        }
        return null
    }

    private fun candidateTimes(schedule: Schedule, date: LocalDate): List<LocalTime> =
        when (val rule = schedule.rule) {
            is RecurrenceRule.Once ->
                if (date == rule.date) listOf(rule.time) else emptyList()

            is RecurrenceRule.Daily -> {
                val daysFromAnchor = ChronoUnit.DAYS.between(schedule.startDate, date)
                if (daysFromAnchor >= 0 && daysFromAnchor % rule.everyDays == 0L) {
                    listOf(rule.time)
                } else {
                    emptyList()
                }
            }

            is RecurrenceRule.Weekly -> {
                val anchorWeek = schedule.startDate.with(
                    TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY),
                )
                val candidateWeek = date.with(
                    TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY),
                )
                val weeksFromAnchor = ChronoUnit.WEEKS.between(anchorWeek, candidateWeek)
                if (
                    date.dayOfWeek in rule.days &&
                    weeksFromAnchor >= 0 &&
                    weeksFromAnchor % rule.everyWeeks == 0L
                ) {
                    listOf(rule.time)
                } else {
                    emptyList()
                }
            }

            is RecurrenceRule.Monthly -> {
                val anchorMonth = YearMonth.from(schedule.startDate)
                val candidateMonth = YearMonth.from(date)
                val monthsFromAnchor = ChronoUnit.MONTHS.between(anchorMonth, candidateMonth)
                if (
                    monthsFromAnchor >= 0 &&
                    monthsFromAnchor % rule.everyMonths == 0L &&
                    rule.pattern.matches(date)
                ) {
                    listOf(rule.time)
                } else {
                    emptyList()
                }
            }

            is RecurrenceRule.Yearly -> {
                val yearsFromAnchor = date.year - schedule.startDate.year
                val targetDays = if (date.month == rule.month) {
                    rule.daysOfMonth.mapNotNullTo(linkedSetOf()) { requestedDay ->
                        when {
                            requestedDay <= date.lengthOfMonth() -> requestedDay
                            rule.overflowPolicy == DateOverflowPolicy.CLAMP_TO_LAST_DAY ->
                                date.lengthOfMonth()
                            else -> null
                        }
                    }
                } else {
                    emptySet()
                }
                if (
                    yearsFromAnchor >= 0 &&
                    yearsFromAnchor % rule.everyYears == 0 &&
                    date.dayOfMonth in targetDays
                ) {
                    listOf(rule.time)
                } else {
                    emptyList()
                }
            }

            is RecurrenceRule.SpecificDates ->
                if (date in rule.dates) listOf(rule.time) else emptyList()

            is RecurrenceRule.HourlyWindow -> {
                if (date.dayOfWeek !in rule.days) return emptyList()
                buildList {
                    var time = rule.startTime
                    while (time <= rule.endTimeInclusive) {
                        add(time)
                        val next = time.plusHours(rule.everyHours.toLong())
                        if (next <= time) break
                        time = next
                    }
                }
            }

            is RecurrenceRule.FixedInterval -> fixedIntervalTimes(schedule, rule, date)

            is RecurrenceRule.OnOffCycle -> {
                val cycleLength = rule.onDays.toLong() + rule.offDays
                val daysFromAnchor = ChronoUnit.DAYS.between(schedule.startDate, date)
                val dayInCycle = Math.floorMod(daysFromAnchor, cycleLength)
                if (daysFromAnchor >= 0 && dayInCycle < rule.onDays) {
                    listOf(rule.time)
                } else {
                    emptyList()
                }
            }
        }

    private fun fixedIntervalTimes(
        schedule: Schedule,
        rule: RecurrenceRule.FixedInterval,
        date: LocalDate,
    ): List<LocalTime> {
        val anchor = LocalDateTime.of(schedule.startDate, rule.startTime)
        val dayStart = date.atStartOfDay()
        val minutesFromAnchor = ChronoUnit.MINUTES.between(anchor, dayStart)
        val firstIndex = if (minutesFromAnchor <= 0L) {
            0L
        } else {
            (minutesFromAnchor + rule.everyMinutes - 1L) / rule.everyMinutes
        }
        var candidate = anchor.plusMinutes(firstIndex * rule.everyMinutes)
        return buildList {
            while (candidate.toLocalDate() == date) {
                add(candidate.toLocalTime())
                candidate = candidate.plusMinutes(rule.everyMinutes.toLong())
            }
        }
    }

    private fun MonthlyPattern.matches(date: LocalDate): Boolean = when (this) {
        is MonthlyPattern.DayOfMonth -> {
            val targetDay = when {
                day <= date.lengthOfMonth() -> day
                overflowPolicy == DateOverflowPolicy.CLAMP_TO_LAST_DAY -> date.lengthOfMonth()
                else -> null
            }
            date.dayOfMonth == targetDay
        }
        is MonthlyPattern.DaysOfMonth -> days.any { day ->
            val targetDay = when {
                day <= date.lengthOfMonth() -> day
                overflowPolicy == DateOverflowPolicy.CLAMP_TO_LAST_DAY -> date.lengthOfMonth()
                else -> null
            }
            date.dayOfMonth == targetDay
        }
        is MonthlyPattern.NthWeekday -> {
            // The anchor day is in this month or, when the shift crosses a month edge (the day
            // after a fifth Saturday on the 31st), in the month next to it.
            listOf(-1L, 0L, 1L).any { monthShift ->
                val month = YearMonth.from(date).plusMonths(monthShift).atDay(1)
                val anchor = if (ordinal == -1) {
                    month.with(TemporalAdjusters.lastInMonth(dayOfWeek))
                } else {
                    month.with(TemporalAdjusters.dayOfWeekInMonth(ordinal, dayOfWeek))
                }
                anchor.month == month.month && anchor.plusDays(dayOffset.toLong()) == date
            }
        }
    }
}
