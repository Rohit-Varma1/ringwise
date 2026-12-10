package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetRepeatLabelTest {
    private val minute = 60_000L
    private val hour = 60 * minute
    private val day = 24 * hour

    @Test fun gapSaysHowSoonASkippedAlarmRingsAgain() {
        assertEquals("1m", widgetRepeatGap(0))
        assertEquals("45m", widgetRepeatGap(45 * minute))
        // Yesterday's daily alarm carried to 1:10 PM; today's 5:10 PM ring is under 4 hours away.
        assertEquals("4h", widgetRepeatGap(3 * hour + 50 * minute))
        assertEquals("1d", widgetRepeatGap(23 * hour + 40 * minute))
        assertEquals("1d", widgetRepeatGap(day + 3 * hour))
        assertEquals("7d", widgetRepeatGap(7 * day + 3 * hour))
        assertEquals("44d", widgetRepeatGap(44 * day))
        assertEquals("1mo", widgetRepeatGap(45 * day))
        assertEquals("2mo", widgetRepeatGap(60 * day))
        assertEquals("1y", widgetRepeatGap(365 * day))
    }

    @Test fun badgeStandsAloneForTheCaptionLine() {
        assertEquals("↻1d", widgetRepeatBadge(day + 3 * hour, 0))
        assertNull(widgetRepeatBadge(null, 0))
    }
}
