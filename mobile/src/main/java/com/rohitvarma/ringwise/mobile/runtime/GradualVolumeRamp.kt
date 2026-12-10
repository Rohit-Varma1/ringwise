package com.rohitvarma.ringwise.mobile.runtime

import kotlin.math.pow

internal object GradualVolumeRamp {
    const val START_VOLUME = 0.10f
    const val STEP_MILLIS = 500L

    /**
     * Moves evenly through perceived loudness instead of raw amplitude, which would sound as if
     * most of the increase happened near the end of the ramp.
     */
    fun volumeAt(elapsedMillis: Long, durationMillis: Long): Float {
        require(durationMillis > 0)
        val progress = (elapsedMillis.toDouble() / durationMillis)
            .coerceIn(0.0, 1.0)
        return START_VOLUME.toDouble()
            .pow(1.0 - progress)
            .toFloat()
    }
}
