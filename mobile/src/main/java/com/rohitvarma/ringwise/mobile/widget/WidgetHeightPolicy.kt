package com.rohitvarma.ringwise.mobile.widget

/**
 * Launcher widgets reveal complete alarm rows when their width, height, and text size allow it.
 * Below that threshold, the accepted single-card growth leaves transparent clearance underneath.
 * Explicit card heights retain that single-card behavior. Freeform panels have an independent
 * row-height policy and continue to use all available collection space.
 */
object WidgetHeightPolicy {

    /** Complete launcher rows, with room for the label, clock, and all three actions. */
    fun launcherRowCount(
        rawHeightDp: Float,
        widthDp: Float,
        fontScale: Float,
        requestedHeightDp: Float = 0f,
    ): Int {
        // An explicit single-card height remains an override. Narrow widgets and larger text
        // should keep one readable alarm instead of losing controls to make a second one fit.
        val textScale = fontScale.coerceAtLeast(1f)
        if (requestedHeightDp > 0f || widthDp < 196f * textScale) return 1
        return (rawHeightDp / (96f * textScale)).toInt().coerceIn(1, 3)
    }

    /** Up Next: rows for the alarms after the next one, each a single line. */
    const val UP_NEXT_ROW_DP = 29f

    /** Up Next: the strip under the rows that holds the page dots. */
    const val UP_NEXT_FOOTER_DP = 12f
    const val UP_NEXT_MAX_ROWS = 4

    /**
     * How many single-line rows fit under Up Next's card. The card keeps at least the height a
     * launcher row card needs (more on a narrow widget, where its chips sit under the clock), and
     * every complete row beyond that shows one more alarm.
     */
    fun upNextRowCount(rawHeightDp: Float, widthDp: Float, fontScale: Float): Int {
        val textScale = fontScale.coerceAtLeast(1f)
        val cardMin = (if (widthDp < UP_NEXT_INLINE_ACTIONS_MIN_WIDTH_DP * textScale) 124f else 96f) * textScale
        return ((rawHeightDp - cardMin - UP_NEXT_FOOTER_DP) / (UP_NEXT_ROW_DP * textScale)).toInt()
            .coerceIn(0, UP_NEXT_MAX_ROWS)
    }

    /** Below this width the card's chips leave the clock row and take their own row. */
    private const val UP_NEXT_INLINE_ACTIONS_MIN_WIDTH_DP = 212f

    /** Host option set by GestureControl's freeform panel. Ordinary launchers never set this. */
    const val FREEFORM_HOST_OPTION =
        "com.rohitvarma.gesturecontrol.option.FREEFORM_WIDGET_HOST"

    /** A readable multi-alarm row that lets a tall freeform widget reveal several alarms. */
    const val FREEFORM_DEFAULT_CARD_HEIGHT_DP = 150f

    /** Default share of every extra row that is added to the card (the "Balanced" preset). */
    const val DEFAULT_GROWTH_FRACTION = 0.32f

    /** Widest and narrowest growth a user can pick in widget settings. */
    const val MIN_GROWTH_FRACTION = 0.10f
    const val MAX_GROWTH_FRACTION = 1.00f

    /** Absolute floor so a card can never become unusably small. */
    private const val ABSOLUTE_MIN_CARD_DP = 64f

    /** Hard cap for the inferred single-row height, protecting against bogus option values. */
    private const val MAX_SINGLE_ROW_DP = 220f

    /**
     * Resolves the height the frosted card should occupy inside a widget of [rawHeightDp].
     *
     * @param rawHeightDp full height the launcher currently gives the widget.
     * @param singleRowDp smallest height this widget has ever been given (one grid row).
     * @param requestedHeightDp explicit card height from widget settings, or 0 for automatic steps.
     * @param growthFraction how much of every extra row is added to the card, 0.1 (snug) to 1.0
     *   (the card fills the row).
     */
    fun cardHeightDp(
        rawHeightDp: Float,
        singleRowDp: Float,
        requestedHeightDp: Float,
        growthFraction: Float = DEFAULT_GROWTH_FRACTION,
    ): Float {
        val raw = rawHeightDp.coerceAtLeast(1f)
        val baseFloor = singleRowDp.coerceIn(ABSOLUTE_MIN_CARD_DP, MAX_SINGLE_ROW_DP)
        val base = baseFloor.coerceAtMost(raw)
        val growth = growthFraction.coerceIn(MIN_GROWTH_FRACTION, MAX_GROWTH_FRACTION)
        val automatic = base + (raw - base) * growth
        val desired = if (requestedHeightDp > 0f) requestedHeightDp else automatic
        return desired.coerceIn(base, raw)
    }

    /**
     * Freeform hosts have continuous height rather than launcher rows, so extra height is useful
     * collection space instead of transparent clearance. Keep each alarm card independently sized
     * and let the ListView reveal as many complete/partial cards as fit.
     */
    fun freeformCardHeightDp(
        rawHeightDp: Float,
        requestedHeightDp: Float,
    ): Float {
        val raw = rawHeightDp.coerceAtLeast(1f)
        val desired = requestedHeightDp.takeIf { it > 0f }
            ?: FREEFORM_DEFAULT_CARD_HEIGHT_DP
        return desired.coerceIn(ABSOLUTE_MIN_CARD_DP.coerceAtMost(raw), raw)
    }

    /**
     * A freeform collection uses short independent rows inside one full-height glass surface.
     * Ordinary launcher widgets keep their accepted single-card glass height and transparent
     * clearance below it.
     */
    fun glassSurfaceHeightDp(
        rawHeightDp: Float,
        cardHeightDp: Float,
        freeformHost: Boolean,
    ): Float {
        val raw = rawHeightDp.coerceAtLeast(1f)
        return if (freeformHost) raw else cardHeightDp.coerceIn(1f, raw)
    }
}
