package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.SyncChangeFactory
import com.rohitvarma.ringwise.mobile.data.SyncConflictEntity
import com.rohitvarma.ringwise.mobile.data.SyncRecordStateEntity
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticSyncExecutorTest {
    private val now = Instant.parse("2026-08-10T16:00:00Z")
    private val fixedClock = Clock.fixed(now, ZoneOffset.UTC)

    @Test
    fun `activated local successor uploads atomically and is acknowledged`() = runTest {
        val remoteAlarm = alarm(revision = 1, label = "Cloud copy")
        val localAlarm = alarm(revision = 2, label = "Edited on phone")
        val outbox = SyncChangeFactory.alarmUpsert(
            alarmId = localAlarm.id,
            localRevision = 2,
            baseCloudRevision = 1,
            deviceId = DEVICE_ID,
            commandId = "local-command",
            createdAtEpochMilli = now.toEpochMilli(),
        )
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(
                alarms = listOf(localAlarm),
                tombstones = emptyList(),
                outbox = listOf(outbox),
                recordStates = listOf(acknowledgedState(alarm(1, "Shared base"))),
            ),
        )
        val cloud = FakeCloud(snapshot(record(remoteAlarm, baseRevision = null)))
        val state = FakeStateStore(ACCOUNT_ID)

        val result = executor(cloud, local, state).execute()

        assertEquals(AutomaticSyncResult.Applied(1, 0, 0), result)
        assertEquals(listOf("local-command"), cloud.atomicWrites.single().map { it.commandId })
        assertEquals(1, local.appliedPlans.single().uploads.size)
        assertTrue(state.conflicts.isEmpty())
    }

    @Test
    fun `verified cloud successor downloads without changing ringing ownership`() = runTest {
        val localAlarm = alarm(revision = 1, label = "Old phone copy")
        val remoteAlarm = alarm(revision = 2, label = "Changed elsewhere")
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(listOf(localAlarm), emptyList(), emptyList()),
        )
        val cloud = FakeCloud(snapshot(record(remoteAlarm, baseRevision = 1)))
        val state = FakeStateStore(ACCOUNT_ID, ringEnabled = false)

        val result = executor(cloud, local, state).execute()

        assertEquals(AutomaticSyncResult.Applied(0, 1, 0), result)
        assertTrue(cloud.atomicWrites.single().isEmpty())
        assertEquals(false, local.appliedRingChoices.single())
    }

    @Test
    fun `unchanged acknowledged alarm downloads after skipping cloud revisions`() = runTest {
        val localAlarm = alarm(revision = 2, label = "Vacuuming")
        val remoteAlarm = alarm(revision = 4, label = "Vacuuming rotation updated")
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(
                alarms = listOf(localAlarm),
                tombstones = emptyList(),
                outbox = emptyList(),
                recordStates = listOf(acknowledgedState(localAlarm)),
            ),
        )
        val cloud = FakeCloud(snapshot(record(remoteAlarm, baseRevision = 3)))
        val state = FakeStateStore(ACCOUNT_ID, ringEnabled = false)

        val result = executor(cloud, local, state).execute()

        assertEquals(AutomaticSyncResult.Applied(0, 1, 0), result)
        assertTrue(state.conflicts.isEmpty())
        assertEquals(listOf("alarm-id"), local.appliedPlans.single().localActions.map {
            it.cloudRecord.recordId
        })
        assertEquals(false, local.appliedRingChoices.single())
    }

    @Test
    fun `legacy optional field difference clears false conflict without changing alarm`() = runTest {
        val localAlarm = alarm(revision = 2, label = "Untouched alarm")
        val current = AlarmSyncPayloadCodec.encode(localAlarm)
        val legacyPayload = current.value.replace("\"googleTaskLink\":null,", "").also {
            check(it != current.value)
        }
        val legacyRecord = record(localAlarm, baseRevision = 1).copy(
            payload = legacyPayload,
            payloadHash = AlarmSyncPayloadCodec.sha256(legacyPayload),
        )
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(
                alarms = listOf(localAlarm),
                tombstones = emptyList(),
                outbox = emptyList(),
                recordStates = listOf(acknowledgedState(localAlarm)),
            ),
        )
        val cloud = FakeCloud(snapshot(legacyRecord))
        val state = FakeStateStore(ACCOUNT_ID)

        val result = executor(cloud, local, state).execute()

        assertEquals(AutomaticSyncResult.Applied(0, 0, 0), result)
        assertTrue(state.conflicts.isEmpty())
        assertTrue(cloud.atomicWrites.single().isEmpty())
        assertEquals(1, local.appliedPlans.single().localActions.size)
        assertTrue(local.appliedPlans.single().uploads.isEmpty())
    }

    @Test
    fun `legacy schema normalizes an entire account without manual conflict choices`() = runTest {
        val alarms = (1..53).map { index ->
            alarm(
                revision = if (index % 2 == 0) 2 else 1,
                label = "Untouched alarm $index",
                id = "alarm-$index",
            )
        }
        val legacyRecords = alarms.map { currentAlarm ->
            val current = AlarmSyncPayloadCodec.encode(currentAlarm)
            val legacyPayload = current.value.replace("\"googleTaskLink\":null,", "").also {
                check(it != current.value)
            }
            record(currentAlarm, baseRevision = currentAlarm.revision.takeIf { it > 1 }?.minus(1))
                .copy(
                    payload = legacyPayload,
                    payloadHash = AlarmSyncPayloadCodec.sha256(legacyPayload),
                )
        }
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(
                alarms = alarms,
                tombstones = emptyList(),
                outbox = emptyList(),
                recordStates = alarms.map(::acknowledgedState),
            ),
        )
        val cloud = FakeCloud(snapshot(*legacyRecords.toTypedArray()))
        val state = FakeStateStore(ACCOUNT_ID)

        val result = executor(cloud, local, state).execute()

        assertEquals(AutomaticSyncResult.Applied(0, 0, 0), result)
        assertTrue(state.conflicts.isEmpty())
        assertEquals(53, local.appliedPlans.single().localActions.size)
        assertTrue(local.appliedPlans.single().uploads.isEmpty())
    }

    @Test
    fun `independent edits preserve both copies and block every write`() = runTest {
        val localAlarm = alarm(revision = 2, label = "Phone edit")
        val remoteAlarm = alarm(revision = 3, label = "Other edit")
        val outbox = SyncChangeFactory.alarmUpsert(
            alarmId = localAlarm.id,
            localRevision = 2,
            baseCloudRevision = 1,
            deviceId = DEVICE_ID,
            commandId = "phone-command",
            createdAtEpochMilli = now.toEpochMilli(),
        )
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(
                alarms = listOf(localAlarm),
                tombstones = emptyList(),
                outbox = listOf(outbox),
                recordStates = listOf(acknowledgedState(alarm(1, "Shared base"))),
            ),
        )
        val cloud = FakeCloud(snapshot(record(remoteAlarm, baseRevision = 1)))
        val state = FakeStateStore(ACCOUNT_ID)

        val result = executor(cloud, local, state).execute()

        assertEquals(AutomaticSyncResult.Blocked(conflictCount = 1, invalidCount = 0), result)
        assertTrue(cloud.atomicWrites.isEmpty())
        assertTrue(local.appliedPlans.isEmpty())
        assertEquals("Phone edit", decodeLabel(state.conflicts.single().localPayload))
        assertEquals("Other edit", decodeLabel(state.conflicts.single().remotePayload))
    }

    @Test
    fun `conflict is isolated while unrelated remote alarm downloads`() = runTest {
        val localConflict = alarm(revision = 2, label = "Phone edit", id = "conflict")
        val remoteConflict = alarm(revision = 3, label = "Other edit", id = "conflict")
        val remoteNew = alarm(revision = 1, label = "New cloud alarm", id = "new-alarm")
        val outbox = SyncChangeFactory.alarmUpsert(
            alarmId = localConflict.id,
            localRevision = 2,
            baseCloudRevision = 1,
            deviceId = DEVICE_ID,
            commandId = "phone-command",
            createdAtEpochMilli = now.toEpochMilli(),
        )
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(listOf(localConflict), emptyList(), listOf(outbox)),
        )
        val cloud = FakeCloud(
            snapshot(
                record(remoteConflict, baseRevision = 1),
                record(remoteNew, baseRevision = null),
            ),
        )
        val state = FakeStateStore(ACCOUNT_ID)

        val result = executor(cloud, local, state).execute()

        assertEquals(
            AutomaticSyncResult.Blocked(
                conflictCount = 1,
                invalidCount = 0,
                downloadedAlarmCount = 1,
            ),
            result,
        )
        assertEquals(listOf("new-alarm"), local.appliedPlans.single().localActions.map {
            it.cloudRecord.recordId
        })
        assertEquals("conflict", state.conflicts.single().recordId)
    }

    @Test
    fun `malformed cloud record blocks the complete pass`() = runTest {
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(listOf(alarm(1, "Phone")), emptyList(), emptyList()),
        )
        val cloud = FakeCloud(
            CloudAlarmSnapshot(
                records = emptyList(),
                rejectedRecords = listOf(
                    RejectedCloudAlarmRecord(
                        recordId = "broken",
                        reason = CloudAlarmRejectionReason.MALFORMED_OR_UNSUPPORTED,
                    ),
                ),
                readFromServerAt = now,
            ),
        )
        val state = FakeStateStore(ACCOUNT_ID)

        val result = executor(cloud, local, state).execute()

        assertEquals(AutomaticSyncResult.Blocked(conflictCount = 0, invalidCount = 1), result)
        assertTrue(cloud.atomicWrites.isEmpty())
        assertTrue(local.appliedPlans.isEmpty())
    }

    @Test
    fun `empty account completes as a clean no-op`() = runTest {
        val local = FakeLocalStore(FirstSyncLocalSnapshot(emptyList(), emptyList(), emptyList()))
        val cloud = FakeCloud(snapshot())
        val state = FakeStateStore(ACCOUNT_ID)

        val result = executor(cloud, local, state).execute()

        assertEquals(AutomaticSyncResult.Applied(0, 0, 0), result)
        assertTrue(cloud.atomicWrites.isEmpty())
        assertTrue(local.appliedPlans.isEmpty())
    }

    @Test
    fun `different signed in account cannot read or write alarm cloud`() = runTest {
        val local = FakeLocalStore(
            FirstSyncLocalSnapshot(listOf(alarm(1, "Phone")), emptyList(), emptyList()),
        )
        val cloud = FakeCloud(snapshot())
        val state = FakeStateStore("another-account")

        assertEquals(AutomaticSyncResult.NotActivated, executor(cloud, local, state).execute())
        assertEquals(0, cloud.fetchCount)
        assertTrue(local.appliedPlans.isEmpty())
    }

    private fun executor(
        cloud: AlarmCloudGateway,
        local: FirstSyncLocalStore,
        state: AutomaticSyncStateStore,
    ) = AutomaticSyncExecutor(
        alarmCloud = cloud,
        localStore = local,
        stateStore = state,
        accountId = ACCOUNT_ID,
        deviceId = DEVICE_ID,
        clock = fixedClock,
        gate = object : AutomaticSyncGate {
            override suspend fun withLock(
                block: suspend () -> AutomaticSyncResult,
            ): AutomaticSyncResult = block()
        },
    )

    private fun alarm(
        revision: Long,
        label: String,
        id: String = "alarm-id",
    ) = AlarmDefinition(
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

    private fun record(alarm: AlarmDefinition, baseRevision: Long?): CloudAlarmRecord {
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        return CloudAlarmRecord(
            recordId = alarm.id,
            revision = alarm.revision,
            baseRevision = baseRevision,
            deleted = false,
            payload = encoded.value,
            payloadHash = encoded.sha256,
            commandId = if (alarm.revision == 1L) "initial-command" else "remote-command",
            deviceId = if (alarm.revision == 1L) DEVICE_ID else "other-device",
            clientUpdatedAt = alarm.updatedAt,
            serverUpdatedAt = now,
        )
    }

    private fun acknowledgedState(alarm: AlarmDefinition): SyncRecordStateEntity {
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        return SyncRecordStateEntity(
            recordType = "ALARM",
            recordId = alarm.id,
            cloudRevision = alarm.revision,
            cloudFingerprint = encoded.sha256,
            lastCommandId = "acknowledged-command",
            acknowledgedAtEpochMilli = now.toEpochMilli(),
        )
    }

    private fun snapshot(vararg records: CloudAlarmRecord) =
        CloudAlarmSnapshot(records.toList(), now)

    private fun decodeLabel(payload: String?): String {
        val value = requireNotNull(payload)
        val hash = AlarmSyncPayloadCodec.sha256(value)
        return AlarmSyncPayloadCodec.decode(
            CloudAlarmRecord(
                recordId = "alarm-id",
                revision = if (value.contains("Phone edit")) 2 else 3,
                baseRevision = 1,
                deleted = false,
                payload = value,
                payloadHash = hash,
                commandId = "decode-command",
                deviceId = DEVICE_ID,
                clientUpdatedAt = now,
                serverUpdatedAt = now,
            ),
        ).label
    }

    private class FakeCloud(
        private val current: CloudAlarmSnapshot,
    ) : AlarmCloudGateway {
        var fetchCount = 0
        val atomicWrites = mutableListOf<List<CloudAlarmRecord>>()

        override suspend fun fetchServerSnapshot(): CloudAlarmSnapshot {
            fetchCount += 1
            return current
        }

        override suspend fun write(record: CloudAlarmRecord) = Unit

        override suspend fun writeAllAtomically(records: List<CloudAlarmRecord>) {
            atomicWrites += records
        }
    }

    private class FakeLocalStore(
        private val current: FirstSyncLocalSnapshot,
    ) : FirstSyncLocalStore {
        val appliedPlans = mutableListOf<FirstSyncApplyPlan>()
        val appliedRingChoices = mutableListOf<Boolean>()

        override suspend fun bindInstallation(deviceId: String): Boolean = false

        override suspend fun snapshot(): FirstSyncLocalSnapshot = current

        override suspend fun apply(
            plan: FirstSyncApplyPlan,
            ringEnabledOnThisDevice: Boolean,
        ): FirstSyncLocalApplyResult {
            appliedPlans += plan
            appliedRingChoices += ringEnabledOnThisDevice
            return FirstSyncLocalApplyResult(
                downloadedAlarmCount = plan.alarmDownloadCount,
                downloadedDeletionCount = plan.deletionDownloadCount,
                acknowledgedUploadCount = plan.uploads.size,
                ringEnabledOnThisDevice = ringEnabledOnThisDevice,
            )
        }

        override suspend fun setRingEnabledOnThisDevice(enabled: Boolean) = Unit
    }

    private class FakeStateStore(
        private val accountId: String?,
        private val ringEnabled: Boolean = true,
    ) : AutomaticSyncStateStore {
        var conflicts: List<SyncConflictEntity> = emptyList()

        override suspend fun activatedAccountId(): String? = accountId

        override suspend fun ringEnabledOnThisDevice(): Boolean = ringEnabled

        override suspend fun replacePendingConflicts(conflicts: List<SyncConflictEntity>) {
            this.conflicts = conflicts
        }
    }

    private fun runTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }

    private companion object {
        const val ACCOUNT_ID = "firebase-user"
        const val DEVICE_ID = "phone-device"
    }
}
