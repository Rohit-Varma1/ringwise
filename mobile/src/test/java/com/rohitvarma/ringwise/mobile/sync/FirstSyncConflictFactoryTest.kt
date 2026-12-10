package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstSyncConflictFactoryTest {
    private val now = Instant.parse("2026-08-10T12:00:00Z")

    @Test
    fun `conflict captures independently decodable phone and cloud payloads`() {
        val phone = alarm("shared", "Phone label", revision = 3)
        val remoteAlarm = alarm("shared", "Cloud label", revision = 5)
        val encodedRemote = AlarmSyncPayloadCodec.encode(remoteAlarm)
        val remote = CloudAlarmRecord(
            recordId = remoteAlarm.id,
            revision = remoteAlarm.revision,
            baseRevision = 2,
            deleted = false,
            payload = encodedRemote.value,
            payloadHash = encodedRemote.sha256,
            commandId = "cloud-command",
            deviceId = "other-device",
            clientUpdatedAt = now,
            serverUpdatedAt = now,
        )
        val local = LocalSyncSnapshotBuilder.build(listOf(phone), emptyList(), emptyList())
        val cloud = CloudAlarmSnapshot(listOf(remote), now)
        val reviewed = FirstSyncPreparation.prepare(local, cloud)

        val conflict = FirstSyncConflictFactory.create(
            reviewed = reviewed,
            localAlarms = listOf(phone),
            localTombstones = emptyList(),
            localOutbox = emptyList(),
            cloudSnapshot = cloud,
            detectedAt = now,
        ).single()

        assertFalse(conflict.localDeleted)
        assertFalse(conflict.remoteDeleted)
        assertNotEquals(conflict.localPayload, conflict.remotePayload)
        assertEquals(
            "Phone label",
            AlarmSyncPayloadCodec.decode(conflict.localCloudRecord()).label,
        )
        assertEquals(
            "Cloud label",
            AlarmSyncPayloadCodec.decode(conflict.remoteCloudRecord()).label,
        )
        assertTrue(conflict.status == "PENDING")
    }

    private fun com.rohitvarma.ringwise.mobile.data.SyncConflictEntity.localCloudRecord() =
        CloudAlarmRecord(
            recordId = recordId,
            revision = localRevision,
            baseRevision = null,
            deleted = localDeleted,
            payload = localPayload,
            payloadHash = localFingerprint,
            commandId = localCommandId ?: "captured-local",
            deviceId = "phone-device",
            clientUpdatedAt = now,
            serverUpdatedAt = null,
        )

    private fun com.rohitvarma.ringwise.mobile.data.SyncConflictEntity.remoteCloudRecord() =
        CloudAlarmRecord(
            recordId = recordId,
            revision = remoteRevision,
            baseRevision = remoteBaseRevision,
            deleted = remoteDeleted,
            payload = remotePayload,
            payloadHash = remoteFingerprint,
            commandId = remoteCommandId,
            deviceId = "other-device",
            clientUpdatedAt = now,
            serverUpdatedAt = null,
        )

    private fun alarm(id: String, label: String, revision: Long) = AlarmDefinition(
        id = id,
        label = label,
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = LocalDate.of(2026, 8, 10),
            rule = RecurrenceRule.Daily(LocalTime.of(8, 0)),
        ),
        revision = revision,
        createdAt = now.minusSeconds(60),
        updatedAt = now,
    )
}
