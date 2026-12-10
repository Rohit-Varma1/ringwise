package com.rohitvarma.ringwise.core

internal fun interface VoiceCancellation { fun cancel() }
internal fun interface VoiceScheduler {
    fun schedule(delayMillis: Long, action: () -> Unit): VoiceCancellation
}

internal interface RingingSpeechEngine {
    fun start()
    fun finish()
    fun close()

    interface Listener {
        fun ready()
        fun speechBegan()
        fun speechEnded()
        fun result(transcript: String, confidence: Float?)
        fun error(failure: VoiceFailure)
    }
}

internal enum class VoiceFailure {
    NO_SPEECH, BUSY, NETWORK, RATE_LIMIT, SERVICE, PERMISSION, UNAVAILABLE,
    /** The recognition service's binding dropped, e.g. a recognizer destroyed during a screen restart. */
    DISCONNECTED,
}

/** One owner per ringing occurrence; old callbacks never cross a stop/restart boundary. */
internal class RingingVoiceLoop(
    private val scheduler: VoiceScheduler,
    private val createEngine: (RingingSpeechEngine.Listener) -> RingingSpeechEngine,
    private val onStatus: (String?) -> Unit,
    private val onCommand: (RingingVoiceCommand) -> Boolean,
    private val quietAlarm: (RingingQuietReason) -> Unit = {},
) {
    private var active = false
    private var generation = 0L
    private var engine: RingingSpeechEngine? = null
    private var pending: VoiceCancellation? = null
    private var watchdog: VoiceCancellation? = null
    private var completion: VoiceCancellation? = null
    private var quietWindow: VoiceCancellation? = null
    private var failures = 0
    private var readyCueGiven = false
    /** The last session heard speech but no command; the next readiness gets a clean pause. */
    private var retryCueDue = false

    fun start() {
        if (active) return
        active = true
        failures = 0
        readyCueGiven = false
        retryCueDue = false
        onStatus("Starting voice…")
        // This is already posted to the next main-loop turn. An additional startup
        // pause leaves an avoidable window where the first spoken command is lost.
        queue(0)
    }

    fun stop() {
        active = false
        pending?.cancel()
        pending = null
        releaseSession()
        onStatus(null)
    }

    private fun releaseSession() {
        generation++
        quietWindow?.cancel()
        quietWindow = null
        watchdog?.cancel()
        watchdog = null
        completion?.cancel()
        completion = null
        val previous = engine
        engine = null
        runCatching { previous?.close() }
    }

    private fun queue(delayMillis: Long) {
        pending?.cancel()
        if (!active) return
        pending = scheduler.schedule(delayMillis) {
            pending = null
            if (active) launchSession()
        }
    }

    private fun launchSession() {
        releaseSession()
        val session = generation
        var completionRequested = false
        var heardSpeech = false
        fun isCurrent() = active && session == generation
        fun offerQuietWindow() {
            quietWindow?.cancel()
            if (!isCurrent()) return
            // Each request extends a short lease in the output owner while speech continues;
            // it stops at speech end, so the alarm returns soon after the user stops talking.
            quietAlarm(RingingQuietReason.SPEECH)
            quietWindow = scheduler.schedule(QUIET_RENEW_MILLIS) {
                if (isCurrent()) offerQuietWindow()
            }
        }
        fun armWatchdog(delay: Long) {
            watchdog?.cancel()
            watchdog = scheduler.schedule(delay) {
                if (isCurrent()) handleFailure(VoiceFailure.SERVICE)
            }
        }
        val listener = object : RingingSpeechEngine.Listener {
            override fun ready() {
                if (!isCurrent()) return
                failures = 0
                onStatus("Listening · snooze / dismiss")
                armWatchdog(20_000)
                // The first readiness of a ring pauses the alarm as a "talk now" cue, long enough
                // for people to start speaking in silence. After an attempt that heard speech but
                // no command, the repeat gets the same pause; other sessions need no cue.
                if (!readyCueGiven) {
                    readyCueGiven = true
                    retryCueDue = false
                    quietAlarm(RingingQuietReason.TALK_NOW)
                } else if (retryCueDue) {
                    retryCueDue = false
                    quietAlarm(RingingQuietReason.RETRY)
                }
            }

            override fun speechBegan() {
                if (!isCurrent()) return
                heardSpeech = true
                completion?.cancel()
                completion = null
                // A provider can report more speech after an end callback. Its
                // pending-result deadline must not interrupt the resumed speech.
                onStatus("Listening · snooze / dismiss")
                armWatchdog(20_000)
                offerQuietWindow()
            }

            override fun speechEnded() {
                if (!isCurrent()) return
                quietWindow?.cancel()
                quietWindow = null
                onStatus("Checking command…")
                armWatchdog(6_000)
                completion?.cancel()
                completion = null
                if (!completionRequested) {
                    // The Watch can resume speech just after reporting an end.
                    // Allow that callback to cancel an early completion request.
                    completion = scheduler.schedule(COMPLETION_GRACE_MILLIS) {
                        if (!isCurrent()) return@schedule
                        completion = null
                        if (!completionRequested) {
                            completionRequested = true
                            engine?.finish()
                        }
                    }
                }
            }

            override fun result(transcript: String, confidence: Float?) {
                if (!isCurrent()) return
                releaseSession()
                failures = 0
                val command = RingingVoiceCommandParser.parse(transcript, confidence)
                if (command != null && onCommand(command)) {
                    stop()
                    return
                }
                if (heardSpeech || transcript.isNotBlank()) retryCueDue = true
                if (active) {
                    onStatus(if (command is RingingVoiceCommand.Snooze) {
                        "Snooze unavailable · say dismiss"
                    } else {
                        "Say snooze or dismiss"
                    })
                    queue(REARM_DELAY_MILLIS)
                }
            }

            override fun error(failure: VoiceFailure) {
                if (!isCurrent()) return
                if (failure == VoiceFailure.NO_SPEECH && heardSpeech) retryCueDue = true
                handleFailure(failure)
            }
        }
        armWatchdog(12_000)
        try {
            engine = createEngine(listener)
            engine?.start()
        } catch (_: SecurityException) {
            if (isCurrent()) handleFailure(VoiceFailure.PERMISSION)
        } catch (_: UnsupportedOperationException) {
            if (isCurrent()) handleFailure(VoiceFailure.UNAVAILABLE)
        } catch (_: RuntimeException) {
            if (isCurrent()) handleFailure(VoiceFailure.SERVICE)
        }
    }

    private fun handleFailure(failure: VoiceFailure) {
        releaseSession()
        if (failure == VoiceFailure.PERMISSION || failure == VoiceFailure.UNAVAILABLE) {
            stop()
            onStatus(if (failure == VoiceFailure.PERMISSION) {
                "Voice needs microphone permission"
            } else {
                "Voice unavailable · use buttons"
            })
            return
        }
        if (failure == VoiceFailure.NO_SPEECH) {
            failures = 0
            onStatus("Say snooze or dismiss")
            queue(REARM_DELAY_MILLIS)
            return
        }
        failures = (failures + 1).coerceAtMost(5)
        val delay = when (failure) {
            VoiceFailure.RATE_LIMIT -> 30_000L
            VoiceFailure.NETWORK -> 5_000L
            // A fresh binding normally recovers at once; only repeated drops back off.
            VoiceFailure.DISCONNECTED -> if (failures == 1) DISCONNECT_RETRY_MILLIS else (1_000L shl failures).coerceAtMost(15_000L)
            else -> (1_000L shl failures).coerceAtMost(15_000L)
        }
        onStatus(if (failure == VoiceFailure.NETWORK) {
            "Voice needs a connection · retrying"
        } else {
            "Voice retrying · buttons still work"
        })
        queue(delay)
    }

    private companion object {
        const val COMPLETION_GRACE_MILLIS = 500L
        // A completed/no-match session has released the microphone. Keep a short
        // service handover gap; genuine busy/network/rate errors retain backoff.
        const val REARM_DELAY_MILLIS = 150L
        /** Renews the speech quiet lease well inside its 1.5 s span. */
        const val QUIET_RENEW_MILLIS = 500L
        const val DISCONNECT_RETRY_MILLIS = 300L
    }
}
