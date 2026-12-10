package com.rohitvarma.ringwise.core

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Local journal (48 h, never uploaded), including the words heard while ringing. Disk work
 * never blocks the ringing screen or its microphone callbacks.
 */
class RingingVoiceDiagnostics(context: Context) {
    private val writer = runCatching { writerFor(context.applicationContext) }.getOrNull()

    fun record(message: String) {
        writer?.record(System.currentTimeMillis(), message.take(1_024))
    }

    private class Writer(private val context: Context) {
        private val journal = RingingVoiceJournal(File(context.noBackupFilesDir, "ringing-voice-diagnostics"))
        private val preferences = context.getSharedPreferences("ringing_voice_diagnostics", Context.MODE_PRIVATE)
        private val missed = AtomicLong()
        private var initialized = false
        private val executor = ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(256),
            { task -> Thread(task, "ringwise-voice-diagnostics").apply { isDaemon = true } },
        )

        fun record(timestamp: Long, message: String) {
            // A bounded queue protects ringing if storage stalls. Report gaps
            // when writing recovers, rather than pretending the trace is complete.
            runCatching {
                executor.execute {
                    var pendingGap = 0L
                    runCatching {
                        val now = System.currentTimeMillis()
                        if (!initialized) {
                            journal.importLegacy(preferences.getString("events", "").orEmpty(), now)
                            val version = runCatching {
                                context.packageManager.getPackageInfo(context.packageName, 0).versionName
                            }.getOrNull() ?: "unknown"
                            journal.append(timestamp, "Voice diagnostics opened; version=$version; retentionHours=48", now)
                            initialized = true
                        }
                        pendingGap = missed.getAndSet(0)
                        if (pendingGap > 0) {
                            journal.append(timestamp, "Diagnostic gap: $pendingGap queued or unwritten events", now)
                            pendingGap = 0
                        }
                        journal.append(timestamp, message, now)
                    }.onFailure {
                        missed.addAndGet(pendingGap + 1)
                        Log.w(TAG, "Could not persist voice diagnostic event")
                    }
                }
            }.onFailure { missed.incrementAndGet() }
        }
    }

    private companion object {
        const val TAG = "RingwiseVoiceDiagnostics"
        private var writer: Writer? = null

        @Synchronized fun writerFor(context: Context): Writer =
            writer ?: Writer(context).also { writer = it }
    }
}
