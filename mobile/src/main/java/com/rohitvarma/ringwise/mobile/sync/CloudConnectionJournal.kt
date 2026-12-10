package com.rohitvarma.ringwise.mobile.sync

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal enum class CloudConnectionStep {
    SESSION, GOOGLE_ACCOUNT_PICKER, FIREBASE_SIGN_IN, CLOUD_SETUP, AUTOMATIC_SYNC, USER_DISCONNECT,
}

internal enum class CloudConnectionOutcome {
    STARTED, SUCCEEDED, FAILED, CANCELED, CONNECTED, SIGNED_OUT, NOT_CONFIGURED, NEEDS_REVIEW,
}

/** Bounded local history; a later success never erases the last failure. Contains no raw messages. */
internal class CloudConnectionJournal(private val directory: File) {
    fun append(at: Long, step: CloudConnectionStep, outcome: CloudConnectionOutcome, code: String = "") {
        directory.mkdirs()
        val line = "$at\t${step.name}\t${outcome.name}\t${safeDiagnosticCode(code)}"
        val entries = recent(at).takeLast(MAX_ENTRIES - 1) + line
        writeAtomically("events.log", entries.joinToString("\n", postfix = "\n"))
        if (outcome == CloudConnectionOutcome.FAILED) {
            writeAtomically("last-failure.log", line)
        } else latestFailure(at)
    }

    fun report(now: Long): String {
        val failure = latestFailure(now)
        return buildString {
            appendLine("Ringwise connection details · ${ZoneId.systemDefault().id}")
            appendLine("Saved on this phone for 7 days; up to $MAX_ENTRIES recent events.")
            appendLine("No account names, tokens or alarm contents are recorded.")
            appendLine()
            appendLine("Last failure")
            appendLine(failure?.let(::display) ?: "No saved failure.")
            appendLine()
            appendLine("Recent events (newest first)")
            val events = recent(now)
            if (events.isEmpty()) appendLine("No events recorded yet.")
            events.asReversed().forEach { appendLine(display(it)) }
        }.trimEnd()
    }

    private fun recent(now: Long): List<String> = File(directory, "events.log")
        .takeIf { it.exists() }?.readLines()?.filter { isRecent(it, now) }.orEmpty()

    private fun latestFailure(now: Long): String? {
        val file = File(directory, "last-failure.log")
        if (!file.exists()) return null
        return file.readText().takeIf { isRecent(it, now) }.also {
            if (it == null) file.delete()
        }
    }

    private fun writeAtomically(name: String, text: String) {
        val temporary = File(directory, "$name.tmp")
        temporary.writeText(text)
        Files.move(temporary.toPath(), File(directory, name).toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun isRecent(line: String, now: Long): Boolean =
        line.substringBefore('\t').toLongOrNull()?.let { it in (now - RETENTION_MILLIS)..now } == true

    private fun display(line: String): String {
        val fields = line.split('\t')
        val at = fields.firstOrNull()?.toLongOrNull() ?: return "Unreadable event"
        val timestamp = DateTimeFormatter.ofPattern("MMM d HH:mm:ss")
            .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(at))
        return "$timestamp · " + fields.drop(1).filter(String::isNotBlank).joinToString(" · ")
    }

    companion object {
        const val MAX_ENTRIES = 200
        const val RETENTION_MILLIS = 7L * 24 * 60 * 60 * 1_000
    }
}

/** Only SDK type/code identifiers pass here, never exception.message or credentials. */
internal fun safeDiagnosticCode(value: String): String =
    value.take(240).map { if (it.isLetterOrDigit() || it in "_./:=- >") it else '_' }.joinToString("")
