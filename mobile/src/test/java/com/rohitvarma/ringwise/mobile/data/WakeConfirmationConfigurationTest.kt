package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeConfirmationConfigurationTest {
    @Test
    fun create_keepsSupportedValues() {
        assertEquals(
            WakeConfirmationConfiguration(true, 20, 3),
            WakeConfirmationConfiguration.create(true, 20, 3),
        )
    }

    @Test
    fun create_normalizesUnsupportedValues() {
        assertEquals(
            WakeConfirmationConfiguration(true, 10, 1),
            WakeConfirmationConfiguration.create(true, 17, -5),
        )
    }
}
