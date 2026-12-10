package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SyncChangeFactoryTest {
    @Test
    fun `delete preserves the last cloud base and creates a distinct tombstone operation`() {
        val change = SyncChangeFactory.alarmDelete(
            alarmId = "alarm-id",
            localRevision = 8,
            baseCloudRevision = 7,
            deviceId = "device-id",
            commandId = "command-id",
            createdAtEpochMilli = 1234,
        )

        assertEquals(SyncRecordType.ALARM.name, change.recordType)
        assertEquals(SyncOperation.DELETE.name, change.operation)
        assertEquals(7L, change.baseCloudRevision)
        assertEquals(8L, change.localRevision)
        assertEquals("device-id", change.deviceId)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `invalid local revision is rejected before it reaches the outbox`() {
        SyncChangeFactory.alarmUpsert(
            alarmId = "alarm-id",
            localRevision = 0,
            baseCloudRevision = null,
            deviceId = "device-id",
            commandId = "command-id",
            createdAtEpochMilli = 1234,
        )
    }
}
