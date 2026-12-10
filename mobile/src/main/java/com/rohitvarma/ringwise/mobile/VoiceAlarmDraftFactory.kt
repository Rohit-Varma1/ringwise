package com.rohitvarma.ringwise.mobile

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.util.Calendar

object VoiceAlarmDraftFactory {
    fun create(
        hour: Int,
        minute: Int,
        message: String?,
        calendarDays: Collection<Int>,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): AlarmDraft? {
        if (hour !in 0..23 || minute !in 0..59) return null
        val selectedDays = calendarDays.mapNotNull(::calendarDayToDayOfWeek).toSet()
        val scheduleKind = when (selectedDays.size) {
            0 -> ScheduleKind.ONCE
            DayOfWeek.entries.size -> ScheduleKind.DAILY
            else -> ScheduleKind.WEEKLY
        }
        val startDate = LocalDate.now(zoneId)
        return AlarmDraft(
            label = message?.trim().orEmpty().ifBlank { "Voice alarm" },
            hour = hour,
            minute = minute,
            scheduleKind = scheduleKind,
            interval = 1,
            selectedDays = selectedDays,
            onDays = 1,
            offDays = 1,
            rotationEnabled = false,
            firstStep = "",
            secondStep = "",
            startDate = startDate,
            specificDates = setOf(startDate),
        )
    }

    private fun calendarDayToDayOfWeek(day: Int): DayOfWeek? = when (day) {
        Calendar.MONDAY -> DayOfWeek.MONDAY
        Calendar.TUESDAY -> DayOfWeek.TUESDAY
        Calendar.WEDNESDAY -> DayOfWeek.WEDNESDAY
        Calendar.THURSDAY -> DayOfWeek.THURSDAY
        Calendar.FRIDAY -> DayOfWeek.FRIDAY
        Calendar.SATURDAY -> DayOfWeek.SATURDAY
        Calendar.SUNDAY -> DayOfWeek.SUNDAY
        else -> null
    }
}
