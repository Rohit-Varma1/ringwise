package com.rohitvarma.ringwise.mobile.sync

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import java.time.Instant
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FirestoreDeviceCodecTest {
    private val instant = Instant.parse("2026-08-10T12:00:00Z")

    @Test
    fun `new registration is always view-only`() {
        val encoded = FirestoreDeviceCodec.encodeNewViewOnly("pixel", "Pixel 10 Pro")

        assertEquals(false, encoded["ringEnabled"])
        assertEquals(true, encoded["active"])
        assertSame(FieldValue.serverTimestamp(), encoded["createdAt"])
        assertSame(FieldValue.serverTimestamp(), encoded["lastSeenAt"])
    }

    @Test
    fun `server device record decodes strictly`() {
        val decoded = FirestoreDeviceCodec.decode("pixel", serverRecord())

        assertEquals("pixel", decoded.deviceId)
        assertEquals("Pixel 10 Pro", decoded.name)
        assertFalse(decoded.ringEnabled)
        assertTrue(decoded.active)
        assertEquals(instant, decoded.createdAt)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unknown field rejects the complete device record`() {
        FirestoreDeviceCodec.decode("pixel", serverRecord() + ("unexpected" to true))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `path and payload device IDs must match`() {
        FirestoreDeviceCodec.decode("other-device", serverRecord())
    }

    private fun serverRecord(): Map<String, Any?> = mapOf(
        "deviceId" to "pixel",
        "name" to "Pixel 10 Pro",
        "ringEnabled" to false,
        "active" to true,
        "protocolVersion" to 1,
        "createdAt" to Timestamp(Date.from(instant)),
        "lastSeenAt" to Timestamp(Date.from(instant)),
    )
}
