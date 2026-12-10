package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncConflictEntityTest {
    @Test
    fun `active phone and cloud versions are both preserved`() {
        val conflict = conflict()

        assertEquals("phone-json", conflict.localPayload)
        assertEquals("cloud-json", conflict.remotePayload)
        assertEquals(SyncConflictStatus.PENDING.name, conflict.status)
    }

    @Test
    fun `tombstone requires absent payload and fingerprint`() {
        val conflict = conflict(
            localDeleted = true,
            localPayload = null,
            localFingerprint = null,
        )

        assertTrue(conflict.localDeleted)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `active record without payload is rejected`() {
        conflict(localDeleted = false, localPayload = null, localFingerprint = null)
    }

    private fun conflict(
        localDeleted: Boolean = false,
        localPayload: String? = "phone-json",
        localFingerprint: String? = "phone-hash",
    ) = SyncConflictEntity(
        recordType = SyncRecordType.ALARM.name,
        recordId = "alarm-id",
        localRevision = 4,
        localDeleted = localDeleted,
        localPayload = localPayload,
        localFingerprint = localFingerprint,
        localCommandId = "phone-command",
        remoteRevision = 5,
        remoteBaseRevision = 2,
        remoteDeleted = false,
        remotePayload = "cloud-json",
        remoteFingerprint = "cloud-hash",
        remoteCommandId = "cloud-command",
        detectedAtEpochMilli = 1_786_300_000_000,
    )
}
