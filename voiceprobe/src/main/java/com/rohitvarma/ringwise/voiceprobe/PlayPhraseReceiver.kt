package com.rohitvarma.ringwise.voiceprobe

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log

/**
 * Developer test aid: plays a fixture phrase ("dismiss", "snooze-20") out of the phone's
 * speaker, so a real ringing alarm's microphone hears it. Logs when sound actually starts.
 * adb shell am broadcast -n com.rohitvarma.ringwise.voiceprobe/.PlayPhraseReceiver --es phrase dismiss
 */
class PlayPhraseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val received = SystemClock.elapsedRealtime()
        val phrase = intent.getStringExtra("phrase") ?: "dismiss"
        val gain = intent.getStringExtra("gain")?.toFloatOrNull() ?: 1f
        if (phrase == "warm") {
            Log.i(TAG, "warm at $received")
            return
        }
        val pending = goAsync()
        Thread {
            try {
                val audio = context.assets.open("phrase-$phrase.pcm").use { it.readBytes() }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(16_000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(audio.size)
                    .build()
                track.write(audio, 0, audio.size)
                track.setVolume(gain)
                track.play()
                val playing = SystemClock.elapsedRealtime()
                Log.i(TAG, "playing $phrase at elapsed=$playing (received $received, ${playing - received}ms later); " +
                    "length=${audio.size / 32}ms")
                SystemClock.sleep(audio.size / 32L + 300)
                track.release()
            } catch (error: Exception) {
                Log.w(TAG, "play failed: $error")
            } finally {
                pending.finish()
            }
        }.start()
    }

    private companion object { const val TAG = "VoiceProbePlay" }
}
