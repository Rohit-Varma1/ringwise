package com.rohitvarma.ringwise.mobile

import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmListVisualsTest {
    private val now = ZonedDateTime.of(2026, 9, 24, 22, 0, 0, 0, ZoneId.of("America/New_York"))

    @Test
    fun alarmsGroupByTheirNextRing() {
        fun at(days: Long, hour: Int) = now.plusDays(days).withHour(hour).toInstant()
        assertEquals(AlarmListSection.TODAY, alarmListSection(true, at(0, 23), now))
        assertEquals(AlarmListSection.TOMORROW, alarmListSection(true, at(1, 7), now))
        assertEquals(AlarmListSection.THIS_WEEK, alarmListSection(true, at(6, 9), now))
        assertEquals(AlarmListSection.LATER, alarmListSection(true, at(7, 9), now))
        assertEquals(AlarmListSection.OFF, alarmListSection(false, at(0, 23), now))
        assertEquals(AlarmListSection.FINISHED, alarmListSection(true, null, now))
        assertEquals(AlarmListSection.OFF, alarmListSection(false, null, now))
    }

    @Test
    fun countdownReadsNaturally() {
        assertEquals("now", alarmCountdownLabel(Duration.ofSeconds(30)))
        assertEquals("in 12 min", alarmCountdownLabel(Duration.ofMinutes(12)))
        assertEquals("in 3h", alarmCountdownLabel(Duration.ofHours(3)))
        assertEquals("in 3h 20m", alarmCountdownLabel(Duration.ofMinutes(200)))
        assertEquals("in 1 day", alarmCountdownLabel(Duration.ofHours(30)))
        assertEquals("in 3 days", alarmCountdownLabel(Duration.ofHours(70)))
    }
}
