package com.rohitvarma.ringwise.core

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock

/** 16 kHz mono 16-bit PCM. [read] blocks for roughly one chunk of real time. */
interface RingingPcmSource {
    /** Returns a short reason when the source cannot start; null when it is recording. */
    fun open(): String?
    /** Bytes read into [target] (always whole samples), or a negative AudioRecord error. */
    fun read(target: ByteArray, offset: Int, length: Int): Int
    /** Ends recording and unblocks a pending [read]; called from any thread. */
    fun stop()
    /** Releases the source; called only by the reading thread, after its last [read]. */
    fun close()
    val description: String
    /** Whether Android is currently feeding this recorder silence (API 29+), when known. */
    fun silencedBySystem(): Boolean? = null
}

/** The phone's own microphone, tuned for speech recognition like the speech service's. */
class AudioRecordPcmSource(context: Context) : RingingPcmSource {
    private val appContext = context.applicationContext
    @Volatile private var record: AudioRecord? = null
    override val description = "mic VOICE_RECOGNITION 16kHz"

    @SuppressLint("MissingPermission")
    override fun open(): String? {
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return "no microphone permission"
        }
        val minimum = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minimum <= 0) return "format unsupported ($minimum)"
        val created = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, 16_000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minimum * 2, 16_000),
            )
        }.getOrElse { return "create failed: ${it.javaClass.simpleName}" }
        if (created.state != AudioRecord.STATE_INITIALIZED) {
            created.release()
            return "not initialized"
        }
        runCatching { created.startRecording() }.onFailure {
            created.release()
            return "start failed: ${it.javaClass.simpleName}"
        }
        if (created.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            created.release()
            return "not recording (mic busy?)"
        }
        record = created
        return null
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int =
        record?.read(target, offset, length) ?: AudioRecord.ERROR_INVALID_OPERATION

    override fun stop() {
        runCatching { record?.stop() }
    }

    override fun silencedBySystem(): Boolean? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 29) record?.activeRecordingConfiguration?.isClientSilenced else null
    }.getOrNull()

    override fun close() {
        val previous = record ?: return
        record = null
        runCatching { previous.stop() }
        runCatching { previous.release() }
    }
}

/**
 * Records continuously while a ring may need voice, so speech sessions can start from audio
 * captured before they were created: words said while the speech service was still starting,
 * or between two attempts, are kept. Times are elapsedRealtime milliseconds.
 */
internal class RingingMicTap(
    private val source: RingingPcmSource,
    private val log: (String) -> Unit,
) {
    val buffer = RingingPcmBuffer()
    @Volatile var failure: String? = null
        private set
    @Volatile private var running = false
    /** Time and buffer position of the latest read, published together. */
    private class Anchor(val atMillis: Long, val totalBytes: Long)
    @Volatile private var anchor = Anchor(0L, 0L)
    /** When the tap last received anything but digital silence (exact zeros mean Android silenced it). */
    @Volatile var lastSoundAt = 0L
        private set
    @Volatile var audioFromMillis = 0L
        private set
    @Volatile var readErrors = 0
        private set
    private var thread: Thread? = null
    private var openedAt = 0L

    /** Returns null when recording, or why the tap could not start. */
    fun open(): String? {
        val requested = SystemClock.elapsedRealtime()
        val problem = runCatching { source.open() }.getOrElse { "open threw ${it.javaClass.simpleName}" }
        if (problem != null) {
            failure = problem
            runCatching { source.close() }
            buffer.end()
            log("Mic tap could not start: $problem")
            return problem
        }
        openedAt = SystemClock.elapsedRealtime()
        audioFromMillis = openedAt
        anchor = Anchor(openedAt, 0L)
        lastSoundAt = openedAt
        running = true
        thread = Thread({ readLoop() }, "ringwise-mic-tap").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
        log("Mic tap started: ${source.description}; open=${openedAt - requested}ms")
        return null
    }

    private fun readLoop() {
        val chunk = ByteArray(CHUNK_BYTES)
        var firstAudio = true
        try {
            while (running) {
                val count = source.read(chunk, 0, chunk.size)
                if (!running) break
                if (count < 0) {
                    readErrors++
                    if (readErrors >= MAX_READ_ERRORS) {
                        failure = "read error $count"
                        log("Mic tap stopped: read error $count ($readErrors in a row)")
                        break
                    }
                    SystemClock.sleep(10)
                    continue
                }
                if (count == 0) {
                    SystemClock.sleep(5)
                    continue
                }
                readErrors = 0
                val now = SystemClock.elapsedRealtime()
                if (firstAudio) {
                    firstAudio = false
                    // The first chunk was recorded just before it arrived.
                    audioFromMillis = now - count / RingingPcmBuffer.BYTES_PER_MILLI
                    log("Mic tap first audio after ${now - openedAt}ms")
                }
                val whole = count - count % 2
                buffer.write(chunk, 0, whole)
                anchor = Anchor(now, buffer.totalBytes)
                if (!isDigitalSilence(chunk, whole)) lastSoundAt = now
            }
        } catch (error: RuntimeException) {
            failure = "reader threw ${error.javaClass.simpleName}"
            log("Mic tap stopped: ${error.javaClass.simpleName}")
        } finally {
            buffer.end()
            runCatching { source.close() }
        }
    }

    /** Absolute buffer position of the audio recorded at [atMillis], clamped to what is held. */
    fun positionAt(atMillis: Long): Long {
        val latest = anchor
        val behind = (latest.atMillis - atMillis).coerceAtLeast(0L) * RingingPcmBuffer.BYTES_PER_MILLI
        val position = (latest.totalBytes - behind).coerceIn(minOf(buffer.oldestBytes, latest.totalBytes), latest.totalBytes)
        return position - position % 2
    }

    /**
     * Android sometimes silences a recorder (another app or call takes priority); reads then
     * return exact zeros, never an error. A real microphone always has some noise.
     */
    fun silencedFor(nowMillis: Long): Long = nowMillis - lastSoundAt

    fun systemSilenced(): Boolean? = source.silencedBySystem()

    val isUsable: Boolean get() = running && failure == null

    fun close() {
        if (!running && thread == null) return
        running = false
        // Unblocks a pending read; the reader then releases the source and ends the buffer.
        runCatching { source.stop() }
        buffer.end()
        val ranFor = SystemClock.elapsedRealtime() - openedAt
        // stop() unblocks the read at once; wait briefly so a following open never overlaps.
        runCatching { thread?.join(CLOSE_WAIT_MILLIS) }
        thread = null
        log("Mic tap closed after ${ranFor}ms; recorded ${buffer.totalBytes / RingingPcmBuffer.BYTES_PER_MILLI}ms")
    }

    private companion object {
        /** 20 ms per read. */
        const val CHUNK_BYTES = 20 * RingingPcmBuffer.BYTES_PER_MILLI
        const val MAX_READ_ERRORS = 5
        const val CLOSE_WAIT_MILLIS = 100L

        fun isDigitalSilence(chunk: ByteArray, length: Int): Boolean {
            for (i in 0 until length) if (chunk[i].toInt() != 0) return false
            return true
        }
    }
}

/**
 * Hands one speech session the tap's audio from [startPosition] onward through a pipe:
 * buffered audio at once (the service reads it faster than real time), then live audio as it
 * is recorded. Never blocks the caller; [close] returns at once and the writer exits within
 * about 100 ms.
 */
internal class RingingMicFeed(
    private val tap: RingingMicTap,
    private val startPosition: Long,
    private val output: android.os.ParcelFileDescriptor,
) {
    val levels = RingingFeedLevels()
    @Volatile private var closed = false
    @Volatile var overruns = 0
        private set
    @Volatile var endedBy: String? = null
        private set
    /** Absolute position of the next byte to hand over. */
    @Volatile var position = startPosition
        private set

    @Volatile private var started = false

    fun start() {
        if (closed) return
        started = true
        levels.markLiveAt(tap.buffer.totalBytes - startPosition)
        Thread({ writeLoop() }, "ringwise-mic-feed").apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    private fun writeLoop() {
        val chunk = ByteArray(CHUNK_BYTES)
        val descriptor = output.fileDescriptor
        val poll = android.system.StructPollfd().apply {
            fd = descriptor
            events = android.system.OsConstants.POLLOUT.toShort()
        }
        try {
            while (!closed) {
                val count = tap.buffer.read(position, chunk, WAIT_MILLIS)
                if (count == RingingPcmBuffer.OVERRUN) {
                    overruns++
                    position = tap.buffer.oldestBytes
                    continue
                }
                if (count == 0) {
                    if (tap.buffer.isEnded) {
                        endedBy = "mic tap ended"
                        break
                    }
                    continue
                }
                var written = 0
                while (written < count && !closed) {
                    poll.revents = 0
                    // POLLOUT guarantees room for PIPE_BUF (4096) bytes, more than one chunk.
                    if (android.system.Os.poll(arrayOf(poll), WAIT_MILLIS.toInt()) == 0) continue
                    written += android.system.Os.write(descriptor, chunk, written, count - written)
                }
                levels.add(chunk, 0, written)
                position += written
            }
            if (closed && endedBy == null) endedBy = "session closed"
        } catch (error: android.system.ErrnoException) {
            // EPIPE: the speech service closed its end after finishing.
            endedBy = if (error.errno == android.system.OsConstants.EPIPE) "service closed the pipe" else "write error ${error.errno}"
        } catch (error: InterruptedException) {
            endedBy = "interrupted"
        } catch (error: RuntimeException) {
            endedBy = "writer threw ${error.javaClass.simpleName}"
        } finally {
            runCatching { output.close() }
        }
    }

    fun close() {
        closed = true
        // A feed that never started still owns the pipe's write end.
        if (!started) runCatching { output.close() }
    }

    private companion object {
        const val CHUNK_BYTES = 20 * RingingPcmBuffer.BYTES_PER_MILLI
        const val WAIT_MILLIS = 100L
    }
}
