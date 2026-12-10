package com.rohitvarma.ringwise.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.sqrt

class GradualVolumeRampTest {
    @Test
    fun `starts gently and reaches full volume after one minute`() {
        assertEquals(0.10f, GradualVolumeRamp.volumeAt(0, 60_000), 0.0001f)
        assertEquals(1.0f, GradualVolumeRamp.volumeAt(60_000, 60_000), 0.0001f)
    }

    @Test
    fun `ramp is even in perceived loudness and clamps elapsed time`() {
        assertEquals(
            sqrt(GradualVolumeRamp.START_VOLUME),
            GradualVolumeRamp.volumeAt(30_000, 60_000),
            0.0001f,
        )
        assertEquals(0.10f, GradualVolumeRamp.volumeAt(-1, 60_000), 0.0001f)
        assertEquals(1.0f, GradualVolumeRamp.volumeAt(120_000, 60_000), 0.0001f)
    }
}
