package com.rohitvarma.ringwise.wear

import com.rohitvarma.ringwise.core.WearAlarmProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A watch that was off when a ring was skipped on the phone rang it from its old copy a minute
 * late (2026-12-09). These are the two decisions that now stand in the way: when a backup ring
 * may happen, and what the phone's answer does to it.
 */
class WearBackupRingCheckTest {
    private val due = 1_796_853_600_000L // the 17:00 ring of that day
    private val version = 1_796_847_215_617L

    // --- When a backup ring may happen ---

    @Test fun `a ring still ahead rings at its time and nobody is asked first`() {
        val plan = planBackupRingTime(due, version, nowEpochMilli = due - 60_000L, entry = null)
        assertEquals(due, plan.triggerAtEpochMilli)
        assertNull(plan.newEntry)
    }

    @Test fun `a ring that has only just passed rings at once`() {
        val now = due + 1_000L
        val plan = planBackupRingTime(due, version, now, entry = null)
        assertEquals(now + 500L, plan.triggerAtEpochMilli)
        assertNull(plan.newEntry)
    }

    @Test fun `exactly at the late limit is still on time`() {
        val now = due + BACKUP_RING_LATE_AFTER_MILLIS
        assertNull(planBackupRingTime(due, version, now, entry = null).newEntry)
    }

    @Test fun `started five seconds after the ring's time - it waits for the phone and asks, no buzz first`() {
        val now = due + 5_000L
        val plan = planBackupRingTime(due, version, now, entry = null)
        assertEquals(now + BACKUP_RING_LATE_WAIT_MILLIS, plan.triggerAtEpochMilli)
        assertNotNull(plan.newEntry)
    }

    @Test fun `a ring waiting for the phone's answer is kept until its deadline and a moment more`() {
        val first = due + 119_000L
        val entry = planBackupRingTime(due, version, first, entry = null).newEntry!!
        assertEquals(true, backupRingAwaitsAnswer(entry, version, first + 2_500L))
        assertEquals(true, backupRingAwaitsAnswer(entry, version, first + BACKUP_RING_LATE_WAIT_MILLIS + 3_000L))
        assertEquals("not for ever", false, backupRingAwaitsAnswer(entry, version, first + BACKUP_RING_LATE_WAIT_MILLIS + 6_000L))
        assertEquals("another version of the ring", false, backupRingAwaitsAnswer(entry, version + 1L, first + 1_000L))
        assertEquals(false, backupRingAwaitsAnswer(null, version, first))
        // A ring that started on time was asked about too, but is not waiting to ring.
        assertEquals(false, backupRingAwaitsAnswer(entry.copy(ringAnywayAtEpochMilli = 0L), version, first + 1_000L))
    }

    @Test fun `his case - found 70 seconds late, the ring waits for the phone and asks`() {
        val now = due + 70_000L
        val plan = planBackupRingTime(due, version, now, entry = null)
        assertEquals(now + BACKUP_RING_LATE_WAIT_MILLIS, plan.triggerAtEpochMilli)
        val entry = plan.newEntry
        assertNotNull(entry)
        assertEquals(version, entry!!.expectedUpdatedAtEpochMilli)
        assertEquals(now + BACKUP_RING_LATE_WAIT_MILLIS, entry.ringAnywayAtEpochMilli)
        assertEquals(false, entry.confirmed)
    }

    @Test fun `asking for the next ring again during the wait keeps the first deadline`() {
        val first = due + 70_000L
        val entry = planBackupRingTime(due, version, first, entry = null).newEntry!!
        for (later in listOf(first + 100L, first + 3_000L, first + 7_000L)) {
            val plan = planBackupRingTime(due, version, later, entry)
            assertEquals(first + BACKUP_RING_LATE_WAIT_MILLIS, plan.triggerAtEpochMilli)
            assertNull("no second question, no new wait", plan.newEntry)
        }
    }

    @Test fun `after the deadline has passed the ring happens at once`() {
        val first = due + 70_000L
        val entry = planBackupRingTime(due, version, first, entry = null).newEntry!!
        val now = first + BACKUP_RING_LATE_WAIT_MILLIS + 2_000L
        assertEquals(now + 500L, planBackupRingTime(due, version, now, entry).triggerAtEpochMilli)
    }

    @Test fun `the phone said ring - a late ring happens at once, not at the end of the wait`() {
        val first = due + 70_000L
        val entry = planBackupRingTime(due, version, first, entry = null).newEntry!!.copy(confirmed = true)
        val now = first + 1_200L
        val plan = planBackupRingTime(due, version, now, entry)
        assertEquals(now + 500L, plan.triggerAtEpochMilli)
        assertNull(plan.newEntry)
    }

    @Test fun `a newer version of the ring found late starts its own wait`() {
        val first = due + 70_000L
        val entry = planBackupRingTime(due, version, first, entry = null).newEntry!!.copy(confirmed = true)
        val now = first + 2_000L
        val plan = planBackupRingTime(due, version + 5L, now, entry)
        assertEquals(now + BACKUP_RING_LATE_WAIT_MILLIS, plan.triggerAtEpochMilli)
        assertEquals(version + 5L, plan.newEntry!!.expectedUpdatedAtEpochMilli)
    }

    @Test fun `a clock set back during the wait cannot make the wait longer than one full wait`() {
        val first = due + 70_000L
        val entry = planBackupRingTime(due, version, first, entry = null).newEntry!!
        val now = first - 30_000L // still well after the ring's time
        val plan = planBackupRingTime(due, version, now, entry)
        assertEquals(now + BACKUP_RING_LATE_WAIT_MILLIS, plan.triggerAtEpochMilli)
    }

    // --- What the phone's answer does ---

    private fun queued(backupId: String = "a:1", version: Long = this.version, at: Long = due) = WearOfflineOccurrence(
        backupId = backupId,
        occurrenceId = "occ-$backupId",
        alarmId = "a",
        alarmRevision = 1,
        scheduledAtEpochMilli = due,
        effectiveAtEpochMilli = at,
        expectedUpdatedAtEpochMilli = version,
        title = "Send report to Alex",
        snoozeCount = 0,
    )

    private fun ringing(backupId: String = "a:1", version: Long = this.version, backup: Boolean = true) = WearRingingState(
        occurrenceId = "occ-$backupId",
        backupId = backupId,
        alarmId = "a",
        alarmRevision = 1,
        scheduledAtEpochMilli = due,
        expectedUpdatedAtEpochMilli = version,
        effectiveAtEpochMilli = due,
        title = "Send report to Alex",
        snoozeChoicesMinutes = listOf(5, 10),
        offlineBackup = backup,
        changedAtEpochMilli = due + 71_000L,
    )

    private fun answer(
        verdict: String?,
        ringing: WearRingingState? = null,
        queued: WearOfflineOccurrence? = null,
        later: WearOfflineOccurrence? = null,
        asked: Long = version,
        backupId: String = "a:1",
    ) = backupRingAnswer(verdict, backupId, asked, ringing, queued, later, nowEpochMilli = due + 72_000L)

    @Test fun `his case - skipped on the phone, the waiting ring stays quiet`() {
        assertEquals(BackupRingAnswer.QUIET, answer(WearAlarmProtocol.VERDICT_QUIET, queued = queued()))
    }

    @Test fun `skipped on the phone, a backup ring already buzzing stops`() {
        assertEquals(BackupRingAnswer.QUIET, answer(WearAlarmProtocol.VERDICT_QUIET, ringing = ringing()))
    }

    @Test fun `the phone says ring - waiting or buzzing, it is confirmed`() {
        assertEquals(BackupRingAnswer.CONFIRM, answer(WearAlarmProtocol.VERDICT_RING, queued = queued()))
        assertEquals(BackupRingAnswer.CONFIRM, answer(WearAlarmProtocol.VERDICT_RING, ringing = ringing()))
    }

    @Test fun `moved later on the phone - quiet now, kept at the new time`() {
        val moved = queued(version = version + 9L, at = due + 30 * 60_000L)
        assertEquals(BackupRingAnswer.LATER, answer(WearAlarmProtocol.VERDICT_LATER, ringing = ringing(), later = moved))
        assertEquals(BackupRingAnswer.LATER, answer(WearAlarmProtocol.VERDICT_LATER, queued = queued(), later = moved))
    }

    @Test fun `a later answer without a time still ahead leaves the ring alone`() {
        assertEquals(BackupRingAnswer.IGNORE, answer(WearAlarmProtocol.VERDICT_LATER, ringing = ringing(), later = null))
        assertEquals(
            BackupRingAnswer.IGNORE,
            answer(WearAlarmProtocol.VERDICT_LATER, ringing = ringing(), later = queued(at = due + 60_000L)),
        )
        assertEquals(
            "a new time for another ring",
            BackupRingAnswer.IGNORE,
            answer(WearAlarmProtocol.VERDICT_LATER, ringing = ringing(), later = queued("b:2", at = due + 30 * 60_000L)),
        )
    }

    @Test fun `an answer about an older version of the ring changes nothing`() {
        assertEquals(BackupRingAnswer.IGNORE, answer(WearAlarmProtocol.VERDICT_QUIET, ringing = ringing(), asked = version - 1L))
        assertEquals(BackupRingAnswer.IGNORE, answer(WearAlarmProtocol.VERDICT_QUIET, queued = queued(), asked = version - 1L))
    }

    @Test fun `an answer about another ring changes nothing`() {
        assertEquals(BackupRingAnswer.IGNORE, answer(WearAlarmProtocol.VERDICT_QUIET, ringing = ringing("b:2"), queued = queued("b:2")))
    }

    @Test fun `a ring the phone itself is driving on the watch is never stopped by an answer`() {
        assertEquals(BackupRingAnswer.IGNORE, answer(WearAlarmProtocol.VERDICT_QUIET, ringing = ringing(backup = false)))
    }

    @Test fun `with another alarm ringing live, the waiting backup it asked about is still decided`() {
        assertEquals(
            BackupRingAnswer.QUIET,
            answer(WearAlarmProtocol.VERDICT_QUIET, ringing = ringing("b:2", backup = false), queued = queued()),
        )
    }

    @Test fun `nothing held, an unknown verdict or none - nothing happens`() {
        assertEquals(BackupRingAnswer.IGNORE, answer(WearAlarmProtocol.VERDICT_QUIET))
        assertEquals(BackupRingAnswer.IGNORE, answer("something new", queued = queued()))
        assertEquals(BackupRingAnswer.IGNORE, answer(null, ringing = ringing()))
    }

    @Test fun `what was asked survives being stored`() {
        val entry = BackupRingCheckEntry(version, due + 78_000L, confirmed = true, due + 70_000L, due + 74_000L, asks = 3)
        assertEquals(entry, decodeBackupRingCheckEntry(encodeBackupRingCheckEntry(entry)))
        assertNull(decodeBackupRingCheckEntry(null))
        assertNull(decodeBackupRingCheckEntry("1\t2\t3"))
    }
}
