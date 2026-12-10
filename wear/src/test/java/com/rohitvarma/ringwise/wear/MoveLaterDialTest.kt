package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class MoveLaterDialTest {
    private val hour = 3_600_000L

    @Test
    fun dialStopsRunFromFiveMinutesToTwelveHours() {
        assertEquals(listOf(5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 240, 360, 480, 720), moveLaterDialSteps(15))
    }

    @Test
    fun anOlderPhoneKeepsTheDialAtTwoHours() {
        // A phone from before the longer amounts would refuse them, so they are not offered.
        assertEquals(listOf(5, 10, 15, 20, 30, 45, 60, 90, 120), moveLaterDialSteps(15, maxMinutes = 120))
    }

    @Test
    fun aRepeatingAlarmStopsShortOfItsNextRing() {
        // Every 8 hours: +6h still lands before the next ring, +8h would land on it.
        val steps = moveLaterDialSteps(15, effectiveAtEpochMilli = 10 * hour, nextScheduledAtEpochMilli = 18 * hour)
        assertEquals(360, steps.last())
        // Already moved 4 hours this visit: only up to +3h is left.
        assertEquals(180, moveLaterDialSteps(15, effectiveAtEpochMilli = 14 * hour,
            nextScheduledAtEpochMilli = 18 * hour).last())
    }

    @Test
    fun aDailyAlarmCanStillMoveTwelveHours() {
        assertEquals(720, moveLaterDialSteps(15, effectiveAtEpochMilli = 10 * hour,
            nextScheduledAtEpochMilli = 34 * hour).last())
    }

    @Test
    fun anAlarmWithNoRoomKeepsItsShortestStop() {
        // The card keeps its button; the phone then says why the alarm cannot move.
        assertEquals(listOf(5), moveLaterDialSteps(15, effectiveAtEpochMilli = 10 * hour,
            nextScheduledAtEpochMilli = 10 * hour + 60_000L))
    }

    @Test
    fun aOneTimeAlarmHasEveryStop() {
        assertEquals(14, moveLaterDialSteps(15, effectiveAtEpochMilli = 10 * hour, nextScheduledAtEpochMilli = null).size)
    }

    @Test
    fun theRepeatBadgeMatchesThePhoneWidgets() {
        assertEquals("↻1d", wearRepeatBadge(34 * hour, nowEpochMilli = 10 * hour)?.first)
        assertEquals("↻7d", wearRepeatBadge(178 * hour, nowEpochMilli = 10 * hour)?.first)
        assertEquals("Repeats. If skipped, rings again in 8 hours", wearRepeatBadge(18 * hour, 10 * hour)?.second)
        assertEquals(null, wearRepeatBadge(null, nowEpochMilli = 10 * hour))
    }

    @Test
    fun dialAlwaysIncludesThePhoneDefault() {
        assertEquals(true, 25 in moveLaterDialSteps(25))
        assertEquals(moveLaterDialSteps(25).sorted(), moveLaterDialSteps(25))
    }

    @Test
    fun pillAndMarkLabelsSwitchToHours() {
        assertEquals("+45", moveLaterLabel(45))
        assertEquals("+1h", moveLaterLabel(60))
        assertEquals("+1h30", moveLaterLabel(90))
        assertEquals("+2h", moveLaterLabel(120))
        assertEquals("+6h", moveLaterLabel(360))
        assertEquals("+12h", moveLaterLabel(720))
        assertEquals("+6 HR", wearMoveLaterMark(360))
        assertEquals("+45 MIN", wearMoveLaterMark(45))
        assertEquals("+1 HR", wearMoveLaterMark(60))
        assertEquals("+1H 30M", wearMoveLaterMark(90))
    }
}
