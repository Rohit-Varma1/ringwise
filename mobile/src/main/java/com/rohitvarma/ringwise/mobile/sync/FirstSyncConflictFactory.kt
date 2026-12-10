package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.mobile.data.AlarmTombstoneEntity
import com.rohitvarma.ringwise.mobile.data.SyncConflictEntity
import com.rohitvarma.ringwise.mobile.data.SyncConflictStatus
import com.rohitvarma.ringwise.mobile.data.SyncMergeDecision
import com.rohitvarma.ringwise.mobile.data.SyncOutboxEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordStateEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordType
import java.time.Instant

object FirstSyncConflictFactory {
    /** Captures both complete payloads before the user is offered either resolution. */
    fun create(
        reviewed: PreparedFirstSync,
        localAlarms: Collection<AlarmDefinition>,
        localTombstones: Collection<AlarmTombstoneEntity>,
        localOutbox: Collection<SyncOutboxEntity>,
        localRecordStates: Collection<SyncRecordStateEntity> = emptyList(),
        cloudSnapshot: CloudAlarmSnapshot,
        detectedAt: Instant,
    ): List<SyncConflictEntity> {
        require(detectedAt.toEpochMilli() >= 0)
        val localRecords = LocalSyncSnapshotBuilder.build(
            alarms = localAlarms,
            tombstones = localTombstones,
            outbox = localOutbox,
            recordStates = localRecordStates,
        )
        require(reviewed.stillMatches(localRecords, cloudSnapshot)) {
            "Conflict copies no longer match the reviewed snapshots"
        }
        val alarmsById = localAlarms.associateUniqueBy(AlarmDefinition::id, "local alarms")
        val tombstonesById = localTombstones.associateUniqueBy(
            AlarmTombstoneEntity::alarmId,
            "local tombstones",
        )
        val outboxById = localOutbox.associateUniqueBy(SyncOutboxEntity::recordId, "local outbox")
        val cloudById = cloudSnapshot.records.associateUniqueBy(
            CloudAlarmRecord::recordId,
            "cloud alarms",
        )

        return reviewed.preview.entries
            .filter { it.decision == SyncMergeDecision.CONFLICT }
            .map { entry ->
                val localAlarm = alarmsById[entry.recordId]
                val localTombstone = tombstonesById[entry.recordId]
                require((localAlarm == null) != (localTombstone == null))
                val localPayload = localAlarm?.let(AlarmSyncPayloadCodec::encode)
                val remote = requireNotNull(cloudById[entry.recordId])
                SyncConflictEntity(
                    recordType = SyncRecordType.ALARM.name,
                    recordId = entry.recordId,
                    localRevision = requireNotNull(entry.localRevision),
                    localDeleted = localTombstone != null,
                    localPayload = localPayload?.value,
                    localFingerprint = localPayload?.sha256,
                    localCommandId = outboxById[entry.recordId]?.commandId,
                    remoteRevision = remote.revision,
                    remoteBaseRevision = remote.baseRevision,
                    remoteDeleted = remote.deleted,
                    remotePayload = remote.payload,
                    remoteFingerprint = remote.payloadHash,
                    remoteCommandId = remote.commandId,
                    detectedAtEpochMilli = detectedAt.toEpochMilli(),
                    status = SyncConflictStatus.PENDING.name,
                )
            }
            .sortedBy(SyncConflictEntity::recordId)
    }

    private fun <T> Collection<T>.associateUniqueBy(
        id: (T) -> String,
        source: String,
    ): Map<String, T> {
        val result = associateBy(id)
        require(result.size == size) { "$source contains duplicate alarm IDs" }
        return result
    }
}
