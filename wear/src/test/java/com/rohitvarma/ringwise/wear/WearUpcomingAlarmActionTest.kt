package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearUpcomingAlarmActionTest {
    @Test
    fun newerExactAdjustmentConfirmsMoveLater() {
        val original = occurrence(effectiveAtEpochMilli = 1_000_000L, expectedUpdatedAt = 100L)
        val request = WearUpcomingAlarmActionRequest(
            occurrence = original,
            action = WearUpcomingAlarmAction.MOVE_LATER,
            adjustmentMinutes = 10,
        )
        val moved = original.copy(
            effectiveAtEpochMilli = original.effectiveAtEpochMilli + 10 * 60_000L,
            expectedUpdatedAtEpochMilli = 200L,
        )

        assertTrue(upcomingActionConfirmedBySnapshot(request, listOf(moved), moved))
    }

    @Test
    fun unchangedSnapshotDoesNotConfirmMoveLater() {
        val original = occurrence(effectiveAtEpochMilli = 1_000_000L, expectedUpdatedAt = 100L)
        val request = WearUpcomingAlarmActionRequest(
            occurrence = original,
            action = WearUpcomingAlarmAction.MOVE_LATER,
            adjustmentMinutes = 10,
        )

        assertFalse(upcomingActionConfirmedBySnapshot(request, listOf(original), original))
    }

    @Test
    fun targetDisappearingFromNewSnapshotConfirmsSkip() {
        val original = occurrence(effectiveAtEpochMilli = 1_000_000L, expectedUpdatedAt = 100L)
        val request = WearUpcomingAlarmActionRequest(
            occurrence = original,
            action = WearUpcomingAlarmAction.SKIP,
        )
        val later = occurrence(
            backupId = "later",
            effectiveAtEpochMilli = 2_000_000L,
            expectedUpdatedAt = 200L,
        )

        assertTrue(upcomingActionConfirmedBySnapshot(request, listOf(later), later))
    }

    @Test
    fun lateExplicitResultIsAcceptedWhileAwaitingConfirmation() {
        val request = WearUpcomingAlarmActionRequest(
            occurrence = occurrence(effectiveAtEpochMilli = 1_000_000L, expectedUpdatedAt = 100L),
            action = WearUpcomingAlarmAction.MOVE_LATER,
            adjustmentMinutes = 10,
        )
        WearUpcomingAlarmActionStore.clear()
        WearUpcomingAlarmActionStore.begin(request)
        WearUpcomingAlarmActionStore.awaitConfirmation(request.requestId, "Waiting")

        WearUpcomingAlarmActionStore.applyResult(request.requestId, true, "Moved +10 min.")

        assertTrue(WearUpcomingAlarmActionStore.status.value is WearUpcomingAlarmActionStatus.Succeeded)
        WearUpcomingAlarmActionStore.clear()
    }

    @Test
    fun failedResultIsNotShownForTheNextUnrelatedAlarm() {
        val original = occurrence(
            backupId = "repeating-alarm:first",
            effectiveAtEpochMilli = 1_000_000L,
            expectedUpdatedAt = 100L,
        )
        val unrelated = occurrence(
            backupId = "allergy:next",
            effectiveAtEpochMilli = 2_000_000L,
            expectedUpdatedAt = 200L,
        )
        val request = WearUpcomingAlarmActionRequest(
            occurrence = original,
            action = WearUpcomingAlarmAction.MOVE_LATER,
            adjustmentMinutes = 15,
        )
        WearUpcomingAlarmActionStore.clear()
        WearUpcomingAlarmActionStore.begin(request)

        WearUpcomingAlarmActionStore.applyResult(
            request.requestId,
            false,
            "That would cross this alarm's next occurrence.",
        )

        val failed = WearUpcomingAlarmActionStore.status.value
        assertTrue(failed is WearUpcomingAlarmActionStatus.Failed)
        assertFalse(requireNotNull(failed).targets(unrelated))

        WearUpcomingAlarmActionStore.clearTerminalIfForDifferentOccurrence(unrelated.backupId)

        assertTrue(WearUpcomingAlarmActionStore.status.value == null)
    }

    @Test
    fun failedResultRemainsAssociatedWithItsOriginalAlarmUntilDismissed() {
        val original = occurrence(effectiveAtEpochMilli = 1_000_000L, expectedUpdatedAt = 100L)
        val request = WearUpcomingAlarmActionRequest(
            occurrence = original,
            action = WearUpcomingAlarmAction.MOVE_LATER,
            adjustmentMinutes = 15,
        )
        WearUpcomingAlarmActionStore.clear()
        WearUpcomingAlarmActionStore.begin(request)
        WearUpcomingAlarmActionStore.applyResult(request.requestId, false, "Could not move")

        WearUpcomingAlarmActionStore.clearTerminalIfForDifferentOccurrence(original.backupId)

        assertTrue(WearUpcomingAlarmActionStore.status.value is WearUpcomingAlarmActionStatus.Failed)
        WearUpcomingAlarmActionStore.clearTerminal(request.requestId)
        assertTrue(WearUpcomingAlarmActionStore.status.value == null)
    }

    @Test
    fun theAlarmComingBackInANewerVersionConfirmsAnUndoneSkip() {
        val skipped = occurrence(effectiveAtEpochMilli = 2_000_000L, expectedUpdatedAt = 10L)
        val request = WearUpcomingAlarmActionRequest(skipped, WearUpcomingAlarmAction.UNDO_SKIP)

        // Still missing from the phone's schedule: not undone yet.
        assertFalse(upcomingActionConfirmedBySnapshot(request, emptyList(), nextAlarm = null))
        // Back, and newer than the version that was skipped.
        val restored = skipped.copy(expectedUpdatedAtEpochMilli = 11L)
        assertTrue(upcomingActionConfirmedBySnapshot(request, listOf(restored), nextAlarm = null))
        // A stale copy from before the skip does not count.
        assertFalse(upcomingActionConfirmedBySnapshot(request, listOf(skipped), nextAlarm = null))
    }

    @Test
    fun everyDialStopCanBeSentAndNothingLonger() {
        // The request used to stop at three hours, which would have thrown on the dial's new stops.
        val target = occurrence(effectiveAtEpochMilli = 2_000_000L, expectedUpdatedAt = 10L)
        for (minutes in com.rohitvarma.ringwise.core.WearAlarmProtocol.MOVE_LATER_MINUTES) {
            WearUpcomingAlarmActionRequest(target, WearUpcomingAlarmAction.MOVE_LATER, adjustmentMinutes = minutes)
        }
        assertTrue(runCatching {
            WearUpcomingAlarmActionRequest(target, WearUpcomingAlarmAction.MOVE_LATER, adjustmentMinutes = 721)
        }.isFailure)
    }

    @Test
    fun aTwelveHourMoveIsConfirmedByThePhonesNewSchedule() {
        val before = occurrence(effectiveAtEpochMilli = 2_000_000L, expectedUpdatedAt = 10L)
        val request = WearUpcomingAlarmActionRequest(before, WearUpcomingAlarmAction.MOVE_LATER, adjustmentMinutes = 720)
        val after = before.copy(effectiveAtEpochMilli = 2_000_000L + 720 * 60_000L, expectedUpdatedAtEpochMilli = 11L)

        assertTrue(upcomingActionConfirmedBySnapshot(request, listOf(after), nextAlarm = null))
    }

    private fun occurrence(
        backupId: String = "alarm:scheduled",
        effectiveAtEpochMilli: Long,
        expectedUpdatedAt: Long,
    ) = WearOfflineOccurrence(
        backupId = backupId,
        occurrenceId = "occurrence-$backupId",
        alarmId = "alarm-$backupId",
        alarmRevision = 1,
        scheduledAtEpochMilli = 1_000_000L,
        effectiveAtEpochMilli = effectiveAtEpochMilli,
        expectedUpdatedAtEpochMilli = expectedUpdatedAt,
        title = "Alarm",
        snoozeCount = 0,
    )
}
