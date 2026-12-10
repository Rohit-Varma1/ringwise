package com.rohitvarma.ringwise.mobile.data

data class FirstSyncPreviewEntry(
    val recordId: String,
    val decision: SyncMergeDecision,
    val localRevision: Long?,
    val remoteRevision: Long?,
    val localIsDeletion: Boolean,
    val remoteIsDeletion: Boolean,
)

data class FirstSyncPreview(
    val entries: List<FirstSyncPreviewEntry>,
) {
    val uploadCount: Int = entries.count { it.decision == SyncMergeDecision.UPLOAD_LOCAL }
    val alarmUploadCount: Int = entries.count {
        it.decision == SyncMergeDecision.UPLOAD_LOCAL && !it.localIsDeletion
    }
    val tombstoneUploadCount: Int = entries.count {
        it.decision == SyncMergeDecision.UPLOAD_LOCAL && it.localIsDeletion
    }
    val downloadCount: Int = entries.count {
        it.decision == SyncMergeDecision.APPLY_REMOTE && !it.remoteIsDeletion
    }
    val deleteFromPhoneCount: Int = entries.count {
        it.decision == SyncMergeDecision.APPLY_REMOTE && it.remoteIsDeletion
    }
    val identicalCount: Int = entries.count {
        it.decision == SyncMergeDecision.ACKNOWLEDGE_IDENTICAL
    }
    val acknowledgedTombstoneCount: Int = entries.count {
        it.decision == SyncMergeDecision.ACKNOWLEDGE_TOMBSTONE
    }
    val conflictCount: Int = entries.count { it.decision == SyncMergeDecision.CONFLICT }

    val needsExplicitConfirmation: Boolean = entries.any {
        it.decision == SyncMergeDecision.UPLOAD_LOCAL ||
            it.decision == SyncMergeDecision.APPLY_REMOTE ||
            it.decision == SyncMergeDecision.CONFLICT
    }
}

object FirstSyncPreviewPlanner {
    fun plan(
        localRecords: Collection<SyncRecordVersion>,
        remoteRecords: Collection<SyncRecordVersion>,
    ): FirstSyncPreview {
        val local = localRecords.uniqueByRecordId("local")
        val remote = remoteRecords.uniqueByRecordId("cloud")
        val recordIds = (local.keys + remote.keys).sorted()
        return FirstSyncPreview(
            entries = recordIds.map { recordId ->
                val localRecord = local[recordId]
                val remoteRecord = remote[recordId]
                FirstSyncPreviewEntry(
                    recordId = recordId,
                    decision = SyncMergePlanner.decide(localRecord, remoteRecord),
                    localRevision = localRecord?.revision,
                    remoteRevision = remoteRecord?.revision,
                    localIsDeletion = localRecord?.deleted == true,
                    remoteIsDeletion = remoteRecord?.deleted == true,
                )
            },
        )
    }

    private fun Collection<SyncRecordVersion>.uniqueByRecordId(
        source: String,
    ): Map<String, SyncRecordVersion> {
        val result = associateBy(SyncRecordVersion::recordId)
        require(result.size == size) { "$source snapshot contains duplicate alarm IDs" }
        return result
    }
}
