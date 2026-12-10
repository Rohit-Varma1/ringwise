package com.rohitvarma.ringwise.core

import java.io.File
import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RingingVoiceJournalTest {
    @get:Rule val temporary = TemporaryFolder()
    private val morning = Instant.parse("2026-09-10T11:35:00Z").toEpochMilli()
    private val hour = RingingVoiceJournal.HOUR_MILLIS

    @Test fun eveningFloodCannotEvictMorningAndHourOverflowIsVisible() {
        val directory = temporary.newFolder()
        val journal = RingingVoiceJournal(directory, maxBytesPerHour = 1_024)
        journal.append(morning, "Morning speech produced no match")
        val evening = morning + 13 * hour
        repeat(5_000) { journal.append(evening + it, "Evening retry $it") }
        val logs = directory.listFiles()!!.filter { it.extension == "log" }
        assertTrue(logs.any { "Morning speech produced no match" in it.readText() })
        assertTrue(logs.all { it.length() <= 1_024 })
        assertEquals(1, directory.listFiles()!!.count { it.extension == "truncated" })
        val followingHour = evening + hour
        journal.append(followingHour, "Later hour still records")
        assertTrue(readLogs(directory).contains("Later hour still records"))
    }

    @Test fun midnightAndProcessRestartKeepEvidenceUntilTheRetentionBoundary() {
        val directory = temporary.newFolder()
        RingingVoiceJournal(directory).append(morning, "Original morning event")
        val restarted = RingingVoiceJournal(directory)
        restarted.append(morning + 17 * hour, "After midnight")
        assertTrue(readLogs(directory).contains("Original morning event"))
        restarted.append(morning + 48 * hour, "Two days later")
        assertTrue(readLogs(directory).contains("Original morning event"))
        restarted.append(morning + 49 * hour, "Retention expired")
        assertFalse(readLogs(directory).contains("Original morning event"))
        assertTrue(readLogs(directory).contains("After midnight"))
    }

    @Test fun retentionPrunesLogsAndOverflowMarkersButLeavesUnrelatedFiles() {
        val directory = temporary.newFolder()
        File(directory, "unrelated.txt").writeText("keep")
        val journal = RingingVoiceJournal(directory, maxBytesPerHour = 100)
        repeat(100) { dayHour ->
            val time = morning + dayHour * hour
            journal.append(time, "Event")
            journal.append(time, "x".repeat(200))
        }
        assertEquals(49, directory.listFiles()!!.count { it.extension == "log" })
        assertEquals(49, directory.listFiles()!!.count { it.extension == "truncated" })
        assertEquals("keep", File(directory, "unrelated.txt").readText())
    }

    @Test fun legacyImportPreservesAvailableTracesAndResumesWithoutDuplicatingAnInterruptedImport() {
        val directory = temporary.newFolder()
        val now = morning + 13 * hour
        val first = "$morning Morning ready"
        val second = "${morning + 1_000} Morning no match"
        val old = "${morning - 60 * hour} Expired event"
        RingingVoiceJournal(directory).append(morning, "Morning ready", now)
        val restarted = RingingVoiceJournal(directory)
        restarted.importLegacy("$first\n$second\n$old\nmalformed timestamp\n", now)
        assertEquals(listOf(first, second), readLogs(directory).lineSequence().filter(String::isNotBlank).toList())
        RingingVoiceJournal(directory).importLegacy("$first\n$second", now)
        assertEquals(2, readLogs(directory).lineSequence().count(String::isNotBlank))
        assertTrue(File(directory, "legacy-imported").isFile)
    }

    @Test fun eachEventIsOneBoundedLineAndStorageFailureCanBeRetried() {
        val directory = File(temporary.root, "journal")
        directory.writeText("not a directory")
        val journal = RingingVoiceJournal(directory)
        assertThrows(IllegalStateException::class.java) { journal.append(morning, "first") }
        assertTrue(directory.delete())
        journal.append(morning, "start\nsecond\r\n" + "x".repeat(5_000))
        val lines = readLogs(directory).lines().filter(String::isNotBlank)
        assertEquals(1, lines.size)
        assertTrue(lines.single().startsWith("$morning start second  "))
        assertTrue(lines.single().length <= morning.toString().length + 1 + 1_024)
    }

    private fun readLogs(directory: File): String = directory.listFiles()!!
        .filter { it.extension == "log" }.sortedBy { it.name }.joinToString("") { it.readText() }
}
