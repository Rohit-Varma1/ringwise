package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.mobile.data.AlarmBackupFormatException
import com.rohitvarma.ringwise.mobile.data.AlarmBackupCodec
import java.security.MessageDigest

data class EncodedAlarmPayload(
    val value: String,
    val sha256: String,
)

object AlarmSyncPayloadCodec {
    fun encode(alarm: AlarmDefinition): EncodedAlarmPayload {
        val value = AlarmBackupCodec.encodeAlarmPayload(alarm)
        require(value.toByteArray(Charsets.UTF_8).size <= CloudAlarmRecord.MAX_PAYLOAD_BYTES) {
            "Alarm is too large to sync"
        }
        return EncodedAlarmPayload(value = value, sha256 = sha256(value))
    }

    fun decode(record: CloudAlarmRecord): AlarmDefinition {
        if (record.deleted) {
            throw AlarmBackupFormatException("A deleted alarm has no active payload")
        }
        val payload = requireNotNull(record.payload)
        val expectedHash = requireNotNull(record.payloadHash)
        if (!MessageDigest.isEqual(expectedHash.toByteArray(), sha256(payload).toByteArray())) {
            throw AlarmBackupFormatException("Alarm payload failed its integrity check")
        }
        val alarm = AlarmBackupCodec.decodeAlarmPayload(payload)
        if (alarm.id != record.recordId) {
            throw AlarmBackupFormatException("Alarm payload ID does not match its cloud record")
        }
        if (alarm.revision != record.revision) {
            throw AlarmBackupFormatException("Alarm payload revision does not match its cloud record")
        }
        return alarm
    }

    /**
     * Compares alarm meaning rather than the exact JSON bytes used by an older app version.
     * [decode] still validates the stored payload against its original hash before the alarm is
     * re-encoded with today's canonical schema. This lets an omitted optional field and the same
     * field encoded as null converge without weakening cloud-payload integrity checks.
     */
    fun semanticFingerprint(record: CloudAlarmRecord): String {
        require(!record.deleted) { "A deleted alarm has no semantic payload fingerprint" }
        return encode(decode(record)).sha256
    }

    fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString(separator = "") { byte -> "%02x".format(byte) }
}
