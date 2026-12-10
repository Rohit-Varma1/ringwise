package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.*
import org.junit.Test

class WidgetActionFeedbackTest {
    @Test fun rapidDuplicateCannotAdjustTwiceEvenFromAnotherHostButOtherAlarmsRemainUsable() {
        val state = WidgetActionFeedbackState()
        val first = state.begin(14, "one", 1000, WidgetPendingAction.PICKER_ADJUST, 15, now = 10)!!
        assertNull(state.begin(14, "one", 1000, WidgetPendingAction.QUICK_ADJUST, 30, now = 11))
        assertNull(state.begin(15, "one", 1000, WidgetPendingAction.SKIP, now = 12))
        assertNotNull(state.begin(14, "two", 1000, WidgetPendingAction.SKIP, now = 12))
        assertNotNull(state.begin(14, "one", 2000, WidgetPendingAction.SKIP, now = 12))
        assertEquals(first, state.current(14, "one", 1000, now = 12))
        assertNull(state.current(15, "one", 1000, now = 12))
    }

    @Test fun completionCannotClearANewerActionOnTheSameOccurrence() {
        val state = WidgetActionFeedbackState()
        val skipped = state.begin(14, "alarm", 1000, WidgetPendingAction.SKIP, now = 0)!!
        assertTrue(state.finish(skipped))
        val undo = state.begin(14, "alarm", 1000, WidgetPendingAction.UNDO, now = 10)!!
        assertFalse(state.finish(skipped))
        assertEquals(undo, state.current(14, "alarm", 1000, now = 11))
    }

    @Test fun recoveryExpiresTheVisualWithoutAllowingAnotherWriteWhileTheOldOneStillRuns() {
        val state = WidgetActionFeedbackState()
        val pending = state.begin(14, "alarm", 1000, WidgetPendingAction.SKIP, now = 10)!!
        assertNotNull(state.current(14, "alarm", 1000, now = pending.expiresAt - 1))
        assertNull(state.current(14, "alarm", 1000, now = pending.expiresAt))
        assertNull(state.begin(14, "alarm", 1000, WidgetPendingAction.SKIP, now = pending.expiresAt + 1))
        state.finish(pending)
        assertFalse(state.isRunning("alarm", 1000))
        assertNotNull(state.begin(14, "alarm", 1000, WidgetPendingAction.SKIP, now = pending.expiresAt + 2))
    }

    @Test fun deleteProgressRemainsVisibleLongerThanQuickWidgetActions() {
        val state = WidgetActionFeedbackState()
        val pending = state.begin(
            14, "alarm", 1000, WidgetPendingAction.DELETE,
            now = 10, recoveryMillis = WidgetActionFeedbackState.DELETE_RECOVERY_MILLIS,
        )!!

        assertEquals(WidgetActionFeedbackState.DELETE_RECOVERY_MILLIS, pending.expiresAt - 10)
        assertEquals(pending, state.current(14, "alarm", 1000, now = pending.expiresAt - 1))
        assertNull(state.current(14, "alarm", 1000, now = pending.expiresAt))
    }

    @Test fun failedActionCleanupRestoresUsabilityAndPreservesAnotherPendingCard() {
        val state = WidgetActionFeedbackState()
        val first = state.begin(14, "one", 1000, WidgetPendingAction.SKIP, now = 0)!!
        val other = state.begin(14, "two", 1000, WidgetPendingAction.PICKER_ADJUST, -15, now = 1)!!
        try { error("simulated failed write") } catch (_: IllegalStateException) {
            // Same finally boundary used by the receiver, whether a write fails or is rejected.
        } finally { state.finish(first) }
        assertNull(state.current(14, "one", 1000, now = 2))
        assertFalse(state.isRunning("one", 1000))
        assertEquals(other, state.current(14, "two", 1000, now = 2))
        assertEquals(-15, other.deltaMinutes)
    }
}
