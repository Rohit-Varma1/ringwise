package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.OccurrenceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The phone's answer when the watch asks whether a ring from its own copy of the schedule is still
 * due. On 2026-12-09 a ring skipped on the phone rang on a watch that had been off. Only what the
 * phone positively knows makes a ring quiet; everything else stays a ring.
 */
class WearBackupRingVerdictTest {
    private val due = Instant.parse("2026-12-09T22:00:00Z")
    private val now = due.plusSeconds(71)
    private val question = WearBackupRingQuestion(
        backupId = wearBackupId("resume", due),
        alarmId = "resume",
        alarmRevision = 1,
        scheduledAtEpochMilli = due.toEpochMilli(),
    )
    private val alarm = WearBackupRingAlarm(enabled = true, revision = 1)

    private fun planned(effectiveAt: Instant, alarmId: String = "resume", scheduledAt: Instant = due) =
        WearOfflineOccurrenceSnapshot(
            backupId = wearBackupId(alarmId, scheduledAt),
            occurrenceId = "occ-$alarmId",
            alarmId = alarmId,
            alarmRevision = 1,
            scheduledAt = scheduledAt,
            effectiveAt = effectiveAt,
            expectedUpdatedAt = now.minusSeconds(600),
            title = "Send report to Alex",
            snoozeCount = 0,
        )

    private fun verdict(
        ringingEnabled: Boolean = true,
        alarm: WearBackupRingAlarm? = this.alarm,
        upcoming: List<WearOfflineOccurrenceSnapshot> = emptyList(),
        state: OccurrenceState? = null,
        effectiveAt: Instant = due,
    ) = wearBackupRingVerdict(
        question = question,
        ringingEnabledOnPhone = ringingEnabled,
        alarm = alarm,
        upcoming = upcoming,
        record = state?.let { WearBackupRingRecord(it, effectiveAt) },
        now = now,
    )

    private fun assertQuiet(verdict: WearBackupRingVerdict, reasonContains: String) {
        assertTrue("expected quiet, got $verdict", verdict is WearBackupRingVerdict.Quiet)
        assertTrue(
            "reason \"${(verdict as WearBackupRingVerdict.Quiet).reason}\" should mention \"$reasonContains\"",
            verdict.reason.contains(reasonContains),
        )
    }

    @Test fun `his case - skipped on the phone, quiet`() {
        // The phone's upcoming list no longer has the skipped ring; other alarms are still planned.
        val others = listOf(planned(due.plusSeconds(5_400), alarmId = "lotion", scheduledAt = due))
        assertQuiet(verdict(upcoming = others, state = OccurrenceState.SKIPPED), "skipped")
    }

    @Test fun `dismissed on the phone, or its done-check still waiting - quiet`() {
        assertQuiet(verdict(state = OccurrenceState.COMPLETED), "answered")
        assertQuiet(verdict(state = OccurrenceState.VERIFYING), "answered")
        assertQuiet(verdict(state = OccurrenceState.CANCELLED), "cancelled")
    }

    @Test fun `due on the phone as well - ring`() {
        assertEquals(WearBackupRingVerdict.Ring, verdict(upcoming = listOf(planned(due)), state = OccurrenceState.SCHEDULED))
        assertEquals(WearBackupRingVerdict.Ring, verdict(state = OccurrenceState.RINGING))
        assertEquals(WearBackupRingVerdict.Ring, verdict(state = OccurrenceState.QUEUED))
    }

    @Test fun `rang on the phone unanswered - the wrist still rings`() {
        assertEquals(WearBackupRingVerdict.Ring, verdict(state = OccurrenceState.MISSED))
        assertEquals(WearBackupRingVerdict.Ring, verdict(state = OccurrenceState.MISSED_UNRESOLVED))
    }

    @Test fun `moved later or snoozed on the phone - later, with the phone's ring`() {
        val moved = planned(due.plusSeconds(1_800))
        assertEquals(WearBackupRingVerdict.Later(moved), verdict(upcoming = listOf(moved), state = OccurrenceState.SCHEDULED))
        val snoozed = planned(now.plusSeconds(300))
        assertEquals(WearBackupRingVerdict.Later(snoozed), verdict(upcoming = listOf(snoozed), state = OccurrenceState.SNOOZED))
    }

    @Test fun `the watch's clock a little ahead of the phone's is still due, not later`() {
        val almost = planned(now.plusSeconds(20))
        assertEquals(WearBackupRingVerdict.Ring, verdict(upcoming = listOf(almost), state = OccurrenceState.SCHEDULED))
    }

    @Test fun `stored with a later time but missing from the list - quiet, never a ring now`() {
        assertQuiet(verdict(state = OccurrenceState.SNOOZED, effectiveAt = now.plusSeconds(600)), "later")
        assertEquals(WearBackupRingVerdict.Ring, verdict(state = OccurrenceState.SNOOZED, effectiveAt = now.minusSeconds(5)))
    }

    @Test fun `alarm deleted, switched off, or ringing switched off on this phone - quiet`() {
        assertQuiet(verdict(alarm = null), "deleted")
        assertQuiet(verdict(alarm = alarm.copy(enabled = false), state = OccurrenceState.SCHEDULED), "switched off")
        assertQuiet(verdict(ringingEnabled = false, upcoming = listOf(planned(due))), "ringing is switched off")
    }

    @Test fun `alarm edited since the watch's copy - same time still planned rings, time gone is quiet`() {
        val edited = alarm.copy(revision = 2)
        assertEquals(WearBackupRingVerdict.Ring, verdict(alarm = edited, upcoming = listOf(planned(due))))
        assertQuiet(verdict(alarm = edited), "changed")
    }

    @Test fun `a skip of the alarm's old version does not silence the same time planned again`() {
        // Skipped, then the alarm was edited and the ring planned again: the list is what counts.
        assertEquals(
            WearBackupRingVerdict.Ring,
            verdict(alarm = alarm.copy(revision = 2), upcoming = listOf(planned(due)), state = OccurrenceState.SKIPPED),
        )
    }

    @Test fun `nothing known about that ring and the alarm unchanged - ring, as before`() {
        assertEquals(WearBackupRingVerdict.Ring, verdict())
    }

    @Test fun `another alarm's ring in the list never answers for this one`() {
        val other = planned(due.plusSeconds(1_800), alarmId = "other")
        assertEquals(WearBackupRingVerdict.Ring, verdict(upcoming = listOf(other)))
    }
}
