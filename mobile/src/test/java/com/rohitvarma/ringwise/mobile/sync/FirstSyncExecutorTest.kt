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
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstSyncExecutorTest {
    private val now = Instant.parse("2026-08-10T12:00:00Z")
    private val phoneAlarm = AlarmDefinition(
        id = "phone-alarm",
        label = "Phone alarm",
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = LocalDate.of(2026, 8, 10),
            rule = RecurrenceRule.Daily(LocalTime.of(8, 0)),
        ),
        revision = 1,
        createdAt = now.minusSeconds(60),
        updatedAt = now,
    )

    @Test
    fun `ring opt-in happens only after view-only local apply`() = kotlinx.coroutines.runBlocking {
        val events = mutableListOf<String>()
        val local = FakeLocalStore(phoneAlarm, events)
        val cloud = FakeAlarmCloud(events)
        val device = FakeDeviceCloud(events)
        val reviewed = review(phoneAlarm, cloud.snapshot)

        val result = executor(cloud, device, local).execute(reviewed, ringOnThisDevice = true)

        assertEquals(
            listOf(
                "bind",
                "register-view-only",
                "local-snapshot",
                "cloud-fetch",
                "cloud-batch",
                "local-apply-false",
                "cloud-ring-true",
                "local-ring-true",
            ),
            events,
        )
        assertTrue(result.device.ringEnabled)
        assertTrue(result.local.ringEnabledOnThisDevice)
    }

    @Test
    fun `view-only choice never enables local or cloud ringing`() = kotlinx.coroutines.runBlocking {
        val events = mutableListOf<String>()
        val local = FakeLocalStore(phoneAlarm, events)
        val cloud = FakeAlarmCloud(events)
        val device = FakeDeviceCloud(events)

        val result = executor(cloud, device, local).execute(
            review(phoneAlarm, cloud.snapshot),
            ringOnThisDevice = false,
        )

        assertFalse(result.device.ringEnabled)
        assertFalse(result.local.ringEnabledOnThisDevice)
        assertFalse(events.contains("local-ring-true"))
        assertFalse(events.contains("cloud-ring-true"))
    }

    @Test
    fun `transport master switch blocks execution before any mutation`() {
        val events = mutableListOf<String>()
        val local = FakeLocalStore(phoneAlarm, events)
        val cloud = FakeAlarmCloud(events)
        val device = FakeDeviceCloud(events)

        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking {
                FirstSyncExecutor(
                    alarmCloud = cloud,
                    deviceCloud = device,
                    localStore = local,
                    deviceId = "phone-device",
                    deviceName = "Pixel test",
                    transportEnabled = false,
                ).execute(review(phoneAlarm, cloud.snapshot), ringOnThisDevice = true)
            }
        }
        assertTrue(events.isEmpty())
    }

    private fun executor(
        cloud: AlarmCloudGateway,
        device: DeviceCloudGateway,
        local: FirstSyncLocalStore,
    ) = FirstSyncExecutor(
        alarmCloud = cloud,
        deviceCloud = device,
        localStore = local,
        deviceId = "phone-device",
        deviceName = "Pixel test",
        transportEnabled = true,
    )

    private fun review(
        alarm: AlarmDefinition,
        cloud: CloudAlarmSnapshot,
    ): PreparedFirstSync = FirstSyncPreparation.prepare(
        localRecords = LocalSyncSnapshotBuilder.build(listOf(alarm), emptyList(), emptyList()),
        cloudSnapshot = cloud,
    )

    private class FakeLocalStore(
        private val alarm: AlarmDefinition,
        private val events: MutableList<String>,
    ) : FirstSyncLocalStore {
        private var ringEnabled = true

        override suspend fun bindInstallation(deviceId: String): Boolean {
            events += "bind"
            return false
        }

        override suspend fun snapshot(): FirstSyncLocalSnapshot {
            events += "local-snapshot"
            return FirstSyncLocalSnapshot(listOf(alarm), emptyList(), emptyList())
        }

        override suspend fun apply(
            plan: FirstSyncApplyPlan,
            ringEnabledOnThisDevice: Boolean,
        ): FirstSyncLocalApplyResult {
            events += "local-apply-$ringEnabledOnThisDevice"
            ringEnabled = ringEnabledOnThisDevice
            return FirstSyncLocalApplyResult(
                downloadedAlarmCount = plan.alarmDownloadCount,
                downloadedDeletionCount = plan.deletionDownloadCount,
                acknowledgedUploadCount = plan.uploads.size,
                ringEnabledOnThisDevice = ringEnabled,
            )
        }

        override suspend fun setRingEnabledOnThisDevice(enabled: Boolean) {
            events += "local-ring-$enabled"
            ringEnabled = enabled
        }
    }

    private class FakeAlarmCloud(
        private val events: MutableList<String>,
    ) : AlarmCloudGateway {
        val snapshot = CloudAlarmSnapshot(emptyList(), Instant.parse("2026-08-10T12:00:00Z"))

        override suspend fun fetchServerSnapshot(): CloudAlarmSnapshot {
            events += "cloud-fetch"
            return snapshot
        }

        override suspend fun write(record: CloudAlarmRecord) = Unit

        override suspend fun writeAllAtomically(records: List<CloudAlarmRecord>) {
            events += "cloud-batch"
        }
    }

    private class FakeDeviceCloud(
        private val events: MutableList<String>,
    ) : DeviceCloudGateway {
        private var device = record(ringEnabled = false)

        override suspend fun registerViewOnly(name: String): CloudDeviceRecord {
            events += "register-view-only"
            return device
        }

        override suspend fun fetchCurrentFromServer(): CloudDeviceRecord = device

        override suspend fun setRingEnabledAfterConfirmation(enabled: Boolean): CloudDeviceRecord {
            events += "cloud-ring-$enabled"
            device = device.copy(ringEnabled = enabled)
            return device
        }

        private companion object {
            fun record(ringEnabled: Boolean) = CloudDeviceRecord(
                deviceId = "phone-device",
                name = "Pixel test",
                ringEnabled = ringEnabled,
                active = true,
                createdAt = Instant.parse("2026-08-10T12:00:00Z"),
                lastSeenAt = Instant.parse("2026-08-10T12:00:00Z"),
            )
        }
    }
}
