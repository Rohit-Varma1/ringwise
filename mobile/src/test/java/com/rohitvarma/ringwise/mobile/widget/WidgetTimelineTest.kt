package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetTimelineTest {
    private fun minutes(value: Long) = value * 60_000L

    // The card without its clock, and a 1.18em clock line, as on the phone.
    private fun plan(spaceDp: Float, later: Int = 9, maxClockSp: Float = 30f, pickerOpen: Boolean = false) =
        WidgetTimeline.plan(spaceDp, cardBaseDp = 54f, clockDpPerSp = 1.18f, clockRange = 18f..maxClockSp,
            comfortClockSp = 24f, gapDp = 14f, later = later, pickerOpen = pickerOpen)

    @Test
    fun rohitsWidgetKeepsThreeRowsAndGrowsTheClock() {
        // 201dp tall: 167dp between the now line and the bottom padding.
        val plan = plan(167f, maxClockSp = 27f)
        assertEquals(3, plan.rows)
        assertEquals(27f, plan.clockSp, 0.01f)
        val leftover = 167f - 14f - 3 * 22f - 54f - 27f * 1.18f
        assertEquals(22f + leftover / 3, plan.rowDp, 0.01f)
        assertEquals(167f - 14f - 3 * plan.rowDp, plan.cardDp, 0.01f)
    }

    @Test
    fun aRowWinsOverABiggerClock() {
        // Room for a 30sp clock over two rows, or a 24sp one over three: three rows.
        val plan = plan(165f)
        assertEquals(3, plan.rows)
        assertEquals((165f - 14f - 66f - 54f) / 1.18f, plan.clockSp, 0.01f)
        assertEquals(22f, plan.rowDp, 0.01f)
    }

    @Test
    fun spareHeightGrowsTheClockThenRowsThenTheCard() {
        val roomy = plan(260f, later = 2)
        assertEquals(2, roomy.rows)
        assertEquals(30f, roomy.clockSp, 0.01f)
        assertEquals(WidgetTimeline.ROW_MAX_DP, roomy.rowDp, 0.01f)
        assertEquals(260f - 14f - 2 * WidgetTimeline.ROW_MAX_DP, roomy.cardDp, 0.01f)
        assertEquals(WidgetTimeline.MAX_ROWS, plan(400f).rows)
    }

    @Test
    fun theCardTakesEverythingWithoutRows() {
        assertEquals(WidgetTimeline.Plan(0, 0f, 167f, 30f), plan(167f, later = 0))
        // Too short for a row under a comfortable clock: the clock shrinks before a row squeezes in.
        val short = plan(80f)
        assertEquals(0, short.rows)
        assertEquals((80f - 54f) / 1.18f, short.clockSp, 0.01f)
    }

    @Test
    fun theDelayGridKeepsTheClockSize() {
        val closed = plan(167f, maxClockSp = 27f)
        val open = plan(167f, maxClockSp = 27f, pickerOpen = true)
        assertEquals(WidgetTimeline.Plan(0, 0f, 167f, closed.clockSp), open)
    }

    @Test
    fun gapReadsLikeSpeech() {
        assertEquals("at the same time", WidgetTimeline.gapLabel(0L))
        assertEquals("at the same time", WidgetTimeline.gapLabel(30_000L))
        assertEquals("10 min later", WidgetTimeline.gapLabel(minutes(10)))
        assertEquals("59 min later", WidgetTimeline.gapLabel(minutes(59)))
        assertEquals("1h later", WidgetTimeline.gapLabel(minutes(60)))
        assertEquals("1h 20m later", WidgetTimeline.gapLabel(minutes(80)))
        assertEquals("9h 10m later", WidgetTimeline.gapLabel(minutes(550)))
        assertEquals("1d later", WidgetTimeline.gapLabel(minutes(24 * 60)))
        assertEquals("1d 3h later", WidgetTimeline.gapLabel(minutes(27 * 60 + 15)))
    }
}
