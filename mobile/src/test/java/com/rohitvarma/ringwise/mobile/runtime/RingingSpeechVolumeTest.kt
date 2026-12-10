package com.rohitvarma.ringwise.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingingSpeechVolumeTest {
    @Test fun quietEndsSoonAfterSpeechAndRestoresTheCurrentRamp() {
        val volume = RingingSpeechVolume()
        volume.baseVolume = 0.1f
        assertEquals(1_500L, volume.request("a", "a", 0))
        assertEquals(0.02f, volume.volumeAt(0), 0.0001f)
        volume.baseVolume = 0.5f
        assertEquals(0.1f, volume.volumeAt(1_499), 0.0001f)
        assertEquals(0.5f, volume.volumeAt(1_500), 0.0001f)
    }

    @Test fun continuingSpeechKeepsThePlayerLowered() {
        val volume = RingingSpeechVolume()
        for (now in 0L..4_000L step 500) assertEquals(now + 1_500L, volume.request("a", "a", now))
        assertTrue(volume.isQuietAt(5_499))
        assertFalse(volume.isQuietAt(5_500))
    }

    @Test fun talkNowPauseIsNotShortenedBySpeechInsideIt() {
        val volume = RingingSpeechVolume()
        assertEquals(4_000L, volume.request("a", "a", 0, 4_000))
        assertEquals(4_000L, volume.request("a", "a", 1_000))
        assertTrue(volume.isQuietAt(3_999))
        assertFalse(volume.isQuietAt(4_000))
    }

    @Test fun staleOrInactiveAlarmCannotReduceThePlayer() {
        val volume = RingingSpeechVolume()
        assertNull(volume.request(null, "old", 0))
        assertNull(volume.request("new", "old", 0))
        assertEquals(1f, volume.volumeAt(0), 0f)
        assertEquals(1_500L, volume.request("new", "new", 0))
    }
}
