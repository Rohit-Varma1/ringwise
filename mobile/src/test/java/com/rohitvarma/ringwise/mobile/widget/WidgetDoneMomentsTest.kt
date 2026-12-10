package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.mobile.data.ReliabilityEventEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetDoneMomentsTest {
    private val now = 10_000_000L

    @Test
    fun recentDismissalsBecomeDoneCardsInOrder() {
        val cards = WidgetDoneMoments.select(listOf(event("a", now - 5_000), event("b", now - 1_000)), now)
        assertEquals(listOf("a", "b"), cards.map { it.alarmId })
        assertEquals(WidgetCardStatus.DONE, cards.first().status)
        assertEquals("Take a", cards.first().label)
    }

    @Test
    fun dismissalsLeaveAfterSixSeconds() {
        assertEquals(emptyList<WidgetAlarmCard>(), WidgetDoneMoments.select(listOf(event("a", now - 6_000)), now))
    }

    @Test
    fun expiryIsTimedToTheEarliestCard() {
        val recent = listOf(event("a", now - 4_000), event("b", now - 1_000))
        assertEquals(2_000L, WidgetDoneMoments.millisUntilExpiry(recent, now))
        assertEquals(null, WidgetDoneMoments.millisUntilExpiry(listOf(event("a", now - 7_000)), now))
    }

    @Test
    fun otherEventTypesAreIgnored() {
        val snoozed = event("a", now - 1_000).copy(type = "SNOOZED")
        assertEquals(emptyList<WidgetAlarmCard>(), WidgetDoneMoments.select(listOf(snoozed), now))
    }

    private fun event(alarm: String, at: Long) = ReliabilityEventEntity(
        id = "$alarm-$at", occurrenceId = "occ-$alarm", alarmId = alarm, alarmLabel = "Take $alarm",
        type = "DISMISSED", scheduledAtEpochMilli = at - 60_000, effectiveAtEpochMilli = at - 60_000,
        eventAtEpochMilli = at, detail = null, source = "APP",
    )
}
