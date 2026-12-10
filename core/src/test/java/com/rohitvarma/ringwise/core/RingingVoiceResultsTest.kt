package com.rohitvarma.ringwise.core

import org.junit.Assert.*
import org.junit.Test

class RingingVoiceResultsTest {
    @Test fun emptySuccessfulCompletionCanUseTheLatestCompleteUtteranceAfterSpeechEnds() {
        val results = RingingVoiceResults()
        results.speechBegan()
        results.partial("", null)
        results.speechEnded()
        // The Watch probe delivered its text just after onEndOfSpeech.
        results.partial("snooze", 0.6281254f)
        val completed = results.finish(emptyList(), null)
        assertTrue(completed.fromCompletedPartial)
        assertEquals(RingingVoiceCommand.Snooze(), command(completed))
        assertNull(command(results.finish(emptyList(), null)))
    }

    @Test fun durationExtensionReplacesTheEarlierDefaultSnooze() {
        val results = RingingVoiceResults()
        results.speechBegan()
        results.partial("snooze", null)
        results.partial("snooze for five minutes", 0.95f)
        results.speechEnded()
        assertEquals(RingingVoiceCommand.Snooze(5), command(results.finish(emptyList(), null)))
    }

    @Test fun finalNegationOrUnrecognizedTextCannotFallBackToEarlierCommand() {
        listOf("don't dismiss", "dismiss? no", "stop the music").forEach { final ->
            val results = endedWith("dismiss")
            val completed = results.finish(listOf(final), 0.99f)
            assertFalse(completed.fromCompletedPartial)
            assertNull(command(completed))
        }
    }

    @Test fun revisedOrEmptyPartialInvalidatesEarlierCommand() {
        listOf("", "don't dismiss", "snooze for", "snooze and dismiss").forEach { latest ->
            val results = endedWith("dismiss")
            results.partial(latest, null)
            assertNull(command(results.finish(emptyList(), null)))
        }
    }

    @Test fun newSpeechPeriodCannotReuseThePreviousPeriodsCommand() {
        val results = endedWith("snooze")
        results.speechBegan()
        results.speechEnded()
        assertNull(command(results.finish(emptyList(), null)))
    }

    @Test fun missingSpeechEndCannotCommitATentativeCommand() {
        val results = RingingVoiceResults()
        results.speechBegan()
        results.partial("dismiss", 0.99f)
        assertNull(command(results.finish(emptyList(), null)))
    }

    @Test fun eitherLowConfidenceScorePreventsEmptyFinalFallback() {
        for ((partialConfidence, finalConfidence) in listOf(
            0.3f to null, 0.99f to 0.3f, Float.NaN to null, null to Float.NaN,
        )) {
            val results = endedWith("dismiss", partialConfidence)
            assertNull(command(results.finish(emptyList(), finalConfidence)))
        }
    }

    @Test fun nonemptyAlternativeDoesNotPromoteEitherItOrAnEarlierPartial() {
        val results = endedWith("dismiss")
        val completed = results.finish(listOf("", "dismiss"), 0.99f)
        assertFalse(completed.fromCompletedPartial)
        assertNull(command(completed))
    }

    @Test fun cancellationOrErrorDiscardsAllPendingSpeech() {
        val results = endedWith("dismiss")
        results.cancel()
        results.partial("snooze", 1f)
        results.speechEnded()
        assertNull(command(results.finish(emptyList(), null)))
    }

    @Test fun nonemptyFinalResultRemainsAuthoritative() {
        val results = endedWith("snooze")
        val completed = results.finish(listOf("snooze for twenty minutes"), 0.9f)
        assertFalse(completed.fromCompletedPartial)
        assertEquals(RingingVoiceCommand.Snooze(20), command(completed))
    }

    @Test fun zeroScoredFinalCommandIsAcceptedWhenTheLatestPartialAgrees() {
        // Recorded Pixel session: partials "snooze", final "snooze" scored 0.0.
        val results = endedWith("Snooze", 0f)
        val completed = results.finish(listOf("snooze"), 0f)
        assertTrue(completed.zeroScoreConfirmedByPartial)
        assertEquals(RingingVoiceCommand.Snooze(), command(completed))
        assertEquals(RingingVoiceCommand.Dismiss, command(endedWith("dismiss").finish(listOf("Dismiss."), 0f)))
    }

    @Test fun zeroScoredFinalCommandIsRejectedWithoutAMatchingPartial() {
        for ((partial, final) in listOf(
            "news" to "snooze", "snooze" to "dismiss", "snooze" to "snooze for five minutes",
            "" to "dismiss", "don't dismiss" to "dismiss", "dismiss" to "don't dismiss",
        )) {
            val completed = endedWith(partial).finish(listOf(final), 0f)
            assertFalse("$partial -> $final", completed.zeroScoreConfirmedByPartial)
            assertNull("$partial -> $final", command(completed))
        }
        // No partial at all, or a partial the service itself scored low.
        val noPartial = RingingVoiceResults().apply { speechBegan(); speechEnded() }
        assertNull(command(noPartial.finish(listOf("dismiss"), 0f)))
        assertNull(command(endedWith("dismiss", 0.3f).finish(listOf("dismiss"), 0f)))
    }

    private fun endedWith(phrase: String, confidence: Float? = null) = RingingVoiceResults().apply {
        speechBegan()
        partial(phrase, confidence)
        speechEnded()
    }

    private fun command(result: RingingVoiceResult) =
        RingingVoiceCommandParser.parse(result.transcript, result.confidence)
}
