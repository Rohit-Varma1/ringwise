package com.rohitvarma.ringwise.mobile

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import com.rohitvarma.ringwise.mobile.data.AlarmVibrationConfiguration

/** A finite sample; its completion callback never cancels a later alarm's vibration. */
internal class AlarmVibrationPreview(context: Context, private val onPlaying: (Boolean) -> Unit) {
    private val context = context.applicationContext
    private val vibrator = this.context.getSystemService(Vibrator::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var playing = false
    private val finished = Runnable {
        playing = false
        onPlaying(false)
    }

    fun play(configuration: AlarmVibrationConfiguration) {
        if (!configuration.enabled) return stop()
        if (!vibrator.hasVibrator()) {
            Toast.makeText(context, "This phone has no vibrator", Toast.LENGTH_SHORT).show()
            return
        }
        stop()
        val timings = configuration.previewTimings()
        try {
            vibrator.vibrate(
                VibrationEffect.createWaveform(timings, -1),
            )
            playing = true
            onPlaying(true)
            handler.postDelayed(finished, timings.sum())
        } catch (_: Exception) {
            stop()
            Toast.makeText(context, "Couldn’t preview this vibration", Toast.LENGTH_SHORT).show()
        }
    }

    fun stop() {
        handler.removeCallbacks(finished)
        if (playing) runCatching { vibrator.cancel() }
        playing = false
        onPlaying(false)
    }
}

internal fun AlarmVibrationConfiguration.previewTimings(): LongArray = longArrayOf(
    0L, pulseMillis.toLong(), pauseMillis.toLong(),
    pulseMillis.toLong(), pauseMillis.toLong(), pulseMillis.toLong(),
)
