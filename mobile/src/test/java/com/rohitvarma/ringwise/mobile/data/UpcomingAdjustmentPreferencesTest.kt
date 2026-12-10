package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UpcomingAdjustmentPreferencesTest {
    @Test
    fun normalize_acceptsSupportedSteps() {
        UpcomingAdjustmentPreferences.SUPPORTED_MINUTES.forEach { minutes ->
            assertEquals(minutes, UpcomingAdjustmentPreferences.normalize(minutes))
        }
    }

    @Test
    fun normalize_replacesUnsupportedStepsWithDefault() {
        assertEquals(
            UpcomingAdjustmentPreferences.DEFAULT_MINUTES,
            UpcomingAdjustmentPreferences.normalize(0),
        )
        assertEquals(
            UpcomingAdjustmentPreferences.DEFAULT_MINUTES,
            UpcomingAdjustmentPreferences.normalize(120),
        )
    }
}
