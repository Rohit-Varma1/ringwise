package com.rohitvarma.ringwise.voiceprobe

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AudioRecordPcmSource
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Opt-in (-e echo true; it speaks out loud): how long the spoken alarm name stays audible to
 * the microphone after the speech engine reports it done. Uses the same audio attributes and
 * the media volume Ringwise uses for the announcement, then restores the volume.
 */
class AnnouncementEchoProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun measureEchoAfterDone() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("echo") == "true")
        val percent = InstrumentationRegistry.getArguments().getString("volume")?.toInt() ?: 53
        val context = instrumentation.targetContext
        val audio = context.getSystemService(AudioManager::class.java)
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val savedVolume = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val ready = CountDownLatch(1)
        var tts: TextToSpeech? = null
        instrumentation.runOnMainSync { tts = TextToSpeech(context) { ready.countDown() } }
        ready.await(5, TimeUnit.SECONDS)
        val engine = tts!!
        engine.setAudioAttributes(attributes)
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributes).build()
        val source = AudioRecordPcmSource(context)
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, (maximum * percent + 50) / 100, 0)
            audio.requestAudioFocus(focus)
            check(source.open() == null) { "mic did not open" }
            val chunks = Collections.synchronizedList(ArrayList<Pair<Long, ByteArray>>())
            val recording = java.util.concurrent.atomic.AtomicBoolean(true)
            val reader = Thread {
                while (recording.get()) {
                    val chunk = ByteArray(320) // 10 ms
                    val count = source.read(chunk, 0, chunk.size)
                    if (count > 0) chunks.add(SystemClock.elapsedRealtime() to chunk.copyOf(count))
                }
            }.apply { start() }
            SystemClock.sleep(500)
            repeat(3) { attempt ->
                val done = CountDownLatch(1)
                var startedAt = 0L
                var doneAt = 0L
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { startedAt = SystemClock.elapsedRealtime() }
                    override fun onDone(id: String?) { doneAt = SystemClock.elapsedRealtime(); done.countDown() }
                    @Deprecated("Deprecated in Java") override fun onError(id: String?) { done.countDown() }
                })
                engine.speak("Ringwise voice test", TextToSpeech.QUEUE_FLUSH, Bundle(), "echo-$attempt")
                done.await(8, TimeUnit.SECONDS)
                SystemClock.sleep(1_200)
                // dBFS per 50 ms, from 400 ms before "done" to 1 s after it.
                val snapshot = synchronized(chunks) { chunks.toList() }
                val line = (-8 until 20).joinToString(" ") { slot ->
                    val from = doneAt + slot * 50L
                    val bytes = snapshot.filter { it.first > from && it.first <= from + 50 }.map { it.second }
                    var sum = 0.0
                    var count = 0
                    bytes.forEach { b ->
                        var i = 0
                        while (i + 1 < b.size) {
                            val sample = (b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xff)
                            sum += sample.toDouble() * sample
                            count++
                            i += 2
                        }
                    }
                    val level = if (count == 0) "_" else sqrt(sum / count).let { rms ->
                        if (rms < 1) "-99" else (20 * log10(rms / 32_768.0)).roundToInt().toString()
                    }
                    if (slot == 0) "[done] $level" else level
                }
                report("attempt=$attempt spoke=${doneAt - startedAt}ms dBFS/50ms from done-400ms: $line")
                SystemClock.sleep(500)
            }
            // Own playback: does this app's capture still hear its own sound (like Ringwise's alarm tone)?
            for (usage in listOf(AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_MEDIA)) {
                val phrase = instrumentation.context.assets.open("phrase-dismiss.pcm").use { it.readBytes() }
                val track = android.media.AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(android.media.AudioFormat.Builder()
                        .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(16_000)
                        .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(android.media.AudioTrack.MODE_STATIC).setBufferSizeInBytes(phrase.size).build()
                track.write(phrase, 0, phrase.size)
                track.setVolume(0.3f)
                val playAt = SystemClock.elapsedRealtime()
                track.play()
                SystemClock.sleep(1_200)
                track.release()
                val snapshot = synchronized(chunks) { chunks.toList() }
                val line = (-4 until 20).joinToString(" ") { slot ->
                    val from = playAt + slot * 50L
                    val bytes = snapshot.filter { it.first > from && it.first <= from + 50 }.map { it.second }
                    var sum = 0.0
                    var count = 0
                    bytes.forEach { b -> var i = 0; while (i + 1 < b.size) {
                        val v = (b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xff); sum += v.toDouble() * v; count++; i += 2 } }
                    val level = if (count == 0) "_" else sqrt(sum / count).let { rms ->
                        if (rms < 1) "-99" else (20 * log10(rms / 32_768.0)).roundToInt().toString() }
                    if (slot == 0) "[play] $level" else level
                }
                report("own playback usage=$usage dBFS/50ms from play-200ms: $line")
                SystemClock.sleep(400)
            }
            recording.set(false)
            source.stop()
            reader.join(1_000)
        } finally {
            source.close()
            audio.abandonAudioFocusRequest(focus)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0)
            instrumentation.runOnMainSync { engine.shutdown() }
        }
    }

    private fun report(message: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\nECHO_PROBE $message\n") })
    }
}
