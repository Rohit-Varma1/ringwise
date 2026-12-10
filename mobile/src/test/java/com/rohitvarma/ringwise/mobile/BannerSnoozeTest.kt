package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class BannerSnoozeTest {
    private val choices = listOf(5, 10, 15, 20, 30, 40, 50, 60, 90, 120)

    @Test
    fun labelsReadAsMinutesThenHours() {
        assertEquals("5", BannerSnooze.label(5))
        assertEquals("50", BannerSnooze.label(50))
        assertEquals("1h", BannerSnooze.label(60))
        assertEquals("1½h", BannerSnooze.label(90))
        assertEquals("2h", BannerSnooze.label(120))
        assertEquals("75", BannerSnooze.label(75))
        assertEquals("+30", BannerSnooze.button(30))
        assertEquals("+1½h", BannerSnooze.button(90))
        assertEquals("Snoozed 30 min", BannerSnooze.confirmation(30))
        assertEquals("Snoozed 1½ h", BannerSnooze.confirmation(90))
        assertEquals("Snoozed 2 h", BannerSnooze.confirmation(120))
    }

    @Test
    fun fillStartsOnLastLengthAndHoldingStillKeepsIt() {
        val start = choices.indexOf(30)
        val position = BannerSnooze.fillPosition(start, 0f, 396f, choices.size)
        assertEquals(30, choices[BannerSnooze.fillIndex(position, choices.size)])
    }

    @Test
    fun fillEdgeFollowsTheThumbOneToOne() {
        val width = 396f
        val spacing = (width - 2 * BannerSnooze.FILL_INSET_DP) / (choices.size - 1)
        val start = choices.indexOf(30)
        // Two marks to the left is 15, three to the right is 60.
        assertEquals(15, choices[BannerSnooze.fillIndex(BannerSnooze.fillPosition(start, -2 * spacing, width, choices.size), choices.size)])
        assertEquals(60, choices[BannerSnooze.fillIndex(BannerSnooze.fillPosition(start, 3 * spacing, width, choices.size), choices.size)])
        // The fill edge stays under the thumb: start mark + dx equals the new edge.
        val position = BannerSnooze.fillPosition(start, 50f, width, choices.size)
        val edge = BannerSnooze.FILL_INSET_DP + position * spacing
        assertEquals(BannerSnooze.fillMarkX(start, choices.size, width) + 50f, edge, 0.01f)
    }

    @Test
    fun fillStopsAtBothEnds() {
        val start = choices.indexOf(30)
        assertEquals(5, choices[BannerSnooze.fillIndex(BannerSnooze.fillPosition(start, -900f, 396f, choices.size), choices.size)])
        assertEquals(120, choices[BannerSnooze.fillIndex(BannerSnooze.fillPosition(start, 900f, 396f, choices.size), choices.size)])
    }

    private fun at(position: Float) = choices[BannerSnooze.fillIndex(position, choices.size)]
    private fun rolled(start: Int, dyDp: Float) =
        at(BannerSnooze.pullAdvance(choices.indexOf(start).toFloat(), dyDp, choices.size))

    @Test
    fun rollStartsOnLastLengthAndHoldingStillKeepsIt() {
        assertEquals(20, rolled(20, 0f))
        // A thumb that wobbles less than half a step has not changed anything.
        assertEquals(20, rolled(20, 9f))
        assertEquals(20, rolled(20, -9f))
    }

    @Test
    fun rollUpIsLongerAndDownIsShorterOneLengthPerStep() {
        val step = BannerSnooze.PULL_STEP_DP
        assertEquals(30, rolled(20, -step))
        assertEquals(50, rolled(20, -3 * step))
        assertEquals(15, rolled(20, step))
        assertEquals(5, rolled(20, 3 * step))
        assertEquals(choices.reversed(), (0..9).map { rolled(120, it * step) })
        // A short reach: three lengths up must fit in the 65dp between the banner's button and the
        // top of the screen.
        assertTrue(3 * step <= 65f)
    }

    @Test
    fun rollTurnsBackAtOnceAfterOvershootingAnEnd() {
        // Pushed far past the longest, then one step back down: it is one length shorter at once.
        var position = BannerSnooze.pullAdvance(choices.indexOf(20).toFloat(), -900f, choices.size)
        assertEquals(120, at(position))
        position = BannerSnooze.pullAdvance(position, BannerSnooze.PULL_STEP_DP, choices.size)
        assertEquals(90, at(position))
        position = BannerSnooze.pullAdvance(position, 900f, choices.size)
        assertEquals(5, at(position))
        assertEquals(10, at(BannerSnooze.pullAdvance(position, -BannerSnooze.PULL_STEP_DP, choices.size)))
        assertEquals(0f, BannerSnooze.pullAdvance(0f, -300f, 1), 0f)
    }

    @Test
    fun rollAtTheTopOfTheScreenClimbsOneLengthAtATimeToTheLongest() {
        // Only at the screen's top edge: the banner's button (about 65dp down) and anything in
        // the middle of a page never climb by themselves, so the thumb can stop on any length.
        assertTrue(BannerSnooze.pullClimbs(5f))
        assertTrue(BannerSnooze.pullClimbs(24f))
        assertTrue(!BannerSnooze.pullClimbs(25f))
        assertTrue(!BannerSnooze.pullClimbs(65f))
        // From the button to the edge is two lengths by thumb; the rest it climbs.
        var position = BannerSnooze.pullAdvance(choices.indexOf(20).toFloat(), -(65f - BannerSnooze.PULL_CLIMB_EDGE_DP), choices.size)
        val seen = (0..5).map { at(position).also { position = BannerSnooze.pullClimb(position, choices.size) } }
        assertEquals(listOf(40, 50, 60, 90, 120, 120), seen)
        // Coming back down after a climb goes shorter from where it climbed to.
        assertEquals(90, at(BannerSnooze.pullAdvance(position, BannerSnooze.PULL_STEP_DP, choices.size)))
    }

    @Test
    fun rollCancelsOnlyWellToTheLeft() {
        assertTrue(BannerSnooze.pullCancels(-65f))
        assertTrue(!BannerSnooze.pullCancels(-63f))
        assertTrue(!BannerSnooze.pullCancels(130f))
        assertEquals("40 min", BannerSnooze.pullLabel(40))
        assertEquals("1½ h", BannerSnooze.pullLabel(90))
    }

    @Test
    fun fanUsesOneArcForFewLengthsAndTwoForMany() {
        assertEquals(setOf(BannerSnooze.FAN_SINGLE_DP), BannerSnooze.fanLayout(5).map { it.radiusDp }.toSet())
        val ten = BannerSnooze.fanLayout(10)
        assertEquals(10, ten.size)
        assertEquals(5, ten.count { it.radiusDp == BannerSnooze.FAN_INNER_DP })
        assertEquals((0 until 10).toList(), ten.map { it.index })
        // Shorter lengths sit on the inner arc.
        assertTrue(ten.take(5).all { it.radiusDp == BannerSnooze.FAN_INNER_DP })
    }

    @Test
    fun fanCirclesOnTheSameArcDoNotOverlap() {
        for (count in listOf(5, 10)) {
            val slots = BannerSnooze.fanLayout(count)
            slots.groupBy { it.radiusDp }.values.forEach { ring ->
                ring.zipWithNext().forEach { (a, b) ->
                    val (ax, ay) = BannerSnooze.fanOffset(a)
                    val (bx, by) = BannerSnooze.fanOffset(b)
                    assertTrue("count $count gap", hypot(ax - bx, ay - by) >= BannerSnooze.FAN_CHIP_DP)
                }
            }
        }
    }

    @Test
    fun fanFlickPicksTheCircleItPointsAt() {
        val slots = BannerSnooze.fanLayout(choices.size)
        for (slot in slots) {
            val (x, y) = BannerSnooze.fanOffset(slot)
            assertEquals("flick to ${choices[slot.index]}", slot.index, BannerSnooze.fanPick(slots, x, y))
            // Slightly short of the circle still counts.
            assertEquals(slot.index, BannerSnooze.fanPick(slots, x * 0.85f, y * 0.85f))
        }
    }

    @Test
    fun fanPicksNothingNearTheMiddleOrBetweenCircles() {
        val slots = BannerSnooze.fanLayout(choices.size)
        assertNull(BannerSnooze.fanPick(slots, 10f, 20f))
        // Straight up is nowhere near the arc.
        assertNull(BannerSnooze.fanPick(slots, 0f, -90f))
        // Half way between two inner circles.
        val mid = (slots[1].angleDeg + slots[2].angleDeg) / 2
        val r = Math.toRadians(mid.toDouble())
        val pick = BannerSnooze.fanPick(slots, (cos(r) * 100).toFloat(), (sin(r) * 100).toFloat())
        assertTrue(pick == null || pick == 1 || pick == 2)
    }

    @Test
    fun fanReachCoversTheLowestCircle() {
        val slots = BannerSnooze.fanLayout(10)
        val lowest = slots.maxOf { BannerSnooze.fanOffset(it).second }
        assertTrue(BannerSnooze.fanReachBelowDp(slots) >= lowest + BannerSnooze.FAN_CHIP_DP / 2)
    }
}
