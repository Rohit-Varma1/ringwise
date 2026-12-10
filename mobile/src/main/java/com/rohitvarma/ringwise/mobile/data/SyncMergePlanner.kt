package com.rohitvarma.ringwise.mobile.data

data class SyncRecordVersion(
    val recordId: String,
    val revision: Long,
    val baseRevision: Long?,
    val deleted: Boolean,
    val payloadFingerprint: String?,
    /** Local proof that this exact payload was previously acknowledged by the cloud. */
    val unchangedSinceCloudRevision: Long? = null,
) {
    init {
        require(recordId.isNotBlank())
        require(revision > 0)
        require(baseRevision == null || baseRevision > 0)
        require(deleted || !payloadFingerprint.isNullOrBlank())
        require(
            unchangedSinceCloudRevision == null || unchangedSinceCloudRevision == revision,
        ) {
            "An unchanged cloud revision must describe this exact local revision"
        }
    }
}

enum class SyncMergeDecision {
    NOTHING,
    UPLOAD_LOCAL,
    APPLY_REMOTE,
    ACKNOWLEDGE_IDENTICAL,
    ACKNOWLEDGE_TOMBSTONE,
    CONFLICT,
}

object SyncMergePlanner {
    /**
     * Plans one record without treating absence as deletion. A destructive result requires an
     * explicit tombstone whose base revision proves it was based on the local version.
     */
    fun decide(
        local: SyncRecordVersion?,
        remote: SyncRecordVersion?,
    ): SyncMergeDecision {
        require(local == null || remote == null || local.recordId == remote.recordId)
        if (local == null && remote == null) return SyncMergeDecision.NOTHING
        if (remote == null) return SyncMergeDecision.UPLOAD_LOCAL
        if (local == null) {
            return if (remote.deleted) {
                SyncMergeDecision.ACKNOWLEDGE_TOMBSTONE
            } else {
                SyncMergeDecision.APPLY_REMOTE
            }
        }

        if (
            local.revision == remote.revision &&
            local.deleted == remote.deleted &&
            local.payloadFingerprint == remote.payloadFingerprint
        ) {
            return if (local.deleted) {
                SyncMergeDecision.ACKNOWLEDGE_TOMBSTONE
            } else {
                SyncMergeDecision.ACKNOWLEDGE_IDENTICAL
            }
        }
        if (local.baseRevision == remote.revision) {
            return SyncMergeDecision.UPLOAD_LOCAL
        }
        if (
            local.unchangedSinceCloudRevision == local.revision &&
            remote.revision > local.revision
        ) {
            // This phone has not edited the last cloud copy. A newer server record is safe even
            // when the phone missed intermediate revisions and only the latest parent is stored.
            return SyncMergeDecision.APPLY_REMOTE
        }
        if (remote.baseRevision == local.revision) {
            return SyncMergeDecision.APPLY_REMOTE
        }
        return SyncMergeDecision.CONFLICT
    }
}
