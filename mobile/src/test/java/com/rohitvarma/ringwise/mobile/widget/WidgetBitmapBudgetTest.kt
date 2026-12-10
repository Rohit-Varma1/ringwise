package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetBitmapBudgetTest {
    private val overCap = IllegalArgumentException(
        "RemoteViews for widget update exceeds maximum bitmap memory usage (used: 15779427, max: 15552000)")

    @Test fun anUpdateOverTheCapTightensTheShareAndRedrawsInsteadOfEndingTheApp() {
        val id = 91_001
        var redraws = 0
        WidgetBitmapBudget.deliver(id, send = { throw overCap }, redraw = { redraws++ }, log = {})
        assertEquals(1, redraws)
        assertEquals(0.7f, WidgetBitmapBudget.shareOf(id), 0.0001f)
    }

    @Test fun refusalsStopRedrawingAtTheFloor() {
        val id = 91_002
        var redraws = 0
        repeat(10) { WidgetBitmapBudget.deliver(id, send = { throw overCap }, redraw = { redraws++ }, log = {}) }
        // 1 → 0.7 → 0.49 → 0.343 → 0.25, then no more redraws.
        assertEquals(4, redraws)
        assertEquals(0.25f, WidgetBitmapBudget.shareOf(id), 0.0001f)
    }

    @Test fun anUpdateWithinTheCapIsSentAsIs() {
        val id = 91_003
        var sent = 0
        WidgetBitmapBudget.deliver(id, send = { sent++ }, redraw = { error("no redraw") }, log = {})
        assertEquals(1, sent)
        assertEquals(1f, WidgetBitmapBudget.shareOf(id), 0f)
    }

    @Test fun otherFailuresAreNotSwallowed() {
        val failure = runCatching {
            WidgetBitmapBudget.deliver(91_004, send = { throw IllegalStateException("other") }, redraw = {}, log = {})
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals(1f, WidgetBitmapBudget.shareOf(91_004), 0f)
    }
}
