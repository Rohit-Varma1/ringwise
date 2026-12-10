package com.rohitvarma.ringwise.mobile.sync

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CloudConnectionJournalTest {
    @Test fun successAndANoisyHistoryDoNotEraseTheLastFailure() {
        val dir = Files.createTempDirectory("cloud-journal").toFile()
        try {
            val journal = CloudConnectionJournal(dir)
            journal.append(1_000, CloudConnectionStep.FIREBASE_SIGN_IN, CloudConnectionOutcome.FAILED, "ERROR_NETWORK")
            repeat(250) { journal.append(2_000L + it, CloudConnectionStep.AUTOMATIC_SYNC, CloudConnectionOutcome.SUCCEEDED) }
            val reopened = CloudConnectionJournal(dir).report(3_000)
            assertTrue(reopened.contains("ERROR_NETWORK"))
            assertEquals(CloudConnectionJournal.MAX_ENTRIES, dir.resolve("events.log").readLines().size)
            assertTrue(reopened.contains("SUCCEEDED"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun oldFailureExpiresAndControlCharactersCannotForgeEvents() {
        val dir = Files.createTempDirectory("cloud-journal").toFile()
        try {
            val journal = CloudConnectionJournal(dir)
            journal.append(1_000, CloudConnectionStep.CLOUD_SETUP, CloudConnectionOutcome.FAILED, "ERROR\nforged\tline")
            assertEquals(1, dir.resolve("events.log").readLines().size)
            assertFalse(journal.report(CloudConnectionJournal.RETENTION_MILLIS + 1_001).contains("forged"))
        } finally { dir.deleteRecursively() }
    }

    @Test fun failureCodesKeepCausesButNeverExceptionMessages() {
        val error = IllegalStateException("private@example.com token=secret", java.io.IOException("secret URL"))
        val code = connectionErrorCode(error)
        assertEquals("IllegalStateException > IOException", code)
        assertFalse(code.contains("secret"))
        assertFalse(code.contains("@"))
    }
}
