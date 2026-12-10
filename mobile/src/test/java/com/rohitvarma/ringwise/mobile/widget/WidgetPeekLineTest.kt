package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.mobile.widget.WidgetPeekLine.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetPeekLineTest {
    /**
     * When the line is gone, counted from the update that drew it. The strip is [stretch] widgets
     * wide and slides its own width in the drain's time; the line is [left] of one widget.
     */
    private fun goneAfterMillis(plan: WidgetPeekLine.Plan): Float = DRAINS[plan.drain] * plan.left / plan.stretch

    @Test
    fun aFreshLineIsFullAndLastsExactlyAsLongAsTheReturn() {
        for (millis in listOf(1_000L, 5_000L, 8_000L, 8_001L, 13_500L, 15_000L, 30_000L, 45_000L, 120_000L)) {
            val plan = WidgetPeekLine.plan(Window(NOW, NOW + millis), NOW)!!
            assertEquals(1f, plan.left, 0f)
            assertEquals("return in $millis ms", millis.toFloat(), goneAfterMillis(plan), 1f)
        }
    }

    @Test
    fun aLineRedrawnPartWayShowsWhatIsLeftAndStillEndsOnTime() {
        // The launcher replays earlier updates, so a minute tick 3.6 s into a 5 s peek redraws it.
        val plan = WidgetPeekLine.plan(Window(NOW, NOW + 5_000L), NOW + 3_600L)!!
        assertEquals(0.28f, plan.left, 0.001f)
        assertEquals(1_400f, goneAfterMillis(plan), 1f)

        val moved = WidgetPeekLine.plan(Window(NOW, NOW + 13_000L), NOW + 6_500L)!!
        assertEquals(0.5f, moved.left, 0.001f)
        assertEquals(6_500f, goneAfterMillis(moved), 1f)
    }

    @Test
    fun theShortestDrainThatCoversTheWholeReturnIsPlayed() {
        fun drain(millis: Long, elapsed: Long = 0L) = WidgetPeekLine.plan(Window(NOW, NOW + millis), NOW + elapsed)!!.drain
        assertEquals(0, drain(5_000L))
        assertEquals(0, drain(8_000L))
        assertEquals(1, drain(8_001L))
        assertEquals(1, drain(15_000L))
        assertEquals(2, drain(31_000L))
        // A redraw keeps the drain the line started with, however little is left.
        assertEquals(1, drain(15_000L, elapsed = 14_000L))
    }

    @Test
    fun theStripIsNeverNarrowerThanTheWidget() {
        // The line sits at the strip's near end, so a strip under one width would cut it short.
        assertEquals(1f, WidgetPeekLine.plan(Window(NOW, NOW + 8_000L), NOW)!!.stretch, 0f)
        assertEquals(1f, WidgetPeekLine.plan(Window(NOW, NOW + 600_000L), NOW)!!.stretch, 0f)
        assertEquals(1.6f, WidgetPeekLine.plan(Window(NOW, NOW + 5_000L), NOW)!!.stretch, 0.001f)
    }

    @Test
    fun noReturnOrAnOverReturnMeansNoLine() {
        assertNull(WidgetPeekLine.plan(null, NOW))
        assertNull(WidgetPeekLine.plan(Window(NOW, NOW + 999L), NOW))
        assertNull(WidgetPeekLine.plan(Window(NOW, NOW + 5_000L), NOW + 5_000L))
        // A return that is late keeps its empty line away rather than drawing a sliver.
        assertNull(WidgetPeekLine.plan(Window(NOW, NOW + 5_000L), NOW + 6_200L))
        assertNull(WidgetPeekLine.plan(Window(NOW, NOW + 5_000L), NOW + 4_900L))
    }

    @Test
    fun aClockSetBackNeverDrawsMoreThanAFullLine() {
        assertEquals(1f, WidgetPeekLine.plan(Window(NOW, NOW + 5_000L), NOW - 60_000L)!!.left, 0f)
    }

    private companion object {
        const val NOW = 1_791_750_000_000L
        val DRAINS = floatArrayOf(8_000f, 30_000f, 120_000f)
    }
}
