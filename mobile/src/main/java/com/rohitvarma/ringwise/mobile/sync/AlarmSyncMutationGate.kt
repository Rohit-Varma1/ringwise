package com.rohitvarma.ringwise.mobile.sync

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes local alarm mutations with a cloud synchronization pass in this process.
 *
 * A cloud upload is planned from an exact Room snapshot. Letting a save race that upload could
 * leave the newer local edit based on the pre-upload cloud revision, creating a false conflict on
 * the next pass. All AlarmRepository mutations and ongoing sync therefore share this gate.
 */
object AlarmSyncMutationGate {
    private val mutex = Mutex()

    suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
