package com.rohitvarma.ringwise.wear

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.SdkSuppress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt-in, real-microphone comparison. Stores only levels and callback timing; sends no commands. */
@SdkSuppress(minSdkVersion = 33)
class RingingMicrophoneVibrationProbeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun compareQuietAndVibratingMicrophone() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("microphoneProbe") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        WearRingingStore.initialize(instrumentation.targetContext)
        assumeTrue("Do not probe during a real alarm", WearRingingStore.state.value == null)
        compose.setContent { LocalView.current.keepScreenOn = true }
        val handler = Handler(Looper.getMainLooper())
        // A separate test-package context owns this vibration; production keeps its own owner.
        val vibrator = instrumentation.context.getSystemService(VibratorManager::class.java).defaultVibrator
        for ((trial, vibrating) in listOf(false, true, false, true).withIndex()) {
            assumeTrue("A real alarm must take priority", WearRingingStore.state.value == null)
            val done = CountDownLatch(1)
            val started = SystemClock.elapsedRealtime()
            var closed = false
            var finishRequested = false
            var recognizer: SpeechRecognizer? = null
            val levels = mutableListOf<Float>()
            var beginnings = 0
            var endings = 0
            fun report(message: String) = instrumentation.sendStatus(0, Bundle().apply {
                putString("stream", "\nMIC_PROBE trial=$trial vibration=$vibrating " +
                    "+${SystemClock.elapsedRealtime() - started}ms $message\n")
            })
            fun finish() {
                if (!closed && !finishRequested) {
                    finishRequested = true
                    recognizer?.stopListening()
                }
            }
            val timeLimit = Runnable { finish() }
            val alarmGuard = object : Runnable {
                override fun run() {
                    if (closed) return
                    if (WearRingingStore.state.value != null) {
                        report("aborted-for-real-alarm")
                        vibrator.cancel()
                        recognizer?.cancel()
                        done.countDown()
                    } else handler.postDelayed(this, 100)
                }
            }
            instrumentation.runOnMainSync {
                recognizer = SpeechRecognizer.createSpeechRecognizer(instrumentation.targetContext).also { engine ->
                    engine.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            if (closed) return
                            report("ready")
                            if (vibrating) {
                                vibrator.vibrate(
                                    VibrationEffect.createWaveform(WearAlarmVibrationPattern.timings, WearAlarmVibrationPattern.repeatIndex),
                                    VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
                                )
                                report("vibration-started")
                            }
                            handler.postDelayed(timeLimit, 4_600)
                        }
                        override fun onBeginningOfSpeech() { if (!closed) { beginnings++; report("speech-began") } }
                        override fun onEndOfSpeech() { if (!closed) { endings++; report("speech-ended"); finish() } }
                        override fun onRmsChanged(rmsdB: Float) { if (!closed && rmsdB.isFinite()) levels.add(rmsdB) }
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onError(error: Int) { if (!closed) { report("error=$error"); done.countDown() } }
                        override fun onResults(results: Bundle?) {
                            if (!closed) {
                                report("completed textPresent=" + results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().any(String::isNotBlank))
                                done.countDown()
                            }
                        }
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                    engine.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    })
                }
                handler.post(alarmGuard)
            }
            try {
                if (!done.await(9, TimeUnit.SECONDS)) report("timeout")
            } finally {
                instrumentation.runOnMainSync {
                    closed = true
                    handler.removeCallbacks(timeLimit)
                    handler.removeCallbacks(alarmGuard)
                    vibrator.cancel()
                    recognizer?.destroy()
                    val sorted = levels.sorted()
                    report("summary speechBeginnings=$beginnings speechEndings=$endings samples=${sorted.size} " +
                        "median=${sorted.getOrNull(sorted.size / 2)} p95=${sorted.getOrNull((sorted.size * 0.95).toInt())}")
                }
            }
            SystemClock.sleep(250)
        }
    }
}
