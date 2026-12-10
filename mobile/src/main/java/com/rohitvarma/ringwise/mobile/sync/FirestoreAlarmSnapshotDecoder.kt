package com.rohitvarma.ringwise.mobile.sync

import java.time.Instant

internal data class FirestoreAlarmDocument(
    val id: String,
    val fields: Map<String, Any?>,
)

internal object FirestoreAlarmSnapshotDecoder {
    fun decode(
        documents: List<FirestoreAlarmDocument>,
        readFromServerAt: Instant,
    ): CloudAlarmSnapshot {
        val accepted = mutableListOf<CloudAlarmRecord>()
        val rejected = mutableListOf<RejectedCloudAlarmRecord>()
        documents.forEach { document ->
            val record = try {
                FirestoreAlarmCodec.decode(document.id, document.fields).also { decoded ->
                    if (!decoded.deleted) AlarmSyncPayloadCodec.decode(decoded)
                }
            } catch (_: IllegalArgumentException) {
                null
            }
            if (record == null) {
                rejected += RejectedCloudAlarmRecord(
                    recordId = document.id.ifBlank { "invalid-document-id" },
                    reason = CloudAlarmRejectionReason.MALFORMED_OR_UNSUPPORTED,
                )
            } else {
                accepted += record
            }
        }
        return CloudAlarmSnapshot(
            records = accepted,
            rejectedRecords = rejected,
            readFromServerAt = readFromServerAt,
        )
    }
}
