package com.rohitvarma.ringwise.mobile.sync

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class RingingDeviceWarningTest {
    @Test
    fun `only active ringing phones other than this installation trigger a warning`() {
        val result = activeOtherRingingDevices(
            currentDeviceId = "fold",
            devices = listOf(
                device("fold", "Samsung Fold", ringing = true),
                device("pixel", "Pixel 9 Pro", ringing = true),
                device("oppo", "Oppo", ringing = false),
                device("old", "Old phone", ringing = true, active = false),
            ),
        )

        assertEquals(listOf("pixel"), result.map(CloudDeviceRecord::deviceId))
    }

    @Test
    fun `signature is stable regardless of cloud result ordering`() {
        val pixel = device("pixel", "Pixel 9 Pro", ringing = true)
        val fold = device("fold", "Samsung Fold", ringing = true)

        assertEquals(
            ringingDeviceWarningSignature("account", listOf(pixel, fold)),
            ringingDeviceWarningSignature("account", listOf(fold, pixel)),
        )
    }

    @Test
    fun `new ring activation timestamp produces a fresh warning signature`() {
        val before = device("pixel", "Pixel 9 Pro", ringing = true, lastSeenAt = 1_000L)
        val after = device("pixel", "Pixel 9 Pro", ringing = true, lastSeenAt = 2_000L)

        assertNotEquals(
            ringingDeviceWarningSignature("account", listOf(before)),
            ringingDeviceWarningSignature("account", listOf(after)),
        )
    }

    private fun device(
        id: String,
        name: String,
        ringing: Boolean,
        active: Boolean = true,
        lastSeenAt: Long = 1_000L,
    ) = CloudDeviceRecord(
        deviceId = id,
        name = name,
        ringEnabled = ringing,
        active = active,
        createdAt = Instant.EPOCH,
        lastSeenAt = Instant.ofEpochMilli(lastSeenAt),
    )
}
