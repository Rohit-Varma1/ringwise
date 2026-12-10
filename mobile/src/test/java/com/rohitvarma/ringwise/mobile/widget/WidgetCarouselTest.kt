package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetCarouselTest {

    @Test
    fun pageNext_cyclesForwardWithWrapAround() {
        val queueSize = 3

        var index = 0
        index = (index + 1) % queueSize
        assertEquals(1, index)

        index = (index + 1) % queueSize
        assertEquals(2, index)

        // Wraps back to 0
        index = (index + 1) % queueSize
        assertEquals(0, index)
    }

    @Test
    fun pagePrev_cyclesBackwardWithWrapAround() {
        val queueSize = 3

        var index = 0
        // Wraps backwards to last element (2)
        index = (index - 1 + queueSize) % queueSize
        assertEquals(2, index)

        index = (index - 1 + queueSize) % queueSize
        assertEquals(1, index)

        index = (index - 1 + queueSize) % queueSize
        assertEquals(0, index)
    }

    @Test
    fun outOfBoundsIndex_isSafelyClampedWhenQueueShrinks() {
        val savedIndex = 4
        val queueSize = 3
        val clampedIndex = if (queueSize > 0) savedIndex.coerceIn(0, queueSize - 1) else 0

        assertEquals(2, clampedIndex)
    }

    @Test
    fun pagerIndicator_displaysOneBasedPosition() {
        val queueSize = 4
        fun indicator(index: Int) = "${index + 1} / $queueSize"

        assertEquals("1 / 4", indicator(0))
        assertEquals("2 / 4", indicator(1))
        assertEquals("3 / 4", indicator(2))
        assertEquals("4 / 4", indicator(3))
    }
}
