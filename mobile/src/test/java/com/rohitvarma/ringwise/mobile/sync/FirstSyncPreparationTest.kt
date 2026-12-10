package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.AlarmTombstoneEntity
import com.rohitvarma.ringwise.mobile.data.SyncChangeFactory
import com.rohitvarma.ringwise.mobile.data.SyncRecordStateEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordVersion
import com.rohitvarma.ringwise.mobile.data.SyncMergeDecision
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstSyncPreparationTest {
    private val now = Instant.parse("2026-08-10T12:00:00Z")
    private val alarm = AlarmDefinition(
        id = "phone-alarm",
        label = "Phone alarm",
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = LocalDate.of(2026, 8, 10),
            rule = RecurrenceRule.Daily(LocalTime.of(8, 0)),
        ),
        revision = 3,
        createdAt = now.minusSeconds(60),
        updatedAt = now,
    )

    @Test
    fun `local builder includes active alarms and durable deletions`() {
        val tombstone = AlarmTombstoneEntity("deleted-alarm", 5, now.toEpochMilli(), "device")
        val changes = listOf(
            SyncChangeFactory.alarmUpsert(
                alarm.id,
                alarm.revision,
                baseCloudRevision = 2,
                deviceId = "device",
                commandId = "save-command",
                createdAtEpochMilli = now.toEpochMilli(),
            ),
            SyncChangeFactory.alarmDelete(
                tombstone.alarmId,
                tombstone.revision,
                baseCloudRevision = 4,
                deviceId = "device",
                commandId = "delete-command",
                createdAtEpochMilli = now.toEpochMilli(),
            ),
        )

        val records = LocalSyncSnapshotBuilder.build(listOf(alarm), listOf(tombstone), changes)

        assertEquals(listOf("deleted-alarm", "phone-alarm"), records.map(SyncRecordVersion::recordId))
        assertTrue(records.first().deleted)
        assertEquals(4L, records.first().baseRevision)
        assertFalse(records.last().deleted)
        assertEquals(2L, records.last().baseRevision)
    }

    @Test
    fun `local builder proves an exact acknowledged copy is unchanged only without an outbox edit`() {
        val fingerprint = AlarmSyncPayloadCodec.encode(alarm).sha256
        val state = SyncRecordStateEntity(
            recordType = "ALARM",
            recordId = alarm.id,
            cloudRevision = alarm.revision,
            cloudFingerprint = fingerprint,
            lastCommandId = "acknowledged-command",
            acknowledgedAtEpochMilli = now.toEpochMilli(),
        )

        val unchanged = LocalSyncSnapshotBuilder.build(
            alarms = listOf(alarm),
            tombstones = emptyList(),
            outbox = emptyList(),
            recordStates = listOf(state),
        ).single()
        val pending = LocalSyncSnapshotBuilder.build(
            alarms = listOf(alarm),
            tombstones = emptyList(),
            outbox = listOf(
                SyncChangeFactory.alarmUpsert(
                    alarmId = alarm.id,
                    localRevision = alarm.revision,
                    baseCloudRevision = alarm.revision - 1,
                    deviceId = "device",
                    commandId = "pending-command",
                    createdAtEpochMilli = now.toEpochMilli(),
                ),
            ),
            recordStates = listOf(state),
        ).single()

        assertEquals(alarm.revision, unchanged.unchangedSinceCloudRevision)
        assertNull(pending.unchangedSinceCloudRevision)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `local alarm and tombstone with same ID block first sync`() {
        LocalSyncSnapshotBuilder.build(
            alarms = listOf(alarm),
            tombstones = listOf(
                AlarmTombstoneEntity(alarm.id, 4, now.toEpochMilli(), "device"),
            ),
            outbox = emptyList(),
        )
    }

    @Test
    fun `invalid cloud payload blocks all first-sync apply`() {
        val badRecord = CloudAlarmRecord(
            recordId = "cloud-alarm",
            revision = 1,
            baseRevision = null,
            deleted = false,
            payload = "not-an-ringwise-payload",
            payloadHash = AlarmSyncPayloadCodec.sha256("not-an-ringwise-payload"),
            commandId = "command",
            deviceId = "device",
            clientUpdatedAt = now,
            serverUpdatedAt = now,
        )

        val prepared = FirstSyncPreparation.prepare(
            localRecords = LocalSyncSnapshotBuilder.build(listOf(alarm), emptyList(), emptyList()),
            cloudSnapshot = CloudAlarmSnapshot(listOf(badRecord), now),
        )

        assertEquals(1, prepared.rejectedCloudRecords.size)
        assertFalse(prepared.canApplyAfterReview)
        assertFalse(prepared.canAutoRestoreViewOnly(localRecordCount = 0))
        assertEquals(1, prepared.preview.uploadCount)
        assertEquals(0, prepared.preview.downloadCount)
    }

    @Test
    fun `review can proceed when cloud records are verified and conflict-free`() {
        val cloudAlarm = alarm.copy(id = "cloud-alarm", label = "Cloud alarm", revision = 1)
        val encoded = AlarmSyncPayloadCodec.encode(cloudAlarm)
        val cloudRecord = CloudAlarmRecord(
            recordId = cloudAlarm.id,
            revision = cloudAlarm.revision,
            baseRevision = null,
            deleted = false,
            payload = encoded.value,
            payloadHash = encoded.sha256,
            commandId = "command",
            deviceId = "device",
            clientUpdatedAt = now,
            serverUpdatedAt = now,
        )

        val prepared = FirstSyncPreparation.prepare(
            localRecords = LocalSyncSnapshotBuilder.build(listOf(alarm), emptyList(), emptyList()),
            cloudSnapshot = CloudAlarmSnapshot(listOf(cloudRecord), now),
        )

        assertTrue(prepared.canApplyAfterReview)
        assertEquals(1, prepared.preview.uploadCount)
        assertEquals(1, prepared.preview.downloadCount)
    }

    @Test
    fun `same revision with legacy omitted optional field is identical not a conflict`() {
        val current = AlarmSyncPayloadCodec.encode(alarm)
        val legacyPayload = current.value.replace("\"googleTaskLink\":null,", "").also {
            check(it != current.value)
        }
        val cloudRecord = CloudAlarmRecord(
            recordId = alarm.id,
            revision = alarm.revision,
            baseRevision = alarm.revision - 1,
            deleted = false,
            payload = legacyPayload,
            payloadHash = AlarmSyncPayloadCodec.sha256(legacyPayload),
            commandId = "legacy-command",
            deviceId = "older-phone",
            clientUpdatedAt = now,
            serverUpdatedAt = now,
        )

        val prepared = FirstSyncPreparation.prepare(
            localRecords = LocalSyncSnapshotBuilder.build(
                listOf(alarm),
                emptyList(),
                emptyList(),
            ),
            cloudSnapshot = CloudAlarmSnapshot(listOf(cloudRecord), now),
        )

        assertEquals(0, prepared.preview.conflictCount)
        assertEquals(
            SyncMergeDecision.ACKNOWLEDGE_IDENTICAL,
            prepared.preview.entries.single().decision,
        )
    }

    @Test
    fun `same revision with a real alarm edit remains a conflict`() {
        val changed = alarm.copy(label = "Actually changed")
        val encoded = AlarmSyncPayloadCodec.encode(changed)
        val cloudRecord = CloudAlarmRecord(
            recordId = changed.id,
            revision = changed.revision,
            baseRevision = changed.revision - 1,
            deleted = false,
            payload = encoded.value,
            payloadHash = encoded.sha256,
            commandId = "different-command",
            deviceId = "other-phone",
            clientUpdatedAt = now,
            serverUpdatedAt = now,
        )

        val prepared = FirstSyncPreparation.prepare(
            localRecords = LocalSyncSnapshotBuilder.build(
                listOf(alarm),
                emptyList(),
                emptyList(),
            ),
            cloudSnapshot = CloudAlarmSnapshot(listOf(cloudRecord), now),
        )

        assertEquals(1, prepared.preview.conflictCount)
    }

    @Test
    fun `empty phone can restore valid cloud alarms automatically view-only`() {
        val cloudAlarm = alarm.copy(id = "cloud-alarm", label = "Cloud alarm", revision = 1)
        val encoded = AlarmSyncPayloadCodec.encode(cloudAlarm)
        val prepared = FirstSyncPreparation.prepare(
            localRecords = emptyList(),
            cloudSnapshot = CloudAlarmSnapshot(
                records = listOf(
                    CloudAlarmRecord(
                        recordId = cloudAlarm.id,
                        revision = cloudAlarm.revision,
                        baseRevision = null,
                        deleted = false,
                        payload = encoded.value,
                        payloadHash = encoded.sha256,
                        commandId = "command",
                        deviceId = "device",
                        clientUpdatedAt = now,
                        serverUpdatedAt = now,
                    ),
                ),
                readFromServerAt = now,
            ),
        )

        assertTrue(prepared.canAutoRestoreViewOnly(localRecordCount = 0))
        assertFalse(prepared.canAutoRestoreViewOnly(localRecordCount = 1))
    }

    @Test
    fun `review remains valid only while phone and cloud records are unchanged`() {
        val cloudAlarm = alarm.copy(id = "cloud-alarm", label = "Cloud alarm", revision = 1)
        val encoded = AlarmSyncPayloadCodec.encode(cloudAlarm)
        val cloudRecord = CloudAlarmRecord(
            recordId = cloudAlarm.id,
            revision = cloudAlarm.revision,
            baseRevision = null,
            deleted = false,
            payload = encoded.value,
            payloadHash = encoded.sha256,
            commandId = "cloud-command",
            deviceId = "cloud-device",
            clientUpdatedAt = now,
            serverUpdatedAt = now,
        )
        val local = LocalSyncSnapshotBuilder.build(listOf(alarm), emptyList(), emptyList())
        val cloud = CloudAlarmSnapshot(listOf(cloudRecord), now)
        val prepared = FirstSyncPreparation.prepare(local, cloud)

        assertTrue(
            prepared.stillMatches(
                local.reversed(),
                cloud.copy(readFromServerAt = now.plusSeconds(5)),
            ),
        )
        assertFalse(
            prepared.stillMatches(
                local.map { record -> record.copy(revision = record.revision + 1) },
                cloud,
            ),
        )
        assertFalse(
            prepared.stillMatches(
                local,
                cloud.copy(records = listOf(cloudRecord.copy(commandId = "new-cloud-command"))),
            ),
        )
    }
}
