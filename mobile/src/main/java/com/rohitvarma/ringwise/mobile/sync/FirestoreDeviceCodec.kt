package com.rohitvarma.ringwise.mobile.sync

import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import java.util.Date

internal object FirestoreDeviceCodec {
    private val expectedFields = setOf(
        "deviceId",
        "name",
        "ringEnabled",
        "active",
        "protocolVersion",
        "createdAt",
        "lastSeenAt",
    )

    fun encodeNewViewOnly(deviceId: String, name: String): Map<String, Any?> = mapOf(
        "deviceId" to deviceId,
        "name" to name,
        "ringEnabled" to false,
        "active" to true,
        "protocolVersion" to CloudDeviceRecord.CURRENT_PROTOCOL_VERSION,
        "createdAt" to FieldValue.serverTimestamp(),
        "lastSeenAt" to FieldValue.serverTimestamp(),
    )

    fun encodeUpdate(record: CloudDeviceRecord): Map<String, Any?> = mapOf(
        "deviceId" to record.deviceId,
        "name" to record.name,
        "ringEnabled" to record.ringEnabled,
        "active" to record.active,
        "protocolVersion" to record.protocolVersion,
        "createdAt" to Timestamp(Date.from(record.createdAt)),
        "lastSeenAt" to FieldValue.serverTimestamp(),
    )

    fun decode(documentId: String, value: Map<String, Any?>): CloudDeviceRecord {
        require(value.keys == expectedFields) { "Remote device has an unexpected field set" }
        val deviceId = value.requiredString("deviceId")
        require(deviceId == documentId) { "Remote device ID does not match its document path" }
        return CloudDeviceRecord(
            deviceId = deviceId,
            name = value.requiredString("name"),
            ringEnabled = value.requiredBoolean("ringEnabled"),
            active = value.requiredBoolean("active"),
            protocolVersion = value.requiredLong("protocolVersion").toInt(),
            createdAt = value.requiredTimestamp("createdAt").toInstant(),
            lastSeenAt = value.requiredTimestamp("lastSeenAt").toInstant(),
        )
    }

    private fun Map<String, Any?>.requiredString(name: String): String =
        this[name] as? String ?: throw IllegalArgumentException("Remote device is missing $name")

    private fun Map<String, Any?>.requiredBoolean(name: String): Boolean =
        this[name] as? Boolean ?: throw IllegalArgumentException("Remote device is missing $name")

    private fun Map<String, Any?>.requiredLong(name: String): Long = when (val value = this[name]) {
        is Long -> value
        is Int -> value.toLong()
        else -> throw IllegalArgumentException("Remote device is missing $name")
    }

    private fun Map<String, Any?>.requiredTimestamp(name: String): Timestamp =
        this[name] as? Timestamp ?: throw IllegalArgumentException("Remote device is missing $name")
}
