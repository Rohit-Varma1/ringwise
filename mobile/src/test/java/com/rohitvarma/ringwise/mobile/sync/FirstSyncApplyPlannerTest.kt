package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.AlarmTombstoneEntity
import com.rohitvarma.ringwise.mobile.data.SyncChangeFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstSyncApplyPlannerTest {
    private val now = Instant.parse("2026-08-10T12:00:00Z")
    private val clock = Clock.fixed(now, ZoneId.of("UTC"))
    private val phoneAlarm = alarm("phone", "Phone alarm", revision = 3)
    private val cloudAlarm = alarm("cloud", "Cloud alarm", revision = 1)

    @Test
    fun `plan creates verified active and tombstone uploads`() {
        val tombstone = AlarmTombstoneEntity(
            alarmId = "deleted",
            revision = 4,
            deletedAtEpochMilli = now.minusSeconds(60).toEpochMilli(),
            deletedByDeviceId = "phone-device",
        )
        val outbox = listOf(
            SyncChangeFactory.alarmUpsert(
                alarmId = phoneAlarm.id,
                localRevision = phoneAlarm.revision,
                baseCloudRevision = null,
                deviceId = "phone-device",
                commandId = "save-phone",
                createdAtEpochMilli = now.toEpochMilli(),
            ),
            SyncChangeFactory.alarmDelete(
                alarmId = tombstone.alarmId,
                localRevision = tombstone.revision,
                baseCloudRevision = null,
                deviceId = "phone-device",
                commandId = "delete-phone",
                createdAtEpochMilli = now.toEpochMilli(),
            ),
        )
        val local = LocalSyncSnapshotBuilder.build(listOf(phoneAlarm), listOf(tombstone), outbox)
        val cloud = CloudAlarmSnapshot(emptyList(), now)
        val reviewed = FirstSyncPreparation.prepare(local, cloud)

        val plan = FirstSyncApplyPlanner.create(
            reviewed = reviewed,
            localAlarms = listOf(phoneAlarm),
            localTombstones = listOf(tombstone),
            localOutbox = outbox,
            freshCloudSnapshot = cloud,
            deviceId = "phone-device",
        )

        assertEquals(listOf("deleted", "phone"), plan.uploads.map { it.record.recordId })
        val deletion = plan.uploads.first().record
        assertTrue(deletion.deleted)
        assertNull(deletion.payload)
        assertEquals("delete-phone", deletion.commandId)
        val active = plan.uploads.last().record
        assertFalse(active.deleted)
        assertEquals(phoneAlarm, AlarmSyncPayloadCodec.decode(active))
        assertEquals("save-phone", active.commandId)
        assertTrue(plan.localActions.isEmpty())
    }

    @Test
    fun `plan separates cloud alarm download and explicit cloud deletion`() {
        val localAlarm = alarm("delete-me", "Delete me", revision = 2)
        val local = LocalSyncSnapshotBuilder.build(
            alarms = listOf(localAlarm),
            tombstones = emptyList(),
            outbox = emptyList(),
        )
        val activeCloudRecord = cloudRecord(cloudAlarm)
        val deletionCloudRecord = CloudAlarmRecord(
            recordId = localAlarm.id,
            revision = 3,
            baseRevision = localAlarm.revision,
            deleted = true,
            payload = null,
            payloadHash = null,
            commandId = "cloud-delete",
            deviceId = "other-device",
            clientUpdatedAt = now,
            serverUpdatedAt = now,
        )
        val cloud = CloudAlarmSnapshot(
            records = listOf(activeCloudRecord, deletionCloudRecord),
            readFromServerAt = now,
        )
        val reviewed = FirstSyncPreparation.prepare(local, cloud)

        val plan = FirstSyncApplyPlanner.create(
            reviewed = reviewed,
            localAlarms = listOf(localAlarm),
            localTombstones = emptyList(),
            localOutbox = emptyList(),
            freshCloudSnapshot = cloud,
            deviceId = "phone-device",
        )

        assertEquals(1, plan.alarmDownloadCount)
        assertEquals(1, plan.deletionDownloadCount)
        assertEquals(cloudAlarm, (plan.localActions.first() as FirstSyncLocalAction.ApplyAlarm).alarm)
        assertTrue(plan.localActions.last() is FirstSyncLocalAction.ApplyDeletion)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `plan refuses a cloud snapshot changed after review`() {
        val local = LocalSyncSnapshotBuilder.build(listOf(phoneAlarm), emptyList(), emptyList())
        val reviewedCloud = CloudAlarmSnapshot(emptyList(), now)
        val reviewed = FirstSyncPreparation.prepare(local, reviewedCloud)

        FirstSyncApplyPlanner.create(
            reviewed = reviewed,
            localAlarms = listOf(phoneAlarm),
            localTombstones = emptyList(),
            localOutbox = emptyList(),
            freshCloudSnapshot = CloudAlarmSnapshot(listOf(cloudRecord(cloudAlarm)), now),
            deviceId = "phone-device",
        )
    }

    @Test
    fun `keep phone resolves a conflict as a new successor revision`() {
        val localAlarm = alarm("shared", "Phone version", revision = 3)
        val remoteAlarm = alarm("shared", "Cloud version", revision = 5)
        val cloudRecord = cloudRecord(remoteAlarm).copy(baseRevision = 2)
        val local = LocalSyncSnapshotBuilder.build(
            alarms = listOf(localAlarm),
            tombstones = emptyList(),
            outbox = emptyList(),
        )
        val cloud = CloudAlarmSnapshot(listOf(cloudRecord), now)
        val reviewed = FirstSyncPreparation.prepare(local, cloud)

        val plan = FirstSyncApplyPlanner.create(
            reviewed = reviewed,
            localAlarms = listOf(localAlarm),
            localTombstones = emptyList(),
            localOutbox = emptyList(),
            freshCloudSnapshot = cloud,
            deviceId = "phone-device",
            conflictResolutions = mapOf(
                localAlarm.id to FirstSyncConflictResolution.KEEP_PHONE,
            ),
            clock = clock,
            commandId = { "resolved-command" },
        )

        val upload = plan.uploads.single()
        assertTrue(upload.replaceLocalWithUpload)
        assertEquals(6L, upload.record.revision)
        assertEquals(5L, upload.record.baseRevision)
        assertEquals("Phone version", AlarmSyncPayloadCodec.decode(upload.record).label)
        assertTrue(plan.localActions.isEmpty())
    }

    @Test
    fun `use cloud resolves a conflict without uploading the phone copy`() {
        val localAlarm = alarm("shared", "Phone version", revision = 3)
        val remoteAlarm = alarm("shared", "Cloud version", revision = 5)
        val cloudRecord = cloudRecord(remoteAlarm).copy(baseRevision = 2)
        val local = LocalSyncSnapshotBuilder.build(
            alarms = listOf(localAlarm),
            tombstones = emptyList(),
            outbox = emptyList(),
        )
        val cloud = CloudAlarmSnapshot(listOf(cloudRecord), now)
        val reviewed = FirstSyncPreparation.prepare(local, cloud)

        val plan = FirstSyncApplyPlanner.create(
            reviewed = reviewed,
            localAlarms = listOf(localAlarm),
            localTombstones = emptyList(),
            localOutbox = emptyList(),
            freshCloudSnapshot = cloud,
            deviceId = "phone-device",
            conflictResolutions = mapOf(
                localAlarm.id to FirstSyncConflictResolution.USE_CLOUD,
            ),
            clock = clock,
        )

        assertTrue(plan.uploads.isEmpty())
        assertEquals(
            "Cloud version",
            (plan.localActions.single() as FirstSyncLocalAction.ApplyAlarm).alarm.label,
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `unresolved conflict cannot produce an apply plan`() {
        val localAlarm = alarm("shared", "Phone version", revision = 3)
        val remoteAlarm = alarm("shared", "Cloud version", revision = 5)
        val cloudRecord = cloudRecord(remoteAlarm).copy(baseRevision = 2)
        val local = LocalSyncSnapshotBuilder.build(
            alarms = listOf(localAlarm),
            tombstones = emptyList(),
            outbox = emptyList(),
        )
        val cloud = CloudAlarmSnapshot(listOf(cloudRecord), now)

        FirstSyncApplyPlanner.create(
            reviewed = FirstSyncPreparation.prepare(local, cloud),
            localAlarms = listOf(localAlarm),
            localTombstones = emptyList(),
            localOutbox = emptyList(),
            freshCloudSnapshot = cloud,
            deviceId = "phone-device",
            clock = clock,
        )
    }

    private fun cloudRecord(alarm: AlarmDefinition): CloudAlarmRecord {
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        return CloudAlarmRecord(
            recordId = alarm.id,
            revision = alarm.revision,
            baseRevision = null,
            deleted = false,
            payload = encoded.value,
            payloadHash = encoded.sha256,
            commandId = "cloud-${alarm.id}",
            deviceId = "other-device",
            clientUpdatedAt = now,
            serverUpdatedAt = now,
        )
    }

    private fun alarm(id: String, label: String, revision: Long): AlarmDefinition =
        AlarmDefinition(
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
