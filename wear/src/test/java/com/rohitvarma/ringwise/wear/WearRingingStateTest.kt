package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class WearRingingStateTest {
    @Test
    fun deleteAction_isExplicitlyPermanent() {
        assertEquals("Delete permanently", RingAction.Delete.title)
        assertEquals("Delete", RingAction.Delete.shortTitle)
    }

    @Test
    fun crownActions_preservePhoneSnoozeOrderWithoutDismiss() {
        val state = WearRingingState(
            occurrenceId = "occurrence",
            expectedUpdatedAtEpochMilli = 10,
            effectiveAtEpochMilli = 20,
            title = "Alarm",
            snoozeChoicesMinutes = listOf(20, 5, 10, 20, -1, 181),
            changedAtEpochMilli = 30,
        )

        assertEquals(
            listOf(
                RingAction.Snooze(20),
                RingAction.Snooze(5),
                RingAction.Snooze(10),
            ),
            state.snoozeActions(),
        )
    }

    @Test
    fun crownActions_fallBackToTenMinutesWhenPayloadHasNoValidChoices() {
        val state = WearRingingState(
            occurrenceId = "occurrence",
            expectedUpdatedAtEpochMilli = 10,
            effectiveAtEpochMilli = 20,
            title = "Alarm",
            snoozeChoicesMinutes = listOf(-1, 0, 181),
            changedAtEpochMilli = 30,
        )

        assertEquals(listOf(RingAction.Snooze(10)), state.snoozeActions())
    }

    @Test
    fun wakeConfirmation_changesDismissCopyOnlyForEnabledAlarm() {
        val state = WearRingingState(
            occurrenceId = "occurrence",
            expectedUpdatedAtEpochMilli = 10,
            effectiveAtEpochMilli = 20,
            title = "Alarm",
            snoozeChoicesMinutes = listOf(10),
            changedAtEpochMilli = 30,
            wakeConfirmationDelayMinutes = 10,
            wakeConfirmationMaxRerings = 3,
        )

        assertEquals("Dismiss · check 10m", state.dismissLabel())
        assertEquals("Follow-up check in 10m · up to 3×", state.wakeConfirmationSummary())
    }

    @Test
    fun sameTimeQueueMetadata_keepsCurrentAndSiblingAlarmsDistinct() {
        val state = WearRingingState(
            occurrenceId = "current",
            expectedUpdatedAtEpochMilli = 10,
            effectiveAtEpochMilli = 20,
            title = "Critical medicine",
            sameTimeTotal = 3,
            sameTimeOtherTitles = listOf("Take vitamins", "Pay bill"),
            snoozeChoicesMinutes = listOf(10),
            changedAtEpochMilli = 30,
        )

        assertEquals(3, state.sameTimeTotal)
        assertEquals(listOf("Take vitamins", "Pay bill"), state.sameTimeOtherTitles)
    }

}
