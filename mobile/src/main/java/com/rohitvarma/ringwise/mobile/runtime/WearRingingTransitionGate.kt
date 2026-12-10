package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.OccurrenceState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Orders phone-side Wear ring and clear publications around the occurrence mutation that decides
 * whether ringing is still valid. This closes the fast-dismiss window where a late ring could be
 * published after the phone had already handled the occurrence.
 */
internal object WearRingingTransitionGate {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}

internal fun canPublishWearRinging(
    expectedOccurrenceId: String,
    expectedUpdatedAtEpochMilli: Long,
    currentOccurrenceId: String?,
    currentUpdatedAtEpochMilli: Long?,
    currentState: String?,
): Boolean = currentOccurrenceId == expectedOccurrenceId &&
    currentUpdatedAtEpochMilli == expectedUpdatedAtEpochMilli &&
    currentState == OccurrenceState.RINGING.name
