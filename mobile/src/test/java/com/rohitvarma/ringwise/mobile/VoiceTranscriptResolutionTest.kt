package com.rohitvarma.ringwise.mobile

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTranscriptResolutionTest {
    private val now = ZonedDateTime.of(2026, 9, 24, 9, 0, 0, 0, ZoneId.of("America/New_York"))
    private val vocabulary = setOf("oppo", "zinc", "probiotic")

    private fun label(resolved: ResolvedVoiceTranscript) =
        (resolved.result as VoiceTranscriptParseResult.Success).draft.label

    private fun schedule(resolved: ResolvedVoiceTranscript) =
        (resolved.result as VoiceTranscriptParseResult.Success).drafts.map { it.copy(label = "") }

    @Test
    fun rewriteFixesAMisheardLabelAndKeepsTheSchedule() {
        val heard = "replace oppose screen guard daily at 5:10 p.m."
        val resolved = resolveVoiceTranscript(listOf(heard), vocabulary,
            refined = "replace Oppo's screen guard daily at 5:10 p.m.", now = now)
        assertEquals(ResolvedVoiceTranscript.Source.REFINED, resolved.source)
        assertEquals("Replace oppo's screen guard", label(resolved))
        assertEquals(schedule(resolveVoiceTranscript(listOf(heard), emptySet(), null, now)), schedule(resolved))
    }

    @Test
    fun rewriteThatChangesTheTimeIsDiscarded() {
        val heard = "replace oppose screen guard daily at 5:10 p.m."
        val resolved = resolveVoiceTranscript(listOf(heard), vocabulary,
            refined = "replace Oppo's screen guard daily at 6:10 p.m.", now = now)
        assertEquals(ResolvedVoiceTranscript.Source.HEARD, resolved.source)
        assertEquals("Replace oppose screen guard", label(resolved))
    }

    @Test
    fun alternativeWithTheUsersOwnWordWinsWithoutTheModel() {
        val resolved = resolveVoiceTranscript(
            listOf("replace oppose screen guard daily at 5:10 p.m.", "replace oppo's screen guard daily at 5:10 p.m."),
            vocabulary, refined = null, now = now)
        assertEquals(ResolvedVoiceTranscript.Source.KNOWN_WORDS, resolved.source)
        assertEquals("Replace oppo's screen guard", label(resolved))
    }

    @Test
    fun rewriteCanRescueARequestNothingElseParsed() {
        val heard = "uh remind me to take zinc like around seven thirty tomorrow morning"
        val original = resolveVoiceTranscript(listOf(heard), vocabulary, refined = null, now = now)
        val refinedText = "take zinc tomorrow at 7:30 a.m."
        val rescued = resolveVoiceTranscript(listOf(heard), vocabulary, refinedText, now)
        if (original.result is VoiceTranscriptParseResult.Failure) {
            assertEquals(ResolvedVoiceTranscript.Source.REFINED, rescued.source)
        }
        assertTrue(rescued.result is VoiceTranscriptParseResult.Success)
    }

    @Test
    fun unparseableRewriteFallsBackToWhatWasHeard() {
        val heard = "replace oppose screen guard daily at 5:10 p.m."
        val resolved = resolveVoiceTranscript(listOf(heard), vocabulary, refined = "sure, here you go", now = now)
        assertEquals(ResolvedVoiceTranscript.Source.HEARD, resolved.source)
    }

    @Test
    fun vocabularyKeepsDistinctiveWordsAndDropsEverydayOnes() {
        val words = VoiceVocabulary.fromLabels(listOf(
            "Replace oppo screen guard", "Take zinc and B12", "Take daily probiotic", "Pay rent",
            "Take zinc",
        ))
        assertEquals("zinc", words.first())
        assertTrue("oppo" in words)
        assertTrue("take" !in words && "pay" !in words)
    }

    @Test
    fun modelOutputIsCleanedToOneLine() {
        assertEquals("replace Oppo's screen guard daily at 5:10 PM",
            VoiceTranscriptRefiner.cleanOutput("\"replace Oppo's screen guard daily at 5:10 PM\"\nExplanation: fixed a word"))
        assertEquals("take zinc at 7",
            VoiceTranscriptRefiner.cleanOutput("Corrected request: take zinc at 7"))
        assertNull(VoiceTranscriptRefiner.cleanOutput("   \n  "))
    }

    @Test
    fun journalLine_keepsTheWordsBehindTheAlarm() {
        val now = java.time.ZonedDateTime.parse("2026-08-15T10:00:00-04:00[America/New_York]")
        val heard = listOf("remind me in six hours to add milk in google keeps list")
        val resolved = resolveVoiceTranscript(heard, emptySet(), null, now)

        org.junit.Assert.assertEquals(
            "Voice alarm request (Watch); heard=\"remind me in six hours to add milk in google keeps list\"; " +
                "refined=null; used=HEARD \"remind me in six hours to add milk in google keeps list\"; " +
                "created \"Add milk in google keeps list · In 6 hours\"",
            voiceAlarmJournalLine("Watch", heard, null, resolved),
        )
    }

    @Test
    fun journalLine_recordsAQuestionAndItsAnswers() {
        val now = java.time.ZonedDateTime.parse("2026-10-12T10:50:00-04:00[America/New_York]")
        val heard = listOf("Uber 18th 19th 20th 21st for cloud reset")
        val asked = resolveVoiceTranscript(heard, emptySet(), null, now)
        org.junit.Assert.assertTrue(
            voiceAlarmJournalLine("Watch", heard, null, asked).endsWith("asked \"What time?\""),
        )

        val answers = listOf("9 AM")
        val answered = resolveVoiceTranscript(heard, emptySet(), null, now, answers)
        org.junit.Assert.assertEquals(
            "Voice alarm request (Watch); heard=\"Uber 18th 19th 20th 21st for cloud reset\"; answers=\"9 AM\"; " +
                "refined=null; used=HEARD \"Uber 18th 19th 20th 21st for cloud reset\"; " +
                "created \"Cloud reset · Oct 18–21 · 9:00 AM\"",
            voiceAlarmJournalLine("Watch", heard, null, answered, answers),
        )
    }
}
