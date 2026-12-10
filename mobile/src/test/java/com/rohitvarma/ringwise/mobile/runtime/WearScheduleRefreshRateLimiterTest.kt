package com.rohitvarma.ringwise.mobile.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearScheduleRefreshRateLimiterTest {
    @Test
    fun repeatedRequestsAreRejectedUntilTheIntervalPasses() {
        val limiter = WearScheduleRefreshRateLimiter(minimumIntervalMillis = 300_000L)

        assertTrue(limiter.shouldAccept(nowElapsedRealtime = 1_000L))
        assertFalse(limiter.shouldAccept(nowElapsedRealtime = 1_001L))
        assertFalse(limiter.shouldAccept(nowElapsedRealtime = 300_999L))
        assertTrue(limiter.shouldAccept(nowElapsedRealtime = 301_000L))
    }

    @Test
    fun elapsedRealtimeResetStartsAFreshWindow() {
        val limiter = WearScheduleRefreshRateLimiter(minimumIntervalMillis = 300_000L)

        assertTrue(limiter.shouldAccept(nowElapsedRealtime = 900_000L))
        assertTrue(limiter.shouldAccept(nowElapsedRealtime = 100L))
    }
}
