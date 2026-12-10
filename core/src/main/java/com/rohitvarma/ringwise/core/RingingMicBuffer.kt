package com.rohitvarma.ringwise.core

import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The last few seconds of microphone audio (16 kHz mono 16-bit PCM), addressed by absolute
 * byte position since the tap opened, so a speech session can start from audio recorded
 * before it was created. One writer (the tap thread), any number of readers.
 */
internal class RingingPcmBuffer(private val capacityBytes: Int = DEFAULT_CAPACITY_BYTES) {
    private val data = ByteArray(capacityBytes)
    private val lock = Object()
    /** Bytes ever written. */
    private var total = 0L
    private var ended = false

    val totalBytes: Long get() = synchronized(lock) { total }

    /** The oldest position still held. */
    val oldestBytes: Long get() = synchronized(lock) { maxOf(0L, total - capacityBytes) }

    fun write(source: ByteArray, offset: Int, length: Int) {
        require(length in 0..capacityBytes)
        synchronized(lock) {
            if (ended) return
            var written = 0
            while (written < length) {
                val at = ((total + written) % capacityBytes).toInt()
                val count = minOf(length - written, capacityBytes - at)
                System.arraycopy(source, offset + written, data, at, count)
                written += count
            }
            total += length
            lock.notifyAll()
        }
    }

    /** No more audio will arrive; blocked readers return at once. */
    fun end() = synchronized(lock) {
        ended = true
        lock.notifyAll()
    }

    /**
     * Copies audio from [position] into [target], waiting up to [timeoutMillis] for some to
     * arrive. Returns the bytes copied; 0 when none arrived in time or the buffer ended; and
     * [OVERRUN] when [position] has already been overwritten (the reader fell too far behind).
     */
    fun read(position: Long, target: ByteArray, timeoutMillis: Long): Int = synchronized(lock) {
        if (position < maxOf(0L, total - capacityBytes)) return OVERRUN
        if (position >= total && !ended && timeoutMillis > 0) lock.wait(timeoutMillis)
        if (position < maxOf(0L, total - capacityBytes)) return OVERRUN
        val available = (total - position).coerceAtLeast(0L)
        val count = minOf(available, target.size.toLong()).toInt()
        var copied = 0
        while (copied < count) {
            val at = ((position + copied) % capacityBytes).toInt()
            val run = minOf(count - copied, capacityBytes - at)
            System.arraycopy(data, at, target, copied, run)
            copied += run
        }
        count
    }

    val isEnded: Boolean get() = synchronized(lock) { ended }

    companion object {
        const val BYTES_PER_MILLI = 32
        /** Eight seconds: room for the longest hand-over plus a slow speech service. */
        const val DEFAULT_CAPACITY_BYTES = 8_000 * BYTES_PER_MILLI
        const val OVERRUN = -1
    }
}

/** Where a speech session starts reading the mic tap's audio, and which limit decided it. */
internal data class RingingFeedStart(val atMillis: Long, val reason: String)

internal object RingingFeedStartPolicy {
    /** Never hand a new session more than this much earlier audio. */
    const val MAX_PREROLL_MILLIS = 2_500L

    /**
     * A session that heard no speech may have missed the first syllable of words that began
     * just before it closed (the service reports speech a few hundred ms late), so the next
     * session re-reads that much of its audio. Silence read twice is harmless.
     */
    const val NO_SPEECH_OVERLAP_MILLIS = 500L

    /**
     * The latest of: when the tap's audio begins, the preroll cap, the caller's earliest
     * allowed audio (the end of the alarm-name announcement plus its echo), and the end of the
     * previous session's speech, so a failed utterance is never replayed into the next try.
     */
    fun choose(
        nowMillis: Long,
        tapAudioFromMillis: Long,
        notBeforeMillis: Long?,
        previousBoundaryMillis: Long?,
    ): RingingFeedStart {
        val candidates = listOfNotNull(
            tapAudioFromMillis to "mic tap start",
            (nowMillis - MAX_PREROLL_MILLIS) to "preroll cap",
            notBeforeMillis?.let { it to "after announcement" },
            previousBoundaryMillis?.let { it to "after previous session" },
        )
        val (at, reason) = candidates.maxBy { it.first }
        return RingingFeedStart(minOf(at, nowMillis), reason)
    }
}

/**
 * Actual microphone level, in dBFS, of the audio handed to one speech session, per 250 ms
 * from the first byte fed. A "|" marks where earlier, buffered audio ends and live audio
 * begins. Unlike the service's rmsdB (which tops out at 10), this tells a shout from a buzz.
 */
internal class RingingFeedLevels(
    private val bucketBytes: Int = 250 * RingingPcmBuffer.BYTES_PER_MILLI,
    private val maxBuckets: Int = 80,
) {
    private val levels = ArrayList<Int>()
    private var sumSquares = 0.0
    private var samples = 0
    private var bytesInBucket = 0
    private var liveMarkBucket: Int? = null
    private var fedBytes = 0L
    private var droppedBuckets = 0

    @Synchronized fun markLiveAt(bytesFromFeedStart: Long) {
        liveMarkBucket = (bytesFromFeedStart / bucketBytes).toInt()
    }

    /** [length] is whole 16-bit little-endian samples; a stray last byte is ignored. */
    @Synchronized fun add(buffer: ByteArray, offset: Int, length: Int) {
        fedBytes += length
        var index = offset
        val end = offset + length - 1
        while (index < end) {
            val sample = (buffer[index + 1].toInt() shl 8) or (buffer[index].toInt() and 0xff)
            sumSquares += sample.toDouble() * sample
            samples++
            bytesInBucket += 2
            index += 2
            if (bytesInBucket >= bucketBytes) closeBucket()
        }
    }

    private fun currentLevel(): Int {
        if (samples == 0) return -99
        val rms = sqrt(sumSquares / samples)
        return if (rms < 1.0) -99 else (20 * log10(rms / 32_768.0)).roundToInt()
    }

    private fun closeBucket() {
        if (levels.size < maxBuckets) levels.add(currentLevel()) else droppedBuckets++
        sumSquares = 0.0
        samples = 0
        bytesInBucket = 0
    }

    @Synchronized fun fedMillis(): Long = fedBytes / RingingPcmBuffer.BYTES_PER_MILLI

    @Synchronized fun describe(): String {
        val all = if (samples > 0 && levels.size < maxBuckets) levels + currentLevel() else levels
        if (all.isEmpty()) return "none"
        val parts = ArrayList<String>()
        all.forEachIndexed { index, level ->
            if (index == liveMarkBucket && index > 0) parts.add("|")
            parts.add(level.toString())
        }
        if (droppedBuckets > 0) parts.add("…(+$droppedBuckets later)")
        return parts.joinToString(" ")
    }
}
