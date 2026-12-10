package com.rohitvarma.ringwise.wear

import com.rohitvarma.ringwise.core.WearAlarmProtocol
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch's waiting questions: what a card says, when "done" may be shown, and the complication. */
class WearPendingChecksTest {
    private val now = 1_800_000_000_000L
    private val done = check("occ-1", version = 10, dueIn = 5)
    private val missed = WearPendingCheck(
        kind = WearAlarmProtocol.CHECK_KIND_MISSED,
        occurrenceId = "occ-m",
        alarmId = "alarm-m",
        expectedUpdatedAtEpochMilli = 20,
        title = "Water plants",
        effectiveAtEpochMilli = now - 30 * MINUTE,
        dueAtEpochMilli = 0,
    )

    @After
    fun reset() = WearCheckAnswerStore.clear()

    @Test
    fun aListSurvivesStorageAndOddNames() {
        val odd = done.copy(title = "Tabs\tand\nlines · “quotes”", occurrenceId = "a:b\tc")
        assertEquals(listOf(odd, missed), WearPendingCheckCodec.decode(WearPendingCheckCodec.encode(listOf(odd, missed))))
        assertTrue(WearPendingCheckCodec.decode(null).isEmpty())
        assertTrue(WearPendingCheckCodec.decode("garbage\nmore\tgarbage").isEmpty())
    }

    @Test
    fun onlyANewerListFromThePhoneReplacesTheStoredOne() {
        assertTrue(acceptsPendingChecks(incomingGeneratedAt = 6, storedGeneratedAt = 5))
        assertFalse(acceptsPendingChecks(incomingGeneratedAt = 5, storedGeneratedAt = 5))
        assertFalse(acceptsPendingChecks(incomingGeneratedAt = 4, storedGeneratedAt = 5))
    }

    @Test
    fun twoRoundsOfOneAlarmAreDifferentQuestions() {
        val nextRound = done.copy(expectedUpdatedAtEpochMilli = 11)
        assertFalse(done.checkId == nextRound.checkId)
        assertFalse(done.checkId == missed.checkId)
    }

    @Test
    fun aCheckStopsWaitingAtTheTimeItRingsAgainAndAMissedAlarmWaitsOn() {
        assertTrue(done.stillWaiting(now))
        assertFalse(done.stillWaiting(done.dueAtEpochMilli))
        assertTrue(missed.stillWaiting(now + 100 * MINUTE))
    }

    @Test
    fun aWaitingCardOffersItsButtonOnlyWithThePhoneInReach() {
        val connected = wearCheckCardState(done, null, listedByPhone = true, phoneConnected = true, nowEpochMilli = now)
        assertNull(connected.pill)
        assertTrue(connected.buttonsEnabled)
        assertNull(connected.closedLine)
        assertFalse(
            wearCheckCardState(done, null, listedByPhone = true, phoneConnected = false, nowEpochMilli = now).buttonsEnabled,
        )
    }

    @Test
    fun doneIsShownOnlyOnceThePhoneTookTheAnswer() {
        assertTrue(WearCheckAnswerStore.begin(done, "r1", WearAlarmProtocol.ANSWER_DONE))
        var card = card(done)
        assertEquals("SENDING…", card.pill)
        assertFalse(card.buttonsEnabled)

        WearCheckAnswerStore.applyResult("r1", success = true, message = "Done.")
        card = card(done)
        assertEquals("DONE", card.pill)
        assertFalse(card.pillIsProblem)
        assertEquals("Won't ask again this time", card.closedLine)
        assertFalse(card.buttonsEnabled)
    }

    @Test
    fun aSecondTapWhileSendingOrAfterDoneSendsNothing() {
        assertTrue(WearCheckAnswerStore.begin(done, "r1", WearAlarmProtocol.ANSWER_DONE))
        assertFalse(WearCheckAnswerStore.begin(done, "r2", WearAlarmProtocol.ANSWER_DONE))
        WearCheckAnswerStore.applyResult("r1", success = true, message = "Done.")
        assertFalse(WearCheckAnswerStore.begin(done, "r3", WearAlarmProtocol.ANSWER_DONE))
        // A late "already answered" for the tap that worked does not undo the DONE.
        WearCheckAnswerStore.applyResult("r1", success = false, message = "ended")
        assertEquals("DONE", card(done).pill)
    }

    @Test
    fun anAnswerThatNeverLeftTheWatchSaysSoAndCanBeTriedAgain() {
        WearCheckAnswerStore.begin(done, "r1", WearAlarmProtocol.ANSWER_DONE)
        WearCheckAnswerStore.notSent("r1")
        val card = card(done)
        assertEquals("NOT SENT", card.pill)
        assertTrue(card.pillIsProblem)
        assertTrue(card.buttonsEnabled)
        assertTrue(WearCheckAnswerStore.begin(done, "r2", WearAlarmProtocol.ANSWER_DONE))
    }

    @Test
    fun thePhoneRefusingAnAnswerIsNotShownAsDone() {
        WearCheckAnswerStore.begin(done, "r1", WearAlarmProtocol.ANSWER_DONE)
        WearCheckAnswerStore.applyResult("r1", success = false, message = "That check has ended.")
        assertEquals("NOT SAVED", card(done).pill)
        // And once the phone no longer lists it, the card is over.
        assertEquals("ENDED", card(done, listed = false).pill)
    }

    @Test
    fun noReplyIsSaidPlainlyAndCanBeSentAgain() {
        WearCheckAnswerStore.begin(done, "r1", WearAlarmProtocol.ANSWER_DONE)
        WearCheckAnswerStore.markUnconfirmed("r1")
        assertEquals("NO REPLY", card(done).pill)
        assertTrue(card(done).buttonsEnabled)
        assertTrue(WearCheckAnswerStore.begin(done, "r2", WearAlarmProtocol.ANSWER_DONE))
    }

    /**
     * The phone's list dropping a question is never taken as "it took my answer": the phone may
     * have been answering something else (Remind on the phone while Done was tapped here).
     */
    @Test
    fun doneIsNeverGuessedFromTheQuestionDisappearing() {
        WearCheckAnswerStore.begin(missed, "r1", WearAlarmProtocol.ANSWER_DONE)
        assertEquals("ENDED", card(missed, listed = false).pill)
        WearCheckAnswerStore.markUnconfirmed("r1")
        assertEquals("ENDED", card(missed, listed = false).pill)
        // The phone's refusal, arriving after the list, is not turned into DONE either.
        WearCheckAnswerStore.applyResult("r1", success = false, message = "already answered")
        assertEquals("ENDED", card(missed, listed = false).pill)
        // Its acceptance, even after the list, is.
        WearCheckAnswerStore.clear()
        WearCheckAnswerStore.begin(missed, "r2", WearAlarmProtocol.ANSWER_DONE)
        WearCheckAnswerStore.applyResult("r2", success = true, message = "marked")
        assertEquals("DONE", card(missed, listed = false).pill)
    }

    @Test
    fun anAnswerForOneQuestionNeverMarksAnother() {
        val nextRound = done.copy(expectedUpdatedAtEpochMilli = 11)
        WearCheckAnswerStore.begin(done, "r1", WearAlarmProtocol.ANSWER_DONE)
        WearCheckAnswerStore.applyResult("r1", success = true, message = "Done.")
        assertNull(card(nextRound).pill)
        assertTrue(card(nextRound).buttonsEnabled)
        assertNull(card(missed).pill)
    }

    @Test
    fun aCardLeftOpenClosesWhenItsCheckRingsAgainOrIsAnsweredElsewhere() {
        val ringing = card(done, at = done.dueAtEpochMilli)
        assertEquals("RINGING", ringing.pill)
        assertFalse(ringing.buttonsEnabled)
        val elsewhere = card(done, listed = false)
        assertEquals("ENDED", elsewhere.pill)
        assertFalse(elsewhere.buttonsEnabled)
        assertEquals("Answered or ringing again", elsewhere.closedLine)
    }

    @Test
    fun aMissedAlarmCanBeMarkedDoneOrRungAgainInTenMinutes() {
        WearCheckAnswerStore.begin(missed, "r1", WearAlarmProtocol.ANSWER_REMIND)
        WearCheckAnswerStore.applyResult("r1", success = true, message = "rings again")
        assertEquals("IN 10 MIN", card(missed).pill)
        assertEquals("Rings again in 10 min", card(missed).closedLine)

        WearCheckAnswerStore.clear()
        WearCheckAnswerStore.begin(missed, "r2", WearAlarmProtocol.ANSWER_DONE)
        WearCheckAnswerStore.applyResult("r2", success = true, message = "marked")
        assertEquals("Marked done", card(missed).closedLine)
    }

    @Test
    fun theComplicationAsksUntilTheCheckRingsAgainThenGoesBackToTheNextAlarm() {
        val plan = wearCheckComplicationPlan(listOf(done), now)!!
        // Shown at once, as the plain content: a face that ignores timed entries still shows it.
        assertEquals(done, plan.now.check)
        assertEquals(0, plan.now.othersWaiting)
        assertEquals("Done?", wearCheckCueShortText(plan.now))
        assertEquals("Done? · Take vitamin", wearCheckCueLongText(plan.now))
        val step = plan.later.single()
        assertEquals(done.dueAtEpochMilli, step.fromEpochMilli)
        assertNull("the usual next alarm", step.cue)
        // For years, so the old question cannot come back when the step ends.
        assertTrue(step.untilEpochMilli - step.fromEpochMilli >= 365L * 24 * 60 * MINUTE)
    }

    @Test
    fun theComplicationWalksThroughSeveralChecksThenAMissedAlarm() {
        val second = check("occ-2", version = 12, dueIn = 9)
        val plan = wearCheckComplicationPlan(listOf(missed, second, done), now)!!
        assertEquals(done, plan.now.check)
        assertEquals(2, plan.now.othersWaiting)
        assertEquals(listOf(second, missed), plan.later.map { it.cue?.check })
        assertEquals(done.dueAtEpochMilli, plan.later[0].fromEpochMilli)
        assertEquals(second.dueAtEpochMilli, plan.later[0].untilEpochMilli)
        assertEquals(second.dueAtEpochMilli, plan.later[1].fromEpochMilli)
        assertEquals("Missed", wearCheckCueShortText(plan.later[1].cue!!))
    }

    @Test
    fun checksDueAtTheSameMomentShareOneStepAndNoStepIsEmpty() {
        val twin = done.copy(occurrenceId = "occ-twin")
        val plan = wearCheckComplicationPlan(listOf(done, twin), now)!!
        assertEquals(1, plan.now.othersWaiting)
        assertEquals(1, plan.later.size)
        assertNull(plan.later.single().cue)
        assertTrue(plan.later.all { it.untilEpochMilli > it.fromEpochMilli })
    }

    @Test
    fun theComplicationShowsNothingExtraWhenNothingWaits() {
        assertNull(wearCheckComplicationPlan(emptyList(), now))
        // A check already past its re-ring time is not waiting.
        assertNull(wearCheckComplicationPlan(listOf(done), done.dueAtEpochMilli))
        val onlyMissed = wearCheckComplicationPlan(listOf(missed), now)!!
        assertEquals(missed, onlyMissed.now.check)
        assertTrue(onlyMissed.later.isEmpty())
    }

    @Test
    fun yesDoneOnARingIsOfferedOnlyForACheckRingingAgainFromThePhone() {
        val ring = WearRingingState(
            occurrenceId = "occ-1",
            expectedUpdatedAtEpochMilli = 1,
            effectiveAtEpochMilli = now,
            title = "Take vitamin",
            snoozeChoicesMinutes = listOf(5, 10),
            changedAtEpochMilli = 1,
        )
        assertFalse(ring.offersYesDone)
        assertTrue(ring.copy(reringCheck = true).offersYesDone)
        // The watch's own backup ring cannot reach the phone's check.
        assertFalse(ring.copy(reringCheck = true, offlineBackup = true).offersYesDone)
    }

    private fun card(check: WearPendingCheck, listed: Boolean = true, at: Long = now) = wearCheckCardState(
        check = check,
        status = WearCheckAnswerStore.statuses.value[check.checkId],
        listedByPhone = listed,
        phoneConnected = true,
        nowEpochMilli = at,
    )

    private fun check(occurrenceId: String, version: Long, dueIn: Int) = WearPendingCheck(
        kind = WearAlarmProtocol.CHECK_KIND_DONE,
        occurrenceId = occurrenceId,
        alarmId = "alarm-1",
        expectedUpdatedAtEpochMilli = version,
        title = "Take vitamin",
        effectiveAtEpochMilli = now - 5 * MINUTE,
        dueAtEpochMilli = now + dueIn * MINUTE,
    )

    private companion object {
        const val MINUTE = 60_000L
    }
}
