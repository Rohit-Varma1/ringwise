package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.OccurrenceState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearRingingTransitionGateTest {
    @Test
    fun `current ringing occurrence can be published to Wear`() {
        assertTrue(
            canPublishWearRinging(
                expectedOccurrenceId = "occurrence-1",
                expectedUpdatedAtEpochMilli = 2_000L,
                currentOccurrenceId = "occurrence-1",
                currentUpdatedAtEpochMilli = 2_000L,
                currentState = OccurrenceState.RINGING.name,
            ),
        )
    }

    @Test
    fun `immediately dismissed occurrence cannot publish a late Wear ring`() {
        assertFalse(
            canPublishWearRinging(
                expectedOccurrenceId = "occurrence-1",
                expectedUpdatedAtEpochMilli = 2_000L,
                currentOccurrenceId = "occurrence-1",
                currentUpdatedAtEpochMilli = 2_001L,
                currentState = OccurrenceState.COMPLETED.name,
            ),
        )
    }

    @Test
    fun `same version outside ringing state cannot publish to Wear`() {
        assertFalse(
            canPublishWearRinging(
                expectedOccurrenceId = "occurrence-1",
                expectedUpdatedAtEpochMilli = 2_000L,
                currentOccurrenceId = "occurrence-1",
                currentUpdatedAtEpochMilli = 2_000L,
                currentState = OccurrenceState.SNOOZED.name,
            ),
        )
    }
}
