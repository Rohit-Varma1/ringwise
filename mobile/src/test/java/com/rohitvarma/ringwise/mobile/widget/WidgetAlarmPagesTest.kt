package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetAlarmPagesTest {
    @Test
    fun oddQueueVisitsEveryOccurrenceExactlyOnceAndWrapsFromLastPage() {
        val pages = WidgetAlarmPages(5, 2)
        assertEquals(3, pages.count)
        assertEquals(listOf(0, 1, 2, 3, 4), (0 until pages.count).flatMap { pages.rows(it).toList() })
        assertEquals(listOf(4), pages.rows(2).toList())
        assertEquals(0, pages.nextPageForRow(4))
    }

    @Test
    fun eitherRowOfThePageAdvancesToTheSameNextPair() {
        val pages = WidgetAlarmPages(6, 2)
        assertEquals(1, pages.nextPageForRow(0))
        assertEquals(1, pages.nextPageForRow(1))
        assertEquals(2, pages.nextPageForRow(2))
        assertEquals(2, pages.nextPageForRow(3))
    }

    @Test
    fun emptyAndShrinkingQueuesKeepSelectionInBounds() {
        assertEquals(0, WidgetAlarmPages(0, 2).count)
        assertEquals(emptyList<Int>(), WidgetAlarmPages(0, 2).rows(0).toList())
        assertEquals(0, WidgetAlarmPages(0, 2).clampPage(4))
        assertEquals(1, WidgetAlarmPages(3, 2).clampPage(4))
        assertEquals(0, WidgetAlarmPages(3, 2).clampPage(-1))
    }
}
