package com.rohitvarma.ringwise.voiceprobe

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AudioRecordPcmSource
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceController
import java.util.Collections
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in (-e acoustic true; it speaks out loud): plays "dismiss" from the phone's speaker
 * while the real controller listens through the real microphone, once through the mic tap
 * and once through the speech service's own mic, to compare what each recognizes.
 */
class AcousticTapProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun compareTapWithServiceMic() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("acoustic") == "true")
        val rounds = InstrumentationRegistry.getArguments().getString("rounds")?.toInt() ?: 3
        val gain = InstrumentationRegistry.getArguments().getString("gain")?.toFloat() ?: 0.5f
        val phrase = instrumentation.context.assets.open("phrase-dismiss.pcm").use { it.readBytes() }
        val results = ArrayList<String>()
        repeat(rounds) { round ->
            for (tap in listOf(true, false)) {
                val commands = Collections.synchronizedList(ArrayList<RingingVoiceCommand>())
                val statuses = Collections.synchronizedList(ArrayList<String>())
                var controller: RingingVoiceController? = null
                instrumentation.runOnMainSync {
                    controller = RingingVoiceController(
                        instrumentation.targetContext,
                        onStatus = { it?.let(statuses::add) },
                        preferOnDevice = false,
                        micSource = if (tap) ({ AudioRecordPcmSource(instrumentation.targetContext) }) else null,
                    ) { command -> commands.add(command); true }
                    controller!!.start("acoustic probe")
                }
                val deadline = SystemClock.elapsedRealtime() + 5_000
                while (!statuses.contains("Listening · snooze / dismiss") && SystemClock.elapsedRealtime() < deadline) {
                    SystemClock.sleep(20)
                }
                SystemClock.sleep(800)
                play(phrase, gain)
                val waitUntil = SystemClock.elapsedRealtime() + 5_000
                while (commands.isEmpty() && SystemClock.elapsedRealtime() < waitUntil) SystemClock.sleep(50)
                instrumentation.runOnMainSync { controller!!.stop("acoustic probe done") }
                val line = "round=$round ${if (tap) "tap" else "service-mic"} -> $commands"
                results.add(line)
                report(line)
                SystemClock.sleep(800)
            }
        }
        report("summary:\n" + results.joinToString("\n"))
    }

    private fun play(audio: ByteArray, gain: Float) {
        // Alarm usage: a background test app's capture is silenced during its own media playback.
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(16_000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(audio.size).build()
        track.write(audio, 0, audio.size)
        track.setVolume(gain)
        track.play()
        SystemClock.sleep(audio.size / 32L + 200)
        track.release()
    }

    private fun report(message: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\nACOUSTIC_PROBE $message\n") })
    }
}
