package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearCommandSenderTest {
    @Test
    fun `live phone alarm with durable identity completes on watch immediately`() {
        assertTrue(
            WearCommandSender.shouldCompleteLocallyBeforeDelivery(
                ringingState(),
            ),
        )
    }

    @Test
    fun `offline alarm completes on watch immediately`() {
        assertTrue(
            WearCommandSender.shouldCompleteLocallyBeforeDelivery(
                ringingState(
                    alarmId = "",
                    scheduledAtEpochMilli = 0L,
                    offlineBackup = true,
                ),
            ),
        )
    }

    @Test
    fun `legacy live state without durable identity waits for message delivery`() {
        assertFalse(
            WearCommandSender.shouldCompleteLocallyBeforeDelivery(
                ringingState(alarmId = "", scheduledAtEpochMilli = 0L),
            ),
        )
    }

    private fun ringingState(
        alarmId: String = "alarm-1",
        scheduledAtEpochMilli: Long = 1_000L,
        offlineBackup: Boolean = false,
    ) = WearRingingState(
        occurrenceId = "occurrence-1",
        backupId = "backup-1",
        alarmId = alarmId,
        alarmRevision = 1L,
        scheduledAtEpochMilli = scheduledAtEpochMilli,
        expectedUpdatedAtEpochMilli = 900L,
        effectiveAtEpochMilli = 1_000L,
        title = "Test alarm",
        snoozeChoicesMinutes = listOf(5, 10, 20),
        offlineBackup = offlineBackup,
        changedAtEpochMilli = 950L,
    )
}
