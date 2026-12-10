package com.rohitvarma.ringwise.voiceprobe

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AudioRecordPcmSource
import com.rohitvarma.ringwise.core.RingingPcmSource
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceController
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs Ringwise's real RingingVoiceController with the mic tap on the device's real speech
 * service. A fixture source stands in for the microphone and plays its audio in real time
 * from the moment the tap opens, so the timeline of a ring can be reproduced exactly.
 */
class MicTapControllerProbeTest {
    /** The phone's echo margin after the name (AnnouncementVoiceGate.ECHO_MARGIN_MILLIS). */
    private val MARGIN = 100L
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun phrase(name: String) = instrumentation.context.assets.open("phrase-$name.pcm").use { it.readBytes() }
    /** A real mic's quiet room: a few LSB of noise, never exact zeros (which mean "silenced"). */
    private fun silence(ms: Int) = roomNoise(ms * 32)

    /**
     * A ring whose name is read out: "dismiss" follows 150 ms after it, and
     * listening only starts 550 ms after the name (the echo wait plus start-up), by which time
     * most of the word is over. The name itself must not reach the speech service.
     */
    @Test fun dismissSaidRightAfterTheNameIsHeard() {
        val name = phrase("water-plants")
        val nameEnd = name.size / 32
        val audio = name + silence(150) + phrase("dismiss") + silence(6_000)
        val run = ringTimeline(audio, standbyFirst = true, notBeforeAfterOpen = nameEnd + MARGIN, startAfterOpen = nameEnd + 550L)
        assertEquals(run.toString(), listOf<RingingVoiceCommand>(RingingVoiceCommand.Dismiss), run.commands)
    }

    /** A more typical reaction: "dismiss" 250 ms after the name, all of it after the echo margin. */
    @Test fun dismissQuarterSecondAfterTheNameIsHeard() {
        val name = phrase("water-plants")
        val nameEnd = name.size / 32
        val audio = name + silence(250) + phrase("dismiss") + silence(6_000)
        val run = ringTimeline(audio, standbyFirst = true, notBeforeAfterOpen = nameEnd + MARGIN, startAfterOpen = nameEnd + 550L)
        assertEquals(run.toString(), listOf<RingingVoiceCommand>(RingingVoiceCommand.Dismiss), run.commands)
    }

    /** As above with Daniel's voice, starting even later (a slow screen). */
    @Test fun dismissHeardWhenListeningStartsAfterTheWordEnded() {
        val name = phrase("water-plants")
        val nameEnd = name.size / 32
        val audio = name + silence(150) + phrase("dismiss-daniel") + silence(6_000)
        val run = ringTimeline(audio, standbyFirst = true, notBeforeAfterOpen = nameEnd + MARGIN, startAfterOpen = nameEnd + 1_200L)
        assertEquals(run.toString(), listOf<RingingVoiceCommand>(RingingVoiceCommand.Dismiss), run.commands)
    }

    @Test fun snoozeForTwentyStartedBeforeListening() {
        val name = phrase("water-plants")
        val nameEnd = name.size / 32
        val audio = name + silence(200) + phrase("snooze-20") + silence(6_000)
        val run = ringTimeline(audio, standbyFirst = true, notBeforeAfterOpen = nameEnd + MARGIN, startAfterOpen = nameEnd + 600L)
        assertEquals(run.toString(), listOf<RingingVoiceCommand>(RingingVoiceCommand.Snooze(20)), run.commands)
    }

    /** Words that are not a command never act, even when handed over from the buffer. */
    @Test fun dontSnoozeNeverActs() {
        val name = phrase("water-plants")
        val nameEnd = name.size / 32
        val audio = name + silence(150) + phrase("dont-snooze") + silence(9_000)
        val run = ringTimeline(audio, standbyFirst = true, notBeforeAfterOpen = nameEnd + MARGIN, startAfterOpen = nameEnd + 500L,
            waitMillis = 9_000)
        assertEquals(run.toString(), emptyList<RingingVoiceCommand>(), run.commands)
    }

    /** A failed attempt, then "dismiss" soon after: the retry must hear it, and never replay the first words. */
    @Test fun dismissAfterAFailedAttemptIsHeard() {
        val audio = silence(300) + phrase("dont-snooze") + silence(900) + phrase("dismiss") + silence(6_000)
        val run = ringTimeline(audio, standbyFirst = false, notBeforeAfterOpen = null, startAfterOpen = 0L, waitMillis = 12_000)
        assertEquals(run.toString(), listOf<RingingVoiceCommand>(RingingVoiceCommand.Dismiss), run.commands)
    }

    /**
     * With only 400 ms between them the service hears one phrase, "don't snooze dismiss",
     * which is not a command. The retry must not replay it (or a part of it) either.
     */
    @Test fun wordsInOneUtteranceAreNotReplayedIntoTheRetry() {
        val audio = silence(300) + phrase("dont-snooze") + silence(400) + phrase("dismiss") + silence(8_000)
        val run = ringTimeline(audio, standbyFirst = false, notBeforeAfterOpen = null, startAfterOpen = 0L, waitMillis = 10_000)
        assertEquals(run.toString(), emptyList<RingingVoiceCommand>(), run.commands)
    }

    /**
     * The 21:50 ring: on piped audio the service never ended a silent attempt. A silent
     * attempt must now end after 5 s and a fresh one catch "dismiss" said after it.
     */
    @Test fun silentAttemptEndsAndTheNextOneHearsDismiss() {
        val audio = silence(7_000) + phrase("dismiss") + silence(6_000)
        val run = ringTimeline(audio, standbyFirst = false, notBeforeAfterOpen = null, startAfterOpen = 0L, waitMillis = 14_000)
        assertTrue(run.toString(), run.journal.contains("No speech 5000ms after ready on piped audio"))
        assertEquals(run.toString(), listOf<RingingVoiceCommand>(RingingVoiceCommand.Dismiss), run.commands)
    }

    /** A tap that cannot open falls back to the speech service's own mic and still listens. */
    @Test fun failedTapFallsBackToTheServicesMic() {
        val failing = object : RingingPcmSource {
            override fun open() = "test: mic busy"
            override fun read(target: ByteArray, offset: Int, length: Int) = -3
            override fun stop() = Unit
            override fun close() = Unit
            override val description = "failing test source"
        }
        val run = ringTimeline(ByteArray(0), standbyFirst = false, notBeforeAfterOpen = null, startAfterOpen = 0L,
            waitMillis = 3_000, source = failing)
        assertTrue(run.toString(), run.statuses.contains("Listening · snooze / dismiss"))
        assertEquals(run.toString(), emptyList<RingingVoiceCommand>(), run.commands)
    }

    /** Android feeding the tap exact zeros (a silenced recorder) makes voice use the service's own mic. */
    @Test fun silencedTapFallsBackToTheServicesMic() {
        val zeros = FixturePcmSource(ByteArray(0), noise = ByteArray(640))
        val name = phrase("water-plants").size / 32
        val run = ringTimeline(ByteArray(0), standbyFirst = true, notBeforeAfterOpen = name + MARGIN,
            startAfterOpen = 2_600L, waitMillis = 3_000, source = zeros)
        assertTrue(run.toString(), run.journal.contains("digital silence"))
        assertTrue(run.toString(), run.statuses.contains("Listening · snooze / dismiss"))
        assertEquals(run.toString(), emptyList<RingingVoiceCommand>(), run.commands)
    }

    /** The real microphone through the tap: it opens, records about real time, and closes cleanly. */
    @Test fun realMicTapRecordsInStandby() {
        val lines = Collections.synchronizedList(ArrayList<String>())
        var controller: RingingVoiceController? = null
        instrumentation.runOnMainSync {
            controller = RingingVoiceController(context, onStatus = {}, preferOnDevice = false,
                micSource = { AudioRecordPcmSource(context) }) { false }
            controller!!.standby("probe")
        }
        val began = SystemClock.elapsedRealtime() - 50
        SystemClock.sleep(2_000)
        instrumentation.runOnMainSync { controller!!.stop("probe done") }
        SystemClock.sleep(300)
        val journal = journalSince(began).substringAfter("Standby requested: probe")
        report("real mic tap journal:\n$journal")
        assertTrue(journal, journal.contains("Mic tap started"))
        assertTrue(journal, journal.contains("Mic tap first audio"))
        val recorded = Regex("recorded (\\d+)ms").findAll(journal).lastOrNull()?.groupValues?.get(1)?.toInt() ?: -1
        assertTrue("recorded $recorded ms in 2 s", recorded in 1_700..2_300)
        lines.size
    }

    private data class Run(val commands: List<RingingVoiceCommand>, val statuses: List<String>, val journal: String) {
        override fun toString() = "commands=$commands statuses=$statuses\n$journal"
    }

    private fun ringTimeline(
        audio: ByteArray,
        standbyFirst: Boolean,
        notBeforeAfterOpen: Long?,
        startAfterOpen: Long,
        waitMillis: Long = 8_000,
        source: RingingPcmSource? = null,
    ): Run {
        val commands = Collections.synchronizedList(ArrayList<RingingVoiceCommand>())
        val statuses = Collections.synchronizedList(ArrayList<String>())
        val acted = CountDownLatch(1)
        val fixture = source ?: FixturePcmSource(audio)
        var openedAt = 0L
        var controller: RingingVoiceController? = null
        val began = SystemClock.elapsedRealtime()
        instrumentation.runOnMainSync {
            controller = RingingVoiceController(
                context,
                onStatus = { status -> status?.let(statuses::add) },
                preferOnDevice = false,
                micSource = { fixture },
                audioNotBefore = { notBeforeAfterOpen?.let { openedAt + it } },
            ) { command ->
                commands.add(command)
                acted.countDown()
                true
            }
            openedAt = SystemClock.elapsedRealtime()
            if (standbyFirst) controller!!.standby("probe: announcing") else controller!!.start("probe")
        }
        if (standbyFirst) {
            SystemClock.sleep((openedAt + startAfterOpen - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            instrumentation.runOnMainSync { controller!!.start("probe: announcement ended") }
        }
        acted.await(waitMillis, TimeUnit.MILLISECONDS)
        // Let a wrong second command show itself.
        SystemClock.sleep(500)
        instrumentation.runOnMainSync { controller!!.stop("probe done") }
        SystemClock.sleep(600)
        val run = Run(commands.toList(), statuses.toList(), journalSince(began - 100))
        report(run.toString())
        return run
    }

    /** Lines this process wrote to the voice journal since [sinceElapsed]. */
    private fun journalSince(sinceElapsed: Long): String {
        SystemClock.sleep(200)
        val sinceWall = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - sinceElapsed)
        val directory = java.io.File(context.noBackupFilesDir, "ringing-voice-diagnostics")
        return directory.listFiles().orEmpty().sortedBy { it.name }.flatMap { it.readLines() }
            .filter { line -> line.substringBefore(' ').toLongOrNull()?.let { it >= sinceWall } == true }
            .joinToString("\n") { line ->
                val at = line.substringBefore(' ').toLong()
                "+${at - sinceWall}ms ${line.substringAfter(' ').substringAfter("; ")}"
            }
    }

    private fun report(message: String) {
        Log.i("MicTapProbe", message)
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\nMIC_TAP_PROBE $message\n") })
    }
}

/** Plays [audio] in real time from open(), then silence, like a microphone would. */
private class FixturePcmSource(private val audio: ByteArray, private val noise: ByteArray = roomNoise(3_200)) : RingingPcmSource {
    @Volatile private var stopped = false
    private var openedAt = 0L
    private var position = 0L
    override val description = "fixture ${audio.size / 32}ms"

    override fun open(): String? {
        openedAt = SystemClock.elapsedRealtime()
        return null
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (stopped) return -3
        val due = openedAt + (position + length) / 32
        val wait = due - SystemClock.elapsedRealtime()
        if (wait > 0) SystemClock.sleep(wait)
        if (stopped) return -3
        for (i in 0 until length) {
            val at = position + i
            target[offset + i] = if (at < audio.size) audio[at.toInt()] else noise[(at % noise.size).toInt()]
        }
        position += length
        return length
    }

    override fun stop() { stopped = true }
    override fun close() = Unit
}

/** Little-endian 16-bit samples of -3..3. */
private fun roomNoise(bytes: Int): ByteArray {
    val random = java.util.Random(7)
    val out = ByteArray(bytes - bytes % 2)
    var i = 0
    while (i < out.size) {
        val sample = random.nextInt(7) - 3
        out[i] = (sample and 0xff).toByte()
        out[i + 1] = ((sample shr 8) and 0xff).toByte()
        i += 2
    }
    return out
}
