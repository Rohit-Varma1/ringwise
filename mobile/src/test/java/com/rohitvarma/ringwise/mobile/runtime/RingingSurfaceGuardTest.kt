package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.mobile.runtime.RingingSurfaceAction.NONE
import com.rohitvarma.ringwise.mobile.runtime.RingingSurfaceAction.RESURFACE
import com.rohitvarma.ringwise.mobile.runtime.RingingSurfaceAction.RESURFACE_AND_ESCALATE
import org.junit.Assert.assertEquals
import org.junit.Test

class RingingSurfaceGuardTest {
    private fun decide(
        now: Long,
        hiddenSince: Long?,
        stillRinging: Boolean = true,
        screenOnSince: Long? = 0L,
        lastResurface: Long? = null,
        resurfaces: Int = if (lastResurface == null) 0 else 1,
    ) = RingingSurfaceGuard.decide(
        stillRinging = stillRinging,
        screenOnSinceElapsed = screenOnSince,
        nowElapsed = now,
        hiddenSinceElapsed = hiddenSince,
        lastResurfaceElapsed = lastResurface,
        resurfacesSoFar = resurfaces,
    )

    @Test fun visibleBannerIsLeftAlone() {
        assertEquals(NONE, decide(now = 60_000, hiddenSince = null))
    }

    @Test fun bannerBuriedByAnotherAppComesBack() {
        // 2026-09-30: RustDesk took focus 0.3 s after the banner opened and kept it.
        assertEquals(NONE, decide(now = 10_300, hiddenSince = 10_000))
        assertEquals(RESURFACE, decide(now = 11_000, hiddenSince = 10_000))
    }

    @Test fun briefHandOffDoesNotRelaunch() {
        // Banner to full-screen expansion, or our own launch settling.
        assertEquals(NONE, decide(now = 10_999, hiddenSince = 10_000))
    }

    @Test fun snoozedOrDismissedAlarmIsNeverReopened() {
        assertEquals(NONE, decide(now = 30_000, hiddenSince = 10_000, stillRinging = false))
    }

    @Test fun screenOffNeverWakesTheScreen() {
        assertEquals(NONE, decide(now = 30_000, hiddenSince = 10_000, screenOnSince = null))
    }

    @Test fun screenTurningOnIsTimedFromScreenOn() {
        // Hidden since the screen went off at 10 s; it came back on at 40 s. The banner gets its
        // usual second to restart before being relaunched, and no escalation for the dark period.
        assertEquals(NONE, decide(now = 40_500, hiddenSince = 10_000, screenOnSince = 40_000))
        assertEquals(RESURFACE, decide(now = 41_000, hiddenSince = 10_000, screenOnSince = 40_000))
    }

    @Test fun relaunchesAreSpacedOut() {
        assertEquals(NONE, decide(now = 12_500, hiddenSince = 10_000, lastResurface = 11_000))
        assertEquals(RESURFACE, decide(now = 13_000, hiddenSince = 10_000, lastResurface = 11_000))
    }

    @Test fun stillBuriedAfterSixSecondsPromotesTheNotification() {
        assertEquals(RESURFACE, decide(now = 15_999, hiddenSince = 10_000, lastResurface = 13_000))
        assertEquals(
            RESURFACE_AND_ESCALATE,
            decide(now = 16_000, hiddenSince = 10_000, lastResurface = 13_000),
        )
    }

    @Test fun somethingThatKeepsTakingFocusPromotesTheNotificationOnTheThirdRelaunch() {
        // Each relaunch shows the banner briefly, so the burial never lasts six seconds in a row.
        assertEquals(RESURFACE, decide(now = 21_000, hiddenSince = 20_000, lastResurface = 18_000, resurfaces = 1))
        assertEquals(
            RESURFACE_AND_ESCALATE,
            decide(now = 21_000, hiddenSince = 20_000, lastResurface = 18_000, resurfaces = 2),
        )
    }
}
