package com.rohitvarma.ringwise.mobile.sync

import java.time.Instant

data class CloudAlarmRecord(
    val recordId: String,
    val revision: Long,
    val baseRevision: Long?,
    val deleted: Boolean,
    val payload: String?,
    val payloadHash: String?,
    val commandId: String,
    val deviceId: String,
    val clientUpdatedAt: Instant,
    val serverUpdatedAt: Instant?,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
) {
    init {
        require(recordId.isNotBlank())
        require(revision > 0)
        require(baseRevision == null || baseRevision > 0)
        require(commandId.isNotBlank() && commandId.length <= MAX_IDENTIFIER_LENGTH)
        require(deviceId.isNotBlank() && deviceId.length <= MAX_IDENTIFIER_LENGTH)
        require(schemaVersion == CURRENT_SCHEMA_VERSION)
        if (deleted) {
            require(payload == null && payloadHash == null)
        } else {
            require(!payload.isNullOrBlank())
            require(payload.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES)
            require(!payloadHash.isNullOrBlank() && payloadHash.length <= MAX_HASH_LENGTH)
        }
    }

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_PAYLOAD_BYTES = 256 * 1024
        const val MAX_IDENTIFIER_LENGTH = 128
        const val MAX_HASH_LENGTH = 128
    }
}

data class CloudAlarmSnapshot(
    val records: List<CloudAlarmRecord>,
    val readFromServerAt: Instant,
    val rejectedRecords: List<RejectedCloudAlarmRecord> = emptyList(),
) {
    init {
        require(records.map(CloudAlarmRecord::recordId).distinct().size == records.size)
        require(rejectedRecords.map(RejectedCloudAlarmRecord::recordId).distinct().size == rejectedRecords.size)
        require(records.mapTo(hashSetOf(), CloudAlarmRecord::recordId)
            .intersect(rejectedRecords.mapTo(hashSetOf(), RejectedCloudAlarmRecord::recordId))
            .isEmpty())
    }

    val isSafeToApply: Boolean = rejectedRecords.isEmpty()
}

data class RejectedCloudAlarmRecord(
    val recordId: String,
    val reason: CloudAlarmRejectionReason,
) {
    init {
        require(recordId.isNotBlank())
    }
}

enum class CloudAlarmRejectionReason {
    MALFORMED_OR_UNSUPPORTED,
}
