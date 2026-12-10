package com.rohitvarma.ringwise.mobile.widget

import kotlin.math.roundToInt

/**
 * Maps "how far away is the next alarm" onto the widget's accent colour and progress meter.
 *
 * Warming the accent as the alarm approaches lets the card communicate urgency at a glance without
 * replacing the user's chosen glass tint, and the perimeter meter shows progress toward the alarm.
 */
object WidgetProximityStyle {

    /** Inside this window the countdown switches to a live ticking MM:SS. */
    const val LIVE_COUNTDOWN_MINUTES = 15L

    /** Urgency colours start four hours out; the meter fills across the same window. */
    const val URGENCY_WINDOW_MINUTES = 240L
    private const val WINDOW_MINUTES = URGENCY_WINDOW_MINUTES.toFloat()

    /**
     * Minutes until the alarm mapped to the accent colour. When the alarm is still hours away there
     * is no urgency to signal, so that band borrows a time-of-day hue instead; midday deliberately
     * keeps the app theme so the familiar look is unchanged.
     */
    fun accentArgb(minutesUntil: Long, fallbackArgb: Long, hourOfDay: Int = -1, palette: WidgetUrgencyPalette = WidgetUrgencyPalette()): Long = when {
        minutesUntil <= 15 -> palette.imminent // coral, essentially now
        minutesUntil <= 60 -> palette.soon // amber, within the hour
        minutesUntil <= 240 -> palette.later // periwinkle, later today
        palette.far != null -> palette.far
        hourOfDay in 5..10 -> 0xFF6FE3FF // morning, cooler
        hourOfDay in 11..16 -> fallbackArgb // midday keeps the app theme
        hourOfDay in 17..21 -> 0xFFB39DFF // evening, warmer
        hourOfDay in 22..23 || hourOfDay in 0..4 -> 0xFF7C8CFF // night, deep indigo
        else -> fallbackArgb
    }

    /** Level index for the banded accent drawables: 0 theme, 1 periwinkle, 2 amber, 3 coral. */
    fun level(minutesUntil: Long): Int = when {
        minutesUntil <= 15 -> 3
        minutesUntil <= 60 -> 2
        minutesUntil <= 240 -> 1
        else -> 0
    }

    fun shouldCountLive(minutesUntil: Long?): Boolean =
        minutesUntil != null && minutesUntil <= LIVE_COUNTDOWN_MINUTES

    /** 0 when the alarm is far away, 1 when it is due. */
    fun progress(minutesUntil: Long): Float =
        (1f - (minutesUntil / WINDOW_MINUTES)).coerceIn(0f, 1f)

    /** Short caption for the card's countdown area. */
    fun caption(minutesUntil: Long): String = when {
        minutesUntil <= 15 -> "ALMOST NOW"
        minutesUntil <= 60 -> "CLOSING IN"
        minutesUntil <= 240 -> "TIME LEFT"
        else -> "NEXT ALARM"
    }

    /** Rounded percentage shown in settings previews. */
    fun percent(minutesUntil: Long): Int = (progress(minutesUntil) * 100).roundToInt()
}
