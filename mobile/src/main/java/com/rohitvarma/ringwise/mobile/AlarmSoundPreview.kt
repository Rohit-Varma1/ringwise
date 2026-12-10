package com.rohitvarma.ringwise.mobile

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.rohitvarma.ringwise.mobile.data.AlarmSoundConfiguration
import com.rohitvarma.ringwise.mobile.runtime.AlarmStreamVolume

/** Main-thread, Settings-only preview. The owner must stop it on pause and disposal. */
internal class AlarmSoundPreview(context: Context, private val onPlaying: (Boolean) -> Unit) {
    private val context = context.applicationContext
    private val audio = this.context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val stopTask = Runnable { stop() }
    private var playerGain = 1f
    private var player: MediaPlayer? = null
    private val volume = AlarmPreviewVolume(
        read = { audio.getStreamVolume(AudioManager.STREAM_ALARM) },
        write = { audio.setStreamVolume(AudioManager.STREAM_ALARM, it, 0) },
    )

    fun play(configuration: AlarmSoundConfiguration, durationMillis: Long = 5_000) {
        if (!configuration.enabled) return stop()
        try {
            playerGain = 1f
            if (!configuration.useSystemVolume) {
                val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                if (maximum <= 0) return stop()
                val target = AlarmStreamVolume.indexForPercent(maximum, configuration.volumePercent)
                playerGain = AlarmStreamVolume.playerGainForPercent(maximum, configuration.volumePercent)
                volume.apply(target)
            }
            finishAfter(durationMillis)
            player?.let {
                it.setVolume(playerGain, playerGain)
                return
            }
            val uri = configuration.selectedUri ?: RingtoneManager.getDefaultUri(configuration.type.androidType)
                ?: return stop()
            val next = MediaPlayer()
            player = next
            next.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            next.isLooping = true
            next.setOnPreparedListener {
                // A closed screen or a newer preview invalidates late preparation callbacks.
                if (player === it) {
                    runCatching {
                        it.setVolume(playerGain, playerGain)
                        it.start()
                    }.onFailure { fail() }
                }
            }
            next.setOnErrorListener { failed, _, _ ->
                if (player === failed) fail()
                true
            }
            next.setDataSource(context, uri)
            next.prepareAsync()
            onPlaying(true)
        } catch (_: Exception) {
            fail()
        }
    }

    fun finishAfter(delayMillis: Long = 800) {
        handler.removeCallbacks(stopTask)
        handler.postDelayed(stopTask, delayMillis)
    }

    fun stop() {
        handler.removeCallbacks(stopTask)
        val previous = player
        player = null
        runCatching { previous?.release() }
        runCatching { volume.restore() }
        onPlaying(false)
    }

    private fun fail() {
        stop()
        Toast.makeText(context, "Couldn’t preview this alarm sound", Toast.LENGTH_SHORT).show()
    }
}
