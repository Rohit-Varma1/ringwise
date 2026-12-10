package com.rohitvarma.ringwise.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RingingPcmBufferTest {
    private fun bytes(from: Int, count: Int) = ByteArray(count) { (from + it).toByte() }

    @Test fun readsBackWhatWasWrittenFromAnyHeldPosition() {
        val buffer = RingingPcmBuffer(capacityBytes = 16)
        buffer.write(bytes(0, 10), 0, 10)
        val target = ByteArray(8)
        assertEquals(6, buffer.read(4, target, 0))
        assertArrayEquals(bytes(4, 6), target.copyOf(6))
        assertEquals(10L, buffer.totalBytes)
        assertEquals(0L, buffer.oldestBytes)
    }

    @Test fun wrapsAroundAndReportsOverwrittenAudio() {
        val buffer = RingingPcmBuffer(capacityBytes = 16)
        buffer.write(bytes(0, 12), 0, 12)
        buffer.write(bytes(12, 12), 0, 12)
        assertEquals(24L, buffer.totalBytes)
        assertEquals(8L, buffer.oldestBytes)
        assertEquals(RingingPcmBuffer.OVERRUN, buffer.read(7, ByteArray(4), 0))
        val target = ByteArray(16)
        assertEquals(16, buffer.read(8, target, 0))
        assertArrayEquals(bytes(8, 16), target)
    }

    @Test fun waitsForNewAudioThenReturnsIt() {
        val buffer = RingingPcmBuffer(capacityBytes = 64)
        val writer = Thread {
            Thread.sleep(50)
            buffer.write(bytes(0, 4), 0, 4)
        }.apply { start() }
        val target = ByteArray(8)
        val started = System.nanoTime()
        val count = buffer.read(0, target, 2_000)
        writer.join()
        assertEquals(4, count)
        assertTrue("returned when audio arrived, not at the timeout", System.nanoTime() - started < 1_500_000_000L)
    }

    @Test fun endedBufferReturnsAtOnceAndIgnoresLaterWrites() {
        val buffer = RingingPcmBuffer(capacityBytes = 64)
        buffer.end()
        val started = System.nanoTime()
        assertEquals(0, buffer.read(0, ByteArray(4), 5_000))
        assertTrue(System.nanoTime() - started < 1_000_000_000L)
        buffer.write(bytes(0, 4), 0, 4)
        assertEquals(0L, buffer.totalBytes)
    }

    @Test fun readNeverReturnsMoreThanTheTarget() {
        val buffer = RingingPcmBuffer(capacityBytes = 64)
        buffer.write(bytes(0, 40), 0, 40)
        assertEquals(10, buffer.read(30, ByteArray(20), 0))
        assertEquals(20, buffer.read(0, ByteArray(20), 0))
    }
}

class RingingFeedStartPolicyTest {
    @Test fun firstSessionStartsJustAfterTheAnnouncement() {
        val choice = RingingFeedStartPolicy.choose(
            nowMillis = 10_600, tapAudioFromMillis = 6_000, notBeforeMillis = 10_200, previousBoundaryMillis = null,
        )
        assertEquals(RingingFeedStart(10_200, "after announcement"), choice)
    }

    @Test fun neverEarlierThanTheTapsFirstAudio() {
        val choice = RingingFeedStartPolicy.choose(
            nowMillis = 10_600, tapAudioFromMillis = 10_550, notBeforeMillis = 10_200, previousBoundaryMillis = null,
        )
        assertEquals(RingingFeedStart(10_550, "mic tap start"), choice)
    }

    @Test fun stalePreviousAnnouncementIsCappedByThePreroll() {
        val choice = RingingFeedStartPolicy.choose(
            nowMillis = 60_000, tapAudioFromMillis = 1_000, notBeforeMillis = 5_000, previousBoundaryMillis = null,
        )
        assertEquals(RingingFeedStart(60_000 - RingingFeedStartPolicy.MAX_PREROLL_MILLIS, "preroll cap"), choice)
    }

    @Test fun retryStartsAfterThePreviousSessionsSpeech() {
        val choice = RingingFeedStartPolicy.choose(
            nowMillis = 25_000, tapAudioFromMillis = 6_000, notBeforeMillis = 10_200, previousBoundaryMillis = 24_600,
        )
        assertEquals(RingingFeedStart(24_600, "after previous session"), choice)
    }

    @Test fun neverStartsInTheFuture() {
        val choice = RingingFeedStartPolicy.choose(
            nowMillis = 1_000, tapAudioFromMillis = 1_200, notBeforeMillis = 1_500, previousBoundaryMillis = null,
        )
        assertEquals(1_000L, choice.atMillis)
    }

    @Test fun withoutAnyLimitsUsesTheWholePreroll() {
        val choice = RingingFeedStartPolicy.choose(
            nowMillis = 30_000, tapAudioFromMillis = 0, notBeforeMillis = null, previousBoundaryMillis = null,
        )
        assertEquals(RingingFeedStart(27_500, "preroll cap"), choice)
    }
}

class RingingFeedLevelsTest {
    private fun samples(value: Int, count: Int) = ByteArray(count * 2).also { bytes ->
        for (i in 0 until count) {
            bytes[i * 2] = (value and 0xff).toByte()
            bytes[i * 2 + 1] = ((value shr 8) and 0xff).toByte()
        }
    }

    @Test fun reportsDbfsPerQuarterSecondWithTheLiveMark() {
        val levels = RingingFeedLevels()
        // A quarter second is 4,000 samples: silence, then full scale, then a tenth of it.
        levels.markLiveAt(8_000L * 2)
        levels.add(samples(0, 4_000), 0, 8_000)
        levels.add(samples(32_767, 4_000), 0, 8_000)
        levels.add(samples(-3_277, 4_000), 0, 8_000)
        assertEquals("-99 0 | -20", levels.describe())
        assertEquals(750L, levels.fedMillis())
    }

    @Test fun includesThePartialLastQuarter() {
        val levels = RingingFeedLevels()
        levels.add(samples(3_277, 100), 0, 200)
        assertEquals("-20", levels.describe())
    }

    @Test fun emptyFeedSaysNone() {
        assertEquals("none", RingingFeedLevels().describe())
    }

    @Test fun capsTheTraceAndCountsTheRest() {
        val levels = RingingFeedLevels(bucketBytes = 4, maxBuckets = 2)
        levels.add(samples(100, 8), 0, 16)
        assertEquals("-50 -50 …(+2 later)", levels.describe())
    }
}
