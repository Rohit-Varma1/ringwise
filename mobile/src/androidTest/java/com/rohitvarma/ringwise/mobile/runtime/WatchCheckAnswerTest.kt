package com.rohitvarma.ringwise.mobile.runtime

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The phone's side of answering "Have you done it?" from the watch, with real alarms in the real
 * database of a test device (an emulator: one test rings). Each test deletes its alarm.
 */
@RunWith(AndroidJUnit4::class)
class WatchCheckAnswerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = AlarmRuntime.database(context)

    /** A run that crashed leaves its alarm behind, ringing; the next run starts clean. */
    @org.junit.Before
    fun removeLeftovers(): Unit = runBlocking {
        if (!isEmulator()) return@runBlocking
        val leftovers = db.alarmDao().getAll().map { it.alarm.id }.filter { it.startsWith(TEST_ALARM_PREFIX) }
        if (leftovers.isEmpty()) return@runBlocking
        context.stopService(Intent(context, AlarmRingingService::class.java))
        AlarmNotifications.cancelRinging(context)
        leftovers.forEach { AlarmRuntime.repository(context).delete(it) }
        AlarmRuntime.reconciler(context).reconcile()
    }

    /** The watch's "Yes, done" on a check that is ringing again stops the ring and ends the check. */
    @Test
    fun yesDoneOnAReringEndsTheCheck(): Unit = runBlocking {
        assumeEmulator()
        withTestAlarm { alarmId ->
            val dismissed = dismissWithCheck(alarmId)
            val waiting = requireNotNull(db.wakeConfirmationDao().getByOccurrenceId(dismissed.id))
            assertEquals(
                "the watch is told about the waiting check",
                listOf(dismissed.id),
                waitingChecksForWatch().filter { it.alarmId == alarmId }.map { it.occurrenceId },
            )
            assertFalse(WakeConfirmationController(context).hasRungAgain(dismissed.id))

            // Unanswered: it rings again (the real path, as the due alarm does it).
            assertTrue(
                "rang again",
                WakeConfirmationController(context).ringNow(
                    dismissed.id,
                    waiting.expectedOccurrenceUpdatedAtEpochMilli,
                    ReliabilityEventSource.ANDROID,
                ),
            )
            val ringing = requireNotNull(db.occurrenceDao().getById(dismissed.id))
            // Nobody answers a ring in its first milliseconds; stopping the ring service before
            // it has come up crashes the app (so on a real phone, older than this test).
            delay(RING_SETTLE_MILLIS)
            assertEquals(OccurrenceState.RINGING.name, ringing.state)
            assertTrue("the ring is marked as the check ringing again", WakeConfirmationController(context).hasRungAgain(dismissed.id))
            assertTrue("a ringing check is no longer listed as waiting", waitingChecksForWatch().none { it.alarmId == alarmId })

            sendFromWatch(AlarmActionReceiver.ACTION_DISMISS_DONE, ringing)
            waitFor("ring stopped") { db.occurrenceDao().getById(dismissed.id)?.state == OccurrenceState.COMPLETED.name }
            waitFor("check ended") { db.wakeConfirmationDao().getByOccurrenceId(dismissed.id) == null }
            delay(1_500)
            assertNull("no new check was set up", db.wakeConfirmationDao().getByOccurrenceId(dismissed.id))
            assertEquals(1, events(dismissed.id, ReliabilityEventType.WAKE_CONFIRMED))
            assertTrue(waitingChecksForWatch().none { it.alarmId == alarmId })
        }
    }

    /**
     * Plain Dismiss on the same re-ring still asks again while re-rings are left, as before. With
     * the default of one re-ring there is none left, so the setting is three for this test.
     */
    @Test
    fun dismissOnAReringStillAsksAgain(): Unit = runBlocking {
        assumeEmulator()
        val preferences = com.rohitvarma.ringwise.mobile.data.WakeConfirmationPreferences(context)
        val saved = preferences.load()
        preferences.save(saved.copy(maxReringAttempts = 3))
        try {
            dismissOnAReringAsksAgain()
        } finally {
            preferences.save(saved)
        }
    }

    private suspend fun dismissOnAReringAsksAgain() {
        withTestAlarm { alarmId ->
            val dismissed = dismissWithCheck(alarmId)
            val waiting = requireNotNull(db.wakeConfirmationDao().getByOccurrenceId(dismissed.id))
            assertTrue(WakeConfirmationController(context).ringNow(
                dismissed.id, waiting.expectedOccurrenceUpdatedAtEpochMilli, ReliabilityEventSource.ANDROID))
            val ringing = requireNotNull(db.occurrenceDao().getById(dismissed.id))
            // Nobody answers a ring in its first milliseconds; stopping the ring service before
            // it has come up crashes the app (so on a real phone, older than this test).
            delay(RING_SETTLE_MILLIS)

            sendFromWatch(AlarmActionReceiver.ACTION_DISMISS, ringing)
            waitFor("ring stopped") { db.occurrenceDao().getById(dismissed.id)?.state == OccurrenceState.COMPLETED.name }
            waitFor("asks again") {
                val check = db.wakeConfirmationDao().getByOccurrenceId(dismissed.id)
                check != null &&
                    check.expectedOccurrenceUpdatedAtEpochMilli != waiting.expectedOccurrenceUpdatedAtEpochMilli
            }
            android.util.Log.i(
                "WatchCheckAnswerTest",
                "re-rings left: before=${waiting.attemptsRemaining} " +
                    "after=${db.wakeConfirmationDao().getByOccurrenceId(dismissed.id)?.attemptsRemaining}",
            )
            assertEquals(0, events(dismissed.id, ReliabilityEventType.WAKE_CONFIRMED))
            // The new round is a new question for the watch: an answer to the old one is refused.
            val rowNow = db.wakeConfirmationDao().getByOccurrenceId(dismissed.id)
            val occurrenceNow = db.occurrenceDao().getById(dismissed.id)
            val listed = waitingChecksForWatch().singleOrNull { it.alarmId == alarmId }
                ?: throw AssertionError("the new check is not waiting: row=$rowNow occurrence=${occurrenceNow?.state}/${occurrenceNow?.updatedAtEpochMilli}")
            assertTrue(listed.expectedUpdatedAtEpochMilli != waiting.expectedOccurrenceUpdatedAtEpochMilli)
            assertFalse(
                "a late tap on the first question",
                WakeConfirmationController(context).confirmAwake(
                    dismissed.id, waiting.expectedOccurrenceUpdatedAtEpochMilli, ReliabilityEventSource.WATCH),
            )
            assertNotNull(db.wakeConfirmationDao().getByOccurrenceId(dismissed.id))
            val rowBefore = db.wakeConfirmationDao().getByOccurrenceId(dismissed.id)
            val entityBefore = db.occurrenceDao().getById(dismissed.id)
            assertTrue(
                "the answer to the question shown now (listed=${listed.expectedUpdatedAtEpochMilli} " +
                    "row=$rowBefore occurrence=${entityBefore?.state}/${entityBefore?.updatedAtEpochMilli})",
                WakeConfirmationController(context).confirmAwake(
                    dismissed.id, listed.expectedUpdatedAtEpochMilli, ReliabilityEventSource.WATCH),
            )
            assertTrue(waitingChecksForWatch().none { it.alarmId == alarmId })
        }
    }

    /**
     * A "Yes, done" left over from an earlier round of the same alarm (it names an older version
     * of the ring) stops the ring, as any stop does, but does not answer the newer question.
     */
    @Test
    fun aStaleYesDoneStopsTheRingButDoesNotEndTheNewerCheck(): Unit = runBlocking {
        assumeEmulator()
        val preferences = com.rohitvarma.ringwise.mobile.data.WakeConfirmationPreferences(context)
        val saved = preferences.load()
        preferences.save(saved.copy(maxReringAttempts = 3))
        try {
            withTestAlarm { alarmId ->
                val dismissed = dismissWithCheck(alarmId)
                val waiting = requireNotNull(db.wakeConfirmationDao().getByOccurrenceId(dismissed.id))
                assertTrue(WakeConfirmationController(context).ringNow(
                    dismissed.id, waiting.expectedOccurrenceUpdatedAtEpochMilli, ReliabilityEventSource.ANDROID))
                val ringing = requireNotNull(db.occurrenceDao().getById(dismissed.id))
            // Nobody answers a ring in its first milliseconds; stopping the ring service before
            // it has come up crashes the app (so on a real phone, older than this test).
            delay(RING_SETTLE_MILLIS)

                // The tap names the version from before this ring began.
                sendFromWatch(
                    AlarmActionReceiver.ACTION_DISMISS_DONE,
                    ringing.copy(updatedAtEpochMilli = waiting.expectedOccurrenceUpdatedAtEpochMilli),
                )
                waitFor("ring stopped") { db.occurrenceDao().getById(dismissed.id)?.state == OccurrenceState.COMPLETED.name }
                waitFor("it still asks again") {
                    db.wakeConfirmationDao().getByOccurrenceId(dismissed.id)
                        ?.let { it.expectedOccurrenceUpdatedAtEpochMilli != waiting.expectedOccurrenceUpdatedAtEpochMilli } == true
                }
                assertEquals(0, events(dismissed.id, ReliabilityEventType.WAKE_CONFIRMED))
            }
        } finally {
            preferences.save(saved)
        }
    }

    /** "Yes, done" can never skip the check of a first ring: there it is a plain dismiss. */
    @Test
    fun yesDoneOnAFirstRingIsAPlainDismissAndTheCheckStillRuns(): Unit = runBlocking {
        assumeEmulator()
        withTestAlarm { alarmId ->
            val ringing = firstRing(alarmId)
            val planned = ringing

            sendFromWatch(AlarmActionReceiver.ACTION_DISMISS_DONE, ringing)
            waitFor("ring stopped") { db.occurrenceDao().getById(planned.id)?.state == OccurrenceState.COMPLETED.name }
            waitFor("its check was still made") { db.wakeConfirmationDao().getByOccurrenceId(planned.id) != null }
            assertEquals(0, events(planned.id, ReliabilityEventType.WAKE_CONFIRMED))
            assertEquals(listOf(planned.id), waitingChecksForWatch().filter { it.alarmId == alarmId }.map { it.occurrenceId })
        }
    }

    private suspend fun waitingChecksForWatch(): List<WearPendingCheckSnapshot> = buildWearPendingChecks(
        wakeChecks = db.wakeConfirmationDao().getAll().mapNotNull { check ->
            db.occurrenceDao().getById(check.occurrenceId)?.let(OccurrenceEntityMapper::toDomain)?.let { check to it }
        },
        missed = db.occurrenceDao().getMissed().map(OccurrenceEntityMapper::toDomain),
        titleByAlarmId = db.alarmDao().getAll().associate { it.alarm.id to it.alarm.label },
    )

    private suspend fun events(occurrenceId: String, type: ReliabilityEventType): Int =
        db.reliabilityEventDao().countForOccurrence(occurrenceId, type.name)

    private fun sendFromWatch(action: String, ringing: OccurrenceEntity) {
        // What WearCommandListenerService sends for the watch's ring action.
        assertEquals(
            AlarmActionReceiver.ACTION_DISMISS_DONE,
            ringingActionFromProtocol(WearAlarmProtocol.ACTION_DISMISS_DONE),
        )
        context.sendBroadcast(
            Intent(context, AlarmActionReceiver::class.java).apply {
                this.action = action
                putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, ringing.id)
                putExtra(AlarmIntents.EXTRA_EXPECTED_UPDATED_AT, ringing.updatedAtEpochMilli)
                putExtra(AlarmIntents.EXTRA_MINUTES, 0)
                putExtra(AlarmIntents.EXTRA_ACTION_SOURCE, ReliabilityEventSource.WATCH.name)
            },
        )
    }

    /** The alarm's own first ring, at its own time (the test alarm is set for the next minute). */
    private suspend fun firstRing(alarmId: String): OccurrenceEntity {
        waitFor("the test alarm rang by itself", seconds = 150) {
            db.occurrenceDao().getAllActive().any { it.alarmId == alarmId && it.state == OccurrenceState.RINGING.name }
        }
        delay(RING_SETTLE_MILLIS)
        return db.occurrenceDao().getAllActive().first { it.alarmId == alarmId }
    }

    /** A real ring dismissed the usual way: done, with its "Have you done it?" check waiting. */
    private suspend fun dismissWithCheck(alarmId: String) = run {
        val ringing = firstRing(alarmId)
        sendFromWatch(AlarmActionReceiver.ACTION_DISMISS, ringing)
        waitFor("first ring dismissed") { db.occurrenceDao().getById(ringing.id)?.state == OccurrenceState.COMPLETED.name }
        waitFor("check made") { db.wakeConfirmationDao().getByOccurrenceId(ringing.id) != null }
        // Let the dismiss's own reschedule finish before the test goes on.
        delay(1_000)
        OccurrenceEntityMapper.toDomain(requireNotNull(db.occurrenceDao().getById(ringing.id)))
    }

    private suspend fun withTestAlarm(block: suspend (String) -> Unit) {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        // The next minute that is at least 20 s away: it rings by itself, as a real alarm does.
        val at = now.plus(80, ChronoUnit.SECONDS).truncatedTo(ChronoUnit.MINUTES).atZone(zone)
        val id = "$TEST_ALARM_PREFIX${UUID.randomUUID()}"
        val repo = AlarmRuntime.repository(context)
        try {
            repo.save(AlarmDefinition(id, "Watch check test (ignore)", true,
                Schedule(zone, at.toLocalDate(), RecurrenceRule.Once(at.toLocalDate(), at.toLocalTime())),
                wakeConfirmationMode = WakeConfirmationMode.ALWAYS, createdAt = now, updatedAt = now))
            AlarmRuntime.reconciler(context).reconcile()
            waitFor("test alarm planned") { db.occurrenceDao().getAllActive().any { it.alarmId == id } }
            block(id)
        } finally {
            context.stopService(Intent(context, AlarmRingingService::class.java))
            AlarmNotifications.cancelRinging(context)
            repo.delete(id)
            AlarmRuntime.reconciler(context).reconcile()
        }
    }

    private suspend fun waitFor(what: String, seconds: Int = 15, condition: suspend () -> Boolean) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < seconds * 1000L) {
            if (condition()) return
            delay(200)
        }
        throw AssertionError("$what did not happen within $seconds s")
    }

    private companion object {
        const val RING_SETTLE_MILLIS = 2_000L
        const val TEST_ALARM_PREFIX = "watch-check-"
    }

    private fun isEmulator(): Boolean =
        android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.HARDWARE.contains("ranchu")

    private fun assumeEmulator() = assumeTrue("rings a test alarm: emulator only", isEmulator())
}
