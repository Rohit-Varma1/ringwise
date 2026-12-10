package com.rohitvarma.ringwise.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatGapTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    @Test fun coarsensAsTheGapGrows() {
        assertEquals("45m", RepeatGap.short(45 * minute))
        assertEquals("4h", RepeatGap.short(4 * hour))
        assertEquals("1d", RepeatGap.short(day))
        assertEquals("7d", RepeatGap.short(7 * day))
        assertEquals("2mo", RepeatGap.short(61 * day))
        assertEquals("1y", RepeatGap.short(365 * day))
    }

    @Test fun roundsToTheNearestUnitAndNeverShowsZero() {
        // Skipping a daily alarm 20 hours before it rings still reads as a day.
        assertEquals("1d", RepeatGap.short(23 * hour + 40 * minute))
        assertEquals("1m", RepeatGap.short(0))
        assertEquals("1m", RepeatGap.short(-5 * minute))
    }

    @Test fun spokenFormCountsItsUnits() {
        assertEquals("1 day", RepeatGap.spoken(day))
        assertEquals("7 days", RepeatGap.spoken(7 * day))
        assertEquals("8 hours", RepeatGap.spoken(8 * hour))
    }

    @Test fun theMoveLaterListKeepsItsOldStopsAndRunsInOrder() {
        val stops = WearAlarmProtocol.MOVE_LATER_MINUTES
        assertEquals(stops.sorted(), stops)
        assertTrue(WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES in stops)
        assertTrue(stops.containsAll(listOf(5, 10, 15, 20, 30, 45, 60, 90, 120)))
        assertEquals(720, stops.max())
    }
}
