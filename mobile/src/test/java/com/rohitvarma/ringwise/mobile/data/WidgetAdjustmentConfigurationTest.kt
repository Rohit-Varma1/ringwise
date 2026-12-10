package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class WidgetAdjustmentConfigurationTest {
    @Test fun invalidStoredAmountsCannotBecomeNegativeLaterActionsOrOverflowWidgetSlots() {
        val configuration = WidgetAdjustmentConfiguration.create(
            earlierMinutes = listOf(0, -15, 60, 5, 30, 15, 5, 90, 1441),
            laterMinutes = listOf(0, -5, 1441, 1440, 720, 480, 360, 240, 180, 120, 90, 60, 45, 30, 15),
            quickLaterMinutes = -30,
        )
        assertEquals(listOf(5, 15, 30, 60), configuration.earlierMinutes)
        assertEquals(listOf(15, 30, 45, 60, 90, 120, 180, 240, 360, 480, 720), configuration.laterMinutes)
        assertEquals(30, configuration.quickLaterMinutes)
    }

    @Test fun emptyOrInvalidStoredListsFallBackToTheExistingWidgetDefaults() {
        assertEquals(WidgetAdjustmentConfiguration.DEFAULT,
            WidgetAdjustmentConfiguration.create(emptyList(), listOf(-1, 0, 1441), 0))
    }

    @Test fun customDurationsAndShortcutDuplicatesAreKept() {
        val configuration = WidgetAdjustmentConfiguration.create(listOf(1, 1440), listOf(7, 25, 1440), 25)
        assertEquals(listOf(1, 1440), configuration.earlierMinutes)
        assertEquals(listOf(7, 25, 1440), configuration.laterMinutes)
        assertEquals(25, configuration.quickLaterMinutes)
        assertFalse(WidgetAdjustmentConfiguration.validChoices(listOf(5, 5), 4))
    }

    @Test fun longChoicesJoinAListSavedWhenTheGridHeldSeven() {
        // Rohit's list on 2026-11-16, then the one-time addition of +8h, +12h and +24h.
        val saved = listOf(15, 45, 60, 90, 120, 180, 360)
        val configuration = WidgetAdjustmentConfiguration.create(
            laterMinutes = saved + WidgetAdjustmentConfiguration.LONG_LATER_MINUTES)
        assertEquals(listOf(15, 45, 60, 90, 120, 180, 360, 480, 720, 1440), configuration.laterMinutes)
        assertEquals(10, configuration.laterMinutes.size)
    }
}
