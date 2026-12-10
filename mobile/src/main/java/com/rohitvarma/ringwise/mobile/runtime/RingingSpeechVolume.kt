package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.RingingSpeechQuietGate

/** A multiplier on Ringwise's player, independent of the user's alarm stream volume. */
internal class RingingSpeechVolume {
    private val gate = RingingSpeechQuietGate()
    private var quietUntil = Long.MIN_VALUE
    var baseVolume = 1f

    /** Returns when the lowered volume should end, or null when the request is refused. */
    fun request(
        activeOccurrenceId: String?,
        requestedOccurrenceId: String,
        now: Long,
        leaseMillis: Long = RingingSpeechQuietGate.LEASE_MILLIS,
    ): Long? {
        val until = gate.request(activeOccurrenceId, requestedOccurrenceId, now, leaseMillis) ?: return null
        quietUntil = until
        return until
    }

    fun isQuietAt(now: Long): Boolean = now < quietUntil

    fun volumeAt(now: Long): Float = baseVolume * if (isQuietAt(now)) 0.2f else 1f
}
