package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.mobile.widget.WidgetToday.Entry
import com.rohitvarma.ringwise.mobile.widget.WidgetToday.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetTodayTest {
    private fun entry(id: String, minute: Long, kind: Kind) = Entry(id, "alarm-$id", "Alarm $id", minute * 60_000L, kind)

    // A sample morning: two dismissed, four skipped, the gym still to come.
    private val settled = listOf(
        entry("wake", 405, Kind.COMPLETED), entry("coffee", 440, Kind.COMPLETED),
        entry("standup", 510, Kind.SKIPPED), entry("plants", 515, Kind.SKIPPED),
        entry("call", 600, Kind.SKIPPED), entry("lunch", 720, Kind.SKIPPED),
    )

    @Test
    fun skipsCountAsDoneAndMissedDoesNot() {
        val missed = settled + entry("laundry", 560, Kind.MISSED)
        val summary = WidgetToday.summarize(missed, listOf(entry("gym", 1020, Kind.UPCOMING)))
        assertEquals(6, summary.done)
        assertEquals(8, summary.total)
        assertEquals("6 of 8 done", WidgetToday.countLabel(summary))
        assertEquals(listOf("wake", "coffee", "standup", "plants", "laundry", "call", "lunch", "gym"),
            summary.entries.map { it.occurrenceId })
    }

    @Test
    fun aCardStillShowingAnAlarmThatIsOverCountsOnce() {
        // Lunch's Undo window: its card is still in the list, and its history already says skipped.
        val summary = WidgetToday.summarize(settled, listOf(entry("lunch", 720, Kind.UPCOMING),
            entry("gym", 1020, Kind.UPCOMING)))
        assertEquals(7, summary.total)
        assertEquals(Kind.SKIPPED, summary.entries.single { it.occurrenceId == "lunch" }.kind)
    }

    @Test
    fun theCountReadsNaturally() {
        assertEquals("nothing today", WidgetToday.countLabel(WidgetToday.Summary(emptyList())))
        assertEquals("all 6 done", WidgetToday.countLabel(WidgetToday.summarize(settled, emptyList())))
    }

    @Test
    fun theLatestChipsThatFitShowWithTheRestAsOneMoreChip() {
        val (shown, hidden) = WidgetToday.chipsThatFit(settled, widthDp = 190f, gapDp = 5f, moreDp = 30f) { 50f }
        // 30 for "+3", then three 50dp chips with their gaps: 30 + 5 + 50 + 5 + 50 + 5 + 50 = 195 > 190.
        assertEquals(listOf("call", "lunch"), shown.map { it.occurrenceId })
        assertEquals(4, hidden)
        val (all, none) = WidgetToday.chipsThatFit(settled.take(2), widthDp = 190f, gapDp = 5f, moreDp = 30f) { 50f }
        assertEquals(2, all.size)
        assertEquals(0, none)
    }

    @Test
    fun onlyFinishedStatesCount() {
        assertEquals(Kind.COMPLETED, WidgetToday.kindOf("COMPLETED"))
        assertEquals(Kind.SKIPPED, WidgetToday.kindOf("SKIPPED"))
        assertEquals(Kind.MISSED, WidgetToday.kindOf("MISSED_UNRESOLVED"))
        assertNull(WidgetToday.kindOf("CANCELLED"))
        assertNull(WidgetToday.kindOf("SCHEDULED"))
    }
}
