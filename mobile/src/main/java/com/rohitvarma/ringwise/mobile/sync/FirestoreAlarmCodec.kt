package com.rohitvarma.ringwise.mobile.sync

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import java.util.Date

internal object FirestoreAlarmCodec {
    private val expectedFields = setOf(
        "schemaVersion",
        "recordId",
        "revision",
        "baseRevision",
        "deleted",
        "payload",
        "payloadHash",
        "commandId",
        "deviceId",
        "clientUpdatedAt",
        "serverUpdatedAt",
    )

    fun encode(record: CloudAlarmRecord): Map<String, Any?> = mapOf(
        "schemaVersion" to record.schemaVersion,
        "recordId" to record.recordId,
        "revision" to record.revision,
        "baseRevision" to record.baseRevision,
        "deleted" to record.deleted,
        "payload" to record.payload,
        "payloadHash" to record.payloadHash,
        "commandId" to record.commandId,
        "deviceId" to record.deviceId,
        "clientUpdatedAt" to Timestamp(Date.from(record.clientUpdatedAt)),
        "serverUpdatedAt" to FieldValue.serverTimestamp(),
    )

    fun decode(documentId: String, value: Map<String, Any?>): CloudAlarmRecord {
        require(value.keys == expectedFields) { "Remote alarm has an unexpected field set" }
        val recordId = value.requiredString("recordId")
        require(recordId == documentId) { "Remote alarm ID does not match its document path" }
        return CloudAlarmRecord(
            recordId = recordId,
            revision = value.requiredLong("revision"),
            baseRevision = value.optionalLong("baseRevision"),
            deleted = value.requiredBoolean("deleted"),
            payload = value.optionalString("payload"),
            payloadHash = value.optionalString("payloadHash"),
            commandId = value.requiredString("commandId"),
            deviceId = value.requiredString("deviceId"),
            clientUpdatedAt = value.requiredTimestamp("clientUpdatedAt").toInstant(),
            serverUpdatedAt = value.optionalTimestamp("serverUpdatedAt")?.toInstant(),
            schemaVersion = value.requiredLong("schemaVersion").toInt(),
        )
    }

    private fun Map<String, Any?>.requiredString(name: String): String =
        this[name] as? String ?: throw IllegalArgumentException("Remote alarm is missing $name")

    private fun Map<String, Any?>.optionalString(name: String): String? = when (val value = this[name]) {
        null -> null
        is String -> value
        else -> throw IllegalArgumentException("Remote alarm has invalid $name")
    }

    private fun Map<String, Any?>.requiredLong(name: String): Long = when (val value = this[name]) {
        is Long -> value
        is Int -> value.toLong()
        else -> throw IllegalArgumentException("Remote alarm is missing $name")
    }

    private fun Map<String, Any?>.optionalLong(name: String): Long? = when (val value = this[name]) {
        null -> null
        is Long -> value
        is Int -> value.toLong()
        else -> throw IllegalArgumentException("Remote alarm has invalid $name")
    }

    private fun Map<String, Any?>.requiredBoolean(name: String): Boolean =
        this[name] as? Boolean ?: throw IllegalArgumentException("Remote alarm is missing $name")

    private fun Map<String, Any?>.requiredTimestamp(name: String): Timestamp =
        this[name] as? Timestamp ?: throw IllegalArgumentException("Remote alarm is missing $name")

    private fun Map<String, Any?>.optionalTimestamp(name: String): Timestamp? = when (
        val value = this[name]
    ) {
        null -> null
        is Timestamp -> value
        else -> throw IllegalArgumentException("Remote alarm has invalid $name")
    }
}
