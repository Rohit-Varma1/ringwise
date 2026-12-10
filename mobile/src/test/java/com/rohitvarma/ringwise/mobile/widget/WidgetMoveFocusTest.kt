package com.rohitvarma.ringwise.mobile.widget

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetMoveFocusTest {
    private val widget = 7
    private val now = 1_000_000L
    private fun card(index: Int, effectiveAt: Long = index * 60_000L) =
        WidgetAlarmCard("alarm-$index", 1, "occurrence-$index", index * 60_000L, effectiveAt, "Alarm $index")

    @After fun clear() = WidgetMoveFocus.consume(widget)

    @Test fun movedAlarmPastTheLimitStaysInTheList() {
        // Rohit's case: the 11th alarm of the evening, after a +6h move, used to drop off the widget.
        val queue = (1..30).map { card(it) }
        WidgetMoveFocus.mark(widget, "alarm-25", 25 * 60_000L, now)
        var scannedDeeper = false
        val shown = WidgetMoveFocus.withFocus(widget, queue.take(20), limit = 20, now = now) {
            scannedDeeper = true
            queue
        }
        assertTrue(scannedDeeper)
        assertEquals(21, shown.size)
        assertEquals("alarm-25", shown.last().alarmId)
        assertEquals(20, WidgetMoveFocus.indexIn(widget, shown, now))
    }

    @Test fun focusInsideTheLimitNeverScansDeeper() {
        val queue = (1..30).map { card(it) }
        WidgetMoveFocus.mark(widget, "alarm-3", 3 * 60_000L, now)
        val shown = WidgetMoveFocus.withFocus(widget, queue, limit = 20, now = now) {
            error("must not load the longer queue")
        }
        assertEquals(20, shown.size)
        assertEquals(2, WidgetMoveFocus.indexIn(widget, shown, now))
    }

    @Test fun focusMatchesTheOccurrenceNotItsNewTime() {
        val moved = card(4, effectiveAt = 99 * 60_000L)
        WidgetMoveFocus.mark(widget, "alarm-4", 4 * 60_000L, now)
        assertEquals(1, WidgetMoveFocus.indexIn(widget, listOf(card(1), moved, card(5)), now))
    }

    @Test fun focusExpires() {
        WidgetMoveFocus.mark(widget, "alarm-1", 60_000L, now)
        assertNull(WidgetMoveFocus.current(widget, now + WidgetMoveFocus.WINDOW_MILLIS))
        assertNull(WidgetMoveFocus.indexIn(widget, (1..3).map { card(it) }, now))
    }
}
