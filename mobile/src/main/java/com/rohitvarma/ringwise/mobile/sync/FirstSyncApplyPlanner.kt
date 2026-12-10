package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.mobile.data.AlarmTombstoneEntity
import com.rohitvarma.ringwise.mobile.data.SyncMergeDecision
import com.rohitvarma.ringwise.mobile.data.SyncOutboxEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordStateEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordType
import com.rohitvarma.ringwise.mobile.data.SyncRecordVersion
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class FirstSyncUpload(
    val record: CloudAlarmRecord,
    /** Null for an alarm that predates the local sync journal. */
    val reviewedOutboxCommandId: String?,
    /** Conflict resolution may advance the selected phone copy to a new cloud revision. */
    val replaceLocalWithUpload: Boolean = false,
)

enum class FirstSyncConflictResolution {
    KEEP_PHONE,
    USE_CLOUD,
}

sealed interface FirstSyncLocalAction {
    val cloudRecord: CloudAlarmRecord

    data class ApplyAlarm(
        override val cloudRecord: CloudAlarmRecord,
        val alarm: AlarmDefinition,
    ) : FirstSyncLocalAction

    data class ApplyDeletion(
        override val cloudRecord: CloudAlarmRecord,
    ) : FirstSyncLocalAction

    data class Acknowledge(
        override val cloudRecord: CloudAlarmRecord,
    ) : FirstSyncLocalAction
}

data class FirstSyncApplyPlan(
    val reviewedToken: String,
    val reviewedLocalRecords: List<SyncRecordVersion>,
    val uploads: List<FirstSyncUpload>,
    val localActions: List<FirstSyncLocalAction>,
    val includeAcknowledgedState: Boolean = false,
) {
    val alarmDownloadCount: Int = localActions.count {
        it is FirstSyncLocalAction.ApplyAlarm
    }
    val deletionDownloadCount: Int = localActions.count {
        it is FirstSyncLocalAction.ApplyDeletion
    }
}

object FirstSyncApplyPlanner {
    /**
     * Converts an already-reviewed snapshot into concrete operations. This method refuses stale,
     * conflicted, malformed, or structurally inconsistent input before producing any write.
     */
    fun create(
        reviewed: PreparedFirstSync,
        localAlarms: Collection<AlarmDefinition>,
        localTombstones: Collection<AlarmTombstoneEntity>,
        localOutbox: Collection<SyncOutboxEntity>,
        localRecordStates: Collection<SyncRecordStateEntity> = emptyList(),
        freshCloudSnapshot: CloudAlarmSnapshot,
        deviceId: String,
        conflictResolutions: Map<String, FirstSyncConflictResolution> = emptyMap(),
        clock: Clock = Clock.systemUTC(),
        commandId: () -> String = { UUID.randomUUID().toString() },
    ): FirstSyncApplyPlan {
        require(reviewed.rejectedCloudRecords.isEmpty()) {
            "First sync is blocked by invalid cloud records"
        }
        require(reviewed.canApplyWith(conflictResolutions)) {
            "Every conflict must have exactly one reviewed resolution"
        }
        require(deviceId.isNotBlank())

        val localRecords = LocalSyncSnapshotBuilder.build(
            alarms = localAlarms,
            tombstones = localTombstones,
            outbox = localOutbox,
            recordStates = localRecordStates,
        )
        require(reviewed.stillMatches(localRecords, freshCloudSnapshot)) {
            "Phone or cloud alarms changed after review; preview again"
        }

        val alarmsById = localAlarms.uniqueById(AlarmDefinition::id, "local alarms")
        val tombstonesById = localTombstones.uniqueById(
            AlarmTombstoneEntity::alarmId,
            "local tombstones",
        )
        val outboxById = localOutbox
            .also { changes ->
                require(changes.all { it.recordType == SyncRecordType.ALARM.name })
            }
            .uniqueById(SyncOutboxEntity::recordId, "local outbox")
        val cloudById = freshCloudSnapshot.records.uniqueById(
            CloudAlarmRecord::recordId,
            "cloud alarms",
        )
        val localVersionsById = localRecords.associateBy { it.recordId }

        val uploads = mutableListOf<FirstSyncUpload>()
        val localActions = mutableListOf<FirstSyncLocalAction>()
        reviewed.preview.entries.forEach { entry ->
            when (entry.decision) {
                SyncMergeDecision.UPLOAD_LOCAL -> {
                    val localVersion = requireNotNull(localVersionsById[entry.recordId])
                    val outbox = outboxById[entry.recordId]
                    val recordCommandId = outbox?.commandId ?: commandId().also {
                        require(it.isNotBlank()) { "Generated command ID cannot be blank" }
                    }
                    val record = if (localVersion.deleted) {
                        val tombstone = requireNotNull(tombstonesById[entry.recordId])
                        CloudAlarmRecord(
                            recordId = tombstone.alarmId,
                            revision = tombstone.revision,
                            baseRevision = localVersion.baseRevision,
                            deleted = true,
                            payload = null,
                            payloadHash = null,
                            commandId = recordCommandId,
                            deviceId = deviceId,
                            clientUpdatedAt = Instant.ofEpochMilli(tombstone.deletedAtEpochMilli),
                            serverUpdatedAt = null,
                        )
                    } else {
                        val alarm = requireNotNull(alarmsById[entry.recordId])
                        val encoded = AlarmSyncPayloadCodec.encode(alarm)
                        CloudAlarmRecord(
                            recordId = alarm.id,
                            revision = alarm.revision,
                            baseRevision = localVersion.baseRevision,
                            deleted = false,
                            payload = encoded.value,
                            payloadHash = encoded.sha256,
                            commandId = recordCommandId,
                            deviceId = deviceId,
                            clientUpdatedAt = alarm.updatedAt,
                            serverUpdatedAt = null,
                        )
                    }
                    uploads += FirstSyncUpload(record, outbox?.commandId)
                }

                SyncMergeDecision.APPLY_REMOTE -> {
                    val remote = requireNotNull(cloudById[entry.recordId])
                    localActions += if (remote.deleted) {
                        FirstSyncLocalAction.ApplyDeletion(remote)
                    } else {
                        FirstSyncLocalAction.ApplyAlarm(remote, AlarmSyncPayloadCodec.decode(remote))
                    }
                }

                SyncMergeDecision.ACKNOWLEDGE_IDENTICAL,
                SyncMergeDecision.ACKNOWLEDGE_TOMBSTONE,
                -> localActions += FirstSyncLocalAction.Acknowledge(
                    requireNotNull(cloudById[entry.recordId]),
                )

                SyncMergeDecision.NOTHING -> Unit
                SyncMergeDecision.CONFLICT -> {
                    val remote = requireNotNull(cloudById[entry.recordId])
                    when (requireNotNull(conflictResolutions[entry.recordId])) {
                        FirstSyncConflictResolution.USE_CLOUD -> {
                            localActions += if (remote.deleted) {
                                FirstSyncLocalAction.ApplyDeletion(remote)
                            } else {
                                FirstSyncLocalAction.ApplyAlarm(
                                    remote,
                                    AlarmSyncPayloadCodec.decode(remote),
                                )
                            }
                        }
                        FirstSyncConflictResolution.KEEP_PHONE -> {
                            val localVersion = requireNotNull(localVersionsById[entry.recordId])
                            val outbox = outboxById[entry.recordId]
                            val highestRevision = maxOf(localVersion.revision, remote.revision)
                            require(highestRevision < Long.MAX_VALUE) {
                                "Alarm revision cannot be advanced safely"
                            }
                            val nextRevision = highestRevision + 1
                            val nextCommandId = commandId().also {
                                require(it.isNotBlank()) { "Generated command ID cannot be blank" }
                            }
                            val resolvedRecord = if (localVersion.deleted) {
                                CloudAlarmRecord(
                                    recordId = entry.recordId,
                                    revision = nextRevision,
                                    baseRevision = remote.revision,
                                    deleted = true,
                                    payload = null,
                                    payloadHash = null,
                                    commandId = nextCommandId,
                                    deviceId = deviceId,
                                    clientUpdatedAt = clock.instant(),
                                    serverUpdatedAt = null,
                                )
                            } else {
                                val localAlarm = requireNotNull(alarmsById[entry.recordId])
                                val selectedAlarm = localAlarm.copy(
                                    revision = nextRevision,
                                    updatedAt = maxOf(clock.instant(), localAlarm.updatedAt),
                                )
                                val encoded = AlarmSyncPayloadCodec.encode(selectedAlarm)
                                CloudAlarmRecord(
                                    recordId = selectedAlarm.id,
                                    revision = selectedAlarm.revision,
                                    baseRevision = remote.revision,
                                    deleted = false,
                                    payload = encoded.value,
                                    payloadHash = encoded.sha256,
                                    commandId = nextCommandId,
                                    deviceId = deviceId,
                                    clientUpdatedAt = selectedAlarm.updatedAt,
                                    serverUpdatedAt = null,
                                )
                            }
                            uploads += FirstSyncUpload(
                                record = resolvedRecord,
                                reviewedOutboxCommandId = outbox?.commandId,
                                replaceLocalWithUpload = true,
                            )
                        }
                    }
                }
            }
        }

        return FirstSyncApplyPlan(
            reviewedToken = reviewed.reviewToken,
            reviewedLocalRecords = localRecords.sortedBy(SyncRecordVersion::recordId),
            uploads = uploads.sortedBy { it.record.recordId },
            localActions = localActions.sortedBy { it.cloudRecord.recordId },
            includeAcknowledgedState = localRecordStates.isNotEmpty(),
        )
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
