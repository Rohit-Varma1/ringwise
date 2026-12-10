package com.rohitvarma.ringwise.mobile.remote

import com.rohitvarma.ringwise.core.OccurrenceState
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteAlertScheduleTest {
    private val start = 1_793_100_000_000L

    @Test
    fun firstPingAtRingStartThenEveryMinute() {
        assertEquals(start, RemoteAlertSchedule.pingDueAt(start, 0))
        assertEquals(start + 60_000, RemoteAlertSchedule.pingDueAt(start, 1))
        assertEquals(start + 120_000, RemoteAlertSchedule.pingDueAt(start, 2))
    }

    @Test
    fun afterSendingTheNextPingIsTheNextOneStillAhead() {
        assertEquals(0, RemoteAlertSchedule.nextIndexAfter(start, start - 1))
        assertEquals(1, RemoteAlertSchedule.nextIndexAfter(start, start))
        assertEquals(1, RemoteAlertSchedule.nextIndexAfter(start, start + 1))
        assertEquals(1, RemoteAlertSchedule.nextIndexAfter(start, start + 59_999))
        assertEquals(2, RemoteAlertSchedule.nextIndexAfter(start, start + 60_000))
        assertEquals(2, RemoteAlertSchedule.nextIndexAfter(start, start + 60_001))
        // Woken late (Doze) at 5 min: one ping now, the next at 6 min, never a burst.
        val late = start + 300_000
        val next = RemoteAlertSchedule.nextIndexAfter(start, late)
        assertEquals(start + 360_000, RemoteAlertSchedule.pingDueAt(start, next))
    }

    @Test
    fun ringingAlertsClearWhenStoppedAndTurnMissedWhenMissed() {
        val ringing = RemoteAlerts.KIND_RINGING
        assertEquals(RemoteAlertFollowUp.KEEP, RemoteAlertSchedule.followUp(ringing, OccurrenceState.RINGING))
        assertEquals(RemoteAlertFollowUp.MISSED, RemoteAlertSchedule.followUp(ringing, OccurrenceState.MISSED_UNRESOLVED))
        for (state in listOf(OccurrenceState.SNOOZED, OccurrenceState.COMPLETED, OccurrenceState.VERIFYING,
            OccurrenceState.SKIPPED, OccurrenceState.SCHEDULED, null)) {
            assertEquals("$state", RemoteAlertFollowUp.CLEAR, RemoteAlertSchedule.followUp(ringing, state))
        }
    }

    @Test
    fun missedAlertsStayUntilHandledAndGiveWayToANewRing() {
        val missed = RemoteAlerts.KIND_MISSED
        assertEquals(RemoteAlertFollowUp.KEEP, RemoteAlertSchedule.followUp(missed, OccurrenceState.MISSED_UNRESOLVED))
        assertEquals(RemoteAlertFollowUp.KEEP, RemoteAlertSchedule.followUp(missed, OccurrenceState.RINGING))
        assertEquals(RemoteAlertFollowUp.CLEAR, RemoteAlertSchedule.followUp(missed, OccurrenceState.COMPLETED))
        assertEquals(RemoteAlertFollowUp.CLEAR, RemoteAlertSchedule.followUp(missed, null))
    }

    @Test
    fun clearNotesSayWhatHappened() {
        val ringing = RemoteAlerts.KIND_RINGING
        assertEquals("Snoozed", RemoteAlertSchedule.clearNote(ringing, OccurrenceState.SNOOZED))
        assertEquals("Stopped", RemoteAlertSchedule.clearNote(ringing, OccurrenceState.COMPLETED))
        assertEquals("Marked done", RemoteAlertSchedule.clearNote(RemoteAlerts.KIND_MISSED, OccurrenceState.COMPLETED))
        assertEquals("Removed", RemoteAlertSchedule.clearNote(ringing, null))
    }

    @Test
    fun aDismissedAlarmAskingHaveYouDoneItKeepsACheckAlertUntilAnswered() {
        val ringing = RemoteAlerts.KIND_RINGING
        val check = RemoteAlerts.KIND_CHECK
        // Dismissed with a check waiting: the ringing alert becomes "Have you done it?".
        assertEquals(RemoteAlertFollowUp.CHECK,
            RemoteAlertSchedule.followUp(ringing, OccurrenceState.COMPLETED, checkWaiting = true))
        assertEquals(RemoteAlertFollowUp.CHECK,
            RemoteAlertSchedule.followUp(ringing, OccurrenceState.VERIFYING, checkWaiting = true))
        // Still ringing or missed: those come first.
        assertEquals(RemoteAlertFollowUp.KEEP,
            RemoteAlertSchedule.followUp(ringing, OccurrenceState.RINGING, checkWaiting = true))
        // The check stays while it waits, and while the alarm rings again (its pings replace it).
        assertEquals(RemoteAlertFollowUp.KEEP,
            RemoteAlertSchedule.followUp(check, OccurrenceState.COMPLETED, checkWaiting = true))
        assertEquals(RemoteAlertFollowUp.KEEP, RemoteAlertSchedule.followUp(check, OccurrenceState.RINGING))
        // Answered ("Yes, done" anywhere), or the alarm is gone: cleared.
        assertEquals(RemoteAlertFollowUp.CLEAR, RemoteAlertSchedule.followUp(check, OccurrenceState.COMPLETED))
        assertEquals(RemoteAlertFollowUp.CLEAR, RemoteAlertSchedule.followUp(check, null))
        assertEquals("Marked done", RemoteAlertSchedule.clearNote(check, OccurrenceState.COMPLETED))
        // Without a check, a dismissed ring clears as before.
        assertEquals(RemoteAlertFollowUp.CLEAR, RemoteAlertSchedule.followUp(ringing, OccurrenceState.COMPLETED))
    }

    @Test
    fun aCheckNotYetAcceptedEverywhereIsSentAgainOrClearedOnceAnswered() {
        val sending = RemoteAlerts.KIND_CHECK_SENDING
        assertEquals(RemoteAlertFollowUp.CHECK,
            RemoteAlertSchedule.followUp(sending, OccurrenceState.COMPLETED, checkWaiting = true))
        assertEquals(RemoteAlertFollowUp.KEEP, RemoteAlertSchedule.followUp(sending, OccurrenceState.RINGING))
        // Answered before a resend got through: the browsers that did show it are cleared.
        assertEquals(RemoteAlertFollowUp.CLEAR, RemoteAlertSchedule.followUp(sending, OccurrenceState.COMPLETED))
        assertEquals("Marked done", RemoteAlertSchedule.clearNote(sending, OccurrenceState.COMPLETED))
    }
}
