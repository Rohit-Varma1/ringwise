package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.AlarmBackupFormatException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmSyncPayloadCodecTest {
    private val alarm = AlarmDefinition(
        id = "medicine",
        label = "Medicine",
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = LocalDate.of(2026, 8, 10),
            rule = RecurrenceRule.Daily(LocalTime.of(21, 30)),
        ),
        revision = 4,
        createdAt = Instant.parse("2026-08-09T12:00:00Z"),
        updatedAt = Instant.parse("2026-08-10T12:00:00Z"),
    )

    @Test
    fun `verified cloud payload round trips`() {
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        val record = record(encoded.value, encoded.sha256)

        assertEquals(alarm, AlarmSyncPayloadCodec.decode(record))
        assertEquals(64, encoded.sha256.length)
    }

    @Test
    fun `same alarm has stable hash and an edit changes it`() {
        val first = AlarmSyncPayloadCodec.encode(alarm)
        val second = AlarmSyncPayloadCodec.encode(alarm)
        val changed = AlarmSyncPayloadCodec.encode(alarm.copy(label = "Changed"))

        assertEquals(first, second)
        assertNotEquals(first.sha256, changed.sha256)
    }

    @Test
    fun `semantic fingerprint normalizes an optional field omitted by an older app`() {
        val current = AlarmSyncPayloadCodec.encode(alarm)
        val legacyPayload = current.value.withoutGoogleTaskLinkField()
        val legacyHash = AlarmSyncPayloadCodec.sha256(legacyPayload)

        assertNotEquals(current.sha256, legacyHash)
        assertEquals(
            current.sha256,
            AlarmSyncPayloadCodec.semanticFingerprint(record(legacyPayload, legacyHash)),
        )
    }

    @Test
    fun `semantic fingerprint normalizes omitted wake confirmation mode`() {
        val current = AlarmSyncPayloadCodec.encode(alarm)
        val legacyPayload = current.value.withoutWakeConfirmationModeField()
        val legacyHash = AlarmSyncPayloadCodec.sha256(legacyPayload)

        assertNotEquals(current.sha256, legacyHash)
        assertEquals(
            current.sha256,
            AlarmSyncPayloadCodec.semanticFingerprint(record(legacyPayload, legacyHash)),
        )
    }

    @Test
    fun `tampered payload is rejected before parsing`() {
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        val error = runCatching {
            AlarmSyncPayloadCodec.decode(record(encoded.value.replace("Medicine", "Tampered"), encoded.sha256))
        }.exceptionOrNull()

        assertTrue(error is AlarmBackupFormatException)
        assertTrue(error?.message.orEmpty().contains("integrity"))
    }

    @Test
    fun `mismatched revision is rejected`() {
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        val error = runCatching {
            AlarmSyncPayloadCodec.decode(record(encoded.value, encoded.sha256, revision = 5))
        }.exceptionOrNull()

        assertTrue(error is AlarmBackupFormatException)
        assertTrue(error?.message.orEmpty().contains("revision"))
    }

    private fun record(
        payload: String,
        hash: String,
        revision: Long = alarm.revision,
    ) = CloudAlarmRecord(
        recordId = alarm.id,
        revision = revision,
        baseRevision = 3,
        deleted = false,
        payload = payload,
        payloadHash = hash,
        commandId = "command",
        deviceId = "device",
        clientUpdatedAt = alarm.updatedAt,
        serverUpdatedAt = alarm.updatedAt,
    )

    private fun String.withoutGoogleTaskLinkField(): String {
        val legacy = replace("\"googleTaskLink\":null,", "")
        check(legacy != this) { "Current test payload no longer contains googleTaskLink:null" }
        return legacy
    }

    private fun String.withoutWakeConfirmationModeField(): String {
        val legacy = replace("\"wakeConfirmationMode\":\"USE_APP_SETTING\",", "")
        check(legacy != this) {
            "Current test payload no longer contains the default wake confirmation mode"
        }
        return legacy
    }
}
