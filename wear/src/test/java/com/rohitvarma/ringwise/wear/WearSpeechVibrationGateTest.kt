package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WearSpeechVibrationGateTest {
    @Test fun staleSpeechCannotQuietAnInactiveOrDifferentAlarm() {
        val gate = WearSpeechVibrationGate()
        gate.start("new", 0)
        assertNull(gate.request(null, "old", 100))
        assertNull(gate.request("new", "old", 100))
        assertEquals(1_600L, gate.request("new", "new", 100))
    }

    @Test fun vibrationStaysPausedWhileSpeechContinues() {
        val gate = WearSpeechVibrationGate()
        gate.start("a", 0)
        assertEquals(1_500L, gate.request("a", "a", 0))
        assertEquals(3_500L, gate.request("a", "a", 2_000))
    }

    @Test fun refreshesReissueTheWaveformButKeepAnActiveSpeechPause() {
        val gate = WearSpeechVibrationGate()
        assertEquals(0L, gate.start("a", 0))
        assertEquals(4_000L, gate.request("a", "a", 0, 4_000))
        // Phone state refreshes and screen effects call start again mid-pause.
        assertEquals(3_000L, gate.start("a", 1_000))
        assertEquals(4_000L, gate.request("a", "a", 1_000))
        // Once the pause is over, a refresh re-issues the normal waveform (recovering a dropped one).
        assertEquals(0L, gate.start("a", 4_000))
        assertEquals(0L, gate.start("b", 4_100))
    }

    @Test fun switchingAlarmsMidPauseDoesNotInheritThePreviousPause() {
        val gate = WearSpeechVibrationGate()
        gate.start("a", 0)
        assertEquals(4_000L, gate.request("a", "a", 0, 4_000))
        // Alarm B replaces A at 1 s with no stop() in between, then refreshes.
        assertEquals(0L, gate.start("b", 1_000))
        assertEquals(0L, gate.start("b", 1_100))
        // B also starts with its own full budget.
        assertEquals(5_100L, gate.request("b", "b", 1_100, 4_000))
    }

    @Test fun aRingThatIsNotVibratingCannotBeRestartedBySpeech() {
        val gate = WearSpeechVibrationGate()
        // Nothing started yet, or the snooze list stopped the buzz.
        assertNull(gate.request("a", "a", 0))
        gate.start("a", 0)
        gate.reset()
        assertNull(gate.request("a", "a", 100))
    }

    @Test fun stoppingAllowsALaterReringOfTheSameOccurrence() {
        val gate = WearSpeechVibrationGate()
        gate.start("a", 0)
        gate.request("a", "a", 0)
        gate.reset()
        assertNull(gate.request(null, "a", 100))
        assertEquals(0L, gate.start("a", 200))
        assertEquals(1_700L, gate.request("a", "a", 200))
    }
}
