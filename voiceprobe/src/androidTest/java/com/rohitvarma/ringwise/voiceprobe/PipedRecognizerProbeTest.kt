package com.rohitvarma.ringwise.voiceprobe

import android.content.Intent
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceCommandParser
import com.rohitvarma.ringwise.core.RingingVoiceResults
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Platform check: does the device's configured speech service accept audio we hand it, and
 * does it still hear a word whose start was written before the service was ready (a burst of
 * buffered audio followed by live-paced audio)? Fixtures are Mac `say` voices, 16 kHz mono.
 */
class PipedRecognizerProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val biased = InstrumentationRegistry.getArguments().getString("biased") != "false"

    @Test fun realTimeDismiss() = expect("phrase-dismiss", leadSilenceMs = 300, burstMs = 0, RingingVoiceCommand.Dismiss)

    /** The word is already fully buffered when listening starts. */
    @Test fun burstDismissWholeWordBuffered() =
        expect("phrase-dismiss", leadSilenceMs = 100, burstMs = 900, RingingVoiceCommand.Dismiss)

    @Test fun burstDismissDanielHalfBuffered() =
        expect("phrase-dismiss-daniel", leadSilenceMs = 200, burstMs = 550, RingingVoiceCommand.Dismiss)

    @Test fun burstSnoozeTwenty() =
        expect("phrase-snooze-20", leadSilenceMs = 150, burstMs = 700, RingingVoiceCommand.Snooze(20))

    @Test fun burstDontSnoozeIsNotACommand() =
        expect("phrase-dont-snooze", leadSilenceMs = 150, burstMs = 600, null)

    /** Two seconds of buffered audio, the most the ringing screen will hand over. */
    @Test fun longBurstDismiss() =
        expect("phrase-dismiss", leadSilenceMs = 1_300, burstMs = 2_000, RingingVoiceCommand.Dismiss)

    private fun expect(fixture: String, leadSilenceMs: Int, burstMs: Int, expected: RingingVoiceCommand?) {
        val phrase = instrumentation.context.assets.open("$fixture.pcm").use { it.readBytes() }
        val audio = silence(leadSilenceMs) + phrase + silence(3_000)
        val outcome = recognize(audio, burstBytes = minOf(audio.size, bytesFor(burstMs)))
        report("$fixture lead=${leadSilenceMs}ms burst=${burstMs}ms -> $outcome")
        assertEquals("$fixture: ${outcome.transcript}", expected, outcome.command)
    }

    private data class Outcome(
        val transcript: String?,
        val confidence: Float?,
        val command: RingingVoiceCommand?,
        val error: Int?,
        val readyMs: Long?,
        val speechMs: Long?,
        val resultMs: Long?,
        val endMs: Long?,
        val fromPartial: Boolean,
        val burstWrittenMs: Long?,
        val bytesWritten: Long,
    ) {
        override fun toString() = "heard=\"$transcript\" confidence=$confidence command=$command error=$error " +
            "fromPartial=$fromPartial ready=${readyMs}ms speech=${speechMs}ms end=${endMs}ms result=${resultMs}ms burstAccepted=${burstWrittenMs}ms " +
            "fed=${bytesWritten / BYTES_PER_MS}ms"
    }

    private fun recognize(audio: ByteArray, burstBytes: Int): Outcome {
        val done = CountDownLatch(1)
        val closed = AtomicBoolean(false)
        val pipe = ParcelFileDescriptor.createPipe()
        val started = SystemClock.elapsedRealtime()
        var recognizer: SpeechRecognizer? = null
        var transcript: String? = null
        var confidence: Float? = null
        var error: Int? = null
        var readyAt: Long? = null
        var speechAt: Long? = null
        var resultAt: Long? = null
        var endAt: Long? = null
        var fromPartial = false
        val handler = Handler(Looper.getMainLooper())
        var grace: Runnable? = null
        val sessionResults = RingingVoiceResults()
        val burstWrittenAt = AtomicLong(-1)
        val written = AtomicLong()
        instrumentation.runOnMainSync {
            recognizer = SpeechRecognizer.createSpeechRecognizer(instrumentation.targetContext).also { engine ->
                engine.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { readyAt = SystemClock.elapsedRealtime() - started }
                    override fun onBeginningOfSpeech() {
                        speechAt = speechAt ?: (SystemClock.elapsedRealtime() - started)
                        grace?.let(handler::removeCallbacks)
                        sessionResults.speechBegan()
                    }
                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        endAt = SystemClock.elapsedRealtime() - started
                        sessionResults.speechEnded()
                        // Same as the ringing loop: request the result 500 ms after speech ends.
                        grace = Runnable { engine.stopListening() }.also { handler.postDelayed(it, 500) }
                    }
                    override fun onError(code: Int) {
                        error = code
                        resultAt = SystemClock.elapsedRealtime() - started
                        done.countDown()
                    }
                    override fun onResults(results: Bundle?) {
                        val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        val completed = sessionResults.finish(
                            candidates,
                            results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull(),
                        )
                        transcript = completed.transcript
                        confidence = completed.confidence
                        fromPartial = completed.fromCompletedPartial
                        resultAt = SystemClock.elapsedRealtime() - started
                        done.countDown()
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        sessionResults.partial(
                            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty(),
                            partialResults?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull(),
                        )
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                engine.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    if (biased) putStringArrayListExtra(
                        RecognizerIntent.EXTRA_BIASING_STRINGS,
                        ArrayList(RingingVoiceCommandParser.biasingPhrases),
                    )
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                })
            }
        }
        val feeder = Thread {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { output ->
                    if (burstBytes > 0) {
                        output.write(audio, 0, burstBytes)
                        written.addAndGet(burstBytes.toLong())
                    }
                    burstWrittenAt.set(SystemClock.elapsedRealtime() - started)
                    var offset = burstBytes
                    while (!closed.get() && offset < audio.size) {
                        val count = minOf(CHUNK_BYTES, audio.size - offset)
                        output.write(audio, offset, count)
                        written.addAndGet(count.toLong())
                        offset += count
                        SystemClock.sleep(CHUNK_MS)
                    }
                }
            } catch (_: IOException) {
                // The service closed its end after a result.
            }
        }.apply { isDaemon = true; start() }
        try {
            done.await(15, TimeUnit.SECONDS)
        } finally {
            closed.set(true)
            instrumentation.runOnMainSync {
                grace?.let(handler::removeCallbacks)
                sessionResults.cancel()
                recognizer?.destroy()
            }
            runCatching { pipe[0].close() }
            feeder.join(2_000)
        }
        SystemClock.sleep(400)
        val text = transcript
        return Outcome(
            transcript = text,
            confidence = confidence,
            command = text?.let { RingingVoiceCommandParser.parse(it, confidence) },
            error = error,
            readyMs = readyAt,
            speechMs = speechAt,
            resultMs = resultAt,
            endMs = endAt,
            fromPartial = fromPartial,
            burstWrittenMs = burstWrittenAt.get().takeIf { it >= 0 },
            bytesWritten = written.get(),
        )
    }

    private fun report(message: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\nPIPED_PROBE $message\n") })
    }

    private companion object {
        const val BYTES_PER_MS = 32
        const val CHUNK_MS = 20L
        const val CHUNK_BYTES = (CHUNK_MS * BYTES_PER_MS).toInt()
        fun bytesFor(ms: Int) = ms * BYTES_PER_MS
        fun silence(ms: Int) = ByteArray(bytesFor(ms))
    }
}
