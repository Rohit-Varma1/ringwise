package com.rohitvarma.ringwise.mobile.sync

import com.google.firebase.Timestamp
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirestoreAlarmSnapshotDecoderTest {
    private val now = Instant.parse("2026-08-10T12:00:00Z")
    private val alarm = AlarmDefinition(
        id = "alarm-id",
        label = "Safe alarm",
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = LocalDate.of(2026, 8, 10),
            rule = RecurrenceRule.Daily(LocalTime.of(7, 0)),
        ),
        revision = 2,
        createdAt = now.minusSeconds(60),
        updatedAt = now,
    )

    @Test
    fun `one malformed cloud document cannot hide a valid alarm`() {
        val valid = validDocument()
        val malformed = valid.copy(
            id = "bad-id",
            fields = valid.fields + ("recordId" to "different-id"),
        )

        val snapshot = FirestoreAlarmSnapshotDecoder.decode(listOf(valid, malformed), now)

        assertEquals(listOf("alarm-id"), snapshot.records.map(CloudAlarmRecord::recordId))
        assertEquals(listOf("bad-id"), snapshot.rejectedRecords.map(RejectedCloudAlarmRecord::recordId))
        assertFalse(snapshot.isSafeToApply)
    }

    @Test
    fun `tampered payload is quarantined and blocks apply`() {
        val valid = validDocument()
        val tampered = valid.copy(
            fields = valid.fields + ("payload" to valid.fields.getValue("payload").toString()
                .replace("Safe alarm", "Unsafe alarm")),
        )

        val snapshot = FirestoreAlarmSnapshotDecoder.decode(listOf(tampered), now)

        assertTrue(snapshot.records.isEmpty())
        assertEquals(1, snapshot.rejectedRecords.size)
        assertFalse(snapshot.isSafeToApply)
    }

    @Test
    fun `fully verified snapshot is safe to preview`() {
        val snapshot = FirestoreAlarmSnapshotDecoder.decode(listOf(validDocument()), now)

        assertEquals(1, snapshot.records.size)
        assertTrue(snapshot.rejectedRecords.isEmpty())
        assertTrue(snapshot.isSafeToApply)
    }

    private fun validDocument(): FirestoreAlarmDocument {
        val payload = AlarmSyncPayloadCodec.encode(alarm)
        return FirestoreAlarmDocument(
            id = alarm.id,
            fields = mapOf(
                "schemaVersion" to 1,
                "recordId" to alarm.id,
                "revision" to alarm.revision,
                "baseRevision" to 1,
                "deleted" to false,
                "payload" to payload.value,
                "payloadHash" to payload.sha256,
                "commandId" to "command",
                "deviceId" to "device",
                "clientUpdatedAt" to Timestamp(Date.from(now)),
                "serverUpdatedAt" to Timestamp(Date.from(now)),
            ),
        )
    }
}
