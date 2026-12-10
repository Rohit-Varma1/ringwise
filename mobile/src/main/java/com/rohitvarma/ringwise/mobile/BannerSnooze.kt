package com.rohitvarma.ringwise.mobile

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure maths behind the ringing banner's snooze slides, kept free of Compose so it can be unit
 * tested. All distances are in dp; angles are degrees with 0 pointing right and 90 pointing down.
 */
object BannerSnooze {

    /** Short label for a length: "30", "1h", "1½h". */
    fun label(minutes: Int): String = when {
        minutes < 60 -> "$minutes"
        minutes % 60 == 0 -> "${minutes / 60}h"
        minutes % 60 == 30 -> "${minutes / 60}½h"
        else -> "$minutes"
    }

    /** Text on the snooze button: "+30", "+1h". */
    fun button(minutes: Int): String = "+" + label(minutes)

    /** What the banner says once a snooze has gone through. */
    fun confirmation(minutes: Int): String = when {
        minutes < 60 -> "Snoozed $minutes min"
        minutes % 60 == 0 -> "Snoozed ${minutes / 60} h"
        minutes % 60 == 30 -> "Snoozed ${minutes / 60}½ h"
        else -> "Snoozed $minutes min"
    }

    // ---- Fill ----

    /** Distance the fill's edge keeps from each end of the island, where the end marks sit. */
    const val FILL_INSET_DP = 22f

    /** Slide this far up off the button and let go to cancel. */
    const val CANCEL_UP_DP = 36f

    /**
     * Where the fill edge sits, as a position along the marks (0 = first length). It starts on the
     * last-used length and then follows the thumb one-to-one, so holding still keeps that length.
     */
    fun fillPosition(startIndex: Int, dxDp: Float, islandWidthDp: Float, count: Int): Float {
        if (count <= 1) return 0f
        val spacing = (islandWidthDp - 2 * FILL_INSET_DP) / (count - 1)
        if (spacing <= 0f) return startIndex.toFloat()
        return (startIndex + dxDp / spacing).coerceIn(0f, (count - 1).toFloat())
    }

    fun fillIndex(position: Float, count: Int): Int =
        position.roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

    /** Left edge of a mark's centre within the island. */
    fun fillMarkX(index: Int, count: Int, islandWidthDp: Float): Float =
        if (count <= 1) islandWidthDp / 2 else
            FILL_INSET_DP + index * (islandWidthDp - 2 * FILL_INSET_DP) / (count - 1)

    // ---- Roll ----

    /** Thumb travel for one length. */
    const val PULL_STEP_DP = 20f

    /**
     * The banner sits about 65dp under the top of the screen, so there is no room to push up for
     * every length. A thumb that has reached the top of the screen, within this distance of its
     * edge, keeps climbing by itself, one length every [PULL_CLIMB_MS]. Anywhere lower the length
     * only follows the thumb, so it can stop on any length and stay there.
     */
    const val PULL_CLIMB_EDGE_DP = 24f
    const val PULL_CLIMB_MS = 300L

    /** Slide this far left of where the thumb went down and let go to cancel. */
    const val PULL_CANCEL_LEFT_DP = 64f

    /**
     * The new position along the lengths (0 = first) after the thumb moved [movedDyDp] further
     * down (negative is up): up is longer, down is shorter, one length per [PULL_STEP_DP]. It
     * moves from where it is, so turning back at either end takes effect at once.
     */
    fun pullAdvance(position: Float, movedDyDp: Float, count: Int): Float {
        if (count <= 1) return 0f
        return (position - movedDyDp / PULL_STEP_DP).coerceIn(0f, (count - 1).toFloat())
    }

    /** One more length for a thumb held at the top of the screen. */
    fun pullClimb(position: Float, count: Int): Float =
        (position + 1f).coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())

    /** Whether the thumb, this far below the top of the screen, has run out of room to push up. */
    fun pullClimbs(screenYDp: Float): Boolean = screenYDp <= PULL_CLIMB_EDGE_DP

    fun pullCancels(dxDp: Float): Boolean = dxDp < -PULL_CANCEL_LEFT_DP

    /** The big text while pulling: "40 min", "1½ h". */
    fun pullLabel(minutes: Int): String = confirmation(minutes).removePrefix("Snoozed ")

    // ---- Fan ----

    data class FanSlot(val index: Int, val angleDeg: Float, val radiusDp: Float)

    /** The arc runs from left-and-slightly-down round to down-and-slightly-right. */
    const val FAN_FROM_DEG = 160f
    const val FAN_TO_DEG = 52f
    const val FAN_INNER_DP = 100f
    const val FAN_OUTER_DP = 158f
    const val FAN_SINGLE_DP = 128f
    const val FAN_CHIP_DP = 42f

    /** Up to six lengths sit on one arc; more are split, shorter ones on an inner arc. */
    fun fanLayout(count: Int): List<FanSlot> {
        if (count <= 0) return emptyList()
        if (count <= 6) return arc(0, count, FAN_SINGLE_DP)
        val inner = ceil(count / 2.0).toInt()
        return arc(0, inner, FAN_INNER_DP) + arc(inner, count - inner, FAN_OUTER_DP)
    }

    private fun arc(first: Int, size: Int, radius: Float): List<FanSlot> =
        List(size) { i ->
            val angle = if (size == 1) (FAN_FROM_DEG + FAN_TO_DEG) / 2 else
                FAN_FROM_DEG + (FAN_TO_DEG - FAN_FROM_DEG) * i / (size - 1)
            FanSlot(first + i, angle, radius)
        }

    /** Offset of a slot's centre from the thumb's starting point. */
    fun fanOffset(slot: FanSlot): Pair<Float, Float> {
        val radians = Math.toRadians(slot.angleDeg.toDouble())
        return (cos(radians) * slot.radiusDp).toFloat() to (sin(radians) * slot.radiusDp).toFloat()
    }

    /** Below this distance from where the thumb went down, nothing is picked. */
    const val FAN_DEAD_ZONE_DP = 40f

    /**
     * The slot the thumb is flicking toward, or null while it is still near the middle or between
     * two lengths. With two arcs, a longer flick reaches the outer one.
     */
    fun fanPick(slots: List<FanSlot>, dxDp: Float, dyDp: Float): Int? {
        val distance = hypot(dxDp, dyDp)
        if (slots.isEmpty() || distance < FAN_DEAD_ZONE_DP) return null
        val radii = slots.map { it.radiusDp }.distinct().sorted()
        val ring = if (radii.size == 1) radii[0] else
            if (distance < (radii[0] + radii[1]) / 2) radii[0] else radii[1]
        val onRing = slots.filter { it.radiusDp == ring }
        val angle = Math.toDegrees(atan2(dyDp, dxDp).toDouble()).toFloat()
        val step = if (onRing.size > 1) abs(onRing[1].angleDeg - onRing[0].angleDeg) else 40f
        val tolerance = (step / 2f + 2f).coerceAtMost(16f)
        val best = onRing.minBy { angleGap(angle, it.angleDeg) }
        return if (angleGap(angle, best.angleDeg) <= tolerance) best.index else null
    }

    private fun angleGap(a: Float, b: Float): Float {
        val d = abs(((a - b) % 360f + 540f) % 360f - 180f)
        return d
    }

    /** Height the window must grow by, below the island, so the whole fan shows. */
    fun fanReachBelowDp(slots: List<FanSlot>): Float =
        slots.maxOfOrNull { fanOffset(it).second } ?.plus(FAN_CHIP_DP / 2 + 8f) ?: 0f
}
