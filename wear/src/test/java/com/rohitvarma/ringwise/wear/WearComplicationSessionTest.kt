package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearComplicationSessionTest {
    private val first = occurrence("first", 1_000_000L)
    private val second = occurrence("second", 2_000_000L)
    private val third = occurrence("third", 3_000_000L)

    @Test
    fun skippingKeepsEveryCardInItsOriginalSlot() {
        val session = WearComplicationSession(listOf(first, second, third))
            .withSent(WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.SKIP))

        assertEquals(listOf(first, second, third), session.occurrences)
        val mark = session.markFor(first)!!
        assertEquals("SKIPPED", mark.label)
        assertTrue(mark.locksCard)
        assertEquals(null, session.markFor(second))
    }

    @Test
    fun repeatedMovesAccumulateAndStayTappable() {
        val session = WearComplicationSession(listOf(first, second))
            .withSent(move(second, 15))
            .withSent(move(second, 15))

        val mark = session.markFor(second)!!
        assertEquals("+30 MIN", mark.label)
        assertFalse(mark.locksCard)
    }

    @Test
    fun failedMoveIsRolledBackAndUnlocked() {
        val sent = move(first, 15)
        val session = WearComplicationSession(listOf(first))
            .withSent(move(first, 15))
            .withSent(sent)
            .withFailed(sent.requestId)

        val mark = session.markFor(first)!!
        assertTrue(mark.failed)
        assertEquals(15, mark.movedMinutes)
        assertEquals("NOT SENT", mark.label)

        val retried = session.withSent(move(first, 15)).markFor(first)!!
        assertEquals("+30 MIN", retried.label)
    }

    @Test
    fun failedSkipUnlocksCard() {
        val skip = WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.SKIP)
        val mark = WearComplicationSession(listOf(first))
            .withSent(skip)
            .withFailed(skip.requestId)
            .markFor(first)!!

        assertFalse(mark.locksCard)
    }

    @Test
    fun aSkippedCardOffersUndoAndUndoingFreesIt() {
        val skipped = WearComplicationSession(listOf(first, second))
            .withSent(WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.SKIP))
        assertTrue(skipped.markFor(first)!!.skipStands)

        val undone = skipped.withSent(WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.UNDO_SKIP))
        val mark = undone.markFor(first)!!
        assertEquals("UNDONE", mark.label)
        assertFalse(mark.skipStands)
        // The alarm is back, so its card takes +15, Skip and Delete again.
        assertFalse(mark.locksCard)
        assertEquals(listOf(first, second), undone.occurrences)
    }

    @Test
    fun aFailedUndoLeavesTheCardSkippedWithUndoStillOffered() {
        val undo = WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.UNDO_SKIP)
        val mark = WearComplicationSession(listOf(first))
            .withSent(WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.SKIP))
            .withSent(undo)
            .withFailed(undo.requestId)
            .markFor(first)!!

        // The phone still has it skipped; unlocking the card would wrongly offer Skip again.
        assertTrue(mark.skipStands)
        assertTrue(mark.locksCard)
        assertEquals("NOT UNDONE", mark.label)
    }

    @Test
    fun aMoveBeforeTheSkipIsStillCountedAfterTheUndo() {
        val mark = WearComplicationSession(listOf(first))
            .withSent(move(first, 30))
            .withSent(WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.SKIP))
            .withSent(WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.UNDO_SKIP))
            .markFor(first)!!

        assertEquals(30, mark.movedMinutes)
    }

    @Test
    fun aDeletedCardNeverOffersUndo() {
        val mark = WearComplicationSession(listOf(first))
            .withSent(WearUpcomingAlarmActionRequest(first, WearUpcomingAlarmAction.DELETE))
            .markFor(first)!!

        assertFalse(mark.skipStands)
        assertTrue(mark.locksCard)
    }

    private fun move(occurrence: WearOfflineOccurrence, minutes: Int) =
        WearUpcomingAlarmActionRequest(occurrence, WearUpcomingAlarmAction.MOVE_LATER, minutes)

    private fun occurrence(id: String, at: Long) = WearOfflineOccurrence(
        backupId = "backup-$id",
        occurrenceId = "occurrence-$id",
        alarmId = "alarm-$id",
        alarmRevision = 1L,
        scheduledAtEpochMilli = at,
        effectiveAtEpochMilli = at,
        expectedUpdatedAtEpochMilli = 100L,
        title = id,
        snoozeCount = 0,
    )
}
