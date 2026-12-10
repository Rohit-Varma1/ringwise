package com.rohitvarma.ringwise.wear

import com.rohitvarma.ringwise.core.RingingVoiceCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EarlyVoiceHandoffTest {
    private class FakeSession : WatchVoiceSession {
        val stops = mutableListOf<String>()
        override fun start(reason: String) = Unit
        override fun stop(reason: String) { stops += reason }
    }

    @Test fun commandsBeforeAdoptionAreRefusedAndStatusIsReplayedOnAdoption() {
        val handoff = EarlyVoiceHandoff()
        lateinit var sink: EarlyVoiceHandoff.Sink
        val session = handoff.begin("a") { sink = it; FakeSession() }
        sink.status("Listening · snooze / dismiss")
        assertFalse(sink.command(RingingVoiceCommand.Dismiss))

        val seen = mutableListOf<String?>()
        val delivered = mutableListOf<RingingVoiceCommand>()
        val adopted = handoff.adopt("a", { seen += it }) { delivered += it; true }
        assertSame(session, adopted)
        assertEquals(listOf<String?>("Listening · snooze / dismiss"), seen)
        assertTrue(sink.command(RingingVoiceCommand.Dismiss))
        assertEquals(listOf<RingingVoiceCommand>(RingingVoiceCommand.Dismiss), delivered)
        assertFalse(handoff.waiting)
    }

    @Test fun aDifferentRingCannotAdoptAndANewRingReplacesTheOldSession() {
        val handoff = EarlyVoiceHandoff()
        val first = FakeSession()
        handoff.begin("a") { first }
        assertNull(handoff.adopt("b", {}) { true })
        handoff.begin("b") { FakeSession() }
        assertEquals(1, first.stops.size)
        assertNull(handoff.adopt("a", {}) { true })
    }

    @Test fun abandonedSessionsStopAndCannotBeAdopted() {
        val handoff = EarlyVoiceHandoff()
        val session = FakeSession()
        handoff.begin("a") { session }
        handoff.abandon("not adopted")
        assertEquals(listOf("not adopted"), session.stops)
        assertNull(handoff.adopt("a", {}) { true })
    }
}
