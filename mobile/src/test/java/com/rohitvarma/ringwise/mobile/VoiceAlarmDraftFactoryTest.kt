package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.util.Calendar

class VoiceAlarmDraftFactoryTest {
    private val zone = ZoneId.of("America/New_York")

    @Test
    fun create_mapsNoDaysToOneTimeAlarm() {
        val draft = VoiceAlarmDraftFactory.create(7, 30, "Wake up", emptyList(), zone)

        assertEquals(ScheduleKind.ONCE, draft?.scheduleKind)
        assertEquals("Wake up", draft?.label)
    }

    @Test
    fun create_mapsAllCalendarDaysToDailyAlarm() {
        val draft = VoiceAlarmDraftFactory.create(
            7,
            30,
            null,
            (Calendar.SUNDAY..Calendar.SATURDAY).toList(),
            zone,
        )

        assertEquals(ScheduleKind.DAILY, draft?.scheduleKind)
        assertEquals("Voice alarm", draft?.label)
    }

    @Test
    fun create_mapsSubsetToWeeklyAlarmUsingJavaCalendarNumbering() {
        val draft = VoiceAlarmDraftFactory.create(
            6,
            45,
            "Weekdays",
            listOf(
                Calendar.MONDAY,
                Calendar.TUESDAY,
                Calendar.WEDNESDAY,
                Calendar.THURSDAY,
                Calendar.FRIDAY,
            ),
            zone,
        )

        assertEquals(ScheduleKind.WEEKLY, draft?.scheduleKind)
        assertEquals(
            setOf(
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
            ),
            draft?.selectedDays,
        )
    }

    @Test
    fun create_rejectsInvalidClockValues() {
        assertNull(VoiceAlarmDraftFactory.create(24, 0, null, emptyList(), zone))
        assertNull(VoiceAlarmDraftFactory.create(12, 60, null, emptyList(), zone))
    }
}
