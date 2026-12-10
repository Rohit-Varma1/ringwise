package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetUndoCueTest {
    private val white = 0xFFFFFFFF.toInt()
    private val dark = 0xFF10131A.toInt()

    @Test fun aLightAlarmColourGetsADarkArrowAndABrightSheen() {
        val colors = WidgetUndoCue.colors(0xFFFFB45C.toInt())
        assertEquals(0xFFFFB45C.toInt(), colors.fill)
        assertEquals(dark, colors.ink)
        assertEquals(white, colors.sheen)
        assertEquals(120, colors.sheenAlpha)
    }

    @Test fun aDarkAlarmColourGetsAWhiteArrow() {
        assertEquals(white, WidgetUndoCue.colors(0xFF2A1F6B.toInt()).ink)
    }

    @Test fun aWhiteChipDimsBecauseWhiteCannotBrightenIt() {
        // Aurora and Tide fill the chip white, and so does an alarm with no category colour.
        val colors = WidgetUndoCue.colors(white)
        assertEquals(dark, colors.ink)
        assertEquals(0xFF000000.toInt(), colors.sheen)
        assertEquals(60, colors.sheenAlpha)
    }

    @Test fun aTranslucentColourStillFillsTheChipSolidly() {
        assertEquals(0xFF7DE3C4.toInt(), WidgetUndoCue.colors(0x997DE3C4.toInt()).fill)
    }

    @Test fun shimmerNeedsAndroid12AndFallsBackToBeatBelowIt() {
        assertEquals(WidgetUndoStyle.SHIMMER, WidgetUndoCue.supported(WidgetUndoStyle.SHIMMER, sdk = 31))
        assertEquals(WidgetUndoStyle.BEAT, WidgetUndoCue.supported(WidgetUndoStyle.SHIMMER, sdk = 30))
        assertEquals(WidgetUndoStyle.GLOW, WidgetUndoCue.supported(WidgetUndoStyle.GLOW, sdk = 26))
    }

    @Test fun anUnknownOrMissingStyleIsBeat() {
        assertEquals(WidgetUndoStyle.BEAT, WidgetUndoStyle.parse(null))
        assertEquals(WidgetUndoStyle.BEAT, WidgetUndoStyle.parse("SPARKLE"))
        assertEquals(WidgetUndoStyle.ORBIT, WidgetUndoStyle.parse("ORBIT"))
    }

    @Test fun timerStepsThroughItsTwelveRingsOverTheWindow() {
        // Rohit's 2-second skip: a ring every 166 ms.
        val skip = WidgetUndoCue.Countdown(startedAt = 10_000, endsAt = 12_000)
        assertEquals(166 to 0, WidgetUndoCue.timerStep(skip, now = 10_000))
        assertEquals(166 to 6, WidgetUndoCue.timerStep(skip, now = 11_000))
        // Past the deadline it rests on the first empty frame instead of wrapping to a full ring.
        assertEquals(166 to 12, WidgetUndoCue.timerStep(skip, now = 13_500))
    }

    @Test fun aRedrawPartWayThroughPicksUpWhereTheTimeIs() {
        val move = WidgetUndoCue.Countdown(startedAt = 0, endsAt = 8_000)
        assertEquals(666 to 3, WidgetUndoCue.timerStep(move, now = 2_100))
        // Frames run 30 down to 1: with 5.9 s left the badge shows 6.
        assertEquals(24, WidgetUndoCue.secondsFrame(move, now = 2_100))
    }

    @Test fun secondsShowsTheWholeSecondsLeftThenNothing() {
        val skip = WidgetUndoCue.Countdown(startedAt = 0, endsAt = 2_000)
        assertEquals(28, WidgetUndoCue.secondsFrame(skip, now = 0))       // "2"
        assertEquals(29, WidgetUndoCue.secondsFrame(skip, now = 1_000))   // "1"
        assertEquals(30, WidgetUndoCue.secondsFrame(skip, now = 2_000))   // first empty frame
        assertEquals(30, WidgetUndoCue.secondsFrame(skip, now = 9_000))
    }

    @Test fun timerAndSecondsNeedADeadline() {
        // A panel holds Undo until it closes, so there is nothing to count: both show Beat.
        assertEquals(WidgetUndoStyle.BEAT, WidgetUndoCue.supported(WidgetUndoStyle.TIMER, timed = false))
        assertEquals(WidgetUndoStyle.BEAT, WidgetUndoCue.supported(WidgetUndoStyle.SECONDS, timed = false))
        assertEquals(WidgetUndoStyle.TIMER, WidgetUndoCue.supported(WidgetUndoStyle.TIMER, timed = true))
        assertEquals(WidgetUndoStyle.GLOW, WidgetUndoCue.supported(WidgetUndoStyle.GLOW, sdk = 31, timed = false))
    }

    private fun move(startedAt: Long, expiresAt: Long, settled: Boolean) =
        WidgetMoveUndo.Move("dose", 1L, fromEffectiveAt = 2L, toEffectiveAt = 3L, expiresAt, startedAt, settled)

    @Test fun aSkipCountsItsUndoDurationUpToWhenTheCardsMoveOn() {
        assertEquals(WidgetUndoCue.Countdown(8_000, 10_000),
            WidgetUndoCue.countdown(null, heldUntil = 10_000, undoMillis = 2_000, moveWindowMillis = 8_000))
    }

    @Test fun aPanelsSkipHasNothingToCount() {
        assertEquals(null, WidgetUndoCue.countdown(null, heldUntil = null, undoMillis = 2_000, moveWindowMillis = 8_000))
    }

    @Test fun aFarMoveCountsFromTheTapThroughItsHoldAndItsNewPage() {
        // Rohit's case: a 5-second Undo duration and a +6h move. The card keeps its old slot for 5
        // seconds and Undo then stays 8 more on the alarm's new page, so the ring covers 13.
        val held = move(startedAt = 1_000, expiresAt = 31_000, settled = false)
        assertEquals(WidgetUndoCue.Countdown(1_000, 14_000),
            WidgetUndoCue.countdown(held, heldUntil = 6_000, undoMillis = 5_000, moveWindowMillis = 8_000))
        // On the new page the count carries on from the tap, not from the jump.
        val followed = move(startedAt = 1_000, expiresAt = 14_300, settled = true)
        assertEquals(WidgetUndoCue.Countdown(1_000, 14_300),
            WidgetUndoCue.countdown(followed, heldUntil = null, undoMillis = 5_000, moveWindowMillis = 8_000))
    }

    @Test fun aMoveNeitherHeldNorFollowedYetHasNoDeadline() {
        val fresh = move(startedAt = 1_000, expiresAt = 31_000, settled = false)
        assertEquals(null, WidgetUndoCue.countdown(fresh, heldUntil = null, undoMillis = 5_000, moveWindowMillis = 8_000))
    }
}
