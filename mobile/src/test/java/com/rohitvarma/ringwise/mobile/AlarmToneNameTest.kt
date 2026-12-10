package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class AlarmToneNameTest {
    @Test
    fun defaultWrapperIsDropped() {
        assertEquals("Fresh Morning", alarmToneName("Default (Fresh Morning)"))
    }

    @Test
    fun otherTitlesAreUnchanged() {
        assertEquals("Cesium", alarmToneName("Cesium"))
        assertEquals("Morning (Remix)", alarmToneName("Morning (Remix)"))
    }
}
