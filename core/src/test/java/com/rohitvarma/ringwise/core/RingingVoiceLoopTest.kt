package com.rohitvarma.ringwise.core

import org.junit.Assert.*
import org.junit.Test

class RingingVoiceLoopTest {
    @Test fun silenceAutomaticallyRearmsAndLaterSnoozeIsAcceptedOnce() {
        val f = Fixture()
        f.start()
        f.latest.listener.ready()
        val first = f.latest
        first.listener.error(VoiceFailure.NO_SPEECH)
        assertTrue(first.closed)
        f.clock.advance(149)
        assertEquals(1, f.engines.size)
        f.clock.advance(1)
        val second = f.latest
        assertNotSame(first, second)
        second.listener.result("snooze for ten minutes", 0.95f)
        second.listener.result("dismiss", 0.95f)
        f.clock.advance(60_000)
        assertEquals(listOf(RingingVoiceCommand.Snooze(10)), f.commands)
        assertEquals(2, f.engines.size)
        assertTrue(second.closed)
    }

    @Test fun pausedScreenClosesMicrophoneAndRejectsLateResultsAndRetries() {
        val f = Fixture()
        f.start()
        val old = f.latest
        f.loop.stop()
        old.listener.result("dismiss", 1f)
        old.listener.error(VoiceFailure.NO_SPEECH)
        f.clock.advance(60_000)
        assertTrue(f.commands.isEmpty())
        assertTrue(old.closed)
        assertEquals(1, f.engines.size)
    }

    @Test fun resumedScreenDoesNotAcceptPreviousSessionsResult() {
        val f = Fixture()
        f.start()
        val old = f.latest
        f.loop.stop()
        f.start()
        old.listener.ready()
        old.listener.result("dismiss", 1f)
        assertTrue(f.commands.isEmpty())
        f.latest.listener.result("snooze", null)
        assertEquals(listOf(RingingVoiceCommand.Snooze()), f.commands)
    }

    @Test fun touchActionCanStopListeningDuringVoiceDeliveryWithoutLeavingRetry() {
        val f = Fixture()
        f.accept = { f.loop.stop(); true }
        f.start()
        f.latest.listener.result("dismiss", null)
        f.clock.advance(60_000)
        assertEquals(1, f.commands.size)
        assertEquals(1, f.engines.size)
    }

    @Test fun rejectedSnoozeKeepsListeningForDismiss() {
        val f = Fixture()
        f.accept = { it == RingingVoiceCommand.Dismiss }
        f.start()
        f.latest.listener.result("snooze", null)
        f.clock.advance(150)
        f.latest.listener.result("dismiss", null)
        assertEquals(2, f.commands.size)
        assertTrue(f.latest.closed)
    }

    @Test fun unrecognizedSpeechAndLowConfidenceNeverDispatch() {
        val f = Fixture()
        f.start()
        f.latest.listener.result("don't dismiss", 0.99f)
        f.clock.advance(150)
        f.latest.listener.result("dismiss", 0.3f)
        f.clock.advance(150)
        assertTrue(f.commands.isEmpty())
        assertEquals(3, f.engines.size)
    }

    @Test fun hungServiceIsClosedAndReplacedWithoutActingOnItsLateResult() {
        val f = Fixture()
        f.start()
        val hung = f.latest
        f.clock.advance(12_000)
        assertTrue(hung.closed)
        f.clock.advance(2_000)
        assertEquals(2, f.engines.size)
        hung.listener.result("dismiss", 1f)
        assertTrue(f.commands.isEmpty())
    }

    @Test fun networkFailureWaitsBeforeRetryAndStopCancelsThatRetry() {
        val f = Fixture()
        f.start()
        f.latest.listener.error(VoiceFailure.NETWORK)
        f.clock.advance(4_999)
        assertEquals(1, f.engines.size)
        f.loop.stop()
        f.clock.advance(60_000)
        assertEquals(1, f.engines.size)
    }

    @Test fun droppedServiceBindingRetriesQuicklyOnceThenBacksOff() {
        val f = Fixture()
        f.start()
        f.latest.listener.error(VoiceFailure.DISCONNECTED)
        assertEquals("Voice retrying · buttons still work", f.status)
        f.clock.advance(299)
        assertEquals(1, f.engines.size)
        f.clock.advance(1)
        assertEquals(2, f.engines.size)
        f.latest.listener.error(VoiceFailure.DISCONNECTED)
        f.clock.advance(3_999)
        assertEquals(2, f.engines.size)
        f.clock.advance(1)
        assertEquals(3, f.engines.size)
    }

    @Test fun speechResumingAfterEndReplacesTheResultDeadlineAndCanFinishOnce() {
        val f = Fixture()
        f.start()
        val speaking = f.latest
        speaking.listener.ready()
        speaking.listener.speechBegan()
        speaking.listener.speechEnded()
        f.clock.advance(300)
        speaking.listener.speechBegan()
        assertEquals("Listening · snooze / dismiss", f.status)
        f.clock.advance(6_000)
        assertFalse(speaking.closed)
        assertEquals(0, speaking.finishRequests)
        assertEquals(1, f.engines.size)
        speaking.listener.speechEnded()
        f.clock.advance(499)
        assertEquals(0, speaking.finishRequests)
        f.clock.advance(1)
        assertEquals(1, speaking.finishRequests)
        f.clock.advance(100)
        speaking.listener.result("dismiss", 0.95f)
        speaking.listener.result("dismiss", 0.95f)
        f.clock.advance(60_000)
        assertEquals(listOf(RingingVoiceCommand.Dismiss), f.commands)
        assertTrue(speaking.closed)
        assertEquals(1, f.engines.size)
    }

    @Test fun resumedSpeechStillTimesOutAndCannotAffectTheReplacementSession() {
        val f = Fixture()
        f.start()
        val stalled = f.latest
        stalled.listener.ready()
        stalled.listener.speechEnded()
        f.clock.advance(300)
        stalled.listener.speechBegan()
        f.clock.advance(19_999)
        assertFalse(stalled.closed)
        f.clock.advance(1)
        assertTrue(stalled.closed)
        f.clock.advance(2_000)
        val replacement = f.latest
        replacement.listener.ready()
        replacement.listener.speechEnded()
        stalled.listener.speechBegan()
        stalled.listener.result("dismiss", 0.95f)
        assertEquals("Checking command…", f.status)
        f.clock.advance(6_000)
        assertTrue(replacement.closed)
        assertTrue(f.commands.isEmpty())
    }

    @Test fun repeatedEndCallbacksCannotRequestCompletionTwice() {
        val f = Fixture()
        f.start()
        val speaking = f.latest
        speaking.listener.ready()
        speaking.listener.speechEnded()
        f.clock.advance(500)
        assertEquals(1, speaking.finishRequests)
        assertTrue(f.commands.isEmpty())
        speaking.listener.speechEnded()
        f.clock.advance(500)
        assertEquals(1, speaking.finishRequests)
        speaking.listener.result("dismiss", 0.95f)
        assertEquals(listOf(RingingVoiceCommand.Dismiss), f.commands)
    }

    @Test fun naturalResultCancelsCompletionBeforeTheGracePeriodExpires() {
        val f = Fixture()
        f.start()
        val speaking = f.latest
        speaking.listener.ready()
        speaking.listener.speechEnded()
        f.clock.advance(100)
        speaking.listener.result("dismiss", 0.95f)
        f.clock.advance(60_000)
        assertEquals(0, speaking.finishRequests)
        assertEquals(listOf(RingingVoiceCommand.Dismiss), f.commands)
    }

    @Test fun pausedScreenCancelsPendingCompletionAndOldCallbacksCannotRecreateIt() {
        val f = Fixture()
        f.start()
        val old = f.latest
        old.listener.speechEnded()
        f.clock.advance(100)
        f.loop.stop()
        f.start()
        old.listener.speechBegan()
        old.listener.speechEnded()
        f.clock.advance(500)
        assertEquals(0, old.finishRequests)
        assertEquals(0, f.latest.finishRequests)
        assertFalse(f.latest.closed)
        assertTrue(f.commands.isEmpty())
    }

    @Test fun revokedPermissionStopsRetryingAndLeavesExplanation() {
        val f = Fixture()
        f.start()
        f.latest.listener.error(VoiceFailure.PERMISSION)
        f.clock.advance(60_000)
        assertEquals(1, f.engines.size)
        assertEquals("Voice needs microphone permission", f.status)
        assertTrue(f.commands.isEmpty())
    }

    @Test fun repeatedStartDoesNotCreateCompetingMicrophones() {
        val f = Fixture()
        f.start()
        repeat(10) { f.loop.start() }
        assertEquals(1, f.engines.size)
        f.loop.stop()
        f.clock.advance(60_000)
        assertEquals(1, f.engines.size)
    }

    @Test fun screenCanPauseBeforeImmediateStartupWithoutOpeningMicrophone() {
        val f = Fixture()
        f.loop.start()
        f.loop.stop()
        f.clock.advance(60_000)
        assertTrue(f.engines.isEmpty())
        assertTrue(f.commands.isEmpty())
    }

    @Test fun busyRecognizerStillBacksOffInsteadOfUsingTheFastNoMatchRetry() {
        val f = Fixture()
        f.start()
        f.latest.listener.error(VoiceFailure.BUSY)
        f.clock.advance(1_999)
        assertEquals(1, f.engines.size)
        f.clock.advance(1)
        assertEquals(2, f.engines.size)
        f.loop.stop()
        f.clock.advance(60_000)
        assertEquals(2, f.engines.size)
    }

    @Test fun firstReadinessCuesOnceThenQuietFollowsSpeech() {
        val f = Fixture()
        f.start()
        f.latest.listener.ready()
        assertEquals(listOf(RingingQuietReason.TALK_NOW), f.quietReasons)
        f.clock.advance(5_000)
        assertEquals(1, f.quietRequests)
        f.latest.listener.speechBegan()
        assertEquals(2, f.quietRequests)
        f.clock.advance(500)
        assertEquals(3, f.quietRequests)
        f.latest.listener.speechEnded()
        f.clock.advance(500)
        assertEquals(3, f.quietRequests)
        f.latest.listener.error(VoiceFailure.NO_SPEECH)
        f.clock.advance(150)
        // That session heard speech but no command, so the repeat starts in silence too.
        f.latest.listener.ready()
        assertEquals(RingingQuietReason.RETRY, f.quietReasons.last())
        assertEquals(4, f.quietRequests)
        f.latest.listener.error(VoiceFailure.NO_SPEECH)
        f.clock.advance(150)
        f.latest.listener.ready()
        assertEquals(4, f.quietRequests)
        f.loop.stop()
        f.start()
        f.latest.listener.ready()
        assertEquals(RingingQuietReason.TALK_NOW, f.quietReasons.last())
        assertEquals(5, f.quietRequests)
    }

    @Test fun speechWithoutACommandGivesTheNextReadinessOneRetryCue() {
        val f = Fixture()
        f.start()
        f.latest.listener.ready()
        f.latest.listener.speechBegan()
        f.latest.listener.speechEnded()
        // The 11:45 ring: the session heard only "20 minutes".
        f.latest.listener.result("20 minutes", 0.97f)
        f.clock.advance(150)
        f.latest.listener.ready()
        assertEquals(
            listOf(RingingQuietReason.TALK_NOW, RingingQuietReason.SPEECH, RingingQuietReason.RETRY),
            f.quietReasons,
        )
        assertTrue(f.commands.isEmpty())
    }

    @Test fun silentOrEmptySessionsGiveNoRetryCue() {
        val f = Fixture()
        f.start()
        f.latest.listener.ready()
        f.latest.listener.error(VoiceFailure.NO_SPEECH)
        f.clock.advance(150)
        f.latest.listener.ready()
        f.latest.listener.result("", null)
        f.clock.advance(150)
        f.latest.listener.ready()
        assertEquals(listOf(RingingQuietReason.TALK_NOW), f.quietReasons)
    }

    @Test fun aRetryCueDueBeforeAPauseIsNotCarriedIntoTheNextStart() {
        val f = Fixture()
        f.start()
        f.latest.listener.ready()
        f.latest.listener.speechBegan()
        f.latest.listener.error(VoiceFailure.NO_SPEECH)
        f.loop.stop()
        f.start()
        f.latest.listener.ready()
        f.clock.advance(150)
        assertEquals(
            listOf(RingingQuietReason.TALK_NOW, RingingQuietReason.SPEECH, RingingQuietReason.TALK_NOW),
            f.quietReasons,
        )
    }

    @Test fun failedAndReplacedSessionsCannotRequestQuietWindows() {
        val f = Fixture()
        f.start()
        val old = f.latest
        old.listener.ready()
        old.listener.error(VoiceFailure.NO_SPEECH)
        f.clock.advance(150)
        old.listener.ready()
        old.listener.speechBegan()
        f.clock.advance(500)
        // Only the first session's own readiness cue counted; the stale callbacks did nothing.
        assertEquals(1, f.quietRequests)
        f.latest.listener.ready()
        f.latest.listener.speechBegan()
        assertEquals(2, f.quietRequests)
        f.latest.listener.result("dismiss", 0.95f)
        f.clock.advance(60_000)
        assertEquals(2, f.quietRequests)
        assertEquals(listOf(RingingVoiceCommand.Dismiss), f.commands)
    }

    private class Fixture {
        val clock = FakeClock()
        val engines = mutableListOf<FakeEngine>()
        val commands = mutableListOf<RingingVoiceCommand>()
        var status: String? = null
        val quietReasons = mutableListOf<RingingQuietReason>()
        val quietRequests get() = quietReasons.size
        var accept: (RingingVoiceCommand) -> Boolean = { true }
        val loop = RingingVoiceLoop(clock, { listener ->
            FakeEngine(listener).also(engines::add)
        }, { status = it }, { command ->
            commands.add(command)
            accept(command)
        }, quietAlarm = { quietReasons.add(it) })
        val latest get() = engines.last()
        fun start() { loop.start(); clock.advance(0) }
    }

    private class FakeEngine(val listener: RingingSpeechEngine.Listener) : RingingSpeechEngine {
        var closed = false
        var finishRequests = 0
        override fun start() = Unit
        override fun finish() { finishRequests++ }
        override fun close() { closed = true }
    }

    private class FakeClock : VoiceScheduler {
        private data class Task(val due: Long, val action: () -> Unit, var cancelled: Boolean = false)
        private var now = 0L
        private val tasks = mutableListOf<Task>()
        override fun schedule(delayMillis: Long, action: () -> Unit): VoiceCancellation {
            val task = Task(now + delayMillis, action)
            tasks.add(task)
            return VoiceCancellation { task.cancelled = true }
        }
        fun advance(millis: Long) {
            val end = now + millis
            while (true) {
                val next = tasks.filter { !it.cancelled && it.due <= end }.minByOrNull { it.due } ?: break
                tasks.remove(next)
                now = next.due
                next.action()
            }
            now = end
        }
    }
}
