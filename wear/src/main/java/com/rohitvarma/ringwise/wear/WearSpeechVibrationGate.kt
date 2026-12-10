package com.rohitvarma.ringwise.wear

import com.rohitvarma.ringwise.core.RingingSpeechQuietGate

/**
 * The single owner of which ring is vibrating and when it may pause for speech. Screen and phone
 * state refreshes call start repeatedly and re-issue the waveform, which recovers one the system
 * dropped, but they keep any active speech pause instead of restarting a full buzz inside it.
 */
internal class WearSpeechVibrationGate {
    private val gate = RingingSpeechQuietGate()
    private var vibratingOccurrenceId: String? = null

    /**
     * Marks [occurrenceId] as the vibrating ring. Returns how long the (re)issued waveform must
     * stay silent first: 0 for a new ring, or the rest of an active speech pause for this ring.
     */
    fun start(occurrenceId: String, now: Long): Long {
        if (vibratingOccurrenceId != occurrenceId) {
            // A different ring must not inherit the previous ring's pause or budget.
            vibratingOccurrenceId = occurrenceId
            gate.reset()
            return 0L
        }
        return gate.quietUntil(now)?.minus(now) ?: 0L
    }

    /**
     * Returns when the vibration pause should end, or null when the request is refused: a stale
     * ring, a ring that is not vibrating (stopped, or the snooze list is open), or no budget left.
     */
    fun request(
        activeOccurrenceId: String?,
        requestedOccurrenceId: String,
        now: Long,
        leaseMillis: Long = RingingSpeechQuietGate.LEASE_MILLIS,
    ): Long? {
        if (vibratingOccurrenceId != requestedOccurrenceId) return null
        return gate.request(activeOccurrenceId, requestedOccurrenceId, now, leaseMillis)
    }

    fun reset() {
        vibratingOccurrenceId = null
        gate.reset()
    }
}
