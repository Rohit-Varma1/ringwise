package com.rohitvarma.ringwise.mobile.widget

import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime

/** Urgency belongs to an occurrence's adjusted time, never the first item in its collection. */
internal data class WidgetCardProximity(
    val remaining: Duration,
    val accentArgb: Long?,
    val level: Int?,
    val caption: String?,
) {
    val countLive: Boolean get() = WidgetProximityStyle.shouldCountLive(remaining.toMinutes())
}

internal fun WidgetAlarmCard.proximity(
    timeAware: Boolean,
    themeAccentArgb: Long,
    now: ZonedDateTime = ZonedDateTime.now(),
    palette: WidgetUrgencyPalette = WidgetUrgencyPalette(),
): WidgetCardProximity {
    val remaining = Duration.between(now.toInstant(), Instant.ofEpochMilli(effectiveAt))
    val minutes = remaining.toMinutes()
    return WidgetCardProximity(
        remaining = remaining,
        accentArgb = if (timeAware) WidgetProximityStyle.accentArgb(minutes, themeAccentArgb, now.hour, palette) else null,
        level = if (timeAware) WidgetProximityStyle.level(minutes) else null,
        caption = if (timeAware) WidgetProximityStyle.caption(minutes) else null,
    )
}
