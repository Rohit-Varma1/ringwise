package com.rohitvarma.ringwise.wear

import android.content.Intent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearGeminiHandoffTest {
    private val request = WearVoiceTranscriptRequest(requestId = "r", transcript = "wake me at 7")

    @Test fun secondHoldWhileListeningOpensGemini() {
        assertTrue(handOff(status = WearVoiceAlarmStatus.Starting()))
        assertTrue(handOff(status = WearVoiceAlarmStatus.Listening()))
        // Listening for the answer to the phone's follow-up question.
        assertTrue(handOff(status = WearVoiceAlarmStatus.Listening(question = "How many times?")))
    }

    @Test fun holdAfterListeningEndsStartsRingwiseAgain() {
        assertFalse(handOff(status = null))
        assertFalse(handOff(status = WearVoiceAlarmStatus.SendingTranscript(request)))
        assertFalse(handOff(status = WearVoiceAlarmStatus.Asked(request, "How many times?")))
        assertFalse(handOff(status = WearVoiceAlarmStatus.Saved("r", "Alarm set")))
        assertFalse(handOff(status = WearVoiceAlarmStatus.Failed("r", "I did not hear an alarm request")))
    }

    @Test fun neverWhileRingingHiddenOrFromOtherLaunches() {
        assertFalse(handOff(ringing = true))
        assertFalse(handOff(visible = false))
        assertFalse(handOff(action = Intent.ACTION_MAIN))
        assertFalse(handOff(action = null))
    }

    @Test fun theSameHoldArrivingTwiceDoesNotSkipRingwise() {
        // One hold reached Ringwise as two assist requests ~0.2-0.6 s apart on the Pixel Watch 3.
        assertFalse(handOff(sinceRequested = 0))
        assertFalse(handOff(sinceRequested = 600))
        assertFalse(handOff(sinceRequested = 999))
        assertTrue(handOff(sinceRequested = 1_000))
    }

    @Test fun holdsJustAfterTheHandOffAreIgnoredThenRingwiseWorksAgain() {
        assertFalse(WearGeminiHandoff.isHandOffEcho(nowElapsed = 5_000, lastHandOffElapsed = 0))
        assertTrue(WearGeminiHandoff.isHandOffEcho(nowElapsed = 5_000, lastHandOffElapsed = 5_000))
        // The duplicate reached Ringwise 2 s late once while its screen redrew.
        assertTrue(WearGeminiHandoff.isHandOffEcho(nowElapsed = 7_100, lastHandOffElapsed = 5_000))
        assertTrue(WearGeminiHandoff.isHandOffEcho(nowElapsed = 8_999, lastHandOffElapsed = 5_000))
        assertFalse(WearGeminiHandoff.isHandOffEcho(nowElapsed = 9_000, lastHandOffElapsed = 5_000))
        assertFalse(WearGeminiHandoff.isHandOffEcho(nowElapsed = 4_000, lastHandOffElapsed = 5_000))
    }

    @Test fun crownTurnEitherWayOpensGeminiButABrushDoesNot() {
        assertTrue(WearGeminiHandoff.crownTurnHandsOff(40f))
        assertTrue(WearGeminiHandoff.crownTurnHandsOff(-40f))
        assertTrue(WearGeminiHandoff.crownTurnHandsOff(300f))
        assertFalse(WearGeminiHandoff.crownTurnHandsOff(0f))
        assertFalse(WearGeminiHandoff.crownTurnHandsOff(39f))
        assertFalse(WearGeminiHandoff.crownTurnHandsOff(-39f))
    }

    private fun handOff(
        action: String? = Intent.ACTION_ASSIST,
        status: WearVoiceAlarmStatus? = WearVoiceAlarmStatus.Listening(),
        visible: Boolean = true,
        ringing: Boolean = false,
        sinceRequested: Long = 3_000,
    ) = WearGeminiHandoff.shouldHandOff(action, status, visible, ringing, sinceRequested)
}
