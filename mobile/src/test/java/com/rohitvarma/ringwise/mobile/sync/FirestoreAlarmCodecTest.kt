package com.rohitvarma.ringwise.mobile.sync

import com.google.firebase.Timestamp
import java.time.Instant
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirestoreAlarmCodecTest {
    private val updatedAt = Instant.parse("2026-08-10T15:00:00Z")

    @Test
    fun `active alarm round trips through strict Firestore fields`() {
        val record = activeRecord()
        val encoded = FirestoreAlarmCodec.encode(record).toMutableMap().apply {
            this["serverUpdatedAt"] = Timestamp(Date.from(updatedAt.plusSeconds(1)))
        }

        val decoded = FirestoreAlarmCodec.decode(record.recordId, encoded)

        assertEquals(record.copy(serverUpdatedAt = updatedAt.plusSeconds(1)), decoded)
        assertEquals(11, encoded.size)
    }

    @Test
    fun `tombstone requires null payload and hash`() {
        val tombstone = activeRecord().copy(
            revision = 4,
            baseRevision = 3,
            deleted = true,
            payload = null,
            payloadHash = null,
        )
        val encoded = FirestoreAlarmCodec.encode(tombstone).toMutableMap().apply {
            this["serverUpdatedAt"] = Timestamp(Date.from(updatedAt))
        }

        val decoded = FirestoreAlarmCodec.decode(tombstone.recordId, encoded)

        assertTrue(decoded.deleted)
        assertNull(decoded.payload)
        assertNull(decoded.payloadHash)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `document path mismatch is quarantined`() {
        val encoded = FirestoreAlarmCodec.encode(activeRecord()).toMutableMap().apply {
            this["serverUpdatedAt"] = Timestamp(Date.from(updatedAt))
        }

        FirestoreAlarmCodec.decode("different-id", encoded)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unknown remote field is quarantined`() {
        val encoded = FirestoreAlarmCodec.encode(activeRecord()).toMutableMap().apply {
            this["serverUpdatedAt"] = Timestamp(Date.from(updatedAt))
            this["surprise"] = "unsafe"
        }

        FirestoreAlarmCodec.decode("alarm-1", encoded)
    }

    private fun activeRecord() = CloudAlarmRecord(
        recordId = "alarm-1",
        revision = 3,
        baseRevision = 2,
        deleted = false,
        payload = "versioned-payload",
        payloadHash = "sha256",
        commandId = "command-1",
        deviceId = "device-1",
        clientUpdatedAt = updatedAt,
        serverUpdatedAt = null,
    )
}
