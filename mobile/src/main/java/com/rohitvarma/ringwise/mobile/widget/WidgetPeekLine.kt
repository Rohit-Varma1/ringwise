package com.rohitvarma.ringwise.mobile.widget

import android.view.View
import android.widget.RemoteViews
import com.rohitvarma.ringwise.mobile.R
import kotlin.math.roundToInt

/**
 * The line under a tap-to-flip widget that drains while it shows a later alarm, so the look ahead
 * reads as passing and shows when the first alarm comes back.
 *
 * A widget cannot set how long an animation lasts, only which one plays. So each drain slides a
 * strip off to the left in a fixed time, and the strip is stretched to [Plan.stretch] times the
 * widget's width with the line at its near end: the line is then gone that many times sooner, at
 * the moment the return is due. See `widget_peek_line.xml`.
 *
 * The launcher replays a widget's earlier updates along with each new one, and a replayed start
 * plays the slide again. So the line is not started once and left: every update restates it from
 * the return's own [Window], shortened to what is left, and it picks up where it should be.
 */
internal object WidgetPeekLine {
    /** A pending return, in wall-clock milliseconds: when its line started and when it ends. */
    data class Window(val startedAt: Long, val endsAt: Long)

    /**
     * Which drain to play, how far to stretch its strip so a full line would last the whole
     * [Window], and the share of that line still left to show.
     */
    data class Plan(val drain: Int, val stretch: Float, val left: Float)

    /** How to draw [window]'s line at [now], or null when there is none or too little of it left. */
    fun plan(window: Window?, now: Long): Plan? {
        if (window == null) return null
        val total = window.endsAt - window.startedAt
        val left = (window.endsAt - now).coerceAtMost(total)
        if (total < MIN_MILLIS || left < MIN_LEFT_MILLIS) return null
        val drain = DRAIN_MILLIS.indexOfFirst { it >= total }.takeIf { it >= 0 } ?: DRAIN_MILLIS.lastIndex
        // A return further off than the longest drain gets a line that is gone before it.
        return Plan(drain, (DRAIN_MILLIS[drain].toFloat() / total).coerceAtLeast(1f), left.toFloat() / total)
    }

    /**
     * Shows [window]'s line as it stands at [now], or takes the line away when there is no window.
     * Layouts without the line, such as the Swipe deck's, ignore this.
     */
    fun bind(views: RemoteViews, window: Window?, now: Long = System.currentTimeMillis()) {
        val plan = plan(window, now)
        views.setViewVisibility(R.id.widget_peek_line, if (plan == null) View.GONE else View.VISIBLE)
        if (plan != null) {
            // The strip is [stretch] widgets wide, and the line is [left] of one widget.
            views.setFloat(R.id.widget_peek_span, "setWeightSum", 1f / plan.stretch)
            views.setFloat(STRIPS[plan.drain], "setWeightSum", plan.stretch / plan.left)
            // A new weight sum alone is not laid out again; setting a minimum height always is.
            views.setInt(R.id.widget_peek_span, "setMinimumHeight", 0)
            views.setInt(STRIPS[plan.drain], "setMinimumHeight", 0)
        }
        // Showing a strip plays its slide from the start; the empty frame stops it.
        FLIPPERS.forEachIndexed { index, id ->
            views.setInt(id, "setDisplayedChild", if (index == plan?.drain) 1 else 0)
        }
    }

    /** Keeps the line clear of the glass's corners. */
    fun inset(views: RemoteViews, cornerRadiusDp: Float, density: Float) {
        val side = ((cornerRadiusDp + SIDE_DP) * density).roundToInt()
        views.setViewPadding(R.id.widget_peek_line, side, 0, side, (BOTTOM_DP * density).roundToInt())
    }

    /** How long each flipper's slide lasts, as set in its animation. */
    private val DRAIN_MILLIS = longArrayOf(8_000L, 30_000L, 120_000L)
    private val FLIPPERS = intArrayOf(R.id.widget_peek_drain_8, R.id.widget_peek_drain_30, R.id.widget_peek_drain_120)
    private val STRIPS = intArrayOf(R.id.widget_peek_strip_8, R.id.widget_peek_strip_30, R.id.widget_peek_strip_120)

    private const val MIN_MILLIS = 1_000L
    private const val MIN_LEFT_MILLIS = 150L
    private const val SIDE_DP = 2f
    private const val BOTTOM_DP = 4f
}
