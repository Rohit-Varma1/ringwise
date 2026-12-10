package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ReliabilityHistoryRecorderTest {
    @Test
    fun stableEventId_deduplicatesTheSameLifecycleTransition() {
        val first = ReliabilityHistoryRecorder.stableEventId(
            occurrenceId = "occurrence-1",
            type = ReliabilityEventType.RANG,
            eventKey = "delivery",
        )
        val retry = ReliabilityHistoryRecorder.stableEventId(
            occurrenceId = "occurrence-1",
            type = ReliabilityEventType.RANG,
            eventKey = "delivery",
        )

        assertEquals(first, retry)
    }

    @Test
    fun stableEventId_keepsSeparateSnoozeActions() {
        val first = ReliabilityHistoryRecorder.stableEventId(
            occurrenceId = "occurrence-1",
            type = ReliabilityEventType.SNOOZED,
            eventKey = "revision-1:10",
        )
        val second = ReliabilityHistoryRecorder.stableEventId(
            occurrenceId = "occurrence-1",
            type = ReliabilityEventType.SNOOZED,
            eventKey = "revision-2:10",
        )

        assertNotEquals(first, second)
    }
}
