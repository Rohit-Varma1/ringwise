package com.rohitvarma.ringwise.core

/**
 * Lends the alarm quiet time while someone is actually speaking. Each request extends a short
 * lease, so the alarm returns soon after speech stops; a rolling budget stops ambient speech
 * (a TV, a conversation) from keeping a ringing alarm muted.
 */
class RingingSpeechQuietGate {
    private var occurrenceId: String? = null
    /** Granted quiet spans as [start, end], oldest first. */
    private val spans = ArrayDeque<LongArray>()

    /**
     * Returns when the quiet should end, or null when the alarm must keep ringing normally.
     * A shorter request never cuts short a longer window already granted: speech heard inside a
     * four-second "talk now" pause keeps that pause's end.
     */
    fun request(
        activeOccurrenceId: String?,
        requestedOccurrenceId: String,
        now: Long,
        leaseMillis: Long = LEASE_MILLIS,
    ): Long? {
        if (activeOccurrenceId == null || activeOccurrenceId != requestedOccurrenceId) return null
        if (occurrenceId != activeOccurrenceId) {
            occurrenceId = activeOccurrenceId
            spans.clear()
        }
        val current = spans.lastOrNull()?.takeIf { it[1] >= now }
        val until = maxOf(now + leaseMillis, current?.get(1) ?: Long.MIN_VALUE)
        val windowStart = until - BUDGET_WINDOW_MILLIS
        while (spans.isNotEmpty() && spans.first()[1] <= windowStart) spans.removeFirst()
        val addedFrom = current?.get(1) ?: now
        val used = spans.sumOf { maxOf(0L, it[1] - maxOf(it[0], windowStart)) }
        if (used + (until - addedFrom) > BUDGET_MILLIS) return null
        if (current != null) current[1] = until else spans.addLast(longArrayOf(now, until))
        return until
    }

    /** When the granted quiet ends, or null when the alarm is not quiet at [now]. */
    fun quietUntil(now: Long): Long? = spans.lastOrNull()?.get(1)?.takeIf { it > now }

    fun reset() {
        occurrenceId = null
        spans.clear()
    }

    companion object {
        /** Quiet lasts this long after the latest sign of speech. */
        const val LEASE_MILLIS = 1_500L
        /** At most this much quiet in any [BUDGET_WINDOW_MILLIS]. */
        const val BUDGET_MILLIS = 12_000L
        const val BUDGET_WINDOW_MILLIS = 60_000L
    }
}

/** Why the voice loop asks the alarm to go quiet; each reason has its own lease length. */
enum class RingingQuietReason(val leaseMillis: Long) {
    /**
     * The microphone just became ready. People start speaking 0.5–2.2 s later, and a 1.5 s pause
     * ended right as they began, so the returning buzz was heard as speech and clipped the command.
     */
    TALK_NOW(4_000L),
    /** A session heard speech but no command; the repeat attempt gets the same clean start. */
    RETRY(4_000L),
    /** Speech is continuing; renewed every half second until it ends. */
    SPEECH(RingingSpeechQuietGate.LEASE_MILLIS),
}
