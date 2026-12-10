package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.*
import org.junit.Test

class WidgetUndoTimingTest {
    private val card = WidgetAlarmCard("test", 1, "occurrence", 60_000, 60_000, "Temporary")
    private val skipped = card.copy(status = WidgetCardStatus.SKIPPED)

    @Test fun chosenDurationSurvivesRefreshAndProcessRecreation() {
        val initial = WidgetCardSession(listOf(card), held = true)
            .refresh(emptyList(), listOf(skipped), homeScreen = true, nowMillis = 1000, undoSeconds = 3)
        assertEquals(4000L, initial.expiresAtMillis)
        val restored = WidgetCardSession.decode(initial.encode())
            .refresh(emptyList(), listOf(skipped), homeScreen = true, nowMillis = 3999, undoSeconds = 12)
        assertEquals(4000L, restored.expiresAtMillis)
        assertEquals(WidgetCardStatus.SKIPPED, restored.cards.single().status)
        assertTrue(restored.refresh(emptyList(), listOf(skipped), homeScreen = true, nowMillis = 4000, undoSeconds = 3).cards.isEmpty())
    }
    @Test fun anotherActionExtendsTheChosenDurationAndOldCallbackCannotExpireIt() {
        val extended = WidgetCardSession(listOf(skipped), true, 4000).beginInteraction(3500, undoSeconds = 5)
        assertEquals(8500L, extended.expiresAtMillis)
        assertFalse(extended.hasExpired(4000))
        assertTrue(extended.hasExpired(8500))
    }
    @Test fun panelHasNoTimerAndUndoStillCancelsHomeDeadline() {
        val panel = WidgetCardSession(listOf(card), true).refresh(emptyList(), listOf(skipped),
            homeScreen = false, nowMillis = 1000, undoSeconds = 2)
        assertEquals(0L, panel.expiresAtMillis)
        assertFalse(panel.hasExpired(90000))
        val restored = WidgetCardSession(listOf(skipped), true, 4000).refresh(listOf(card), listOf(card),
            homeScreen = true, nowMillis = 3000, undoSeconds = 3)
        assertEquals(0L, restored.expiresAtMillis)
    }
    @Test fun defaultsAndBoundsPreventZeroOrUnboundedUndoWindows() {
        assertEquals(8000L, WidgetUndoTiming.millis(WidgetUndoTiming.DEFAULT_SECONDS))
        assertEquals(2000L, WidgetUndoTiming.millis(0))
        assertEquals(15000L, WidgetUndoTiming.millis(Int.MAX_VALUE))
    }
}
