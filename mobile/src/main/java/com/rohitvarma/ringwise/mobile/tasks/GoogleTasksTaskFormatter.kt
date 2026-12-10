package com.rohitvarma.ringwise.mobile.tasks

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

object GoogleTasksTaskFormatter {
    fun draft(alarm: AlarmDefinition, nextAt: Instant): GoogleTaskDraft {
        val zoned = nextAt.atZone(alarm.schedule.zoneId)
        val step = alarm.rotationPlan?.stepAt(alarm.rotationPosition)
        val taskTitle = step?.title?.takeIf(String::isNotBlank) ?: alarm.label
        val details = buildList {
            add("Ringwise alarm: ${zoned.format(TIME_FORMAT)}")
            add("Schedule: ${recurrenceSummary(alarm)}")
            add("Next alarm: ${zoned.format(DATE_TIME_FORMAT)}")
            step?.details?.takeIf(String::isNotBlank)?.let { add("Details: $it") }
            add("")
            add("Managed by Ringwise. Editing this task does not change the alarm.")
            add(marker(alarm.id))
            add(occurrenceMarker(alarm.id, nextAt))
        }.joinToString("\n")
        return GoogleTaskDraft(
            title = taskTitle,
            notes = details,
            dueDate = zoned.toLocalDate(),
        )
    }

    fun marker(alarmId: String): String = "[Ringwise alarm ID: $alarmId]"

    fun occurrenceMarker(alarmId: String, occurrenceAt: Instant): String =
        "[Ringwise occurrence: $alarmId|${occurrenceAt.toEpochMilli()}]"

    private fun recurrenceSummary(alarm: AlarmDefinition): String {
        val rule = alarm.schedule.rule
        val base = when (rule) {
            is RecurrenceRule.Once -> "Once"
            is RecurrenceRule.Daily -> if (rule.everyDays == 1) {
                "Daily"
            } else {
                "Every ${rule.everyDays} days"
            }
            is RecurrenceRule.Weekly -> {
                val days = rule.days.sortedBy { it.value }
                    .joinToString(", ") { it.name.lowercase().replaceFirstChar(Char::uppercase) }
                if (rule.everyWeeks == 1) "Weekly on $days" else "Every ${rule.everyWeeks} weeks on $days"
            }
            is RecurrenceRule.Monthly -> {
                val pattern = when (val value = rule.pattern) {
                    is MonthlyPattern.DayOfMonth -> "day ${value.day}"
                    is MonthlyPattern.DaysOfMonth ->
                        "days ${value.days.sorted().joinToString(", ")}"
                    is MonthlyPattern.NthWeekday -> {
                        val weekday = value.dayOfWeek.name.lowercase()
                            .replaceFirstChar(Char::uppercase)
                        com.rohitvarma.ringwise.mobile.shiftedWeekdayText(value, "${ordinal(value.ordinal)} $weekday")
                            .replaceFirstChar(Char::uppercase)
                    }
                }
                if (rule.everyMonths == 1) "Monthly, $pattern" else "Every ${rule.everyMonths} months, $pattern"
            }
            is RecurrenceRule.Yearly -> {
                val dates = rule.daysOfMonth.sorted().joinToString(", ")
                val month = rule.month.name.lowercase().replaceFirstChar(Char::uppercase)
                if (rule.everyYears == 1) {
                    "Yearly on $month $dates"
                } else {
                    "Every ${rule.everyYears} years on $month $dates"
                }
            }
            is RecurrenceRule.SpecificDates -> "Specific dates"
            is RecurrenceRule.HourlyWindow -> "Every ${rule.everyHours} hours during its alarm window"
            is RecurrenceRule.FixedInterval -> "Every ${rule.everyMinutes} minutes"
            is RecurrenceRule.OnOffCycle -> "${rule.onDays} days on, ${rule.offDays} days off"
        }
        val ending = when {
            alarm.schedule.maxOccurrences != null -> "${alarm.schedule.maxOccurrences} occurrences"
            alarm.schedule.endDateInclusive != null -> "through ${alarm.schedule.endDateInclusive}"
            rule is RecurrenceRule.Once -> null
            else -> "forever"
        }
        return listOfNotNull(base, ending).joinToString(" · ")
    }

    private fun ordinal(value: Int): String = when (value) {
        -1 -> "last"
        1 -> "first"
        2 -> "second"
        3 -> "third"
        4 -> "fourth"
        5 -> "fifth"
        else -> value.toString()
    }

    private val TIME_FORMAT = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
        .withLocale(Locale.getDefault())
    private val DATE_TIME_FORMAT = DateTimeFormatter.ofLocalizedDateTime(
        FormatStyle.MEDIUM,
        FormatStyle.SHORT,
    ).withLocale(Locale.getDefault())
}
