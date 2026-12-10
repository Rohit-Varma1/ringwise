package com.rohitvarma.ringwise.mobile.widget

/**
 * How much of the widget carries the time-aware urgency colour. The reduced scopes exist for
 * calm, monochrome wallpapers: one spot changes colour, and only once an alarm is getting close.
 */
enum class WidgetTimeAwareScope {
    /** Rim meter, countdown pill, action text and icon circle, at every distance. */
    FULL,
    /** Only the countdown pill, and only inside the urgency window. */
    COUNTDOWN_ONLY,
    /** Only the icon circle's ring, and only inside the urgency window. */
    CIRCLE_ONLY,
}

/** Which parts of one card or of the glass follow the urgency colour. */
internal data class WidgetUrgencyTargets(
    val countdown: Boolean,
    val actions: Boolean,
    val circle: Boolean,
    /** The glass rim meter and the TIME LEFT caption. */
    val glass: Boolean,
)

internal fun WidgetTimeAwareScope.targets(minutesUntil: Long?): WidgetUrgencyTargets {
    val near = minutesUntil != null && minutesUntil <= WidgetProximityStyle.URGENCY_WINDOW_MINUTES
    return when (this) {
        WidgetTimeAwareScope.FULL -> WidgetUrgencyTargets(countdown = true, actions = true, circle = true, glass = true)
        WidgetTimeAwareScope.COUNTDOWN_ONLY -> WidgetUrgencyTargets(countdown = near, actions = false, circle = false, glass = false)
        WidgetTimeAwareScope.CIRCLE_ONLY -> WidgetUrgencyTargets(countdown = false, actions = false, circle = near, glass = false)
    }
}
