package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WearOfflineActionReconciliationTest {
    @Test
    fun `ringing delete command maps to permanent phone deletion`() {
        assertEquals(
            AlarmActionReceiver.ACTION_DELETE,
            ringingActionFromProtocol(WearAlarmProtocol.ACTION_DELETE),
        )
    }

    @Test
    fun `current command keeps its expected version without offline proof`() {
        assertEquals(2_000L, resolveActionableUpdatedAt(ringing(), 2_000L, null))
    }

    @Test
    fun `offline command advances to current ringing version for the same occurrence`() {
        assertEquals(
            2_000L,
            resolveActionableUpdatedAt(ringing(), 1_000L, matchingIdentity()),
        )
    }

    @Test
    fun `stale command without offline proof is rejected`() {
        assertNull(resolveActionableUpdatedAt(ringing(), 1_000L, null))
    }

    @Test
    fun `offline command is rejected after the phone is no longer ringing`() {
        assertNull(
            resolveActionableUpdatedAt(
                ringing().copy(state = OccurrenceState.COMPLETED.name),
                1_000L,
                matchingIdentity(),
            ),
        )
    }

    @Test
    fun `offline command is rejected when occurrence identity differs`() {
        assertNull(
            resolveActionableUpdatedAt(
                ringing(),
                1_000L,
                matchingIdentity().copy(scheduledAtEpochMilli = 9_999L),
            ),
        )
    }

    @Test
    fun `offline command created before current ringing version is rejected`() {
        assertNull(
            resolveActionableUpdatedAt(
                ringing(),
                1_000L,
                matchingIdentity().copy(actionAtEpochMilli = 1_999L),
            ),
        )
    }

    @Test
    fun `offline permanent delete remains valid after ringing state has already closed`() {
        assertEquals(
            true,
            isVerifiedOfflineDelete(
                entity = ringing().copy(state = OccurrenceState.COMPLETED.name),
                requestedUpdatedAt = 2_000L,
                identity = matchingIdentity(),
                currentAlarmRevision = 4L,
            ),
        )
    }

    @Test
    fun `offline permanent delete cannot remove a subsequently edited alarm`() {
        assertEquals(
            false,
            isVerifiedOfflineDelete(
                entity = ringing().copy(state = OccurrenceState.COMPLETED.name),
                requestedUpdatedAt = 2_000L,
                identity = matchingIdentity(),
                currentAlarmRevision = 5L,
            ),
        )
    }

    private fun ringing() = OccurrenceEntity(
        id = "occurrence-1",
        alarmId = "alarm-1",
        alarmRevision = 4L,
        scheduledAtEpochMilli = 5_000L,
        adjustedAtEpochMilli = null,
        state = OccurrenceState.RINGING.name,
        rotationPosition = null,
        rotationStepId = null,
        rotationStepTitle = null,
        rotationStepDetails = null,
        rotationStepRepeatCount = null,
        createdAtEpochMilli = 1_000L,
        updatedAtEpochMilli = 2_000L,
    )

    private fun matchingIdentity() = OfflineWearActionIdentity(
        alarmId = "alarm-1",
        alarmRevision = 4L,
        scheduledAtEpochMilli = 5_000L,
        actionAtEpochMilli = 2_001L,
    )
}
