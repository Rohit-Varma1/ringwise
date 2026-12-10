package com.rohitvarma.ringwise.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmStreamVolumeTest {
    @Test
    fun lowSettingsAttenuateBelowTheFirstStepWithoutChangingHigherSettings() {
        assertEquals(0.07f, AlarmStreamVolume.playerGainForPercent(7, 1), 0.0001f)
        assertEquals(0.14f, AlarmStreamVolume.playerGainForPercent(7, 2), 0.0001f)
        assertEquals(0.98f, AlarmStreamVolume.playerGainForPercent(7, 14), 0.0001f)
        assertEquals(1f, AlarmStreamVolume.playerGainForPercent(7, 15), 0f)
        assertEquals(1f, AlarmStreamVolume.playerGainForPercent(7, 100), 0f)
    }

    @Test
    fun twelvePercentMapsToNearestAudibleStreamStep() {
        assertEquals(2, AlarmStreamVolume.indexForPercent(maximumIndex = 15, percent = 12))
    }

    @Test
    fun streamMappingNeverMutesAndReachesMaximum() {
        assertEquals(1, AlarmStreamVolume.indexForPercent(maximumIndex = 15, percent = 1))
        assertEquals(15, AlarmStreamVolume.indexForPercent(maximumIndex = 15, percent = 100))
    }
}
