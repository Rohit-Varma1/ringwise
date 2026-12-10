package com.rohitvarma.ringwise.core

import kotlin.math.roundToLong

/**
 * How soon a repeating alarm rings again, as the phone widget and the Watch show it beside a ↻:
 * the nearest whole unit, coarsening as the gap grows (45m, 4h, 1d, 7d, 2mo, 1y).
 */
object RepeatGap {
    const val GLYPH = "↻"

    /** "1d", "7d", "4h": short enough for a badge. */
    fun short(gapMillis: Long): String = nearest(gapMillis).let { (amount, unit) -> "$amount${unit.short}" }

    /** "1 day", "7 days", "4 hours": for a screen reader. */
    fun spoken(gapMillis: Long): String = nearest(gapMillis).let { (amount, unit) ->
        "$amount ${unit.spoken}${if (amount == 1L) "" else "s"}"
    }

    private enum class Unit(val short: String, val spoken: String) {
        MINUTE("m", "minute"), HOUR("h", "hour"), DAY("d", "day"), MONTH("mo", "month"), YEAR("y", "year"),
    }

    private fun nearest(gapMillis: Long): Pair<Long, Unit> {
        val minutes = (gapMillis.coerceAtLeast(0L) / 60_000.0).roundToLong().coerceAtLeast(1L)
        val hours = (minutes / 60.0).roundToLong()
        val days = (minutes / 1_440.0).roundToLong()
        val months = (days / 30.44).roundToLong()
        return when {
            minutes < 60 -> minutes to Unit.MINUTE
            hours < 24 -> hours to Unit.HOUR
            days < 45 -> days to Unit.DAY
            months < 12 -> months to Unit.MONTH
            else -> (days / 365.25).roundToLong() to Unit.YEAR
        }
    }
}
