package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetIconBadgeTest {
    private val coral = 0xFFFF6F61

    @Test
    fun ringFillsAcrossTheFourHourWindow() {
        assertEquals(0f, badge(minutes = 300).progress, 0.001f)
        assertEquals(0.5f, badge(minutes = 120).progress, 0.001f)
        assertEquals(1f, badge(minutes = 0).progress, 0.001f)
    }

    @Test
    fun ringGlowsInTheUrgencyColourOnlyWithinTheHour() {
        assertNull(badge(minutes = 61).glowArgb)
        assertEquals(coral.toInt(), badge(minutes = 60).glowArgb)
        assertEquals(coral.toInt(), badge(minutes = 5).glowArgb)
    }

    @Test
    fun mutedRingStillFillsButSoftlyAndNeverGlows() {
        val muted = WidgetIconBadge.forAlarm(WidgetAlarmIcon.MEDICINE, 5, urgencyArgb = coral, muted = true)
        assertNull(muted.glowArgb)
        assertEquals(WidgetProximityStyle.progress(5), muted.progress, 0.001f)
        assertEquals(WidgetAlarmIcon.MEDICINE.tintArgb and 0x00FFFFFF, muted.arcArgb and 0x00FFFFFF)
        assertEquals(89, muted.arcArgb ushr 24)
    }

    @Test
    fun ringShowsOnlyInTheFinalHour() {
        assertEquals(false, badge(minutes = 92).ringVisible)
        assertEquals(true, badge(minutes = 60).ringVisible)
        assertEquals(true, badge(minutes = 0).ringVisible)
        assertEquals(true, WidgetIconBadge.forAlarm(WidgetAlarmIcon.MEDICINE, 30, urgencyArgb = coral, muted = true).ringVisible)
        assertEquals(false, WidgetIconBadge.forAlarm(WidgetAlarmIcon.MEDICINE, null, coral).ringVisible)
    }

    @Test
    fun timeAwareOffOrInactiveCardsNeverGlow() {
        assertNull(WidgetIconBadge.forAlarm(WidgetAlarmIcon.MEDICINE, 5, urgencyArgb = null).glowArgb)
        val inactive = WidgetIconBadge.forAlarm(WidgetAlarmIcon.MEDICINE, null, coral)
        assertNull(inactive.glowArgb)
        assertEquals(0f, inactive.progress, 0.001f)
    }

    @Test
    fun categoryColourFollowsTheIconAndTheClockStaysWhite() {
        assertEquals(WidgetAlarmIcon.MEDICINE.tintArgb, badge(minutes = 90).categoryArgb)
        assertEquals(0xFFFFFFFF.toInt(), WidgetAlarmIcon.ALARM.tintArgb)
    }

    @Test
    fun haloPulsesOnlyInTheFinalFifteenMinutes() {
        assertEquals(false, badge(minutes = 16).pulses)
        assertEquals(true, badge(minutes = 15).pulses)
        assertEquals(true, badge(minutes = 1).pulses)
        assertEquals(false, WidgetIconBadge.forAlarm(WidgetAlarmIcon.MEDICINE, 5, urgencyArgb = null).pulses)
    }

    @Test
    fun ringMatchesTheUrgencyColourEvenBeforeTheLastHour() {
        val periwinkle = 0xFFA8A0FF
        val far = WidgetIconBadge.forAlarm(WidgetAlarmIcon.PACKAGE, 120, periwinkle)
        assertEquals(widgetAccentOnGlass(periwinkle), far.arcArgb)
        assertNull(far.glowArgb)
        assertEquals(WidgetAlarmIcon.PACKAGE.tintArgb, far.categoryArgb)
        assertEquals(WidgetAlarmIcon.PACKAGE.tintArgb,
            WidgetIconBadge.forAlarm(WidgetAlarmIcon.PACKAGE, 120, urgencyArgb = null).arcArgb)
    }

    private fun badge(minutes: Long) = WidgetIconBadge.forAlarm(WidgetAlarmIcon.MEDICINE, minutes, coral)
}

class WidgetSkipPopTest {
    @Test
    fun popsOncePerSkipAndAgainAfterUndo() {
        val key = "alarm@1000"
        assertEquals(true, WidgetSkipPop.firstShow(key))
        assertEquals(false, WidgetSkipPop.firstShow(key))
        WidgetSkipPop.reset(key)
        assertEquals(true, WidgetSkipPop.firstShow(key))
    }
}
