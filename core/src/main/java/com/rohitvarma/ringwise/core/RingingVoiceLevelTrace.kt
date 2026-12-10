package com.rohitvarma.ringwise.core

import kotlin.math.roundToInt

/**
 * The loudest microphone level (the recognizer's rmsdB, roughly -2 to 10) in each 250 ms of a
 * listening session, counted from startListening. It shows whether, and when, a voice reached
 * the mic: on 2026-10-20 the phone heard "no speech" and only the session's peak was logged.
 */
internal class RingingVoiceLevelTrace(
    private val bucketMillis: Long = 250,
    private val maxBuckets: Int = 60,
) {
    private var originMillis: Long? = null
    private val peaks = ArrayList<Float?>()
    private var lateSamples = 0

    fun start(atMillis: Long) {
        originMillis = atMillis
        peaks.clear()
        lateSamples = 0
    }

    fun add(atMillis: Long, rmsdB: Float) {
        val origin = originMillis ?: return
        if (!rmsdB.isFinite()) return
        val index = ((atMillis - origin).coerceAtLeast(0) / bucketMillis).toInt()
        if (index >= maxBuckets) {
            lateSamples++
            return
        }
        while (peaks.size <= index) peaks.add(null)
        peaks[index] = peaks[index]?.let { maxOf(it, rmsdB) } ?: rmsdB
    }

    /** "_" marks a quarter second with no level reported (the mic was not open yet, usually). */
    fun describe(): String {
        if (peaks.isEmpty()) return "none"
        val levels = peaks.joinToString(" ") { it?.roundToInt()?.toString() ?: "_" }
        return if (lateSamples > 0) "$levels …(${lateSamples} later samples)" else levels
    }
}
