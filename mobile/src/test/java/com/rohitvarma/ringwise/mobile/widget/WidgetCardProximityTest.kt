package com.rohitvarma.ringwise.mobile.widget

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class WidgetCardProximityTest {
    private val now = ZonedDateTime.parse("2026-09-21T12:00:00-04:00")
    private val themeAccent = 0xFF7CC6FFL

    private fun card(minutes: Long, alarmId: String = "alarm-$minutes"): WidgetAlarmCard {
        val time = now.plusMinutes(minutes).toInstant().toEpochMilli()
        return WidgetAlarmCard(alarmId, 1, "occurrence-$minutes", time, time, "Alarm")
    }

    private fun style(card: WidgetAlarmCard, timeAware: Boolean = true) =
        card.proximity(timeAware, themeAccent, now)

    @Test fun fourVisibleAlarmsHaveIndependentColorsCaptionsAndCountdownModes() {
        val styles = listOf(10L, 40L, 180L, 360L).map { style(card(it)) }
        assertEquals(listOf(0xFFFF6F61L, 0xFFFFB45CL, 0xFFA8A0FFL, themeAccent), styles.map { it.accentArgb })
        assertEquals(listOf(3, 2, 1, 0), styles.map { it.level })
        assertEquals(listOf("ALMOST NOW", "CLOSING IN", "TIME LEFT", "NEXT ALARM"), styles.map { it.caption })
        assertEquals(listOf(true, false, false, false), styles.map { it.countLive })
    }

    @Test fun delayingAnOccurrenceChangesItsUrgencyWithoutMovingOtherCards() {
        val original = listOf(card(10), card(40), card(360))
        val delayed = original[0].copy(effectiveAt = now.plusHours(8).toInstant().toEpochMilli())
        val updated = listOf(delayed, original[1], original[2])
        val session = WidgetCardSession(original, held = true).refresh(updated.sortedBy { it.effectiveAt }, updated)

        assertEquals(original.map { it.stableId }, session.cards.map { it.stableId })
        assertEquals(0, style(session.cards[0]).level)
        assertFalse(style(session.cards[0]).countLive)
        assertEquals(original.drop(1).map { style(it) }, session.cards.drop(1).map { style(it) })
    }

    @Test fun repeatedOccurrencesOfTheSameAlarmUseTheirOwnTimes() {
        val first = card(10, "daily-alarm")
        val tomorrow = card(1_450, "daily-alarm")
        assertEquals("ALMOST NOW", style(first).caption)
        assertEquals("NEXT ALARM", style(tomorrow).caption)
        assertFalse(style(tomorrow).countLive)
    }

    @Test fun disablingTimeAwareClearsUrgencyWhileKeepingEachCountdownAccurate() {
        val near = style(card(10), timeAware = false)
        val far = style(card(360), timeAware = false)
        for (style in listOf(near, far)) {
            assertNull(style.accentArgb)
            assertNull(style.level)
            assertNull(style.caption)
        }
        assertTrue(near.countLive)
        assertFalse(far.countLive)
        assertEquals(10L, near.remaining.toMinutes())
        assertEquals(360L, far.remaining.toMinutes())
    }
}
