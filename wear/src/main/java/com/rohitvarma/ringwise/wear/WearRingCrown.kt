package com.rohitvarma.ringwise.wear

import android.os.SystemClock

/**
 * Crown turns while an alarm rings. The activity reads the crown itself and passes each turn
 * here, so opening and turning the snooze list never waits for the screen to hold Compose
 * focus (a ring that drew before its window had focus used to ignore the crown). Turns that
 * arrive before the ringing screen has drawn are kept briefly and replayed to it.
 *
 * Main thread only.
 */
internal object WearRingCrown {
    /** Returns true when it used the turn. [eventUptime] is when the crown moved. */
    fun interface Listener {
        fun onTurn(pixels: Float, eventUptime: Long): Boolean
    }

    private val listeners = ArrayList<Listener>()
    private var heldPixels = 0f
    private var heldFirstUptime = 0L
    private var heldLastUptime = 0L

    /** The most recently added listener (the snooze list over the ringing screen) hears turns. */
    fun add(listener: Listener, nowUptime: Long = SystemClock.uptimeMillis()) {
        listeners.remove(listener)
        listeners.add(listener)
        val pixels = heldPixels
        val first = heldFirstUptime
        val fresh = pixels != 0f && nowUptime - heldLastUptime <= HELD_TURN_MAX_AGE_MS
        clearHeld()
        if (fresh) listener.onTurn(pixels, first)
    }

    fun remove(listener: Listener) {
        listeners.remove(listener)
    }

    /** A crown turn seen by the activity during a ring. True when nothing else should scroll. */
    fun turned(pixels: Float, eventUptime: Long): Boolean {
        val listener = listeners.lastOrNull()
        if (listener == null) {
            // The ringing screen has not drawn yet: keep the turn for it.
            if (heldPixels == 0f || eventUptime - heldLastUptime > HELD_TURN_MAX_AGE_MS) {
                heldPixels = 0f
                heldFirstUptime = eventUptime
            }
            heldPixels += pixels
            heldLastUptime = eventUptime
            return true
        }
        return listener.onTurn(pixels, eventUptime)
    }

    fun clearHeld() {
        heldPixels = 0f
        heldFirstUptime = 0L
        heldLastUptime = 0L
    }

    // A turn older than this was not meant for the screen that is only now appearing.
    internal const val HELD_TURN_MAX_AGE_MS = 1_500L
}
