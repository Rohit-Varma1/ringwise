package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WidgetInlineConfirmStateTest {

    @Before
    fun setUp() {
        WidgetInlineConfirmState.clear(1)
        WidgetInlineConfirmState.clear(2)
    }

    @Test
    fun requestingConfirm_activatesConfirmationForCorrectWidgetAndAlarm() {
        WidgetInlineConfirmState.requestConfirm(appWidgetId = 1, alarmId = "alarm-123", timeoutSeconds = 6)

        assertTrue(WidgetInlineConfirmState.isConfirming(appWidgetId = 1, alarmId = "alarm-123"))
        assertFalse(WidgetInlineConfirmState.isConfirming(appWidgetId = 1, alarmId = "alarm-456"))
        assertFalse(WidgetInlineConfirmState.isConfirming(appWidgetId = 2, alarmId = "alarm-123"))
    }

    @Test
    fun clearingConfirm_deactivatesConfirmationImmediately() {
        WidgetInlineConfirmState.requestConfirm(appWidgetId = 1, alarmId = "alarm-123", timeoutSeconds = 6)
        assertTrue(WidgetInlineConfirmState.isConfirming(appWidgetId = 1, alarmId = "alarm-123"))

        WidgetInlineConfirmState.clear(1)
        assertFalse(WidgetInlineConfirmState.isConfirming(appWidgetId = 1, alarmId = "alarm-123"))
    }

    @Test
    fun expiredConfirm_returnsFalse() {
        // Request with negative timeout so it expires immediately
        WidgetInlineConfirmState.requestConfirm(appWidgetId = 1, alarmId = "alarm-123", timeoutSeconds = -1)

        assertFalse(WidgetInlineConfirmState.isConfirming(appWidgetId = 1, alarmId = "alarm-123"))
    }
}
