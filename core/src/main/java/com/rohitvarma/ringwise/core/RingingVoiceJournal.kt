package com.rohitvarma.ringwise.core

import java.io.File
import java.io.FileOutputStream

/** Hourly files keep a noisy evening session from evicting morning evidence. */
internal class RingingVoiceJournal(
    private val directory: File,
    private val maxBytesPerHour: Long = 256 * 1024L,
) {
    private var lastPrunedHour: Long? = null

    fun append(atMillis: Long, message: String, nowMillis: Long = atMillis) {
        ensureDirectory()
        val nowHour = Math.floorDiv(nowMillis, HOUR_MILLIS)
        val hour = Math.floorDiv(atMillis, HOUR_MILLIS)
        if (lastPrunedHour != nowHour) prune(nowHour)
        if (hour < nowHour - RETENTION_HOURS || hour > nowHour) return
        val file = File(directory, "voice-$hour.log")
        val marker = File(directory, "voice-$hour.truncated")
        if (marker.exists()) return
        val bytes = line(atMillis, message).toByteArray(Charsets.UTF_8)
        if (file.length() + bytes.size > maxBytesPerHour) {
            marker.writeText("$atMillis Diagnostic capacity reached for this hour; further events omitted\n")
            return
        }
        FileOutputStream(file, true).use { it.write(bytes) }
    }

    /** Preserve still-available old traces, without rewriting or deleting the legacy preferences. */
    fun importLegacy(text: String, nowMillis: Long) {
        ensureDirectory()
        val imported = File(directory, "legacy-imported")
        if (imported.exists()) return
        val oldestHour = Math.floorDiv(nowMillis, HOUR_MILLIS) - RETENTION_HOURS
        val newestHour = Math.floorDiv(nowMillis, HOUR_MILLIS)
        val existing = mutableMapOf<Long, MutableSet<String>>()
        for (entry in text.lineSequence()) {
            val timestamp = entry.substringBefore(' ').toLongOrNull() ?: continue
            val hour = Math.floorDiv(timestamp, HOUR_MILLIS)
            if (hour !in oldestHour..newestHour) continue
            val message = entry.substringAfter(' ', "")
            val normalized = line(timestamp, message).trimEnd('\n')
            val seen = existing.getOrPut(hour) {
                val file = File(directory, "voice-$hour.log")
                if (file.exists()) file.readLines().toMutableSet() else mutableSetOf()
            }
            // An interrupted migration may have appended some lines already.
            if (seen.add(normalized)) append(timestamp, message, nowMillis)
        }
        imported.writeText("$nowMillis\n")
    }

    private fun ensureDirectory() {
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create voice diagnostic directory" }
    }

    private fun prune(nowHour: Long) {
        // Retain the entire boundary hour: every event has at least a 48-hour
        // window under the device clock, with less than one extra hour of slack.
        directory.listFiles()?.forEach { file ->
            val hour = FILE_NAME.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()
                ?: return@forEach
            if (hour < nowHour - RETENTION_HOURS || hour > nowHour) {
                check(file.delete()) { "Cannot prune voice diagnostic file" }
            }
        }
        lastPrunedHour = nowHour
    }

    private fun line(timestamp: Long, message: String): String =
        "$timestamp ${message.take(1_024).map { if (it.isISOControl()) ' ' else it }.joinToString("")}\n"

    companion object {
        const val HOUR_MILLIS = 3_600_000L
        const val RETENTION_HOURS = 48L
        private val FILE_NAME = Regex("voice-(-?\\d+)\\.(?:log|truncated)")
    }
}
