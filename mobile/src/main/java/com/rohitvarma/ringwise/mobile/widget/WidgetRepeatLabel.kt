package com.rohitvarma.ringwise.mobile.widget

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import com.rohitvarma.ringwise.core.RepeatGap

/**
 * A repeating alarm's name carries a soft ↻ plus how soon it rings again if this one is skipped
 * (↻1d, ↻7d). Without it a daily and a weekly alarm look alike, and a repeating alarm looks
 * one-time, so it gets pushed later and later instead of skipped.
 */
internal fun widgetAlarmLabel(label: String, nextScheduledAt: Long?, nowMillis: Long): CharSequence {
    val name = label.ifBlank { "Alarm" }
    if (nextScheduledAt == null) return name
    val badge = REPEAT_GLYPH + widgetRepeatGap(nextScheduledAt - nowMillis)
    return SpannableString("$badge $name").apply {
        setSpan(ForegroundColorSpan(REPEAT_BADGE_ARGB), 0, badge.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/**
 * The same ↻ badge on its own, for cards that show it on the caption line so the name keeps the
 * header's full width. Null for a one-time alarm.
 */
internal fun widgetRepeatBadge(nextScheduledAt: Long?, nowMillis: Long): String? =
    nextScheduledAt?.let { REPEAT_GLYPH + widgetRepeatGap(it - nowMillis) }

internal fun widgetAlarmLabelDescription(label: String, nextScheduledAt: Long?, nowMillis: Long): String =
    label.ifBlank { "Alarm" } + (nextScheduledAt?.let {
        ", repeats; if skipped, rings again in ${widgetRepeatGapSpoken(it - nowMillis)}"
    } ?: "")

/** Nearest whole unit, coarsening as the gap grows: 45m, 4h, 1d, 7d, 2mo, 1y. The Watch shows the same. */
internal fun widgetRepeatGap(gapMillis: Long): String = RepeatGap.short(gapMillis)

private fun widgetRepeatGapSpoken(gapMillis: Long): String = RepeatGap.spoken(gapMillis)

private const val REPEAT_GLYPH = RepeatGap.GLYPH
private const val REPEAT_BADGE_ARGB = 0x99FFFFFF.toInt()
