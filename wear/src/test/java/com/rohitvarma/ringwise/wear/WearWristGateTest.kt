package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearWristGateTest {
    @Test
    fun wornWatchRingsAsBefore() {
        assertEquals(WristRingDecision.RING, decide(onWrist = true))
    }

    @Test
    fun watchOffTheWristIsHeldSilent() {
        assertEquals(WristRingDecision.HOLD, decide(onWrist = false))
    }

    @Test
    fun chargerHoldsEvenBeforeTheSensorAnswers() {
        assertEquals(WristRingDecision.HOLD, decide(onWrist = null, onCharger = true))
        assertEquals(WristRingDecision.HOLD, decide(onWrist = true, onCharger = true))
    }

    @Test
    fun unansweredSensorWaitsInsteadOfRinging() {
        assertEquals(WristRingDecision.WAIT, decide(onWrist = null))
    }

    @Test
    fun settingOffRingsWhateverTheSensorSays() {
        assertEquals(WristRingDecision.RING, decide(enabled = false, onWrist = false))
        assertEquals(WristRingDecision.RING, decide(enabled = false, onWrist = null, onCharger = true))
    }

    @Test
    fun watchWithoutTheSensorRingsAsBefore() {
        assertEquals(WristRingDecision.RING, decide(sensorAvailable = false, onWrist = null))
    }

    @Test
    fun heldBackupRingsWhenWornWithinHalfAnHour() {
        val due = 1_000_000L
        val backup = state(offlineBackup = true, effectiveAt = due)

        assertFalse(heldBackupTooLate(backup, due + 29 * 60_000L))
        assertFalse(heldBackupTooLate(backup, due + WearWristGate.HELD_BACKUP_LIMIT_MILLIS))
        assertTrue(heldBackupTooLate(backup, due + WearWristGate.HELD_BACKUP_LIMIT_MILLIS + 1))
    }

    @Test
    fun phoneRingHasNoLateLimit() {
        val due = 1_000_000L
        val live = state(offlineBackup = false, effectiveAt = due)

        assertFalse(heldBackupTooLate(live, due + 3 * 60 * 60_000L))
    }

    private fun decide(
        enabled: Boolean = true,
        sensorAvailable: Boolean = true,
        onCharger: Boolean = false,
        onWrist: Boolean?,
    ) = wristRingDecision(enabled, sensorAvailable, onCharger, onWrist)

    private fun state(offlineBackup: Boolean, effectiveAt: Long) = WearRingingState(
        occurrenceId = "occurrence",
        expectedUpdatedAtEpochMilli = 10,
        effectiveAtEpochMilli = effectiveAt,
        title = "Alarm",
        snoozeChoicesMinutes = listOf(10),
        offlineBackup = offlineBackup,
        changedAtEpochMilli = 30,
    )
}
