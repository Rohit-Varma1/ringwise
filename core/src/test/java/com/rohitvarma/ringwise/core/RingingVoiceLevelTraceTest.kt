package com.rohitvarma.ringwise.core

import org.junit.Assert.assertEquals
import org.junit.Test

class RingingVoiceLevelTraceTest {
    @Test fun keepsTheLoudestLevelOfEachQuarterSecond() {
        val trace = RingingVoiceLevelTrace()
        trace.start(1_000)
        // Mic opens 600 ms in (buckets 0 and 1 stay empty), then a word at about 1 s.
        trace.add(1_600, -2.1f)
        trace.add(1_700, -1.6f)
        trace.add(1_800, 4.4f)
        trace.add(2_000, 9.6f)
        trace.add(2_240, 10f)
        trace.add(2_300, 3.2f)
        assertEquals("_ _ -2 4 10 3", trace.describe())
    }

    @Test fun reportsNoneBeforeAnyLevelAndIgnoresBadValues() {
        val trace = RingingVoiceLevelTrace()
        trace.add(500, 5f) // before start: no origin yet
        trace.start(1_000)
        trace.add(1_100, Float.NaN)
        trace.add(1_100, Float.POSITIVE_INFINITY)
        assertEquals("none", trace.describe())
        trace.add(900, 2f) // a late callback stamped before start counts as the first bucket
        assertEquals("2", trace.describe())
    }

    @Test fun capsTheTraceAndCountsLaterSamples() {
        val trace = RingingVoiceLevelTrace(bucketMillis = 250, maxBuckets = 4)
        trace.start(0)
        listOf(0L, 250L, 500L, 750L, 1_000L, 1_250L).forEach { trace.add(it, 1f) }
        assertEquals("1 1 1 1 …(2 later samples)", trace.describe())
    }

    @Test fun restartingClearsThePreviousSession() {
        val trace = RingingVoiceLevelTrace()
        trace.start(0)
        trace.add(0, 8f)
        trace.start(10_000)
        trace.add(10_300, 1f)
        assertEquals("_ 1", trace.describe())
    }
}
