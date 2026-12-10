package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.mobile.data.AlarmTombstoneEntity
import com.rohitvarma.ringwise.mobile.data.FirstSyncPreview
import com.rohitvarma.ringwise.mobile.data.FirstSyncPreviewPlanner
import com.rohitvarma.ringwise.mobile.data.SyncMergeDecision
import com.rohitvarma.ringwise.mobile.data.SyncOperation
import com.rohitvarma.ringwise.mobile.data.SyncOutboxEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordStateEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordType
import com.rohitvarma.ringwise.mobile.data.SyncRecordVersion
import java.security.MessageDigest

data class PreparedFirstSync(
    val preview: FirstSyncPreview,
    val rejectedCloudRecords: List<RejectedCloudAlarmRecord>,
    /** Seals the exact phone and verified cloud revisions that the user reviewed. */
    val reviewToken: String,
) {
    /** Nothing can be applied until every invalid record and edit conflict is resolved. */
    val canApplyAfterReview: Boolean =
        rejectedCloudRecords.isEmpty() && preview.conflictCount == 0

    fun canApplyWith(resolutions: Map<String, FirstSyncConflictResolution>): Boolean =
        rejectedCloudRecords.isEmpty() &&
            resolutions.keys == preview.entries
                .filter { it.decision == SyncMergeDecision.CONFLICT }
                .mapTo(linkedSetOf()) { it.recordId }

    val hasAnyPhoneDeletion: Boolean = preview.entries.any {
        it.decision == SyncMergeDecision.APPLY_REMOTE && it.remoteIsDeletion
    }

    /** Safe zero-prompt path for a truly empty phone: download valid alarms view-only. */
    fun canAutoRestoreViewOnly(localRecordCount: Int): Boolean =
        localRecordCount == 0 &&
            rejectedCloudRecords.isEmpty() &&
            preview.downloadCount > 0 &&
            preview.alarmUploadCount == 0 &&
            preview.tombstoneUploadCount == 0 &&
            preview.deleteFromPhoneCount == 0 &&
            preview.conflictCount == 0

    fun stillMatches(
        localRecords: Collection<SyncRecordVersion>,
        cloudSnapshot: CloudAlarmSnapshot,
    ): Boolean = reviewToken == FirstSyncReviewToken.create(localRecords, cloudSnapshot)
}

object FirstSyncPreparation {
    fun prepare(
        localRecords: Collection<SyncRecordVersion>,
        cloudSnapshot: CloudAlarmSnapshot,
    ): PreparedFirstSync {
        val verifiedRemote = mutableListOf<SyncRecordVersion>()
        val rejected = cloudSnapshot.rejectedRecords.toMutableList()
        cloudSnapshot.records.forEach { record ->
            val semanticFingerprint = try {
                if (record.deleted) null else AlarmSyncPayloadCodec.semanticFingerprint(record)
            } catch (_: IllegalArgumentException) {
                rejected += RejectedCloudAlarmRecord(
                    recordId = record.recordId,
                    reason = CloudAlarmRejectionReason.MALFORMED_OR_UNSUPPORTED,
                )
                return@forEach
            }
            verifiedRemote += SyncRecordVersion(
                recordId = record.recordId,
                revision = record.revision,
                baseRevision = record.baseRevision,
                deleted = record.deleted,
                payloadFingerprint = semanticFingerprint,
            )
        }
        return PreparedFirstSync(
            preview = FirstSyncPreviewPlanner.plan(localRecords, verifiedRemote),
            rejectedCloudRecords = rejected.distinctBy(RejectedCloudAlarmRecord::recordId),
            reviewToken = FirstSyncReviewToken.create(localRecords, cloudSnapshot),
        )
    }
}

private object FirstSyncReviewToken {
    /**
     * The server-read timestamp is deliberately excluded. Re-reading the same records from the
     * server should validate the review; any meaningful record or phone revision change should not.
     */
    fun create(
        localRecords: Collection<SyncRecordVersion>,
        cloudSnapshot: CloudAlarmSnapshot,
    ): String {
        val digest = ReviewDigest()
        digest.add("ringwise-first-sync-review-v1")
        localRecords.sortedBy(SyncRecordVersion::recordId).forEach { record ->
            digest.add("local")
            digest.add(record.recordId)
            digest.add(record.revision.toString())
            digest.add(record.baseRevision?.toString())
            digest.add(record.deleted.toString())
            digest.add(record.payloadFingerprint)
            digest.add(record.unchangedSinceCloudRevision?.toString())
        }
        cloudSnapshot.records.sortedBy(CloudAlarmRecord::recordId).forEach { record ->
            digest.add("cloud")
            digest.add(record.recordId)
            digest.add(record.revision.toString())
            digest.add(record.baseRevision?.toString())
            digest.add(record.deleted.toString())
            digest.add(record.payloadHash)
            digest.add(record.commandId)
            digest.add(record.deviceId)
            digest.add(record.clientUpdatedAt.toString())
            digest.add(record.serverUpdatedAt?.toString())
            digest.add(record.schemaVersion.toString())
        }
        cloudSnapshot.rejectedRecords
            .sortedWith(
                compareBy<RejectedCloudAlarmRecord> { it.recordId }
                    .thenBy { it.reason.name },
            )
            .forEach { rejected ->
                digest.add("rejected")
                digest.add(rejected.recordId)
                digest.add(rejected.reason.name)
            }
        return digest.finish()
    }

    private class ReviewDigest {
        private val digest = MessageDigest.getInstance("SHA-256")

        fun add(value: String?) {
            if (value == null) {
                digest.update(0)
                return
            }
            digest.update(1)
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update((bytes.size ushr 24).toByte())
            digest.update((bytes.size ushr 16).toByte())
            digest.update((bytes.size ushr 8).toByte())
            digest.update(bytes.size.toByte())
            digest.update(bytes)
        }

        fun finish(): String = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
    }
}

object LocalSyncSnapshotBuilder {
    fun build(
        alarms: Collection<AlarmDefinition>,
        tombstones: Collection<AlarmTombstoneEntity>,
        outbox: Collection<SyncOutboxEntity>,
        recordStates: Collection<SyncRecordStateEntity> = emptyList(),
    ): List<SyncRecordVersion> {
        val alarmsById = alarms.uniqueById(AlarmDefinition::id, "alarms")
        val tombstonesById = tombstones.uniqueById(AlarmTombstoneEntity::alarmId, "tombstones")
        require(alarmsById.keys.intersect(tombstonesById.keys).isEmpty()) {
            "An alarm cannot be active and deleted in the same local snapshot"
        }
        val alarmOutbox = outbox.also { changes ->
            require(changes.all { it.recordType == SyncRecordType.ALARM.name })
        }.uniqueById(SyncOutboxEntity::recordId, "outbox")
        val acknowledgedStates = recordStates.also { states ->
            require(states.all { it.recordType == SyncRecordType.ALARM.name })
        }.uniqueById(SyncRecordStateEntity::recordId, "record states")
        require(alarmOutbox.keys.all { it in alarmsById || it in tombstonesById }) {
            "Outbox contains an alarm that is absent from local storage"
        }

        val active = alarmsById.values.map { alarm ->
            val pending = alarmOutbox[alarm.id]
            require(pending == null || pending.operation == SyncOperation.UPSERT.name)
            require(pending == null || pending.localRevision == alarm.revision)
            val fingerprint = AlarmSyncPayloadCodec.encode(alarm).sha256
            val acknowledged = acknowledgedStates[alarm.id]?.takeIf { state ->
                pending == null &&
                    state.cloudRevision == alarm.revision &&
                    state.cloudFingerprint == fingerprint
            }
            SyncRecordVersion(
                recordId = alarm.id,
                revision = alarm.revision,
                baseRevision = pending?.baseCloudRevision,
                deleted = false,
                payloadFingerprint = fingerprint,
                unchangedSinceCloudRevision = acknowledged?.cloudRevision,
            )
        }
        val deleted = tombstonesById.values.map { tombstone ->
            val pending = alarmOutbox[tombstone.alarmId]
            require(pending == null || pending.operation == SyncOperation.DELETE.name)
            require(pending == null || pending.localRevision == tombstone.revision)
            val acknowledged = acknowledgedStates[tombstone.alarmId]?.takeIf { state ->
                pending == null &&
                    state.cloudRevision == tombstone.revision &&
                    state.cloudFingerprint == "tombstone:${tombstone.revision}"
            }
            SyncRecordVersion(
                recordId = tombstone.alarmId,
                revision = tombstone.revision,
                baseRevision = pending?.baseCloudRevision,
                deleted = true,
                payloadFingerprint = null,
                unchangedSinceCloudRevision = acknowledged?.cloudRevision,
            )
        }
        return (active + deleted).sortedBy(SyncRecordVersion::recordId)
    }

    private fun <T> Collection<T>.uniqueById(
        id: (T) -> String,
        source: String,
    ): Map<String, T> {
        val result = associateBy(id)
        require(result.size == size) { "$source contains duplicate alarm IDs" }
        return result
    }
}
