package com.rohitvarma.ringwise.mobile.widget

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetMoveUndoTest {
    private val widget = 7
    private val now = 1_000_000L
    private val scheduled = 20 * 3_600_000L
    private val minute = 60_000L

    @After fun clear() = WidgetMoveUndo.clear(widget)

    @Test fun undoStepsBackOnlyTheLatestMove() {
        // Rohit's case: +10m was kept, then a mistaken +6h. Undo returns to the +10m time.
        val afterTen = scheduled + 10 * minute
        WidgetMoveUndo.mark(widget, "dose", scheduled, fromEffectiveAt = scheduled, toEffectiveAt = afterTen, now = now)
        val afterSix = afterTen + 360 * minute
        WidgetMoveUndo.mark(widget, "dose", scheduled, fromEffectiveAt = afterTen, toEffectiveAt = afterSix,
            now = now + 60_000L)
        val move = WidgetMoveUndo.take(widget, "dose", scheduled, now + 61_000L)
        assertNotNull(move)
        assertEquals(-360, move!!.deltaMinutes)
        assertEquals(afterTen, move.fromEffectiveAt)
    }

    @Test fun undoShowsOnlyOnTheMovedCardAtItsNewTime() {
        val moved = scheduled + 360 * minute
        WidgetMoveUndo.mark(widget, "dose", scheduled, scheduled, moved, now)
        assertNotNull(WidgetMoveUndo.pendingFor(widget, "dose", scheduled, moved, now))
        // Another alarm, another occurrence, or a time changed since elsewhere: no Undo.
        assertNull(WidgetMoveUndo.pendingFor(widget, "other", scheduled, moved, now))
        assertNull(WidgetMoveUndo.pendingFor(widget, "dose", scheduled + 86_400_000L, moved, now))
        assertNull(WidgetMoveUndo.pendingFor(widget, "dose", scheduled, moved + 30 * minute, now))
    }

    @Test fun arrivingOnTheNewPageRestartsTheWindow() {
        val moved = scheduled + 360 * minute
        WidgetMoveUndo.mark(widget, "dose", scheduled, scheduled, moved, now)
        // The card held its slot for the undo window, then the widget followed it.
        val arrived = now + 8_000L
        assertEquals(arrived + 8_000L, WidgetMoveUndo.restartWindow(widget, 8_000L, arrived))
        assertNotNull(WidgetMoveUndo.pendingFor(widget, "dose", scheduled, moved, arrived + 7_999L))
        assertNull(WidgetMoveUndo.pendingFor(widget, "dose", scheduled, moved, arrived + 8_000L))
        assertNull(WidgetMoveUndo.restartWindow(widget, 8_000L, arrived + 8_000L))
    }

    @Test fun aShortSkipUndoStillGivesTheMoveTimeOnItsNewPage() {
        // Rohit's widget uses a 2 s undo: the move's Undo there must not vanish before he can tap it.
        assertEquals(WidgetMoveUndo.MIN_WINDOW_MILLIS, WidgetMoveUndo.windowMillis(2))
        assertEquals(12_000L, WidgetMoveUndo.windowMillis(12))
    }

    @Test fun aTapOnAnUndoStillOnScreenJustPastItsDeadlineWorks() {
        val moved = scheduled + 360 * minute
        WidgetMoveUndo.mark(widget, "dose", scheduled, scheduled, moved, now)
        val deadline = requireNotNull(WidgetMoveUndo.restartWindow(widget, 2_000L, now))
        // The redraw is late: the button no longer counts as pending, yet the tap lands.
        assertNull(WidgetMoveUndo.pendingFor(widget, "dose", scheduled, moved, deadline + 1_000L))
        assertNotNull(WidgetMoveUndo.take(widget, "dose", scheduled, deadline + 1_000L))
    }

    @Test fun aTapLongAfterTheDeadlineDoesNothing() {
        WidgetMoveUndo.mark(widget, "dose", scheduled, scheduled, scheduled + 30 * minute, now)
        val deadline = requireNotNull(WidgetMoveUndo.restartWindow(widget, 8_000L, now))
        assertNull(WidgetMoveUndo.take(widget, "dose", scheduled, deadline + WidgetMoveUndo.TAP_GRACE_MILLIS))
    }

    @Test fun undoIsClaimedOnce() {
        WidgetMoveUndo.mark(widget, "dose", scheduled, scheduled, scheduled + 30 * minute, now)
        assertNotNull(WidgetMoveUndo.take(widget, "dose", scheduled, now))
        assertNull(WidgetMoveUndo.take(widget, "dose", scheduled, now))
    }

    @Test fun anUnfollowedMoveStillExpires() {
        WidgetMoveUndo.mark(widget, "dose", scheduled, scheduled, scheduled + 30 * minute, now)
        assertNull(WidgetMoveUndo.current(widget, now + WidgetMoveFocus.WINDOW_MILLIS))
    }

    @Test fun followingTheAlarmToItsPageKeepsWhenTheMoveWasMade() {
        // A style that shows the time running out counts from the tap, across the jump.
        WidgetMoveUndo.mark(widget, "dose", scheduled, fromEffectiveAt = scheduled, toEffectiveAt = scheduled + minute, now = now)
        assertEquals(false, WidgetMoveUndo.current(widget, now)!!.settled)
        WidgetMoveUndo.restartWindow(widget, 8_000L, now = now + 5_000L)
        val move = WidgetMoveUndo.current(widget, now + 5_000L)!!
        assertEquals(true, move.settled)
        assertEquals(now, move.startedAt)
        assertEquals(now + 13_000L, move.expiresAt)
    }
}

