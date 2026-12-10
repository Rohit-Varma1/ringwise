package com.rohitvarma.ringwise.wear

import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceCommandParser
import com.rohitvarma.ringwise.core.RingingVoiceResults
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Explicit developer probe, with no alarm actions or saved-state edits. The PCM
 * fixture is 16 kHz mono signed 16-bit: 1.5s silence, synthesized "snooze", 3s silence.
 * The provider may ignore injected audio; only a recognized result is evidence.
 */
class RingingSpeechRecognizerProbeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compareEndpointProfilesWithSyntheticSpeech() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("voiceProbe") == "true")
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        compose.setContent { }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val profiles = InstrumentationRegistry.getArguments().getString("profiles")?.split(',')
            ?: listOf("completion-grace", "completion-grace:snooze-five", "completion-grace:dont-snooze",
                "completion-grace:dismiss", "completion-grace:stop-music")
        for (profile in profiles) {
            // "+biased" also sends the production command word list.
            val biased = profile.substringBefore(':').endsWith("+biased")
            val mode = profile.substringBefore(':').removeSuffix("+biased")
            val fixture = profile.substringAfter(':', "snooze")
            val audio = instrumentation.context.assets.open("ringing-$fixture-probe.pcm").use { it.readBytes() }
            val expected = when (fixture) {
                "snooze" -> RingingVoiceCommand.Snooze()
                "snooze-five" -> RingingVoiceCommand.Snooze(5)
                "dismiss" -> RingingVoiceCommand.Dismiss
                "dont-snooze", "stop-music" -> null
                else -> error("Unknown synthetic fixture")
            }
            val expectedPhrases = when (fixture) {
                "snooze-five" -> setOf("snooze for five minutes", "snooze for 5 minutes")
                "dont-snooze" -> setOf("don't snooze", "do not snooze")
                "stop-music" -> setOf("stop the music")
                else -> setOf(fixture)
            }
            fun matchesFixture(text: String) = text.lowercase().trim().trimEnd('.', '!', '?')
                .replace('’', '\'') in expectedPhrases
            val done = CountDownLatch(1)
            val closed = AtomicBoolean(false)
            val pipe = ParcelFileDescriptor.createPipe()
            val started = SystemClock.elapsedRealtime()
            var recognizer: SpeechRecognizer? = null
            var finishRequested = false
            val handler = Handler(Looper.getMainLooper())
            var pendingCompletion: Runnable? = null
            fun cancelCompletion() {
                pendingCompletion?.let(handler::removeCallbacks)
                pendingCompletion = null
            }
            val sessionResults = RingingVoiceResults()
            var completedCommand: RingingVoiceCommand? = null
            var successfulCompletion = false
            var observedFixture = false
            fun report(message: String) {
                instrumentation.sendStatus(0, Bundle().apply {
                    putString("stream", "\nVOICE_PROBE $profile +${SystemClock.elapsedRealtime() - started}ms $message\n")
                })
            }
            instrumentation.runOnMainSync {
                recognizer = SpeechRecognizer.createSpeechRecognizer(instrumentation.targetContext).also { engine ->
                    engine.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = report("ready")
                        override fun onBeginningOfSpeech() {
                            cancelCompletion()
                            sessionResults.speechBegan()
                            report("speech-began")
                        }
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() {
                            report("speech-ended")
                            sessionResults.speechEnded()
                            if (mode in listOf("finish-at-speech-end", "completion-handler") && !finishRequested) {
                                finishRequested = true
                                report("request-final")
                                engine.stopListening()
                            }
                            if (mode == "completion-grace" && !finishRequested) {
                                cancelCompletion()
                                pendingCompletion = Runnable {
                                    pendingCompletion = null
                                    if (!closed.get() && !finishRequested) {
                                        finishRequested = true
                                        report("request-final-after-grace")
                                        engine.stopListening()
                                    }
                                }.also { handler.postDelayed(it, 500) }
                            }
                        }
                        override fun onError(error: Int) {
                            cancelCompletion()
                            report("error=$error")
                            done.countDown()
                        }
                        override fun onResults(results: Bundle?) {
                            cancelCompletion()
                            val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            val transcript = candidates?.firstOrNull().orEmpty()
                            val confidence = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull()
                            val command = RingingVoiceCommandParser.parse(transcript, confidence)
                            successfulCompletion = true
                            if (transcript.isNotBlank()) observedFixture = matchesFixture(transcript)
                            val completed = sessionResults.finish(candidates.orEmpty(), confidence)
                            completedCommand = RingingVoiceCommandParser.parse(completed.transcript, completed.confidence)
                            report("final=${command?.javaClass?.simpleName ?: "no-command"} confidence=$confidence " +
                                "empty=${transcript.isBlank()} candidates=${candidates?.size} keys=${results?.keySet()?.sorted()}")
                            report("resolved=${completedCommand?.javaClass?.simpleName ?: "no-command"} " +
                                "completedPartial=${completed.fromCompletedPartial} fixtureMatched=$observedFixture")
                            done.countDown()
                        }
                        override fun onPartialResults(partialResults: Bundle?) {
                            val transcript = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull().orEmpty()
                            val command = RingingVoiceCommandParser.parse(transcript)
                            val scores = partialResults?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                            observedFixture = matchesFixture(transcript)
                            sessionResults.partial(transcript, scores?.firstOrNull())
                            report("partial=${command?.javaClass?.simpleName ?: "no-command"} " +
                                "scores=${scores?.toList()} keys=${partialResults?.keySet()?.sorted()}")
                        }
                        override fun onSegmentResults(segmentResults: Bundle) {
                            val text = segmentResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull().orEmpty()
                            val confidence = segmentResults.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull()
                            val command = RingingVoiceCommandParser.parse(text, confidence)
                            report("segment=${command?.javaClass?.simpleName ?: "no-command"} confidence=$confidence " +
                                "keys=${segmentResults.keySet().sorted()}")
                        }
                        override fun onEndOfSegmentedSession() = report("segmented-session-ended")
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                    engine.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, mode != "final-only")
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                        if (biased) putStringArrayListExtra(
                            RecognizerIntent.EXTRA_BIASING_STRINGS,
                            ArrayList(RingingVoiceCommandParser.biasingPhrases),
                        )
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        if (mode == "short-silence") {
                            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 650)
                            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 650)
                        }
                    })
                }
            }
            val feeder = Thread {
                runCatching {
                    ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { output ->
                        var offset = 0
                        while (!closed.get() && offset < audio.size) {
                            val count = minOf(640, audio.size - offset)
                            output.write(audio, offset, count)
                            offset += count
                            SystemClock.sleep(20)
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            try {
                if (!done.await(15, TimeUnit.SECONDS)) report("timeout")
                if (mode in listOf("completion-handler", "natural-completion", "completion-grace")) {
                    assertTrue("Speech service must complete: $fixture", successfulCompletion)
                    assertTrue("Speech service must hear the synthetic phrase: $fixture", observedFixture)
                    assertEquals("Completed synthetic utterance: $fixture", expected, completedCommand)
                }
            } finally {
                closed.set(true)
                instrumentation.runOnMainSync {
                    cancelCompletion()
                    sessionResults.cancel()
                    recognizer?.destroy()
                }
                pipe.forEach { runCatching { it.close() } }
                feeder.join(1_000)
            }
            SystemClock.sleep(500)
        }
    }
}
