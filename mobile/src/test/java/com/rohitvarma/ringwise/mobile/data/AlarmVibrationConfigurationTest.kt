package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmVibrationConfigurationTest {
    @Test
    fun defaultPattern_matchesAmdroidStylePulseAndPause() {
        assertArrayEquals(
            longArrayOf(0L, 500L, 1_000L),
            AlarmVibrationConfiguration.DEFAULT.waveformTimings(),
        )
    }

    @Test
    fun unsupportedDurations_fallBackWithoutChangingSwitches() {
        val configuration = AlarmVibrationConfiguration.create(
            enabled = false,
            pulseMillis = 123,
            pauseMillis = 9_999,
            delayUntilFullVolume = true,
        )

        assertEquals(false, configuration.enabled)
        assertEquals(500, configuration.pulseMillis)
        assertEquals(1_000, configuration.pauseMillis)
        assertEquals(true, configuration.delayUntilFullVolume)
    }
}
