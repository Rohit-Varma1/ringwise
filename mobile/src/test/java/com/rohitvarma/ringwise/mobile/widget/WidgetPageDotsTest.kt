package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.mobile.widget.WidgetPageDots.Dot
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetPageDotsTest {
    @Test
    fun theCardIsAPillTheRowsAreDimAndTheRestFaint() {
        assertEquals(
            listOf(Dot.HIDDEN, Dot.CARD, Dot.ROW, Dot.ROW, Dot.HIDDEN),
            WidgetPageDots.states(count = 5, card = 1, rows = 2),
        )
    }

    @Test
    fun dotsShowOnlyWhenSomethingIsOutOfSight() {
        assertEquals(false, WidgetPageDots.shown(count = 4, card = 0, rows = 3))
        assertEquals(true, WidgetPageDots.shown(count = 5, card = 0, rows = 3))
        // Peeking at a later alarm shows where the card is, even when the whole list fits.
        assertEquals(true, WidgetPageDots.shown(count = 3, card = 1, rows = 3))
        assertEquals(false, WidgetPageDots.shown(count = 1, card = 0, rows = 3))
    }
}
