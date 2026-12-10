package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WearAlarmVibrationPatternTest {
    @Test
    fun speechPauseDelaysOnlyTheFirstPulseAndIsExcludedFromTheRepeatingCycle() {
        val normal = WearAlarmVibrationPattern.timings.toList()
        val quiet = WearAlarmVibrationPattern.withSpeechQuietWindow(1_500)
        assertEquals(1_500L, quiet.first())
        assertEquals(0L, WearAlarmVibrationPattern.timings.first())
        assertEquals(normal.drop(1), quiet.drop(WearAlarmVibrationPattern.repeatIndex))
        assertEquals(1L, WearAlarmVibrationPattern.withSpeechQuietWindow(0).first())
    }

    @Test
    fun alarmPattern_repeatsFromFirstPulseWithMultipleStrongPulses() {
        val timings = WearAlarmVibrationPattern.timings

        assertEquals(0L, timings.first())
        assertEquals(1, WearAlarmVibrationPattern.repeatIndex)
        assertTrue(WearAlarmVibrationPattern.repeatIndex in timings.indices)
        assertTrue(timings.filterIndexed { index, _ -> index % 2 == 1 }.count { it >= 500 } >= 2)
    }
}
