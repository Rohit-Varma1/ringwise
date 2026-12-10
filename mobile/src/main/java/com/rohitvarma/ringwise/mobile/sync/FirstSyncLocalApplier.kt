package com.rohitvarma.ringwise.mobile.sync

import androidx.room.withTransaction
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.AlarmTombstoneEntity
import com.rohitvarma.ringwise.mobile.data.SyncOutboxEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordStateEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordType
import java.time.Clock

data class FirstSyncLocalSnapshot(
    val alarms: List<AlarmDefinition>,
    val tombstones: List<AlarmTombstoneEntity>,
    val outbox: List<SyncOutboxEntity>,
    val recordStates: List<SyncRecordStateEntity> = emptyList(),
)

data class FirstSyncLocalApplyResult(
    val downloadedAlarmCount: Int,
    val downloadedDeletionCount: Int,
    val acknowledgedUploadCount: Int,
    val ringEnabledOnThisDevice: Boolean,
)

interface FirstSyncLocalStore {
    suspend fun bindInstallation(deviceId: String): Boolean
    suspend fun snapshot(): FirstSyncLocalSnapshot
    suspend fun apply(
        plan: FirstSyncApplyPlan,
        ringEnabledOnThisDevice: Boolean,
    ): FirstSyncLocalApplyResult
    suspend fun setRingEnabledOnThisDevice(enabled: Boolean)
}

class FirstSyncLocalApplier(
    private val database: AlarmDatabase,
    private val clock: Clock = Clock.systemUTC(),
) : FirstSyncLocalStore {
    override suspend fun bindInstallation(deviceId: String): Boolean =
        database.syncDao().bindInstallation(deviceId)

    override suspend fun snapshot(): FirstSyncLocalSnapshot = database.withTransaction {
        FirstSyncLocalSnapshot(
            alarms = database.alarmDao().getAll().map(AlarmEntityMapper::toDomain),
            tombstones = database.syncDao().tombstones(),
            outbox = database.syncDao().getOutbox(),
            recordStates = database.syncDao().recordStates(),
        )
    }

    /**
     * Commits the local half only if the phone snapshot is still exactly what was reviewed. A
     * concurrent edit aborts this transaction; a later preview can safely converge any cloud
     * uploads that already succeeded.
     */
    override suspend fun apply(
        plan: FirstSyncApplyPlan,
        ringEnabledOnThisDevice: Boolean,
    ): FirstSyncLocalApplyResult =
        database.withTransaction {
            val alarmDao = database.alarmDao()
            val syncDao = database.syncDao()
            val recordStates = if (plan.includeAcknowledgedState) {
                syncDao.recordStates()
            } else {
                emptyList()
            }
            val currentLocalRecords = LocalSyncSnapshotBuilder.build(
                alarms = alarmDao.getAll().map(AlarmEntityMapper::toDomain),
                tombstones = syncDao.tombstones(),
                outbox = syncDao.getOutbox(),
                recordStates = recordStates,
            )
            require(currentLocalRecords == plan.reviewedLocalRecords) {
                "Phone alarms changed while first sync was running; local apply was cancelled"
            }

            plan.localActions.forEach { action ->
                when (action) {
                    is FirstSyncLocalAction.ApplyAlarm -> {
                        val (alarm, steps) = AlarmEntityMapper.toEntities(action.alarm)
                        alarmDao.replaceFromCloud(alarm, steps)
                    }
                    is FirstSyncLocalAction.ApplyDeletion -> {
                        alarmDao.applyDeletionFromCloud(action.cloudRecord.toTombstone())
                    }
                    is FirstSyncLocalAction.Acknowledge -> {
                        if (action.cloudRecord.deleted) {
                            alarmDao.applyDeletionFromCloud(action.cloudRecord.toTombstone())
                        }
                    }
                }
                acknowledge(action.cloudRecord)
                syncDao.removeRecordFromOutbox(
                    SyncRecordType.ALARM.name,
                    action.cloudRecord.recordId,
                )
                syncDao.removeConflict(SyncRecordType.ALARM.name, action.cloudRecord.recordId)
            }

            plan.uploads.forEach { upload ->
                if (upload.replaceLocalWithUpload) {
                    if (upload.record.deleted) {
                        alarmDao.applyDeletionFromCloud(upload.record.toTombstone())
                    } else {
                        val selectedAlarm = AlarmSyncPayloadCodec.decode(upload.record)
                        val (alarm, steps) = AlarmEntityMapper.toEntities(selectedAlarm)
                        alarmDao.replaceFromCloud(alarm, steps)
                    }
                }
                acknowledge(upload.record)
                upload.reviewedOutboxCommandId?.let { reviewedCommandId ->
                    syncDao.removeAcknowledged(
                        recordType = SyncRecordType.ALARM.name,
                        recordId = upload.record.recordId,
                        commandId = reviewedCommandId,
                    )
                }
                syncDao.removeConflict(SyncRecordType.ALARM.name, upload.record.recordId)
            }
            syncDao.setRingEnabledOnThisDevice(ringEnabledOnThisDevice)

            FirstSyncLocalApplyResult(
                downloadedAlarmCount = plan.alarmDownloadCount,
                downloadedDeletionCount = plan.deletionDownloadCount,
                acknowledgedUploadCount = plan.uploads.size,
                ringEnabledOnThisDevice = ringEnabledOnThisDevice,
            )
        }

    override suspend fun setRingEnabledOnThisDevice(enabled: Boolean) {
        database.syncDao().setRingEnabledOnThisDevice(enabled)
    }

    private suspend fun acknowledge(record: CloudAlarmRecord) {
        database.syncDao().acknowledge(
            SyncRecordStateEntity(
                recordType = SyncRecordType.ALARM.name,
                recordId = record.recordId,
                cloudRevision = record.revision,
                cloudFingerprint = if (record.deleted) {
                    "tombstone:${record.revision}"
                } else {
                    AlarmSyncPayloadCodec.semanticFingerprint(record)
                },
                lastCommandId = record.commandId,
                acknowledgedAtEpochMilli = clock.millis(),
            ),
        )
    }

    private fun CloudAlarmRecord.toTombstone(): AlarmTombstoneEntity {
        require(deleted)
        return AlarmTombstoneEntity(
            alarmId = recordId,
            revision = revision,
            deletedAtEpochMilli = clientUpdatedAt.toEpochMilli(),
            deletedByDeviceId = deviceId,
        )
    }
}
