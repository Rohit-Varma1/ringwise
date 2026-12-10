package com.rohitvarma.ringwise.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RingingSpeechQuietGateTest {
    @Test fun speechKeepsExtendingTheQuietUntilItStops() {
        val gate = RingingSpeechQuietGate()
        assertEquals(1_500L, gate.request("a", "a", 0))
        assertEquals(2_000L, gate.request("a", "a", 500))
        assertEquals(2_500L, gate.request("a", "a", 1_000))
    }

    @Test fun aQuickSecondAttemptIsQuietedAtOnce() {
        val gate = RingingSpeechQuietGate()
        gate.request("a", "a", 8_550)
        gate.request("a", "a", 9_050)
        // The 15:39 ring: the retry began 1.3 s after the first phrase's quiet ended.
        assertEquals(12_810L, gate.request("a", "a", 11_310))
    }

    @Test fun ambientSpeechCannotKeepTheAlarmQuietPastTheBudget() {
        val gate = RingingSpeechQuietGate()
        var now = 0L
        var lastGrant: Long? = null
        while (now < 60_000L) {
            val granted = gate.request("a", "a", now) ?: break
            lastGrant = granted
            now += 500
        }
        assertEquals(12_000L, lastGrant)
        assertNull(gate.request("a", "a", now))
        // Budget returns as old quiet ages out of the rolling minute.
        assertEquals(62_500L, gate.request("a", "a", 61_000))
    }

    @Test fun staleOrDifferentAlarmsCannotQuiet() {
        val gate = RingingSpeechQuietGate()
        assertNull(gate.request(null, "a", 0))
        assertNull(gate.request("b", "a", 0))
        assertEquals(1_500L, gate.request("b", "b", 0))
    }

    @Test fun speechInsideATalkNowPauseNeverShortensIt() {
        val gate = RingingSpeechQuietGate()
        assertEquals(4_000L, gate.request("a", "a", 0, RingingQuietReason.TALK_NOW.leaseMillis))
        assertEquals(4_000L, gate.request("a", "a", 1_000))
        assertEquals(4_000L, gate.request("a", "a", 2_500))
        // Speech still running near the end carries the quiet past it.
        assertEquals(5_000L, gate.request("a", "a", 3_500))
    }

    @Test fun cueAndRetryCueFitTheBudgetWithSpeechBetweenThem() {
        val gate = RingingSpeechQuietGate()
        assertEquals(4_000L, gate.request("a", "a", 0, 4_000))
        // A false start just as the cue ends, renewed for a second.
        for (now in 4_000L..5_000L step 500) gate.request("a", "a", now)
        assertEquals(10_000L, gate.request("a", "a", 6_000, 4_000))
        // 10 s of quiet used: another long cue would pass the 12 s budget, speech still fits.
        assertNull(gate.request("a", "a", 11_000, 4_000))
        assertEquals(12_500L, gate.request("a", "a", 11_000))
    }

    @Test fun reportsWhenTheCurrentQuietEnds() {
        val gate = RingingSpeechQuietGate()
        assertNull(gate.quietUntil(0))
        gate.request("a", "a", 0, 4_000)
        assertEquals(4_000L, gate.quietUntil(3_999))
        assertNull(gate.quietUntil(4_000))
    }

    @Test fun aNewAlarmStartsWithAFullBudget() {
        val gate = RingingSpeechQuietGate()
        var now = 0L
        while (gate.request("a", "a", now) != null) now += 500
        assertEquals(now + 1_500L, gate.request("b", "b", now))
    }
}
