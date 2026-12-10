package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncMergePlannerTest {
    @Test
    fun `missing cloud record never deletes a healthy local alarm`() {
        assertEquals(
            SyncMergeDecision.UPLOAD_LOCAL,
            SyncMergePlanner.decide(local = active(revision = 4), remote = null),
        )
    }

    @Test
    fun `cloud-only alarm is downloaded but cloud-only tombstone is acknowledged`() {
        assertEquals(
            SyncMergeDecision.APPLY_REMOTE,
            SyncMergePlanner.decide(local = null, remote = active(revision = 2)),
        )
        assertEquals(
            SyncMergeDecision.ACKNOWLEDGE_TOMBSTONE,
            SyncMergePlanner.decide(local = null, remote = deleted(revision = 3)),
        )
    }

    @Test
    fun `remote deletion applies only when based on the exact local revision`() {
        val local = active(revision = 7)

        assertEquals(
            SyncMergeDecision.APPLY_REMOTE,
            SyncMergePlanner.decide(
                local = local,
                remote = deleted(revision = 8, baseRevision = 7),
            ),
        )
        assertEquals(
            SyncMergeDecision.CONFLICT,
            SyncMergePlanner.decide(
                local = local,
                remote = deleted(revision = 8, baseRevision = 6),
            ),
        )
    }

    @Test
    fun `local change based on remote revision uploads and independent edits conflict`() {
        val remote = active(revision = 5, fingerprint = "remote")

        assertEquals(
            SyncMergeDecision.UPLOAD_LOCAL,
            SyncMergePlanner.decide(
                local = active(revision = 6, baseRevision = 5, fingerprint = "local"),
                remote = remote,
            ),
        )
        assertEquals(
            SyncMergeDecision.CONFLICT,
            SyncMergePlanner.decide(
                local = active(revision = 6, baseRevision = 4, fingerprint = "local"),
                remote = remote,
            ),
        )
    }

    @Test
    fun `matching payloads converge without overwriting`() {
        assertEquals(
            SyncMergeDecision.ACKNOWLEDGE_IDENTICAL,
            SyncMergePlanner.decide(
                local = active(revision = 4, fingerprint = "same"),
                remote = active(revision = 4, fingerprint = "same"),
            ),
        )
    }

    @Test
    fun `matching hashes at different revisions do not forge convergence`() {
        assertEquals(
            SyncMergeDecision.CONFLICT,
            SyncMergePlanner.decide(
                local = active(revision = 4, fingerprint = "same"),
                remote = active(revision = 9, fingerprint = "same"),
            ),
        )
    }

    @Test
    fun `unchanged acknowledged phone accepts a newer cloud copy after missed revisions`() {
        assertEquals(
            SyncMergeDecision.APPLY_REMOTE,
            SyncMergePlanner.decide(
                local = active(
                    revision = 2,
                    fingerprint = "acknowledged-phone-copy",
                    unchangedSinceCloudRevision = 2,
                ),
                remote = active(
                    revision = 4,
                    baseRevision = 3,
                    fingerprint = "new-cloud-copy",
                ),
            ),
        )
    }

    @Test
    fun `tombstones converge only at the same revision or through ancestry`() {
        assertEquals(
            SyncMergeDecision.ACKNOWLEDGE_TOMBSTONE,
            SyncMergePlanner.decide(
                local = deleted(revision = 4),
                remote = deleted(revision = 4),
            ),
        )
        assertEquals(
            SyncMergeDecision.UPLOAD_LOCAL,
            SyncMergePlanner.decide(
                local = deleted(revision = 5, baseRevision = 4),
                remote = deleted(revision = 4),
            ),
        )
        assertEquals(
            SyncMergeDecision.CONFLICT,
            SyncMergePlanner.decide(
                local = deleted(revision = 5),
                remote = deleted(revision = 4),
            ),
        )
    }

    private fun active(
        revision: Long,
        baseRevision: Long? = null,
        fingerprint: String = "alarm-payload",
        unchangedSinceCloudRevision: Long? = null,
    ) = SyncRecordVersion(
        recordId = "alarm-id",
        revision = revision,
        baseRevision = baseRevision,
        deleted = false,
        payloadFingerprint = fingerprint,
        unchangedSinceCloudRevision = unchangedSinceCloudRevision,
    )

    private fun deleted(revision: Long, baseRevision: Long? = null) = SyncRecordVersion(
        recordId = "alarm-id",
        revision = revision,
        baseRevision = baseRevision,
        deleted = true,
        payloadFingerprint = null,
    )
}
