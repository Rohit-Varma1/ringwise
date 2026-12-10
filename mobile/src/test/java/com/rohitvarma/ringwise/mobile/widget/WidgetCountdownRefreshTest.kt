package com.rohitvarma.ringwise.mobile.widget

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class WidgetCountdownRefreshTest {
    @Test fun callbackUsesTheNextMinuteInsteadOfThirtyMinuteWidgetPolling() {
        val now = Instant.parse("2026-09-22T10:43:19Z").toEpochMilli()
        assertEquals(41_025L, nextWidgetMinuteDelay(now))
        assertEquals(60_025L, nextWidgetMinuteDelay(now - 19_000L))
        assertEquals(26L, nextWidgetMinuteDelay(now + 40_999L))
    }

    @Test fun wakingRepaintsHeldCardsUsingCurrentTimeWithoutChangingTargetsOrUndo() {
        val wake = WidgetAlarmCard("wake", 4, "occ", Instant.parse("2026-09-22T11:00:00Z").toEpochMilli(),
            Instant.parse("2026-09-22T11:00:00Z").toEpochMilli(), "Wake up")
        val zone = ZoneId.of("America/New_York")
        val before = Instant.parse("2026-09-22T10:18:00Z")
        val after = Instant.parse("2026-09-22T10:43:00Z")
        val session = WidgetCardSession(listOf(wake, wake.copy(alarmId = "skipped", status = WidgetCardStatus.SKIPPED)),
            held = true)
        val cards = requireNotNull(session.cardsForPresentation(after.toEpochMilli()))
        assertEquals(42L, wake.proximity(true, 0, before.atZone(zone)).remaining.toMinutes())
        assertEquals(17L, cards[0].proximity(true, 0, after.atZone(zone)).remaining.toMinutes())
        assertEquals(wake.stableId, cards[0].stableId)
        assertEquals(wake.scheduledAt, cards[0].scheduledAt)
        assertEquals(WidgetCardStatus.SKIPPED, cards[1].status)
    }

    @Test fun expiredUndoAndDueOccurrencesRequireAFreshQueue() {
        val card = WidgetAlarmCard("a", 1, "o", 10_000L, 10_000L, "a")
        assertNull(WidgetCardSession(listOf(card), true).cardsForPresentation(10_000L))
        assertNull(WidgetCardSession(listOf(card.copy(status = WidgetCardStatus.SKIPPED)), true,
            expiresAtMillis = 5_000L).cardsForPresentation(5_000L))
    }
}
