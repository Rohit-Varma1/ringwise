package com.rohitvarma.ringwise.mobile.widget

import android.content.res.ColorStateList
import android.os.Build
import android.widget.RemoteViews
import com.rohitvarma.ringwise.mobile.R

/** How the Skip chip draws attention while it offers Undo. [BEAT] is the original. */
enum class WidgetUndoStyle {
    BEAT, RIPPLE, ORBIT, GLOW, SHIMMER, HEARTBEAT,

    /** A ring round the chip drains as the time to undo runs out. */
    TIMER,

    /** A badge on the chip counts down the seconds left. */
    SECONDS,

    /** Colour only, nothing moves. */
    STILL;

    companion object {
        fun parse(name: String?): WidgetUndoStyle = entries.firstOrNull { it.name == name } ?: BEAT
    }
}

/**
 * Marks the Skip chip while it offers Undo, so a passing offer does not look like the usual
 * button: the chip takes the alarm's colour and moves in the widget's [WidgetUndoStyle].
 */
internal object WidgetUndoCue {
    /** [sheen] is opaque; [sheenAlpha] is how strongly it shows at the top of a beat. */
    data class Colors(val fill: Int, val ink: Int, val sheen: Int, val sheenAlpha: Int)

    /** The fill keeps [argb]'s colour; the arrow and the sheen take whichever shade shows on it. */
    fun colors(argb: Int): Colors {
        val fill = argb or OPAQUE
        val ink = widgetColorText(fill.toLong() and 0xFFFFFFFFL)
        // White cannot brighten a near-white chip, so that one dims instead.
        val pale = (0..2).all { ((fill shr (it * 8)) and 255) >= PALE_CHANNEL }
        return if (pale) Colors(fill, ink, BLACK, DIM_ALPHA) else Colors(fill, ink, WHITE, BRIGHT_ALPHA)
    }

    /** An Undo's window, in wall-clock milliseconds, for the styles that show it running out. */
    data class Countdown(val startedAt: Long, val endsAt: Long) {
        fun orNullIfEmpty(): Countdown? = takeIf { endsAt > startedAt }
    }

    /**
     * How long Undo is on offer for the card being drawn, or null when it has no deadline.
     *
     * A skip's Undo ends when the home screen's cards move on ([heldUntil]); a panel holds its cards
     * until it closes, so there it has none. A move's Undo outlasts that: the card first keeps its
     * slot until [heldUntil], then the widget follows the alarm to its page and offers Undo there
     * for [moveWindowMillis] more. So a move counts from when it was made to the end of both, and
     * the count carries on across the jump instead of starting again.
     */
    fun countdown(move: WidgetMoveUndo.Move?, heldUntil: Long?, undoMillis: Long, moveWindowMillis: Long): Countdown? = when {
        move != null && heldUntil != null -> Countdown(move.startedAt, heldUntil + moveWindowMillis)
        move != null && move.settled -> Countdown(move.startedAt, move.expiresAt)
        // Not held and not yet followed: only the focus window is known, which is no deadline.
        move != null -> null
        else -> heldUntil?.let { Countdown(it - undoMillis, it) }
    }?.orNullIfEmpty()

    /**
     * The style this Undo can be drawn in. Shimmer clips its band to the chip, which needs Android
     * 12. Timer and Seconds need a deadline: an Undo without one ([timed] false, as in a panel
     * that holds it until it closes) has nothing to count, so both fall back to Beat.
     */
    fun supported(style: WidgetUndoStyle, sdk: Int = Build.VERSION.SDK_INT, timed: Boolean = true): WidgetUndoStyle = when {
        style == WidgetUndoStyle.SHIMMER && sdk < Build.VERSION_CODES.S -> WidgetUndoStyle.BEAT
        (style == WidgetUndoStyle.TIMER || style == WidgetUndoStyle.SECONDS) && !timed -> WidgetUndoStyle.BEAT
        else -> style
    }

    /** Timer: how long each of its rings shows, and which one is due [now]. */
    fun timerStep(countdown: Countdown, now: Long): Pair<Int, Int> {
        val interval = ((countdown.endsAt - countdown.startedAt) / TIMER_RINGS).coerceAtLeast(40L)
        return interval.toInt() to ((now - countdown.startedAt) / interval).coerceIn(0L, TIMER_RINGS.toLong()).toInt()
    }

    /** Seconds: the frame showing the whole seconds left [now]; past the last number, the first empty one. */
    fun secondsFrame(countdown: Countdown, now: Long): Int {
        val left = ((countdown.endsAt - now + 999L) / 1_000L).coerceIn(0L, SECONDS_MAX.toLong()).toInt()
        return SECONDS_MAX - left
    }

    /** Styles that grow past the chip have a second layout for a [wide] chip, which grows less sideways. */
    fun layout(style: WidgetUndoStyle, wide: Boolean): Int = when (style) {
        WidgetUndoStyle.BEAT -> R.layout.widget_undo_cue_beat
        WidgetUndoStyle.RIPPLE -> if (wide) R.layout.widget_undo_cue_ripple_wide else R.layout.widget_undo_cue_ripple
        WidgetUndoStyle.ORBIT -> R.layout.widget_undo_cue_orbit
        WidgetUndoStyle.GLOW -> if (wide) R.layout.widget_undo_cue_glow_wide else R.layout.widget_undo_cue_glow
        WidgetUndoStyle.SHIMMER -> R.layout.widget_undo_cue_shimmer
        WidgetUndoStyle.HEARTBEAT -> if (wide) R.layout.widget_undo_cue_heart_wide else R.layout.widget_undo_cue_heart
        WidgetUndoStyle.TIMER -> if (wide) R.layout.widget_undo_cue_timer_wide else R.layout.widget_undo_cue_timer
        WidgetUndoStyle.SECONDS -> R.layout.widget_undo_cue_seconds
        WidgetUndoStyle.STILL -> R.layout.widget_undo_cue_still
    }

    /**
     * Adds the cue to the chip. [pop] plays the arrow's pop-in; pass it once per Undo offer.
     * [countdown] is the Undo's window when it has a deadline; Timer and Seconds start from where
     * [now] falls in it, so a redraw part-way keeps the right time.
     */
    fun attach(views: RemoteViews, packageName: String, argb: Int, pop: Boolean,
        style: WidgetUndoStyle = WidgetUndoStyle.BEAT, wide: Boolean = false, countdown: Countdown? = null,
        now: Long = System.currentTimeMillis()) {
        views.removeAllViews(R.id.widget_undo_cue_slot)
        val drawn = supported(style, timed = countdown != null)
        val cue = RemoteViews(packageName, layout(drawn, wide))
        if (drawn == WidgetUndoStyle.TIMER && countdown != null) {
            val (interval, ring) = timerStep(countdown, now)
            TIMER_RING_IDS.forEachIndexed { index, id ->
                cue.setInt(id, "setImageLevel", 10_000 * (TIMER_RINGS - index) / TIMER_RINGS)
            }
            cue.setInt(R.id.widget_undo_timer, "setFlipInterval", interval)
            cue.setDisplayedChild(R.id.widget_undo_timer, ring)
        }
        if (drawn == WidgetUndoStyle.SECONDS && countdown != null) {
            cue.setDisplayedChild(R.id.widget_undo_seconds, secondsFrame(countdown, now))
        }
        // Displaying the first child on a freshly inflated flipper plays its animation at once,
        // instead of after the first interval. A style without that flipper ignores the call.
        for (id in START_AT_ONCE) cue.setDisplayedChild(id, 0)
        if (pop) cue.setDisplayedChild(R.id.widget_undo_arrow_pop, 0)
        views.addView(R.id.widget_undo_cue_slot, cue)
        tint(views, argb, drawn, wide)
    }

    /** Recolours an attached cue; does nothing on a card without one. */
    fun tint(views: RemoteViews, argb: Int, style: WidgetUndoStyle = WidgetUndoStyle.BEAT, wide: Boolean = false) {
        val colors = colors(argb)
        // Timer's ring goes round the chip in the chip's colour; inside a wide chip it takes the arrow's.
        val ring = if (wide) colors.ink else colors.fill
        views.setInt(R.id.widget_undo_timer_track, "setColorFilter", ring)
        for (id in TIMER_RING_IDS) views.setInt(id, "setColorFilter", ring)
        // Orbit only tints the chip, so its arrow wears the colour instead of sitting on it.
        val arrow = if (supported(style) == WidgetUndoStyle.ORBIT) {
            widgetAccentOnGlass(colors.fill.toLong() and 0xFFFFFFFFL)
        } else colors.ink
        views.setInt(R.id.widget_undo_fill, "setColorFilter", colors.fill)
        views.setInt(R.id.widget_undo_arrow, "setColorFilter", arrow)
        // A colour filter keeps the shape's own alpha, so the sheen's strength is set apart.
        views.setInt(R.id.widget_undo_sheen, "setColorFilter", colors.sheen)
        views.setInt(R.id.widget_undo_sheen, "setImageAlpha", colors.sheenAlpha)
        for (id in HALOS) views.setInt(id, "setColorFilter", colors.fill)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val tint = ColorStateList.valueOf(colors.fill)
            views.setColorStateList(R.id.widget_undo_orbit, "setIndeterminateTintList", tint)
            // Shimmer's flipper is the chip's fill, so that its outline can clip the band.
            views.setColorStateList(R.id.widget_undo_shimmer, "setBackgroundTintList", tint)
        }
    }

    private val START_AT_ONCE = intArrayOf(R.id.widget_undo_pulse, R.id.widget_undo_ring_a,
        R.id.widget_undo_glow, R.id.widget_undo_heart, R.id.widget_undo_shimmer)
    private val HALOS = intArrayOf(R.id.widget_undo_ring, R.id.widget_undo_ring_2, R.id.widget_undo_halo)
    private val TIMER_RING_IDS = intArrayOf(R.id.widget_undo_timer_0, R.id.widget_undo_timer_1, R.id.widget_undo_timer_2,
        R.id.widget_undo_timer_3, R.id.widget_undo_timer_4, R.id.widget_undo_timer_5, R.id.widget_undo_timer_6,
        R.id.widget_undo_timer_7, R.id.widget_undo_timer_8, R.id.widget_undo_timer_9, R.id.widget_undo_timer_10,
        R.id.widget_undo_timer_11)

    /** Timer's rings and Seconds' numbers, as laid out in their cue layouts. */
    const val TIMER_RINGS = 12
    const val SECONDS_MAX = 30

    private const val OPAQUE = 0xFF shl 24
    private const val PALE_CHANNEL = 215
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val BRIGHT_ALPHA = 120
    private const val DIM_ALPHA = 60
}
