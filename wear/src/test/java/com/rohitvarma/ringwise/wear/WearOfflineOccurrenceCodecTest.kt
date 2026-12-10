package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class WearOfflineOccurrenceCodecTest {
    @Test
    fun roundTripsLabelsAndLocalSnoozeStateWithoutDelimiterLoss() {
        val occurrences = listOf(
            WearOfflineOccurrence(
                backupId = "alarm:123",
                occurrenceId = "occurrence-1",
                alarmId = "alarm",
                alarmRevision = 4,
                scheduledAtEpochMilli = 1_000L,
                effectiveAtEpochMilli = 61_000L,
                expectedUpdatedAtEpochMilli = 900L,
                title = "Vacuum downstairs\nthen medicine · सुबह",
                snoozeCount = 2,
                localOverride = true,
            ),
        )

        assertEquals(
            occurrences,
            WearOfflineOccurrenceCodec.decode(WearOfflineOccurrenceCodec.encode(occurrences)),
        )
    }

    @Test
    fun keepsWhenARepeatingAlarmRingsNext() {
        val repeating = WearOfflineOccurrence(
            backupId = "alarm:123",
            occurrenceId = "occurrence-1",
            alarmId = "alarm",
            alarmRevision = 4,
            scheduledAtEpochMilli = 1_000L,
            effectiveAtEpochMilli = 1_000L,
            expectedUpdatedAtEpochMilli = 900L,
            title = "Allergy",
            snoozeCount = 0,
            nextScheduledAtEpochMilli = 86_401_000L,
        )
        val oneTime = repeating.copy(backupId = "once:5", nextScheduledAtEpochMilli = null)

        assertEquals(
            listOf(repeating, oneTime),
            WearOfflineOccurrenceCodec.decode(WearOfflineOccurrenceCodec.encode(listOf(repeating, oneTime))),
        )
    }

    @Test
    fun rowsSavedBeforeTheNextRingWasKeptStillRead() {
        val saved = WearOfflineOccurrence(
            backupId = "alarm:123",
            occurrenceId = "occurrence-1",
            alarmId = "alarm",
            alarmRevision = 4,
            scheduledAtEpochMilli = 1_000L,
            effectiveAtEpochMilli = 1_000L,
            expectedUpdatedAtEpochMilli = 900L,
            title = "Allergy",
            snoozeCount = 0,
        )
        // The older build wrote ten fields; drop the eleventh to get one of its rows.
        val olderRow = WearOfflineOccurrenceCodec.encode(listOf(saved)).substringBeforeLast('\t')

        assertEquals(listOf(saved), WearOfflineOccurrenceCodec.decode(olderRow))
    }

    @Test
    fun anUpdatedWatchTakesTheSnapshotItsOlderBuildAlreadySaved() {
        // The phone updated at 10:40:32 and sent its schedule; the watch updated 8 seconds later.
        // The older build had saved that schedule without the next rings, so the new one reads it again.
        assertEquals(true, acceptsPhoneSnapshot(1_000L, storedGeneratedAt = 1_000L, storedReaderVersion = 0))
        // Once this build has stored it, the same snapshot is dropped as before.
        assertEquals(false, acceptsPhoneSnapshot(1_000L, 1_000L, SNAPSHOT_READER_VERSION))
        // An older one is always dropped, a newer one always taken.
        assertEquals(false, acceptsPhoneSnapshot(999L, 1_000L, storedReaderVersion = 0))
        assertEquals(true, acceptsPhoneSnapshot(1_001L, 1_000L, SNAPSHOT_READER_VERSION))
    }

    @Test
    fun corruptRowsAreIgnoredWithoutLosingValidOccurrences() {
        val valid = WearOfflineOccurrence(
            backupId = "valid",
            occurrenceId = "occurrence",
            alarmId = "alarm",
            alarmRevision = 1,
            scheduledAtEpochMilli = 1_000L,
            effectiveAtEpochMilli = 1_000L,
            expectedUpdatedAtEpochMilli = 900L,
            title = "Wake up",
            snoozeCount = 0,
        )
        val encoded = WearOfflineOccurrenceCodec.encode(listOf(valid)) + "\nnot-a-valid-row"

        assertEquals(listOf(valid), WearOfflineOccurrenceCodec.decode(encoded))
    }

    @Test
    fun unboundedPhoneSummaryAndOfflineBackupRemainSeparate() {
        val unbounded = occurrence(
            backupId = "later",
            effectiveAtEpochMilli = 9_000L,
            title = "Beyond backup horizon",
        )

        val status = buildWearOfflineScheduleStatus(
            cachedOccurrences = emptyList(),
            phoneNextAlarm = unbounded,
            handledByBackupId = emptyMap(),
            generatedAtEpochMilli = 500L,
            nowEpochMilli = 1_000L,
        )

        assertEquals(unbounded, status.nextAlarm)
        assertEquals(null, status.offlineBackupOccurrence)
        assertEquals(0, status.cachedOccurrenceCount)
    }

    @Test
    fun handledPhoneSummaryFallsThroughButLocalSnoozeRemainsVisible() {
        val phoneSummary = occurrence(
            backupId = "same",
            effectiveAtEpochMilli = 2_000L,
            title = "Original",
        )
        val localSnooze = phoneSummary.copy(
            effectiveAtEpochMilli = 5_000L,
            title = "Snoozed",
            localOverride = true,
        )

        val status = buildWearOfflineScheduleStatus(
            cachedOccurrences = listOf(localSnooze),
            phoneNextAlarm = phoneSummary,
            handledByBackupId = mapOf(
                "same" to HandledOfflineOccurrence(
                    expectedUpdatedAtEpochMilli = 100L,
                    expiresAtEpochMilli = 20_000L,
                ),
            ),
            generatedAtEpochMilli = 500L,
            nowEpochMilli = 1_000L,
        )

        assertEquals(localSnooze, status.nextAlarm)
        assertEquals(localSnooze, status.offlineBackupOccurrence)
    }

    @Test
    fun localSnoozeSupersedesPhoneSummaryBeforePhoneAcknowledgesIt() {
        val phoneSummary = occurrence(
            backupId = "same",
            effectiveAtEpochMilli = 2_000L,
            title = "Original",
        )
        val localSnooze = phoneSummary.copy(
            effectiveAtEpochMilli = 5_000L,
            title = "Snoozed",
            localOverride = true,
        )

        val status = buildWearOfflineScheduleStatus(
            cachedOccurrences = listOf(localSnooze),
            phoneNextAlarm = phoneSummary,
            handledByBackupId = emptyMap(),
            generatedAtEpochMilli = 500L,
            nowEpochMilli = 1_000L,
        )

        assertEquals(localSnooze, status.nextAlarm)
    }

    @Test
    fun newerPhoneVersionReactivatesPreviouslyHandledOccurrence() {
        val reminded = occurrence(
            backupId = "missed-reminder",
            effectiveAtEpochMilli = 11_000L,
            title = "Put clothes in the dryer",
        ).copy(expectedUpdatedAtEpochMilli = 200L)

        val status = buildWearOfflineScheduleStatus(
            cachedOccurrences = listOf(reminded),
            phoneNextAlarm = reminded,
            handledByBackupId = mapOf(
                reminded.backupId to HandledOfflineOccurrence(
                    expectedUpdatedAtEpochMilli = 100L,
                    expiresAtEpochMilli = 20_000L,
                ),
            ),
            generatedAtEpochMilli = 500L,
            nowEpochMilli = 1_000L,
        )

        assertEquals(reminded, status.nextAlarm)
        assertEquals(reminded, status.offlineBackupOccurrence)
    }

    @Test
    fun sameHandledPhoneVersionRemainsSuppressed() {
        val handled = occurrence(
            backupId = "already-handled",
            effectiveAtEpochMilli = 11_000L,
            title = "Already handled",
        )

        val status = buildWearOfflineScheduleStatus(
            cachedOccurrences = listOf(handled),
            phoneNextAlarm = handled,
            handledByBackupId = mapOf(
                handled.backupId to HandledOfflineOccurrence(
                    expectedUpdatedAtEpochMilli = handled.expectedUpdatedAtEpochMilli,
                    expiresAtEpochMilli = 20_000L,
                ),
            ),
            generatedAtEpochMilli = 500L,
            nowEpochMilli = 1_000L,
        )

        assertEquals(null, status.nextAlarm)
        assertEquals(null, status.offlineBackupOccurrence)
    }

    @Test
    fun multipleUpcomingAlarmsAreReturnedInChronologicalOrder() {
        val first = occurrence("alarm-1", 2_000L, "First")
        val second = occurrence("alarm-2", 5_000L, "Second")
        val third = occurrence("alarm-3", 8_000L, "Third")
        val fourth = occurrence("alarm-4", 12_000L, "Fourth")
        val blocked = occurrence("alarm-blocked", 4_000L, "Blocked")

        val status = buildWearOfflineScheduleStatus(
            cachedOccurrences = listOf(fourth, second, first, blocked),
            phoneNextAlarm = third,
            handledByBackupId = mapOf(
                blocked.backupId to HandledOfflineOccurrence(
                    expectedUpdatedAtEpochMilli = blocked.expectedUpdatedAtEpochMilli,
                    expiresAtEpochMilli = 20_000L,
                ),
            ),
            generatedAtEpochMilli = 500L,
            nowEpochMilli = 1_000L,
        )

        assertEquals(first, status.nextAlarm)
        assertEquals(listOf(first, second, third, fourth), status.upcomingAlarms)
    }

    private fun occurrence(
        backupId: String,
        effectiveAtEpochMilli: Long,
        title: String,
    ): WearOfflineOccurrence = WearOfflineOccurrence(
        backupId = backupId,
        occurrenceId = "occurrence-$backupId",
        alarmId = "alarm-$backupId",
        alarmRevision = 1,
        scheduledAtEpochMilli = effectiveAtEpochMilli,
        effectiveAtEpochMilli = effectiveAtEpochMilli,
        expectedUpdatedAtEpochMilli = 100L,
        title = title,
        snoozeCount = 0,
    )
}
