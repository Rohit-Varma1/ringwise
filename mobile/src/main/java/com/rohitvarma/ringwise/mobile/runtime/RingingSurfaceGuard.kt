package com.rohitvarma.ringwise.mobile.runtime

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger

/**
 * Tracks whether a ringing surface (the sleek banner or the full-screen ring) is actually on
 * screen, so the ringing service can notice when it has been buried.
 *
 * On 2026-09-30 the banner opened over RustDesk and, 0.3 s later - before it had drawn - a touch
 * on RustDesk moved focus back to that task. The banner was stopped behind it while the alarm kept
 * ringing, and nothing could bring it back. The activities report their started/stopped state
 * here and [AlarmRingingService] reopens the surface when it stays hidden.
 */
object RingingSurfaceVisibility {
    private val started = AtomicInteger(0)

    @Volatile
    private var hiddenSinceElapsed: Long = SystemClock.elapsedRealtime()

    fun onSurfaceStarted() {
        started.incrementAndGet()
    }

    fun onSurfaceStopped() {
        if (started.decrementAndGet() <= 0) {
            started.set(0)
            hiddenSinceElapsed = SystemClock.elapsedRealtime()
        }
    }

    val isVisible: Boolean get() = started.get() > 0

    /** Null while a surface is on screen, else when it was last seen (never before [notBefore]). */
    fun hiddenSince(notBefore: Long): Long? =
        if (isVisible) null else maxOf(hiddenSinceElapsed, notBefore)
}

enum class RingingSurfaceAction {
    /** The surface is showing, or it is fine for it to be hidden right now. */
    NONE,

    /** Launch the ringing surface again. */
    RESURFACE,

    /** Relaunching has not worked: make the ringing notification alert with its buttons. */
    RESURFACE_AND_ESCALATE,
}

/** Pure decision for the ringing service's surface guard; see [RingingSurfaceVisibility]. */
object RingingSurfaceGuard {
    /** Covers our own launch and the banner-to-full-screen hand-off without fighting them. */
    const val RESURFACE_AFTER_MILLIS = 1_000L

    /** Minimum gap between relaunch attempts so a slow start is not launched over and over. */
    const val RESURFACE_RETRY_MILLIS = 2_000L

    /** How long the surface may stay buried before the notification is promoted as a backstop. */
    const val ESCALATE_AFTER_MILLIS = 6_000L

    /**
     * Relaunches that already failed to keep it on screen before the notification is promoted.
     * Each relaunch shows the surface briefly, so something that keeps taking focus back would
     * otherwise never be buried for [ESCALATE_AFTER_MILLIS] in one stretch.
     */
    const val ESCALATE_AFTER_RESURFACES = 2

    fun decide(
        stillRinging: Boolean,
        /** When the screen last turned on, or null while it is off. */
        screenOnSinceElapsed: Long?,
        nowElapsed: Long,
        hiddenSinceElapsed: Long?,
        lastResurfaceElapsed: Long?,
        resurfacesSoFar: Int,
    ): RingingSurfaceAction {
        if (!stillRinging || hiddenSinceElapsed == null) {
            return RingingSurfaceAction.NONE
        }
        // Screen off: the surface is stopped on purpose, and relaunching it would wake the screen.
        if (screenOnSinceElapsed == null) return RingingSurfaceAction.NONE
        // After the screen turns on the surface restarts by itself; time it from then, not from
        // when the screen went off, so that is not mistaken for a long burial.
        val hiddenFor = nowElapsed - maxOf(hiddenSinceElapsed, screenOnSinceElapsed)
        if (hiddenFor < RESURFACE_AFTER_MILLIS) return RingingSurfaceAction.NONE
        if (lastResurfaceElapsed != null &&
            nowElapsed - lastResurfaceElapsed < RESURFACE_RETRY_MILLIS
        ) {
            return RingingSurfaceAction.NONE
        }
        return if (
            hiddenFor >= ESCALATE_AFTER_MILLIS || resurfacesSoFar >= ESCALATE_AFTER_RESURFACES
        ) {
            RingingSurfaceAction.RESURFACE_AND_ESCALATE
        } else {
            RingingSurfaceAction.RESURFACE
        }
    }
}
