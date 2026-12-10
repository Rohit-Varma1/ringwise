package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WidgetSkipUndoStateTest {

    @Before
    fun setUp() {
        WidgetSkipUndoState.clear(1)
        WidgetSkipUndoState.clear(2)
    }

    @Test
    fun pendingUndo_belongsOnlyToTheSkippedAlarmRow() {
        WidgetSkipUndoState.mark(appWidgetId = 1, alarmId = "alarm-123")

        assertTrue(WidgetSkipUndoState.isPendingFor(appWidgetId = 1, alarmId = "alarm-123"))
        assertFalse(WidgetSkipUndoState.isPendingFor(appWidgetId = 1, alarmId = "alarm-456"))
        assertFalse(WidgetSkipUndoState.isPendingFor(appWidgetId = 2, alarmId = "alarm-123"))
    }

    @Test
    fun expiredUndo_isNotShownForItsAlarmRow() {
        WidgetSkipUndoState.mark(
            appWidgetId = 1,
            alarmId = "alarm-123",
            timeoutSeconds = -1,
        )

        assertFalse(WidgetSkipUndoState.isPendingFor(appWidgetId = 1, alarmId = "alarm-123"))
    }
}
