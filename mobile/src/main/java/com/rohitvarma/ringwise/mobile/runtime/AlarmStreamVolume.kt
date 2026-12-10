package com.rohitvarma.ringwise.mobile.runtime

import kotlin.math.ceil

internal object AlarmStreamVolume {
    /** Attenuate inside our player below the first native step; never amplify audio.
     * Keep higher settings unchanged and avoid a gain reset at each native step.
     */
    fun playerGainForPercent(maximumIndex: Int, percent: Int): Float {
        require(maximumIndex > 0)
        return (maximumIndex * percent.coerceIn(1, 100) / 100f).coerceAtMost(1f)
    }

    fun indexForPercent(maximumIndex: Int, percent: Int): Int {
        require(maximumIndex > 0)
        val safePercent = percent.coerceIn(1, 100)
        return ceil(maximumIndex * safePercent / 100.0)
            .toInt()
            .coerceIn(1, maximumIndex)
    }
}
