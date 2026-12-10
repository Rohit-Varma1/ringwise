package com.rohitvarma.ringwise.mobile.data

import androidx.room.Entity
import androidx.room.Index

enum class SyncRecordType {
    ALARM,
}

enum class SyncOperation {
    UPSERT,
    DELETE,
}

enum class SyncConflictStatus {
    PENDING,
    KEEP_PHONE,
    USE_CLOUD,
}

@Entity(
    tableName = "sync_outbox",
    primaryKeys = ["recordType", "recordId"],
    indices = [Index("createdAtEpochMilli")],
)
data class SyncOutboxEntity(
    val recordType: String,
    val recordId: String,
    val operation: String,
    val commandId: String,
    val baseCloudRevision: Long?,
    val localRevision: Long,
    val deviceId: String,
    val createdAtEpochMilli: Long,
)

@Entity(
    tableName = "alarm_tombstones",
    indices = [Index("deletedAtEpochMilli")],
)
data class AlarmTombstoneEntity(
    @androidx.room.PrimaryKey val alarmId: String,
    val revision: Long,
    val deletedAtEpochMilli: Long,
    val deletedByDeviceId: String,
)

@Entity(
    tableName = "sync_record_state",
    primaryKeys = ["recordType", "recordId"],
)
data class SyncRecordStateEntity(
    val recordType: String,
    val recordId: String,
    val cloudRevision: Long,
    val cloudFingerprint: String,
    val lastCommandId: String,
    val acknowledgedAtEpochMilli: Long,
)

@Entity(tableName = "sync_local_metadata")
data class SyncLocalMetadataEntity(
    @androidx.room.PrimaryKey val key: String,
    val value: String,
)

@Entity(
    tableName = "sync_conflicts",
    primaryKeys = ["recordType", "recordId"],
    indices = [Index("detectedAtEpochMilli")],
)
data class SyncConflictEntity(
    val recordType: String,
    val recordId: String,
    val localRevision: Long,
    val localDeleted: Boolean,
    val localPayload: String?,
    val localFingerprint: String?,
    val localCommandId: String?,
    val remoteRevision: Long,
    val remoteBaseRevision: Long?,
    val remoteDeleted: Boolean,
    val remotePayload: String?,
    val remoteFingerprint: String?,
    val remoteCommandId: String,
    val detectedAtEpochMilli: Long,
    val status: String = SyncConflictStatus.PENDING.name,
) {
    init {
        require(recordType == SyncRecordType.ALARM.name)
        require(recordId.isNotBlank())
        require(localRevision > 0 && remoteRevision > 0)
        require(remoteBaseRevision == null || remoteBaseRevision > 0)
        require(localDeleted == (localPayload == null && localFingerprint == null))
        require(remoteDeleted == (remotePayload == null && remoteFingerprint == null))
        require(localCommandId == null || localCommandId.isNotBlank())
        require(remoteCommandId.isNotBlank())
        require(detectedAtEpochMilli >= 0)
        require(status in SyncConflictStatus.entries.map(SyncConflictStatus::name))
    }
}

object SyncChangeFactory {
    fun alarmUpsert(
        alarmId: String,
        localRevision: Long,
        baseCloudRevision: Long?,
        deviceId: String,
        commandId: String,
        createdAtEpochMilli: Long,
    ): SyncOutboxEntity = create(
        alarmId = alarmId,
        operation = SyncOperation.UPSERT,
        localRevision = localRevision,
        baseCloudRevision = baseCloudRevision,
        deviceId = deviceId,
        commandId = commandId,
        createdAtEpochMilli = createdAtEpochMilli,
    )

    fun alarmDelete(
        alarmId: String,
        localRevision: Long,
        baseCloudRevision: Long?,
        deviceId: String,
        commandId: String,
        createdAtEpochMilli: Long,
    ): SyncOutboxEntity = create(
        alarmId = alarmId,
        operation = SyncOperation.DELETE,
        localRevision = localRevision,
        baseCloudRevision = baseCloudRevision,
        deviceId = deviceId,
        commandId = commandId,
        createdAtEpochMilli = createdAtEpochMilli,
    )

    private fun create(
        alarmId: String,
        operation: SyncOperation,
        localRevision: Long,
        baseCloudRevision: Long?,
        deviceId: String,
        commandId: String,
        createdAtEpochMilli: Long,
    ): SyncOutboxEntity {
        require(alarmId.isNotBlank())
        require(localRevision > 0)
        require(baseCloudRevision == null || baseCloudRevision > 0)
        require(deviceId.isNotBlank())
        require(commandId.isNotBlank())
        require(createdAtEpochMilli >= 0)
        return SyncOutboxEntity(
            recordType = SyncRecordType.ALARM.name,
            recordId = alarmId,
            operation = operation.name,
            commandId = commandId,
            baseCloudRevision = baseCloudRevision,
            localRevision = localRevision,
            deviceId = deviceId,
            createdAtEpochMilli = createdAtEpochMilli,
        )
    }
}
