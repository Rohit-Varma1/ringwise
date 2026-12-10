package com.rohitvarma.ringwise.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ReliabilityReadinessTest {
    @Test
    fun manufacturerGuidanceCoversSamsungAndOppoFamilies() {
        assertTrue(manufacturerBatteryGuidance("Samsung").contains("Sleeping"))
        assertTrue(manufacturerBatteryGuidance("OPPO").contains("Auto launch"))
        assertTrue(manufacturerBatteryGuidance("OnePlus").contains("background activity"))
    }

    @Test
    fun unknownManufacturerGetsSafeGenericGuidance() {
        assertTrue(manufacturerBatteryGuidance("Example").contains("Unrestricted"))
    }

    @Test
    fun powerReadinessRequiresBothExemptionAndUnrestrictedBackground() {
        assertTrue(readiness(exempt = true, restricted = false).ready)
        assertFalse(readiness(exempt = false, restricted = false).ready)
        assertFalse(readiness(exempt = true, restricted = true).ready)
    }

    @Test
    fun deliveryStatusReportsExactDelay() {
        val scheduled = Instant.parse("2026-08-15T12:00:00Z")
        val status = ReliabilityTestStatus(
            scheduledAt = scheduled,
            deliveredAt = scheduled.plusSeconds(3),
            dismissedAt = null,
        )

        assertEquals(3_000L, status.deliveryDelay?.toMillis())
        assertTrue(status.hasResult)
    }

    private fun readiness(exempt: Boolean, restricted: Boolean) = DevicePowerReadiness(
        batteryOptimizationExempt = exempt,
        backgroundRestricted = restricted,
        manufacturer = "Test",
        guidance = "Test guidance",
    )
}
