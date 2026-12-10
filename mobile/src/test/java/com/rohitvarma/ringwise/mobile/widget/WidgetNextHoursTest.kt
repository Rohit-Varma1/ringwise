package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.mobile.widget.WidgetNextHours.Mark
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class WidgetNextHoursTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = LocalDateTime.of(2026, 10, 5, 20, 18).atZone(zone).toInstant().toEpochMilli()
    private fun at(hour: Int, minute: Int, dayOffset: Long = 0) =
        LocalDateTime.of(2026, 10, 5, hour, minute).plusDays(dayOffset).atZone(zone).toInstant().toEpochMilli()

    // Tonight's medicines, then the morning group.
    private val marks = listOf(
        Mark(0, at(21, 50), 1), Mark(1, at(22, 0), 1), Mark(2, at(22, 30), 2),
        Mark(3, at(23, 0), 1), Mark(4, at(7, 0, dayOffset = 1), 3),
    )

    @Test
    fun aZoneBringsUpItsFirstAlarm() {
        val targets = WidgetNextHours.zoneTargets(marks, cardIndex = 3, nowMillis = now)
        // 20:18–21:18 is empty and nearest to 21:50; 21:18–22:18 holds 21:50 and 22:00.
        assertEquals(0, targets[0])
        assertEquals(0, targets[1])
        assertEquals(2, targets[2])
    }

    @Test
    fun tappingTheCardsZoneAgainMovesToTheNextAlarmInIt() {
        assertEquals(1, WidgetNextHours.zoneTargets(marks, cardIndex = 0, nowMillis = now)[1])
        assertEquals(0, WidgetNextHours.zoneTargets(marks, cardIndex = 1, nowMillis = now)[1])
    }

    @Test
    fun emptyZonesBringUpTheNearestAlarm() {
        val targets = WidgetNextHours.zoneTargets(marks, cardIndex = 0, nowMillis = now)
        // 01:18–02:18 is nearer 23:00 than 07:00; 05:18–06:18 is nearer 07:00.
        assertEquals(3, targets[5])
        assertEquals(4, targets[9])
        assertTrue(WidgetNextHours.zoneTargets(emptyList(), 0, now).all { it == -1 })
    }

    @Test
    fun labelsSitOnTheSixHourBoundariesInsideTheWindow() {
        val hours = WidgetNextHours.boundaries(now, zone).map { it.atZone(zone).hour }
        assertEquals(listOf(0, 6), hours)
    }
}
