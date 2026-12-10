package com.rohitvarma.ringwise.core

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * The owner must start only while RESUMED and stop on action, occurrence change, or a pause
 * (after at most a brief grace, during which it must refuse commands).
 */
class RingingVoiceController(
    context: Context,
    onStatus: (String?) -> Unit,
    private val preferOnDevice: Boolean = true,
    /**
     * Asks the alarm's output owner (phone player, Watch vibration) to stay quiet for at least
     * the given milliseconds. Returns the elapsedRealtime when output resumes, or null if refused.
     */
    private val quietAlarm: (leaseMillis: Long) -> Long? = { null },
    /**
     * When set, a mic tap records for the whole ring and each speech session is fed from it,
     * starting with audio recorded before the session existed, so nothing said after the
     * alarm name (or between attempts) is lost. Null keeps the speech service's own mic.
     */
    private val micSource: (() -> RingingPcmSource)? = null,
    /** elapsedRealtime of the earliest audio a session may hear (the end of the name announcement). */
    private val audioNotBefore: () -> Long? = { null },
    onCommand: (RingingVoiceCommand) -> Boolean,
) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val diagnostics = RingingVoiceDiagnostics(appContext)
    /** When the alarm's own output last returned (or will return) to normal; null before any quiet. */
    private var quietUntil: Long? = null
    private var quietRefusalLogged = false
    private val ownerId = "${android.os.Process.myPid()}:${nextOwner.incrementAndGet()}"
    private var systemFallback = false
    private var lastStatus: String? = null
    private var lastSessionClosedAt: Long? = null
    private var tap: RingingMicTap? = null
    /** start() was called and no stop() or standby() since. */
    private var sessionsWanted = false
    /** The tap or piped sessions failed since the last stop(); use the speech service's own mic. */
    private var pipedFallback = false
    /** Audio before this time was already heard by an earlier session of this run. */
    private var previousSessionBoundary: Long? = null
    private val loop = RingingVoiceLoop(
        scheduler = VoiceScheduler { delay, action ->
            val queuedAt = SystemClock.elapsedRealtime()
            val task = Runnable {
                if (delay == 0L) record("Startup task ran after ${SystemClock.elapsedRealtime() - queuedAt}ms in main queue")
                action()
            }
            if (delay == 0L) record("Startup task queued")
            handler.postDelayed(task, delay)
            VoiceCancellation { handler.removeCallbacks(task) }
        },
        createEngine = ::createEngine,
        quietAlarm = { reason ->
            val now = SystemClock.elapsedRealtime()
            val until = runCatching { this@RingingVoiceController.quietAlarm(reason.leaseMillis) }.getOrNull()
            val previous = quietUntil
            if (until != null) {
                quietUntil = until
                // Speech renewals arrive every half second; log each pause once.
                if (reason != RingingQuietReason.SPEECH) {
                    record("Alarm output quiet for ${until - now}ms (${reason.name.lowercase()} cue)")
                } else if (previous == null || now >= previous) {
                    record("Alarm output quieted while speech continues; until +${until - now}ms")
                }
            } else if (reason != RingingQuietReason.SPEECH || !quietRefusalLogged) {
                if (reason == RingingQuietReason.SPEECH) quietRefusalLogged = true
                record("Alarm quiet request refused (${reason.name.lowercase()}; budget used or alarm not ringing here)")
            }
        },
        onStatus = { status ->
            if (status != lastStatus) {
                lastStatus = status
                record("Voice status: ${status ?: "stopped"}")
            }
            onStatus(status)
        },
        onCommand = { command ->
            record("Dispatching ${command.describe()}")
            val accepted = onCommand(command)
            record("Action ${if (accepted) "accepted" else "rejected"}: ${command.describe()}")
            accepted
        },
    )

    fun start(reason: String = "owner request") {
        record("Start requested: $reason")
        openTapIfWanted()
        if (!sessionsWanted) previousSessionBoundary = null
        sessionsWanted = true
        loop.start()
    }

    /**
     * No speech sessions (for example while the phone reads the alarm name), but the mic tap
     * keeps recording so the first session can hear what was said right after the name.
     */
    fun standby(reason: String = "owner request") {
        // Repeated calls change nothing (and must not clear the owner's status line).
        if (!sessionsWanted && (micSource == null || tap != null || pipedFallback)) return
        record("Standby requested: $reason")
        if (sessionsWanted) {
            sessionsWanted = false
            loop.stop()
        }
        openTapIfWanted()
    }

    fun stop(reason: String = "owner request") {
        record("Stop requested: $reason")
        sessionsWanted = false
        loop.stop()
        closeTap()
        // The next start (the next ring, or this one after a pause) tries the tap again.
        pipedFallback = false
    }

    private fun openTapIfWanted() {
        val factory = micSource ?: return
        if (pipedFallback || Build.VERSION.SDK_INT < 33) return
        if (tap?.isUsable == true) return
        closeTap()
        val created = RingingMicTap(runCatching(factory).getOrElse {
            record("Mic tap source failed: ${it.javaClass.simpleName}; using the speech service's own mic")
            pipedFallback = true
            return
        }, ::record)
        if (created.open() != null) {
            record("Using the speech service's own mic for this ring")
            pipedFallback = true
            return
        }
        tap = created
    }

    private fun closeTap() {
        val previous = tap ?: return
        tap = null
        previous.close()
    }

    private fun usePipedFallback(why: String) {
        if (pipedFallback) return
        pipedFallback = true
        record("Mic tap feed abandoned for this ring ($why); using the speech service's own mic")
        closeTap()
    }

    private fun record(message: String) {
        val entry = "owner=$ownerId; $message"
        Log.d(TAG, entry)
        diagnostics.record(entry)
    }

    private fun createEngine(listener: RingingSpeechEngine.Listener): RingingSpeechEngine {
        val creatingAt = SystemClock.elapsedRealtime()
        record("Engine creation began")
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("Microphone permission required")
        }
        val permissionAt = SystemClock.elapsedRealtime()
        val onDevice = preferOnDevice && !systemFallback && Build.VERSION.SDK_INT >= 31 &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)
        val onDeviceCheckedAt = SystemClock.elapsedRealtime()
        record("Service selection: permission=${permissionAt - creatingAt}ms; " +
            "onDeviceCheck=${onDeviceCheckedAt - permissionAt}ms; onDevice=$onDevice")
        val recognizer = if (onDevice) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext)
        } else {
            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                throw UnsupportedOperationException("No speech service")
            }
            record("System service available after ${SystemClock.elapsedRealtime() - onDeviceCheckedAt}ms")
            SpeechRecognizer.createSpeechRecognizer(appContext)
        }
        record("Engine created after ${SystemClock.elapsedRealtime() - creatingAt}ms")
        val activeTap = tap
        if (activeTap != null && !activeTap.isUsable) {
            usePipedFallback("mic tap failed: ${activeTap.failure ?: "stopped"}")
        } else if (activeTap != null) {
            val now = SystemClock.elapsedRealtime()
            val silentFor = activeTap.silencedFor(now)
            if (silentFor >= SILENCED_TAP_MILLIS && now - activeTap.audioFromMillis >= SILENCED_TAP_MILLIS) {
                usePipedFallback("mic tap hears only digital silence for ${silentFor}ms; " +
                    "systemSilenced=${activeTap.systemSilenced()}")
            }
        }
        val pipedTap = tap?.takeIf { it.isUsable && !pipedFallback && Build.VERSION.SDK_INT >= 33 }
        return object : RingingSpeechEngine {
            private var feed: RingingMicFeed? = null
            private var readPipe: android.os.ParcelFileDescriptor? = null
            private var ready = false
            private var silenceTimeout: Runnable? = null
            private var closed = false
            private var startedAt = 0L
            private var listeningRequestedAt = 0L
            private var speechStartedAt: Long? = null
            private var speechEndedAt: Long? = null
            private var partialSeen = false
            private var rmsSamples = 0
            private var peakRms = Float.NEGATIVE_INFINITY
            private var lastPartialCommand: RingingVoiceCommand? = null
            private var lastPartialText: String? = null
            private var partialLines = 0
            private var partialCommandSeen = false
            private val levels = RingingVoiceLevelTrace()
            private val sessionResults = RingingVoiceResults()

            override fun start() {
                startedAt = SystemClock.elapsedRealtime()
                record("Starting ringing speech session (${if (onDevice) "on-device" else "system"}; default endpoint; " +
                    "guarded completion; biased=${Build.VERSION.SDK_INT >= 33})")
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (closed) return
                        ready = true
                        val now = SystemClock.elapsedRealtime()
                        record("Ready after ${now - startedAt}ms; sinceStartListening=${now - listeningRequestedAt}ms")
                        lastSessionClosedAt?.let { record("Listening gap since previous session closed=${now - it}ms") }
                        if (pipedTap != null) {
                            // With its own mic the service ends a silent attempt after about 5 s;
                            // on piped audio it never does (2026-10-24 21:50: one 16 s attempt).
                            // End it the same way so each try starts fresh.
                            silenceTimeout = Runnable {
                                silenceTimeout = null
                                if (!closed && speechStartedAt == null) {
                                    record("No speech ${PIPED_NO_SPEECH_MILLIS}ms after ready on piped audio; ending this attempt")
                                    runCatching { recognizer.stopListening() }
                                }
                            }.also { handler.postDelayed(it, PIPED_NO_SPEECH_MILLIS) }
                        }
                        listener.ready()
                    }
                    override fun onBeginningOfSpeech() {
                        if (closed) return
                        silenceTimeout?.let(handler::removeCallbacks)
                        silenceTimeout = null
                        val now = SystemClock.elapsedRealtime()
                        speechStartedAt = now
                        speechEndedAt = null
                        sessionResults.speechBegan()
                        // The alarm's own output returning can be heard as speech; keep the spacing.
                        val output = quietUntil?.let { until ->
                            if (now < until) "output quiet for ${until - now}ms more" else "output resumed ${now - until}ms ago"
                        } ?: "output not quieted"
                        record("Speech detected after ${now - startedAt}ms; $output")
                        listener.speechBegan()
                    }
                    override fun onRmsChanged(rmsdB: Float) {
                        if (closed || !rmsdB.isFinite()) return
                        rmsSamples++
                        peakRms = maxOf(peakRms, rmsdB)
                        levels.add(SystemClock.elapsedRealtime(), rmsdB)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        if (closed) return
                        val now = SystemClock.elapsedRealtime()
                        speechEndedAt = now
                        sessionResults.speechEnded()
                        record("Speech ended after ${now - startedAt}ms")
                        listener.speechEnded()
                    }
                    override fun onError(error: Int) {
                        if (closed) return
                        val now = SystemClock.elapsedRealtime()
                        record("Speech session ended with code $error; partialSeen=$partialSeen; " +
                            "nearMiss=$partialCommandSeen; " +
                            "session=${now - startedAt}ms; " +
                            "sinceSpeech=${speechStartedAt?.let { now - it }}ms; " +
                            "sinceEnd=${speechEndedAt?.let { now - it }}ms")
                        if (pipedTap != null && !ready && error in setOf(
                                SpeechRecognizer.ERROR_AUDIO,
                                SpeechRecognizer.ERROR_CLIENT,
                        )) {
                            // The service would not take our audio; its own mic still works.
                            usePipedFallback("speech service error $error before ready")
                            // Retried at once (150 ms, no backoff), now with the service's own mic.
                            listener.error(VoiceFailure.NO_SPEECH)
                            return
                        }
                        if (onDevice && error in setOf(
                                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                        )) {
                            systemFallback = true
                            listener.error(VoiceFailure.SERVICE)
                            return
                        }
                        listener.error(when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> VoiceFailure.NO_SPEECH
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                            SpeechRecognizer.ERROR_SERVER -> VoiceFailure.NETWORK
                            SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> VoiceFailure.DISCONNECTED
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceFailure.PERMISSION
                            SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> VoiceFailure.RATE_LIMIT
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                            SpeechRecognizer.ERROR_AUDIO -> VoiceFailure.BUSY
                            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> VoiceFailure.UNAVAILABLE
                            else -> VoiceFailure.SERVICE
                        })
                    }
                    override fun onResults(results: Bundle?) {
                        if (closed) return
                        // Never promote a lower-ranked alternative into an alarm action.
                        val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        val finalConfidence = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                            ?.firstOrNull()
                        val completed = sessionResults.finish(candidates, finalConfidence)
                        val transcript = completed.transcript
                        val confidence = completed.confidence
                        val now = SystemClock.elapsedRealtime()
                        val command = RingingVoiceCommandParser.parse(transcript, confidence)
                        val outcome = when {
                            command != null -> command.describe() +
                                when {
                                    RingingVoiceCommandParser.isRelaxedForm(transcript) -> " (relaxed phrase)"
                                    RingingVoiceCommandParser.isTailOnlySnooze(transcript) -> " (tail only)"
                                    else -> ""
                                }
                            transcript.isBlank() -> "empty"
                            RingingVoiceCommandParser.parse(transcript) != null ||
                                RingingVoiceCommandParser.isTailOnlySnooze(transcript) -> "low confidence"
                            else -> "unrecognized phrase"
                        }
                        // Personal build: the words exactly as heard go to the local journal (48 h).
                        record("Final result: $outcome; confidence=$confidence; " +
                            "heard=\"${RingingVoiceCommandParser.journalText(transcript)}\"; " +
                            "completedPartial=${completed.fromCompletedPartial}; " +
                            "zeroScoreConfirmed=${completed.zeroScoreConfirmedByPartial}; " +
                            // A partial named a command but nothing acted: the misses worth fixing.
                            "nearMiss=${command == null && partialCommandSeen}; " +
                            "session=${now - startedAt}ms; " +
                            "sinceSpeech=${speechStartedAt?.let { now - it }}ms; " +
                            "sinceEnd=${speechEndedAt?.let { now - it }}ms")
                        listener.result(transcript, confidence)
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        if (closed) return
                        val transcript = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull().orEmpty()
                        val confidence = partialResults?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                            ?.firstOrNull()
                        sessionResults.partial(transcript, confidence)
                        val command = RingingVoiceCommandParser.parse(transcript, confidence)
                        // Save only the latest hypothesis. It can change, e.g.
                        // "snooze" -> "snooze for five minutes"; never dispatch here.
                        // Command changes always log; word-only changes (capped) show how a mishearing formed.
                        val text = RingingVoiceCommandParser.journalText(transcript)
                        val commandChanged = !partialSeen || command != lastPartialCommand
                        if (commandChanged || (text != lastPartialText && partialLines < MAX_PARTIAL_LINES)) {
                            partialLines++
                            record("Partial result: ${command?.describe() ?: "no command"}; " +
                                "confidence=$confidence; heard=\"$text\"; " +
                                "session=${SystemClock.elapsedRealtime() - startedAt}ms")
                        }
                        partialSeen = true
                        lastPartialCommand = command
                        lastPartialText = text
                        // Ignore confidence: a near miss is any command the user plausibly said.
                        if (RingingVoiceCommandParser.parse(transcript) != null) partialCommandSeen = true
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                val language = (Locale.getDefault().takeIf { it.language == "en" } ?: Locale.US)
                    .stripExtensions()
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    if (Build.VERSION.SDK_INT >= 33) {
                        // Favour the command words over look-alikes such as "news".
                        putStringArrayListExtra(
                            RecognizerIntent.EXTRA_BIASING_STRINGS,
                            ArrayList(RingingVoiceCommandParser.biasingPhrases),
                        )
                    }
                    // Keep the provider's default endpoint. A 650 ms silence hint
                    // made Pixel Watch sessions end before speech in physical tests.
                }
                val pipedFeed = pipedTap?.let { source -> preparePipedAudio(source, intent) }
                listeningRequestedAt = SystemClock.elapsedRealtime()
                levels.start(listeningRequestedAt)
                record("Calling startListening; setup=${listeningRequestedAt - startedAt}ms")
                recognizer.startListening(intent)
                pipedFeed?.start()
                record("startListening returned after ${SystemClock.elapsedRealtime() - listeningRequestedAt}ms")
            }

            /** Points the session at a pipe fed from the tap; returns the feed to start. */
            private fun preparePipedAudio(source: RingingMicTap, intent: Intent): RingingMicFeed? {
                val now = SystemClock.elapsedRealtime()
                val notBefore = audioNotBefore()
                val choice = RingingFeedStartPolicy.choose(
                    nowMillis = now,
                    tapAudioFromMillis = source.audioFromMillis,
                    notBeforeMillis = notBefore,
                    previousBoundaryMillis = previousSessionBoundary,
                )
                val startPosition = source.positionAt(choice.atMillis)
                val pipe = runCatching { android.os.ParcelFileDescriptor.createPipe() }.getOrElse {
                    record("Mic feed pipe failed: ${it.javaClass.simpleName}; this attempt uses the service's own mic")
                    return null
                }
                readPipe = pipe[0]
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16_000)
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
                val earlier = (source.buffer.totalBytes - startPosition) / RingingPcmBuffer.BYTES_PER_MILLI
                record("Mic feed: handing over ${earlier}ms of earlier audio (from ${choice.reason}); " +
                    "announcement end ${notBefore?.let { "${now - it}ms ago" } ?: "none"}; " +
                    "previous boundary ${previousSessionBoundary?.let { "${now - it}ms ago" } ?: "none"}; " +
                    "mic tap running ${now - source.audioFromMillis}ms")
                return RingingMicFeed(source, startPosition, pipe[1]).also { feed = it }
            }

            override fun finish() {
                if (closed) return
                record("Requesting speech completion after grace period")
                // Still wait for onResults/onError; tentative words never act.
                runCatching { recognizer.stopListening() }
                    .onFailure { record("Speech completion request failed; awaiting result") }
            }

            override fun close() {
                if (closed) return
                closed = true
                silenceTimeout?.let(handler::removeCallbacks)
                silenceTimeout = null
                val closedAt = SystemClock.elapsedRealtime()
                lastSessionClosedAt = closedAt
                record("Session closed; rmsSamples=$rmsSamples; peakRms=${peakRms.takeIf { rmsSamples > 0 }}; " +
                    "levels per 250ms from startListening=\"${levels.describe()}\"")
                feed?.let { piped ->
                    piped.close()
                    // Words heard here are never replayed; a silent session's last moments are.
                    // A session that never became ready heard nothing, so it moves nothing.
                    if (ready || speechStartedAt != null) {
                        previousSessionBoundary = if (speechStartedAt != null) {
                            speechEndedAt ?: closedAt
                        } else {
                            closedAt - RingingFeedStartPolicy.NO_SPEECH_OVERLAP_MILLIS
                        }
                    } else if (closedAt - startedAt >= HUNG_PIPED_SESSION_MILLIS) {
                        // The service took the pipe but never got ready (the loop's watchdog
                        // ended it): stop handing it audio for this ring.
                        usePipedFallback("speech service never became ready on piped audio")
                    }
                    record("Mic feed closed: handed ${piped.levels.fedMillis()}ms; " +
                        "ended by ${piped.endedBy ?: "session close"}; overruns=${piped.overruns}; " +
                        "systemSilenced=${tap?.systemSilenced()}; " +
                        "mic dBFS per 250ms from feed start (| = live)=\"${piped.levels.describe()}\"")
                }
                sessionResults.cancel()
                recognizer.destroy()
                runCatching { readPipe?.close() }
            }
        }
    }

    private companion object {
        const val TAG = "RingwiseRingingVoice"
        const val MAX_PARTIAL_LINES = 12
        /**
         * Android feeds a silenced recorder exact zeros. The name announcement can silence it
         * briefly (seen in a background test app); this long means it is not coming back.
         */
        const val SILENCED_TAP_MILLIS = 2_000L
        /** Matches the service's own silence timeout with its own mic (about 5.2 s from start). */
        const val PIPED_NO_SPEECH_MILLIS = 5_000L
        /** Shorter than the loop's 12 s start watchdog, longer than any normal start-up. */
        const val HUNG_PIPED_SESSION_MILLIS = 10_000L
        val nextOwner = AtomicLong()
    }
}

/** Deliberately local and off by default, independently on the phone and watch. */
class RingingVoicePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "ringing_voice", Context.MODE_PRIVATE,
    )
    var enabled: Boolean
        get() = preferences.getBoolean("enabled", false)
        set(value) { preferences.edit().putBoolean("enabled", value).apply() }
}
