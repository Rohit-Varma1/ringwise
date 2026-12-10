package com.rohitvarma.ringwise.mobile

import com.rohitvarma.ringwise.mobile.data.AlarmVibrationConfiguration
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmVibrationPreviewTest {
    @Test fun sampleContainsThreeSelectedPulsesSeparatedByTwoSelectedPauses() {
        val config = AlarmVibrationConfiguration.DEFAULT.copy(pulseMillis = 750, pauseMillis = 250)
        assertArrayEquals(longArrayOf(0, 750, 250, 750, 250, 750), config.previewTimings())
    }

    @Test fun allSupportedSamplesFinishWithinTenSecondsEvenWithDelayedAlarmVibration() {
        for (pulse in AlarmVibrationConfiguration.SUPPORTED_PULSE_MILLIS) {
            for (pause in AlarmVibrationConfiguration.SUPPORTED_PAUSE_MILLIS) {
                val config = AlarmVibrationConfiguration.DEFAULT.copy(
                    pulseMillis = pulse, pauseMillis = pause, delayUntilFullVolume = true,
                )
                assertTrue(config.previewTimings().sum() in 1..10_000)
            }
        }
    }
}
