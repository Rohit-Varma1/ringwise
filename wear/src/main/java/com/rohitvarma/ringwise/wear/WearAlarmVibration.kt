package com.rohitvarma.ringwise.wear

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.VibrationAttributes
import android.os.Vibrator
import android.os.VibratorManager
import android.os.SystemClock
import android.util.Log

internal object WearAlarmVibrationPattern {
    // Two strong pulses followed by a short recovery pause, repeated until the alarm is handled.
    val timings = longArrayOf(0, 700, 300, 700, 600)
    const val repeatIndex = 1

    /** The normal waveform after an initial pause; re-issued while speech continues. */
    fun withSpeechQuietWindow(quietMillis: Long): LongArray = timings.copyOf().apply {
        this[0] = quietMillis.coerceAtLeast(1L)
    }
}

object WearAlarmVibration {
    @Volatile
    private var sharedVibrator: Vibrator? = null
    private val speechGate = WearSpeechVibrationGate()

    /**
     * Starts the ring's waveform. Repeated calls (state refreshes, screen effects, the
     * notification) re-issue it, recovering a waveform the system dropped, but keep the rest of
     * any active speech pause so a refresh never buzzes over someone talking.
     */
    fun start(context: Context) {
        WearRingingStore.initialize(context)
        if (WearRingingStore.state.value == null) {
            Log.w(TAG, "Ignoring alarm vibration start without active ringing state")
            return
        }
        if (!WearWristGate.allowsAlarmVibration()) {
            Log.i(TAG, "Ignoring alarm vibration start while the watch is off the wrist")
            return
        }
        val vibrator = vibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        synchronized(this) {
            val occurrenceId = WearRingingStore.state.value?.occurrenceId
            if (occurrenceId == null) {
                Log.w(TAG, "Ignoring late alarm vibration start after ringing was cleared")
                return
            }
            val quietMillis = speechGate.start(occurrenceId, SystemClock.elapsedRealtime())
            val effect = VibrationEffect.createWaveform(
                if (quietMillis > 0) {
                    WearAlarmVibrationPattern.withSpeechQuietWindow(quietMillis)
                } else {
                    WearAlarmVibrationPattern.timings
                },
                WearAlarmVibrationPattern.repeatIndex,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(
                    effect,
                    VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
                )
            } else {
                vibrateLegacy(vibrator, effect)
            }
            Log.i(TAG, "Started alarm vibration${if (quietMillis > 0) " after the ${quietMillis}ms speech pause" else ""}")
        }
    }

    /**
     * One light tap telling the wearer the mic for a voice alarm request is now live. Never
     * issued while an alarm rings, where it would replace the ring's waveform.
     */
    fun tick(context: Context) {
        if (WearRingingStore.state.value != null) return
        val vibrator = vibrator(context) ?: return
        if (!vibrator.hasVibrator()) return
        val effect = VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(
                effect,
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ACCESSIBILITY),
            )
        } else {
            vibrateLegacy(vibrator, effect)
        }
    }

    fun stop(context: Context) {
        synchronized(this) {
            speechGate.reset()
            vibrator(context)?.cancel()
            Log.i(TAG, "Stopped alarm vibration")
        }
    }

    /**
     * Pauses the running waveform for at least [leaseMillis]; returns the elapsedRealtime when it
     * resumes, or null. The system resumes the waveform itself, so no delayed callback can revive
     * a handled alarm, and a ring that is not vibrating (snooze list open) is never started here.
     */
    fun quietForSpeech(context: Context, occurrenceId: String, leaseMillis: Long): Long? {
        WearRingingStore.initialize(context)
        // The speech pause re-issues the waveform; never start one for a ring held off the wrist.
        if (!WearWristGate.allowsAlarmVibration()) return null
        synchronized(this) {
            val vibrator = vibrator(context) ?: return null
            if (!vibrator.hasVibrator()) return null
            val now = SystemClock.elapsedRealtime()
            val until = speechGate.request(
                WearRingingStore.state.value?.occurrenceId,
                occurrenceId,
                now,
                leaseMillis,
            ) ?: return null
            val effect = VibrationEffect.createWaveform(
                WearAlarmVibrationPattern.withSpeechQuietWindow(until - now),
                WearAlarmVibrationPattern.repeatIndex,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                vibrateLegacy(vibrator, effect)
            }
            Log.i(TAG, "Paused alarm vibration for ${until - now}ms for listening")
            return until
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrateLegacy(vibrator: Vibrator, effect: VibrationEffect) {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        vibrator.vibrate(effect, attributes)
    }

    @Suppress("DEPRECATION")
    private fun vibrator(context: Context): Vibrator? {
        sharedVibrator?.let { return it }
        return synchronized(this) {
            sharedVibrator ?: run {
                // Vibrator cancellation is associated with the client behind the Vibrator
                // instance. Ringing may begin in the offline-alarm receiver and end in the
                // Data Layer listener, so resolving it from each component context can leave
                // the receiver-owned repeating waveform running forever. Keep one
                // application-scoped owner for every start and stop in this process.
                val applicationContext = context.applicationContext ?: context
                val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    applicationContext.getSystemService(VibratorManager::class.java)
                        ?.defaultVibrator
                } else {
                    applicationContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                sharedVibrator = resolved
                resolved
            }
        }
    }

    private const val TAG = "WearAlarmVibration"
}
