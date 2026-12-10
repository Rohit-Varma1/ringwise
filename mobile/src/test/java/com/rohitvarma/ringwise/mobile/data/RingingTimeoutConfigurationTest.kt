package com.rohitvarma.ringwise.mobile.data

import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test

class RingingTimeoutConfigurationTest {
    @Test
    fun supportedDuration_isPreserved() {
        val configuration = RingingTimeoutConfiguration.create(minutes = 6)

        assertEquals(6, configuration.minutes)
        assertEquals(Duration.ofMinutes(6), configuration.duration)
    }

    @Test
    fun unsupportedDuration_fallsBackToFiveMinutes() {
        val configuration = RingingTimeoutConfiguration.create(minutes = 7)

        assertEquals(RingingTimeoutConfiguration.DEFAULT, configuration)
    }
}
