package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GradualVolumeConfigurationTest {
    @Test
    fun `unsupported duration falls back without changing enabled choice`() {
        assertEquals(
            GradualVolumeConfiguration(enabled = false, durationSeconds = 60),
            GradualVolumeConfiguration.create(enabled = false, durationSeconds = 17),
        )
    }
}
