package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetQuickDelaysTest {
    @Test
    fun eachAlarmGetsItsMostUsedLaterDelay() {
        val habits = WidgetQuickDelays.habits(
            moves("med", "+30", "+30", "+30", "+15", "+15") +
                moves("wake", "+15", "+15", "+15", "+30"),
        )
        assertEquals(mapOf("med" to 30, "wake" to 15), habits)
    }

    @Test
    fun aDelayNeedsThreeUsesBeforeItBecomesTheHabit() {
        assertEquals(emptyMap<String, Int>(), WidgetQuickDelays.habits(moves("med", "+30", "+30", "+15")))
    }

    @Test
    fun earlierMovesRestoresAndOtherHistoryAreIgnored() {
        val habits = WidgetQuickDelays.habits(
            moves("med", "-15", "-15", "-15") +
                listOf(
                    WidgetQuickDelays.Move("med", "Restored normal time from upcoming queue", 1),
                    WidgetQuickDelays.Move("med", null, 2),
                ),
        )
        assertEquals(emptyMap<String, Int>(), habits)
    }

    @Test
    fun aTieGoesToTheDelayUsedMostRecently() {
        val moves = listOf(
            move("chore", "+15", 1), move("chore", "+15", 2), move("chore", "+15", 3),
            move("chore", "+240", 4), move("chore", "+240", 5), move("chore", "+240", 6),
        )
        assertEquals(mapOf("chore" to 240), WidgetQuickDelays.habits(moves))
        assertEquals(mapOf("chore" to 15), WidgetQuickDelays.habits(moves + move("chore", "+15", 7)))
    }

    @Test
    fun notificationDetailsWithoutASourceCount() {
        assertEquals(mapOf("med" to 15), WidgetQuickDelays.habits(listOf(
            move("med", "+15", 1, suffix = ""), move("med", "+15", 2, suffix = ""), move("med", "+15", 3),
        )))
    }

    private fun moves(alarmId: String, vararg deltas: String) =
        deltas.mapIndexed { index, delta -> move(alarmId, delta, index.toLong()) }

    private fun move(alarmId: String, delta: String, at: Long, suffix: String = " from upcoming queue") =
        WidgetQuickDelays.Move(alarmId, "Moved $delta min$suffix", at)
}
