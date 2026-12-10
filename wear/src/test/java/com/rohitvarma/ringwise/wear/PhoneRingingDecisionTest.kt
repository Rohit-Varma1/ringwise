package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneRingingDecisionTest {
    private fun ring(
        occurrenceId: String = "occ",
        changedAt: Long,
        expectedUpdatedAt: Long = 2_000L,
        alarmRevision: Long = 3L,
        backup: Boolean = false,
    ) = WearRingingState(
        occurrenceId = occurrenceId,
        alarmRevision = alarmRevision,
        expectedUpdatedAtEpochMilli = expectedUpdatedAt,
        effectiveAtEpochMilli = 10_000L,
        title = "Alarm",
        snoozeChoicesMinutes = listOf(10),
        offlineBackup = backup,
        changedAtEpochMilli = changedAt,
    )

    @Test fun aNewerPhoneStateIsAcceptedAsBefore() {
        assertEquals(
            PhoneRingingDecision.ACCEPT_NEWER,
            phoneRingingDecision(ring(changedAt = 100, backup = true), 100, ring(changedAt = 101)),
        )
    }

    @Test fun livePhoneStateTakesOverTheBackupRingingTheSameOccurrence() {
        // 22:05: the backup stamped the watch clock 0.2 s after the phone stamped its own.
        val backup = ring(changedAt = 10_430, expectedUpdatedAt = 1_000, backup = true)
        val phone = ring(changedAt = 10_200, expectedUpdatedAt = 2_000)
        assertEquals(PhoneRingingDecision.TAKE_OVER_BACKUP, phoneRingingDecision(backup, 10_430, phone))
    }

    @Test fun takeoverAllowsTheSameRevisionButNeverAnOlderOne() {
        val backup = ring(changedAt = 500, expectedUpdatedAt = 2_000, alarmRevision = 3, backup = true)
        assertEquals(
            PhoneRingingDecision.TAKE_OVER_BACKUP,
            phoneRingingDecision(backup, 500, ring(changedAt = 400, expectedUpdatedAt = 2_000, alarmRevision = 3)),
        )
        assertEquals(
            PhoneRingingDecision.REJECT_STALE_REVISION,
            phoneRingingDecision(backup, 500, ring(changedAt = 400, expectedUpdatedAt = 1_999)),
        )
        assertEquals(
            PhoneRingingDecision.REJECT_STALE_REVISION,
            phoneRingingDecision(backup, 500, ring(changedAt = 400, alarmRevision = 2)),
        )
    }

    @Test fun staleRevisionsWithNewerTimestampsAreRejectedForTheRingingOccurrence() {
        val backup = ring(changedAt = 500, expectedUpdatedAt = 2_000, alarmRevision = 3, backup = true)
        assertEquals(
            PhoneRingingDecision.REJECT_STALE_REVISION,
            phoneRingingDecision(backup, 500, ring(changedAt = 900, alarmRevision = 2)),
        )
        assertEquals(
            PhoneRingingDecision.REJECT_STALE_REVISION,
            phoneRingingDecision(backup, 500, ring(changedAt = 900, expectedUpdatedAt = 1_500)),
        )
        val live = ring(changedAt = 500, expectedUpdatedAt = 2_000, alarmRevision = 3)
        assertEquals(
            PhoneRingingDecision.REJECT_STALE_REVISION,
            phoneRingingDecision(live, 500, ring(changedAt = 900, alarmRevision = 2)),
        )
        assertEquals(
            PhoneRingingDecision.REJECT_STALE_REVISION,
            phoneRingingDecision(live, 500, ring(changedAt = 900, expectedUpdatedAt = 1_999)),
        )
    }

    @Test fun newerTimestampsStillWinForEqualOrUnknownRevisionsAndOtherOccurrences() {
        val live = ring(changedAt = 500, expectedUpdatedAt = 2_000, alarmRevision = 3)
        assertEquals(PhoneRingingDecision.ACCEPT_NEWER, phoneRingingDecision(live, 500, ring(changedAt = 900)))
        assertEquals(
            PhoneRingingDecision.ACCEPT_NEWER,
            phoneRingingDecision(live, 500, ring(changedAt = 900, expectedUpdatedAt = Long.MIN_VALUE, alarmRevision = 0)),
        )
        assertEquals(
            PhoneRingingDecision.ACCEPT_NEWER,
            phoneRingingDecision(live, 500, ring(occurrenceId = "next", changedAt = 900, alarmRevision = 1)),
        )
    }

    @Test fun aBackupForAnotherOccurrenceIsNotTakenOverByAnOlderState() {
        val backup = ring(occurrenceId = "other", changedAt = 500, backup = true)
        assertEquals(PhoneRingingDecision.REJECT_OLDER, phoneRingingDecision(backup, 500, ring(changedAt = 400)))
    }

    @Test fun nothingRingingMeansAnOlderStateStaysRejected() {
        // A ring dismissed or cleared on the watch must not come back from a late phone state.
        assertEquals(PhoneRingingDecision.REJECT_OLDER, phoneRingingDecision(null, 500, ring(changedAt = 400)))
    }

    @Test fun anotherBackupStateNeverTakesOver() {
        val backup = ring(changedAt = 500, backup = true)
        assertEquals(
            PhoneRingingDecision.REJECT_OLDER,
            phoneRingingDecision(backup, 500, ring(changedAt = 400, backup = true)),
        )
    }

    @Test fun aRepeatOfTheLiveRingIsADuplicateAndADifferentOlderOneIsRejected() {
        val live = ring(changedAt = 500)
        assertEquals(PhoneRingingDecision.DUPLICATE, phoneRingingDecision(live, 500, ring(changedAt = 500)))
        // An older revision is stale whatever its timestamp; a newer revision with an older
        // timestamp is out of order and also ignored.
        assertEquals(
            PhoneRingingDecision.REJECT_STALE_REVISION,
            phoneRingingDecision(live, 500, ring(changedAt = 400, expectedUpdatedAt = 1_500)),
        )
        assertEquals(
            PhoneRingingDecision.REJECT_OLDER,
            phoneRingingDecision(live, 500, ring(changedAt = 400, expectedUpdatedAt = 2_500)),
        )
    }
}
