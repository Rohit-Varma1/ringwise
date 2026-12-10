package com.rohitvarma.ringwise.mobile.runtime

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntity
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The phone's answer to the watch's "is this backup ring still due?", read from real alarms in
 * the real database of a test device, changed the way the app changes them (a real skip, a real
 * move, a real ring and dismiss). Emulator only: it makes test alarms and one of them rings.
 *
 * 2026-12-09: a ring skipped on the phone rang on a watch that had been off. The watch now asks,
 * 71 s after the ring's time in his case, which is the moment these tests ask about.
 */
@RunWith(AndroidJUnit4::class)
class WatchBackupRingCheckTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = AlarmRuntime.database(context)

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

    @Test fun hisCase_skippedOnThePhone_theWatchIsToldQuiet(): Unit = runBlocking {
        assumeEmulator()
        withTestAlarm(minutesAhead = 30) { planned ->
            assertEquals("before the skip the ring is due", WearBackupRingVerdict.Ring, verdictJustAfterItsTime(planned))
            val skipped = AlarmSkipController(context, db).skipNext(planned.alarmId)
            assertEquals(planned.scheduledAtEpochMilli, skipped?.scheduledAt?.toEpochMilli())
            AlarmRuntime.reconciler(context).reconcile()
            assertQuiet(verdictJustAfterItsTime(planned), "skipped")
            // Undo while its time is still ahead: it is due again.
            AlarmSkipController(context, db).undoNextSkip(planned.alarmId)
            AlarmRuntime.reconciler(context).reconcile()
            assertEquals("after Undo it rings again", WearBackupRingVerdict.Ring, verdictJustAfterItsTime(planned))
        }
    }

    @Test fun movedLaterOnThePhone_theWatchIsGivenTheNewTime(): Unit = runBlocking {
        assumeEmulator()
        withTestAlarm(minutesAhead = 30) { planned ->
            val moved = AlarmRuntime.upcomingAlarmController(context)
                .adjust(planned.alarmId, planned.scheduledAtEpochMilli, deltaMinutes = 30, source = ReliabilityEventSource.APP)
            assertTrue("the move was made: ${moved.message}", moved.changed)
            val verdict = verdictJustAfterItsTime(planned)
            assertTrue("expected later, got $verdict", verdict is WearBackupRingVerdict.Later)
            val later = (verdict as WearBackupRingVerdict.Later).occurrence
            assertEquals(wearBackupId(planned.alarmId, Instant.ofEpochMilli(planned.scheduledAtEpochMilli)), later.backupId)
            assertEquals(planned.scheduledAtEpochMilli + 30 * 60_000L, later.effectiveAt.toEpochMilli())
            assertTrue("a newer version than the watch's copy", later.expectedUpdatedAt.toEpochMilli() > planned.updatedAtEpochMilli)
            // At the new time it is simply due.
            assertEquals(
                WearBackupRingVerdict.Ring,
                verdictAt(planned, Instant.ofEpochMilli(planned.scheduledAtEpochMilli + 30 * 60_000L + 2_000L)),
            )
        }
    }

    @Test fun alarmSwitchedOffOrDeleted_theWatchIsToldQuiet(): Unit = runBlocking {
        assumeEmulator()
        withTestAlarm(minutesAhead = 30) { planned ->
            AlarmRuntime.repository(context).setEnabled(planned.alarmId, false)
            AlarmRuntime.reconciler(context).reconcile()
            assertQuiet(verdictJustAfterItsTime(planned), "switched off")
            AlarmRuntime.repository(context).delete(planned.alarmId)
            AlarmRuntime.reconciler(context).reconcile()
            assertQuiet(verdictJustAfterItsTime(planned), "deleted")
        }
    }

    @Test fun alarmEdited_sameTimeStillRings_aNewTimeMakesTheOldOneQuiet(): Unit = runBlocking {
        assumeEmulator()
        withTestAlarm(minutesAhead = 30) { planned ->
            val repo = AlarmRuntime.repository(context)
            val original = requireNotNull(repo.alarm(planned.alarmId))
            repo.save(original.copy(label = "Backup check test, renamed (ignore)", revision = original.revision + 1, updatedAt = Instant.now()))
            AlarmRuntime.reconciler(context).reconcile()
            assertTrue("the edit made a newer version", requireNotNull(repo.alarm(planned.alarmId)).revision > planned.alarmRevision)
            assertEquals("renamed, same time: still due", WearBackupRingVerdict.Ring, verdictJustAfterItsTime(planned))

            val renamed = requireNotNull(repo.alarm(planned.alarmId))
            val zone = ZoneId.systemDefault()
            val newTime = Instant.ofEpochMilli(planned.scheduledAtEpochMilli).plus(2, ChronoUnit.HOURS).atZone(zone)
            repo.save(renamed.copy(
                schedule = Schedule(zone, newTime.toLocalDate(), RecurrenceRule.Once(newTime.toLocalDate(), newTime.toLocalTime())),
                revision = renamed.revision + 1,
                updatedAt = Instant.now(),
            ))
            AlarmRuntime.reconciler(context).reconcile()
            val verdict = verdictJustAfterItsTime(planned)
            assertTrue("the old time no longer rings, got $verdict", verdict is WearBackupRingVerdict.Quiet)
        }
    }

    /** One real ring: due while it rings, quiet once it was dismissed on the phone. */
    @Test fun aRealRing_dueWhileItRings_quietOnceDismissedOnThePhone(): Unit = runBlocking {
        assumeEmulator()
        withTestAlarm(minutesAhead = 0) { planned ->
            waitFor("the test alarm rang by itself", seconds = 150) {
                db.occurrenceDao().getById(planned.id)?.state == OccurrenceState.RINGING.name
            }
            delay(RING_SETTLE_MILLIS)
            assertEquals("ringing on the phone: the watch rings too", WearBackupRingVerdict.Ring, verdictNow(planned))

            val ringing = requireNotNull(db.occurrenceDao().getById(planned.id))
            context.sendBroadcast(
                Intent(context, AlarmActionReceiver::class.java).apply {
                    action = AlarmActionReceiver.ACTION_DISMISS
                    putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, ringing.id)
                    putExtra(AlarmIntents.EXTRA_EXPECTED_UPDATED_AT, ringing.updatedAtEpochMilli)
                    putExtra(AlarmIntents.EXTRA_MINUTES, 0)
                    putExtra(AlarmIntents.EXTRA_ACTION_SOURCE, ReliabilityEventSource.PHONE.name)
                },
            )
            waitFor("the ring was dismissed") {
                db.occurrenceDao().getById(planned.id)?.state in setOf(OccurrenceState.COMPLETED.name, OccurrenceState.VERIFYING.name)
            }
            delay(1_000)
            assertQuiet(verdictNow(planned), "answered")
        }
    }

    private suspend fun verdictJustAfterItsTime(planned: OccurrenceEntity) =
        verdictAt(planned, Instant.ofEpochMilli(planned.scheduledAtEpochMilli).plusSeconds(71))

    private suspend fun verdictNow(planned: OccurrenceEntity) = verdictAt(planned, Instant.now())

    /** The watch asks with what its copy holds: the alarm, its version then, and the ring's time. */
    private suspend fun verdictAt(planned: OccurrenceEntity, at: Instant): WearBackupRingVerdict =
        WearBackupRingChecker(context, db, Clock.fixed(at, ZoneOffset.UTC)).answer(
            WearBackupRingQuestion(
                backupId = wearBackupId(planned.alarmId, Instant.ofEpochMilli(planned.scheduledAtEpochMilli)),
                alarmId = planned.alarmId,
                alarmRevision = planned.alarmRevision,
                scheduledAtEpochMilli = planned.scheduledAtEpochMilli,
            ),
        )

    private fun assertQuiet(verdict: WearBackupRingVerdict, reasonContains: String) {
        assertTrue("expected quiet, got $verdict", verdict is WearBackupRingVerdict.Quiet)
        val reason = (verdict as WearBackupRingVerdict.Quiet).reason
        assertTrue("reason \"$reason\" should mention \"$reasonContains\"", reason.contains(reasonContains))
    }

    /** A one-time test alarm, planned; the block gets its ring as the watch's copy would hold it. */
    private suspend fun withTestAlarm(minutesAhead: Int, block: suspend (OccurrenceEntity) -> Unit) {
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        // 0 = the next minute that is at least 20 s away, so it rings by itself during the test.
        val at = now.plus(80, ChronoUnit.SECONDS).plus(minutesAhead.toLong(), ChronoUnit.MINUTES)
            .truncatedTo(ChronoUnit.MINUTES).atZone(zone)
        val id = "$TEST_ALARM_PREFIX${UUID.randomUUID()}"
        val repo = AlarmRuntime.repository(context)
        try {
            repo.save(AlarmDefinition(id, "Backup check test (ignore)", true,
                Schedule(zone, at.toLocalDate(), RecurrenceRule.Once(at.toLocalDate(), at.toLocalTime())),
                createdAt = now, updatedAt = now))
            AlarmRuntime.reconciler(context).reconcile()
            waitFor("test alarm planned") { db.occurrenceDao().getAllActive().any { it.alarmId == id } }
            block(db.occurrenceDao().getAllActive().first { it.alarmId == id })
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
        const val TEST_ALARM_PREFIX = "backup-check-"
    }

    private fun isEmulator(): Boolean =
        android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.HARDWARE.contains("ranchu")

    private fun assumeEmulator() = assumeTrue("makes test alarms and one rings: emulator only", isEmulator())
}
