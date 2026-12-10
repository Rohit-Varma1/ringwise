package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstSyncPreviewPlannerTest {
    @Test
    fun `empty cloud previews uploads and never deletes local alarms`() {
        val preview = FirstSyncPreviewPlanner.plan(
            localRecords = listOf(active("one", 1), active("two", 4)),
            remoteRecords = emptyList(),
        )

        assertEquals(2, preview.uploadCount)
        assertEquals(2, preview.alarmUploadCount)
        assertEquals(0, preview.tombstoneUploadCount)
        assertEquals(0, preview.downloadCount)
        assertEquals(0, preview.deleteFromPhoneCount)
        assertEquals(0, preview.conflictCount)
        assertTrue(preview.needsExplicitConfirmation)
    }

    @Test
    fun `cloud-only tombstones do not become phone deletions`() {
        val preview = FirstSyncPreviewPlanner.plan(
            localRecords = emptyList(),
            remoteRecords = listOf(deleted("old", 3)),
        )

        assertEquals(1, preview.acknowledgedTombstoneCount)
        assertEquals(0, preview.deleteFromPhoneCount)
        assertFalse(preview.needsExplicitConfirmation)
    }

    @Test
    fun `preview reports every merge category before changes`() {
        val preview = FirstSyncPreviewPlanner.plan(
            localRecords = listOf(
                active("upload", 2, base = 1, hash = "phone"),
                active("download", 3, hash = "phone-old"),
                active("delete", 7, hash = "to-delete"),
                active("same", 4, hash = "equal"),
                active("conflict", 9, base = 6, hash = "phone-edit"),
            ),
            remoteRecords = listOf(
                active("upload", 1, hash = "cloud-old"),
                active("download", 4, base = 3, hash = "cloud-new"),
                deleted("delete", 8, base = 7),
                active("same", 4, hash = "equal"),
                active("conflict", 10, base = 7, hash = "cloud-edit"),
                active("cloud-only", 1, hash = "new"),
            ),
        )

        assertEquals(1, preview.uploadCount)
        assertEquals(2, preview.downloadCount)
        assertEquals(1, preview.deleteFromPhoneCount)
        assertEquals(1, preview.identicalCount)
        assertEquals(1, preview.conflictCount)
        assertTrue(preview.needsExplicitConfirmation)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `duplicate cloud IDs reject the whole preview`() {
        FirstSyncPreviewPlanner.plan(
            localRecords = emptyList(),
            remoteRecords = listOf(active("same", 1), active("same", 2)),
        )
    }

    private fun active(
        id: String,
        revision: Long,
        base: Long? = null,
        hash: String = "hash",
    ) = SyncRecordVersion(id, revision, base, deleted = false, payloadFingerprint = hash)

    private fun deleted(id: String, revision: Long, base: Long? = null) =
        SyncRecordVersion(id, revision, base, deleted = true, payloadFingerprint = null)
}
