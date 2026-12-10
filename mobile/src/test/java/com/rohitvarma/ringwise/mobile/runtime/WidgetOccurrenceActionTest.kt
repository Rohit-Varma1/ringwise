package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class WidgetOccurrenceActionTest {
    private val now = Instant.parse("2026-09-21T12:00:00Z")
    private val alarm = AlarmDefinition(id = "daily", label = "Daily", enabled = true,
        schedule = Schedule(zoneId = ZoneId.of("UTC"), startDate = LocalDate.of(2026, 9, 21),
            rule = RecurrenceRule.Daily(LocalTime.of(13, 0))), createdAt = now, updatedAt = now)
    private val selected = Instant.parse("2026-09-22T13:00:00Z")
    private val occurrence = requireNotNull(OccurrencePlanner.next(listOf(alarm), selected.minusNanos(1)))

    @Test fun delayedFutureOccurrenceRemainsActionable() {
        assertTrue(widgetOccurrenceCanAdjust(alarm, alarm.revision, selected, selected.plusSeconds(900), occurrence, now))
    }

    @Test fun oldButtonCannotAdjustSkippedCompletedOrRingingOccurrence() {
        for (state in listOf(OccurrenceState.SKIPPED, OccurrenceState.COMPLETED, OccurrenceState.CANCELLED, OccurrenceState.RINGING)) {
            assertFalse(state.name, widgetOccurrenceCanAdjust(alarm, alarm.revision, selected, selected,
                occurrence.copy(state = state), now))
        }
    }

    @Test fun oldButtonCannotAdjustEditedOrDisabledAlarm() {
        assertFalse(widgetOccurrenceCanAdjust(alarm.copy(revision = 2), 1, selected, selected, occurrence, now))
        assertFalse(widgetOccurrenceCanAdjust(alarm.copy(enabled = false), 1, selected, selected, occurrence, now))
    }

    @Test fun offScheduleAndExpiredSelectionsAreRejected() {
        assertFalse(widgetOccurrenceCanAdjust(alarm, 1, selected.plusSeconds(60), selected, null, now))
        assertFalse(widgetOccurrenceCanAdjust(alarm, 1, selected, now.minusSeconds(1), occurrence, now))
    }

    @Test fun secondSkipOfSameDisplayedOccurrenceDoesNotSkipTomorrowInstead() {
        val id = OccurrencePlanner.stableId(alarm.id, alarm.revision, selected)
        assertNull(planExactOccurrenceToSkip(alarm, selected, now, setOf(id), null))
        assertNotNull(planExactOccurrenceToSkip(alarm, selected.plusSeconds(86400), now, setOf(id), null))
    }
}
