package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationEntity
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the phone tells the watch is waiting, and how it reads the watch's answers. */
class WearPendingChecksTest {
    private val rang = Instant.parse("2026-11-28T08:00:00Z")
    private val dismissed = rang.plusSeconds(40)
    private val titles = mapOf("meds" to "Take vitamin", "plants" to "Water plants")

    @Test
    fun aDismissedAlarmWithACheckWaitingIsListedWithItsVersionAndReringTime() {
        val check = check("occ-1", "meds", dismissed, dueAt = dismissed.plusSeconds(600))
        val checks = buildWearPendingChecks(
            wakeChecks = listOf(check to occurrence("occ-1", "meds", OccurrenceState.COMPLETED, dismissed)),
            missed = emptyList(),
            titleByAlarmId = titles,
        )

        assertEquals(1, checks.size)
        with(checks.single()) {
            assertEquals(WearAlarmProtocol.CHECK_KIND_DONE, kind)
            assertEquals("occ-1", occurrenceId)
            assertEquals("Take vitamin", title)
            assertEquals(dismissed.toEpochMilli(), expectedUpdatedAtEpochMilli)
            assertEquals(dismissed.plusSeconds(600).toEpochMilli(), dueAtEpochMilli)
            assertEquals(rang.toEpochMilli(), effectiveAtEpochMilli)
        }
    }

    @Test
    fun aCheckWhoseAlarmIsRingingAgainOrOutOfReringsOrDeletedIsNotListed() {
        val ringingAgain = check("occ-1", "meds", dismissed, dueAt = dismissed.plusSeconds(600)) to
            occurrence("occ-1", "meds", OccurrenceState.RINGING, dismissed.plusSeconds(600))
        val outOfRerings = check("occ-2", "plants", dismissed, dueAt = dismissed.plusSeconds(600), attempts = 0) to
            occurrence("occ-2", "plants", OccurrenceState.COMPLETED, dismissed)
        val deletedAlarm = check("occ-3", "gone", dismissed, dueAt = dismissed.plusSeconds(600)) to
            occurrence("occ-3", "gone", OccurrenceState.COMPLETED, dismissed)
        // The same occurrence dismissed again since the check was made: the old question is over.
        val staleVersion = check("occ-4", "meds", dismissed, dueAt = dismissed.plusSeconds(600)) to
            occurrence("occ-4", "meds", OccurrenceState.COMPLETED, dismissed.plusSeconds(5))

        assertTrue(
            buildWearPendingChecks(
                wakeChecks = listOf(ringingAgain, outOfRerings, deletedAlarm, staleVersion),
                missed = emptyList(),
                titleByAlarmId = titles,
            ).isEmpty(),
        )
    }

    @Test
    fun twoWaitingChecksEvenWithTheSameNameStaySeparateSoonestFirst() {
        val later = check("occ-b", "meds", dismissed, dueAt = dismissed.plusSeconds(900))
        val sooner = check("occ-a", "meds", dismissed.plusSeconds(1), dueAt = dismissed.plusSeconds(300))
        val checks = buildWearPendingChecks(
            wakeChecks = listOf(
                later to occurrence("occ-b", "meds", OccurrenceState.COMPLETED, dismissed),
                sooner to occurrence("occ-a", "meds", OccurrenceState.VERIFYING, dismissed.plusSeconds(1)),
            ),
            missed = emptyList(),
            titleByAlarmId = titles,
        )

        assertEquals(listOf("occ-a", "occ-b"), checks.map { it.occurrenceId })
        assertEquals(setOf("Take vitamin"), checks.map { it.title }.toSet())
    }

    @Test
    fun missedAlarmsFollowTheChecksAndThoseOfDeletedAlarmsAreLeftOut() {
        val check = check("occ-1", "meds", dismissed, dueAt = dismissed.plusSeconds(600))
        val missedAt = rang.plusSeconds(1_800)
        val checks = buildWearPendingChecks(
            wakeChecks = listOf(check to occurrence("occ-1", "meds", OccurrenceState.COMPLETED, dismissed)),
            missed = listOf(
                occurrence("occ-m", "plants", OccurrenceState.MISSED_UNRESOLVED, missedAt),
                occurrence("occ-x", "gone", OccurrenceState.MISSED_UNRESOLVED, missedAt),
            ),
            titleByAlarmId = titles,
        )

        assertEquals(listOf("occ-1", "occ-m"), checks.map { it.occurrenceId })
        with(checks.last()) {
            assertEquals(WearAlarmProtocol.CHECK_KIND_MISSED, kind)
            assertEquals(missedAt.toEpochMilli(), expectedUpdatedAtEpochMilli)
            assertEquals(0L, dueAtEpochMilli)
        }
    }

    @Test
    fun theListIsCapped() {
        val many = (1..12).map { index ->
            occurrence("occ-$index", "meds", OccurrenceState.MISSED_UNRESOLVED, rang.plusSeconds(index.toLong()))
        }
        assertEquals(
            MAX_WEAR_PENDING_CHECKS,
            buildWearPendingChecks(emptyList(), many, titles).size,
        )
    }

    @Test
    fun watchAnswersMapOnlyToTheAnswersThePhoneHas() {
        assertEquals(
            WearCheckAnswerRoute.CONFIRM_DONE,
            wearCheckAnswerRoute(WearAlarmProtocol.CHECK_KIND_DONE, WearAlarmProtocol.ANSWER_DONE),
        )
        assertEquals(
            WearCheckAnswerRoute.MISSED_DONE,
            wearCheckAnswerRoute(WearAlarmProtocol.CHECK_KIND_MISSED, WearAlarmProtocol.ANSWER_DONE),
        )
        assertEquals(
            WearCheckAnswerRoute.MISSED_REMIND,
            wearCheckAnswerRoute(WearAlarmProtocol.CHECK_KIND_MISSED, WearAlarmProtocol.ANSWER_REMIND),
        )
        // "Remind" is not an answer to "Have you done it?", and unknown words change nothing.
        assertNull(wearCheckAnswerRoute(WearAlarmProtocol.CHECK_KIND_DONE, WearAlarmProtocol.ANSWER_REMIND))
        assertNull(wearCheckAnswerRoute("other", WearAlarmProtocol.ANSWER_DONE))
        assertNull(wearCheckAnswerRoute(null, null))
    }

    @Test
    fun yesDoneFromTheRingingWatchIsItsOwnPhoneAction() {
        assertEquals(
            AlarmActionReceiver.ACTION_DISMISS_DONE,
            ringingActionFromProtocol(WearAlarmProtocol.ACTION_DISMISS_DONE),
        )
        assertEquals(AlarmActionReceiver.ACTION_DISMISS, ringingActionFromProtocol(WearAlarmProtocol.ACTION_DISMISS))
    }

    private fun check(
        occurrenceId: String,
        alarmId: String,
        madeFor: Instant,
        dueAt: Instant,
        attempts: Int = 3,
    ) = WakeConfirmationEntity(
        occurrenceId = occurrenceId,
        alarmId = alarmId,
        expectedOccurrenceUpdatedAtEpochMilli = madeFor.toEpochMilli(),
        dueAtEpochMilli = dueAt.toEpochMilli(),
        attemptsRemaining = attempts,
        createdAtEpochMilli = madeFor.toEpochMilli(),
        updatedAtEpochMilli = madeFor.toEpochMilli(),
    )

    private fun occurrence(id: String, alarmId: String, state: OccurrenceState, updatedAt: Instant) = AlarmOccurrence(
        id = id,
        alarmId = alarmId,
        alarmRevision = 1,
        scheduledAt = rang,
        state = state,
        createdAt = rang.minusSeconds(60),
        updatedAt = updatedAt,
    )
}
