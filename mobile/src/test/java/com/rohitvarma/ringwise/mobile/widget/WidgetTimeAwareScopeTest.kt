package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetTimeAwareScopeTest {

    @Test
    fun fullScopeColoursEveryPartAtAnyDistance() {
        listOf(2L, 240L, 581L, null).forEach { minutes ->
            assertEquals(WidgetUrgencyTargets(true, true, true, true), WidgetTimeAwareScope.FULL.targets(minutes))
        }
    }

    @Test
    fun countdownOnlyColoursJustThePillOnceNear() {
        assertEquals(WidgetUrgencyTargets(true, false, false, false), WidgetTimeAwareScope.COUNTDOWN_ONLY.targets(2))
        assertEquals(WidgetUrgencyTargets(true, false, false, false), WidgetTimeAwareScope.COUNTDOWN_ONLY.targets(240))
        assertEquals(WidgetUrgencyTargets(false, false, false, false), WidgetTimeAwareScope.COUNTDOWN_ONLY.targets(241))
        assertEquals(WidgetUrgencyTargets(false, false, false, false), WidgetTimeAwareScope.COUNTDOWN_ONLY.targets(null))
    }

    @Test
    fun circleOnlyColoursJustTheRingOnceNear() {
        assertEquals(WidgetUrgencyTargets(false, false, true, false), WidgetTimeAwareScope.CIRCLE_ONLY.targets(59))
        assertEquals(WidgetUrgencyTargets(false, false, false, false), WidgetTimeAwareScope.CIRCLE_ONLY.targets(577))
    }

    @Test
    fun newWidgetsStartWithACalmCountdownOnlyLook() {
        // Saved widgets without a stored scope still load FULL (WidgetPreferences' fallback).
        assertEquals(WidgetTimeAwareScope.COUNTDOWN_ONLY, WidgetConfiguration.DEFAULT.timeAwareScope)
    }
}
