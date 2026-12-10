package com.rohitvarma.ringwise.wear

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.wearable.DataMap
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The watch's own backup ring and the phone's say over it, run with the real schedule store, the
 * real alarm clock and the real ring, on the Wear emulator (it shows made-up rings). There is no
 * phone here: the schedule and the phone's answers are handed to the same entry points the
 * listener service calls, and "no answer" is simply nothing handed over.
 *
 * 2026-12-09: a ring skipped on the phone while the watch was off rang on the watch 71 s after
 * its time, from the copy saved before the skip, and the fresh schedule did not stop it.
 */
class BackupRingCheckTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val alarmManager get() = context.getSystemService(AlarmManager::class.java)
    private var generatedAt = 0L

    @Before fun cleanWatch() {
        WearRingingStore.initialize(context)
        WearRingingStore.clear(context, WearRingingStore.lastChangedAt() + 1)
        WearAlarmNotifications.cancelRinging(context)
        WearBackupRingCheck.forgetAll(context)
        schedule()
    }

    @After fun leaveNothingBehind() {
        WearRingingStore.clear(context, WearRingingStore.lastChangedAt() + 1)
        WearAlarmNotifications.cancelRinging(context)
        WearAlarmVibration.stop(context)
        schedule()
        WearOfflineAlarmScheduler.cancel(context)
        WearBackupRingCheck.forgetAll(context)
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private data class Ring(val name: String, val dueAt: Long, val version: Long, val scheduledAt: Long = dueAt) {
        val alarmId = "test-$name"
        val backupId = "$alarmId:$scheduledAt"
        val occurrenceId = "occ-$name-$scheduledAt"

        fun toDataMap() = DataMap().apply {
            putString(WearAlarmProtocol.KEY_BACKUP_ID, backupId)
            putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, occurrenceId)
            putString(WearAlarmProtocol.KEY_ALARM_ID, alarmId)
            putLong(WearAlarmProtocol.KEY_ALARM_REVISION, 1L)
            putLong(WearAlarmProtocol.KEY_SCHEDULED_AT, scheduledAt)
            putLong(WearAlarmProtocol.KEY_EFFECTIVE_AT, dueAt)
            putLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, version)
            putString(WearAlarmProtocol.KEY_TITLE, name)
        }
    }

    /** A schedule from the phone, as its data item arrives. With no rings it empties the watch's copy. */
    private fun schedule(vararg rings: Ring) {
        generatedAt = maxOf(System.currentTimeMillis(), generatedAt + 1)
        WearOfflineScheduleDataHandler.apply(
            context,
            DataMap().apply {
                putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
                putLong(WearAlarmProtocol.KEY_GENERATED_AT, generatedAt)
                putLong(WearAlarmProtocol.KEY_HORIZON_THROUGH, generatedAt + 7 * 24 * 3_600_000L)
                putIntegerArrayList(WearAlarmProtocol.KEY_SNOOZE_CHOICES, arrayListOf(5, 10, 15))
                putDataMapArrayList(WearAlarmProtocol.KEY_OCCURRENCES, ArrayList(rings.map(Ring::toDataMap)))
                putDataMap(WearAlarmProtocol.KEY_NEXT_ALARM, rings.minByOrNull(Ring::dueAt)?.toDataMap() ?: DataMap())
            },
        )
    }

    /** The phone's answer to a backup ring check, as its message arrives. */
    private fun phoneAnswers(ring: Ring, verdict: String, reason: String = "", askedVersion: Long = ring.version, later: Ring? = null) {
        WearBackupRingCheck.applyResult(
            context,
            DataMap().apply {
                putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
                putString(WearAlarmProtocol.KEY_REQUEST_ID, "test")
                putString(WearAlarmProtocol.KEY_BACKUP_ID, ring.backupId)
                putLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, askedVersion)
                putString(WearAlarmProtocol.KEY_VERDICT, verdict)
                putString(WearAlarmProtocol.KEY_RESULT_MESSAGE, reason)
                later?.let { putDataMap(WearAlarmProtocol.KEY_OCCURRENCE, it.toDataMap()) }
            },
        )
    }

    private fun ringing(): WearRingingState? = WearRingingStore.state.value
    private fun queued(ring: Ring) = WearOfflineScheduleStore.get(context, ring.backupId)
    private fun backupAlarmAt(): Long? = alarmManager.nextAlarmClock?.triggerTime
    private fun ringNotificationShown() =
        context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.id == 7101 }

    private fun waitFor(what: String, timeoutMillis: Long, check: () -> Boolean): Long {
        val start = SystemClock.elapsedRealtime()
        while (!check()) {
            assertTrue("Timed out after ${timeoutMillis}ms waiting for $what", SystemClock.elapsedRealtime() - start < timeoutMillis)
            SystemClock.sleep(50)
        }
        return SystemClock.elapsedRealtime() - start
    }

    /** Nothing rings for [millis]; checked all the way through, not only at the end. */
    private fun staysQuietFor(millis: Long, why: String) {
        val end = SystemClock.elapsedRealtime() + millis
        while (SystemClock.elapsedRealtime() < end) {
            assertNull("$why, but the watch rang: ${ringing()?.title}", ringing())
            assertTrue("$why, but a ring notification showed", !ringNotificationShown())
            SystemClock.sleep(100)
        }
    }

    private fun lateRing(name: String = "Send report", lateBy: Long = 70_000L) =
        System.currentTimeMillis().let { now -> Ring(name, now - lateBy, now - 6_000_000L) }
    private fun ringDueIn(millis: Long, name: String = "On time") = System.currentTimeMillis().let { now -> Ring(name, now + millis, now - 6_000_000L) }

    // --- B1, B2, B3, B9: a ring found late (the watch was off at its time) ---

    @Test fun hisCase_foundLate_thePhoneSaysSkipped_itNeverRings() {
        val ring = lateRing()
        val before = System.currentTimeMillis()
        schedule(ring)
        assertNull("a late ring must not start before the phone is asked", ringing())
        val heldUntil = backupAlarmAt()
        assertNotNull("the late ring is held on the alarm clock", heldUntil)
        assertTrue(
            "held about ${BACKUP_RING_LATE_WAIT_MILLIS}ms, was ${heldUntil!! - before}ms",
            heldUntil - before in (BACKUP_RING_LATE_WAIT_MILLIS - 200)..(BACKUP_RING_LATE_WAIT_MILLIS + 1_500),
        )
        SystemClock.sleep(1_500)
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        assertNull("the skipped ring is no longer in the watch's copy", queued(ring))
        staysQuietFor(BACKUP_RING_LATE_WAIT_MILLIS + 4_000, "the phone said it was skipped")
        assertNull("nothing is left on the alarm clock for it", backupAlarmAt())
        // Not offered again either: the same ring in the next schedule (the phone would not
        // send it, but an old one could still be on its way) stays out.
        schedule(ring)
        assertNull(queued(ring))
        staysQuietFor(2_000, "the same skipped ring came again in a schedule")
    }

    @Test fun foundLate_noAnswerFromThePhone_itRingsAfterTheWait() {
        val ring = lateRing("No answer")
        schedule(ring)
        assertNull(ringing())
        val waited = waitFor("the ring to start without an answer", 13_000) { ringing() != null }
        assertTrue("it waited for the phone first (${waited}ms)", waited >= BACKUP_RING_LATE_WAIT_MILLIS - 1_000)
        assertTrue("and not much longer than the wait (${waited}ms)", waited <= BACKUP_RING_LATE_WAIT_MILLIS + 3_000)
        assertEquals("No answer", ringing()!!.title)
        assertTrue(ringing()!!.offlineBackup)
    }

    @Test fun foundLate_thePhoneSaysRing_itRingsAtOnce() {
        val ring = lateRing("Really due")
        schedule(ring)
        SystemClock.sleep(1_000)
        assertNull(ringing())
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_RING)
        val waited = waitFor("the ring to start on the phone's answer", 3_000) { ringing() != null }
        assertTrue("well before the end of the wait (${waited}ms after the answer)", waited < 2_500)
        assertEquals("Really due", ringing()!!.title)
    }

    @Test fun foundLate_askingForTheNextBackupAgain_doesNotPushTheRingLater() {
        val ring = lateRing("Not pushed")
        schedule(ring)
        val first = backupAlarmAt()
        assertNotNull(first)
        repeat(6) {
            SystemClock.sleep(500)
            WearOfflineAlarmScheduler.reschedule(context) // as the list opening or a clock change does
            assertEquals("the first deadline stays", first, backupAlarmAt())
        }
        waitFor("the ring at its first deadline", first!! - System.currentTimeMillis() + 3_000) { ringing() != null }
    }

    // A schedule from the phone never lists a ring whose time has passed, skipped or really due,
    // so its arrival during the wait decides nothing: only the answer or the deadline does.

    @Test fun foundLate_aFreshScheduleArrivesDuringTheWait_thePhoneSaysSkipped_itNeverRings() {
        val ring = lateRing("Skipped, schedule first")
        val tonight = ringDueIn(3 * 3_600_000L, "Tonight")
        schedule(ring, tonight)
        SystemClock.sleep(1_000)
        schedule(tonight) // what the phone published after the skip
        assertNotNull("still waiting for the phone's answer", queued(ring))
        assertNull(ringing())
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        assertNull(queued(ring))
        staysQuietFor(BACKUP_RING_LATE_WAIT_MILLIS + 3_000, "the phone said it was skipped")
        assertEquals(tonight.dueAt, backupAlarmAt())
    }

    @Test fun foundLate_aFreshScheduleArrivesDuringTheWait_thePhoneSaysRing_itRings() {
        val ring = lateRing("Missed on the phone")
        val tonight = ringDueIn(3 * 3_600_000L, "Tonight")
        schedule(ring, tonight)
        SystemClock.sleep(1_000)
        schedule(tonight) // the phone's list: the ring's time has passed, so it is not in it
        assertNull(ringing())
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_RING)
        waitFor("the ring the phone says is due", 2_500) { ringing() != null }
        assertEquals("Missed on the phone", ringing()!!.title)
    }

    @Test fun foundLate_aFreshScheduleArrivesDuringTheWait_noAnswer_itRingsAtTheFirstDeadline() {
        val ring = lateRing("Schedule but no answer")
        val tonight = ringDueIn(3 * 3_600_000L, "Tonight")
        schedule(ring, tonight)
        val first = backupAlarmAt()
        SystemClock.sleep(1_000)
        schedule(tonight)
        assertEquals("the first deadline stays", first, backupAlarmAt())
        waitFor("the ring at its first deadline", first!! - System.currentTimeMillis() + 3_000) { ringing() != null }
        assertEquals("Schedule but no answer", ringing()!!.title)
    }

    @Test fun startedFiveSecondsAfterItsTime_thePhoneSaysSkipped_notEvenABuzz() {
        val ring = lateRing("Five seconds late", lateBy = 5_000L)
        schedule(ring)
        assertNull(ringing())
        val heldUntil = backupAlarmAt()!!
        assertTrue("held for the phone, not rung first", heldUntil - System.currentTimeMillis() > BACKUP_RING_LATE_WAIT_MILLIS - 1_500)
        SystemClock.sleep(1_200)
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        staysQuietFor(BACKUP_RING_LATE_WAIT_MILLIS + 3_000, "the phone said it was skipped")
    }

    @Test fun foundJustInsideTheTwoMinuteLimit_stillRingsWhenThePhoneSaysSo() {
        val ring = lateRing("119 seconds late", lateBy = 118_500L)
        schedule(ring)
        val first = backupAlarmAt()
        assertNotNull(first)
        SystemClock.sleep(2_500) // now past two minutes
        WearOfflineAlarmScheduler.reschedule(context) // as the list opening or a clock change does
        assertNotNull("found in time, so it is still waiting", queued(ring))
        assertEquals("on its first deadline", first, backupAlarmAt())
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_RING)
        waitFor("the ring the phone says is due", 2_500) { ringing() != null }
        assertEquals("119 seconds late", ringing()!!.title)
    }

    @Test fun foundJustInsideTheTwoMinuteLimit_noAnswer_stillRingsAtItsDeadline() {
        val ring = lateRing("119 seconds, no answer", lateBy = 118_500L)
        schedule(ring)
        val first = backupAlarmAt()!!
        SystemClock.sleep(2_500)
        WearOfflineAlarmScheduler.reschedule(context)
        assertEquals(first, backupAlarmAt())
        waitFor("the ring at its first deadline", first - System.currentTimeMillis() + 3_000) { ringing() != null }
        assertEquals("119 seconds, no answer", ringing()!!.title)
    }

    @Test fun moreThanTwoMinutesLate_neverRings() {
        val ring = lateRing("Too late", lateBy = 125_000L)
        schedule(ring)
        assertNull("not put on the alarm clock at all", backupAlarmAt())
        staysQuietFor(BACKUP_RING_LATE_WAIT_MILLIS + 2_000, "the ring was more than two minutes late")
    }

    // --- B4, B5, B6, B7, B8: a backup ring already buzzing ---

    private fun startOnTimeRing(ring: Ring): Long {
        val waited = waitFor("the backup ring at its time", ring.dueAt - System.currentTimeMillis() + 4_000) { ringing() != null }
        assertEquals(ring.name, ringing()!!.title)
        waitFor("the ring's notification", 4_000) { ringNotificationShown() }
        return waited
    }

    @Test fun onTime_theRingIsNotHeld_andThePhoneSayingRingKeepsIt() {
        val ring = ringDueIn(3_000)
        schedule(ring)
        assertEquals("on the alarm clock at exactly its time", ring.dueAt, backupAlarmAt())
        startOnTimeRing(ring)
        val startedLate = System.currentTimeMillis() - ring.dueAt
        assertTrue("rang at its time, not after a wait (${startedLate}ms after)", startedLate < 2_500)
        assertNotNull("the phone was asked about it", WearBackupRingCheck.readEntry(context, ring.backupId))
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_RING)
        SystemClock.sleep(1_500)
        assertEquals("still ringing", ring.name, ringing()?.title)
        assertTrue(ringNotificationShown())
        assertTrue(WearBackupRingCheck.readEntry(context, ring.backupId)!!.confirmed)
    }

    @Test fun buzzing_thePhoneSaysSkipped_itStopsAndStaysStopped() {
        val ring = ringDueIn(3_000, "Skipped while off")
        val tomorrow = Ring("Skipped while off", ring.dueAt + 24 * 3_600_000L, ring.version, scheduledAt = ring.dueAt + 24 * 3_600_000L)
        schedule(ring, tomorrow)
        startOnTimeRing(ring)
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        assertNull("the ring is over", ringing())
        waitFor("the ring's notification to go", 2_000) { !ringNotificationShown() }
        staysQuietFor(6_000, "the phone said it was skipped")
        // B16: only that one ring. Tomorrow's keeps its backup.
        assertNotNull("tomorrow's ring of the same alarm is still held", WearOfflineScheduleStore.get(context, tomorrow.backupId))
        assertEquals(tomorrow.dueAt, backupAlarmAt())
    }

    @Test fun buzzing_thePhoneSaysMovedLater_itStopsAndTheBackupMovesToTheNewTime() {
        val ring = ringDueIn(3_000, "Moved")
        schedule(ring)
        startOnTimeRing(ring)
        val moved = ring.copy(dueAt = ring.dueAt + 30 * 60_000L, version = ring.version + 1_000L)
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_LATER, "moved to a later time on the phone", later = moved)
        assertNull("quiet now", ringing())
        waitFor("the ring's notification to go", 2_000) { !ringNotificationShown() }
        assertEquals("the backup is at the phone's new time", moved.dueAt, queued(ring)?.effectiveAtEpochMilli)
        assertEquals(moved.dueAt, backupAlarmAt())
        // The schedule the phone publishes next carries the same moved ring: it must be kept.
        schedule(moved)
        assertEquals(moved.dueAt, queued(ring)?.effectiveAtEpochMilli)
        assertEquals(moved.dueAt, backupAlarmAt())
        staysQuietFor(2_000, "the ring was moved 30 minutes later")
    }

    @Test fun buzzing_anAnswerAboutAnOlderVersionOrAnotherRing_changesNothing() {
        val ring = ringDueIn(3_000, "Keeps ringing")
        schedule(ring)
        startOnTimeRing(ring)
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone", askedVersion = ring.version - 5L)
        assertEquals("Keeps ringing", ringing()?.title)
        phoneAnswers(ring.copy(name = "Other"), WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        assertEquals("Keeps ringing", ringing()?.title)
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_LATER, "moved", later = null)
        assertEquals("Keeps ringing", ringing()?.title)
        assertTrue(ringNotificationShown())
    }

    @Test fun aRingThePhoneItselfIsDriving_isNeverStoppedByAnAnswer() {
        val now = System.currentTimeMillis()
        val ring = Ring("Live from the phone", now, now - 1_000L)
        WearRingingStore.update(
            context,
            WearRingingState(
                occurrenceId = ring.occurrenceId,
                backupId = ring.backupId,
                alarmId = ring.alarmId,
                alarmRevision = 1L,
                scheduledAtEpochMilli = ring.scheduledAt,
                expectedUpdatedAtEpochMilli = ring.version,
                effectiveAtEpochMilli = ring.dueAt,
                title = ring.name,
                snoozeChoicesMinutes = listOf(5, 10, 15),
                offlineBackup = false,
                changedAtEpochMilli = maxOf(now, WearRingingStore.lastChangedAt() + 1),
            ),
        )
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        assertEquals("Live from the phone", ringing()?.title)
    }

    @Test fun buzzingWithoutAnAnswer_aScheduleArriving_asksThePhoneAgain() {
        val ring = ringDueIn(3_000, "Asked again")
        val tonight = ringDueIn(3 * 3_600_000L, "Tonight")
        schedule(ring, tonight)
        startOnTimeRing(ring)
        val asksAtStart = WearBackupRingCheck.readEntry(context, ring.backupId)!!.asks
        SystemClock.sleep(3_300)
        schedule(tonight) // the phone has come into reach: its schedule arrives
        assertEquals("still ringing: a schedule alone never stops a ring", "Asked again", ringing()?.title)
        assertEquals("asked once more", asksAtStart + 1, WearBackupRingCheck.readEntry(context, ring.backupId)!!.asks)
        phoneAnswers(ring, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        assertNull(ringing())
    }

    // --- B13: two alarms due together, one skipped on the phone ---

    @Test fun twoFoundLateTogether_onlyTheSkippedOneStaysQuiet() {
        val now = System.currentTimeMillis()
        val skipped = Ring("A skipped", now - 70_000L, now - 6_000_000L)
        val due = Ring("B due", now - 70_000L, now - 6_000_000L)
        val tonight = ringDueIn(3 * 3_600_000L, "Tonight")
        schedule(skipped, due, tonight)
        assertNotNull("both were asked about at once", WearBackupRingCheck.readEntry(context, skipped.backupId))
        assertNotNull("both were asked about at once", WearBackupRingCheck.readEntry(context, due.backupId))
        SystemClock.sleep(800)
        // The phone's schedule arrives before its answers; neither past ring is in it.
        schedule(tonight)
        assertNotNull("the skipped one still waits for its answer", queued(skipped))
        assertNotNull("the one that is due is not lost with it", queued(due))
        phoneAnswers(skipped, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        assertNotNull("still there after the other's answer", queued(due))
        phoneAnswers(due, WearAlarmProtocol.VERDICT_RING)
        waitFor("the alarm that is due to ring", 2_500) { ringing() != null }
        assertEquals("B due", ringing()!!.title)
        assertEquals("the skipped one is not rung alongside", emptyList<String>(), ringing()!!.sameTimeOtherTitles)
        assertNull(queued(skipped))
    }

    @Test fun twoFoundLateTogether_aScheduleArrives_noAnswers_bothRingAtTheFirstDeadline() {
        val now = System.currentTimeMillis()
        val first = Ring("First", now - 70_000L, now - 6_000_000L)
        val second = Ring("Second", now - 70_000L, now - 6_000_000L)
        val tonight = ringDueIn(3 * 3_600_000L, "Tonight")
        schedule(first, second, tonight)
        val deadline = backupAlarmAt()!!
        SystemClock.sleep(800)
        schedule(tonight)
        assertEquals(deadline, backupAlarmAt())
        waitFor("the ring at the first deadline", deadline - System.currentTimeMillis() + 3_000) { ringing() != null }
        val rung = listOf(ringing()!!.title) + ringing()!!.sameTimeOtherTitles
        assertEquals("one ring carrying both alarms", setOf("First", "Second"), rung.toSet())
    }

    @Test fun twoFoundLateTogether_ringAnsweredBeforeSkipped_theRingScreenDropsToOneAlarm() {
        // The real ring screen, open before the ring so the test can read it.
        InstrumentationRegistry.getInstrumentation().startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val now = System.currentTimeMillis()
        val skipped = Ring("A skipped", now - 70_000L, now - 6_000_000L)
        val due = Ring("B due", now - 70_000L, now - 6_000_000L)
        schedule(skipped, due)
        SystemClock.sleep(800)
        phoneAnswers(due, WearAlarmProtocol.VERDICT_RING)
        waitFor("the alarm that is due to ring", 2_500) { ringing() != null }
        assertEquals("B due", ringing()!!.title)
        // Until the phone has answered for the other one, it may be due too.
        assertEquals(listOf("A skipped"), ringing()!!.sameTimeOtherTitles)
        compose.onNodeWithText("2 due now", substring = true).assertIsDisplayed()

        phoneAnswers(skipped, WearAlarmProtocol.VERDICT_QUIET, "skipped on the phone")
        assertEquals("still ringing the one that is due", "B due", ringing()?.title)
        assertEquals(emptyList<String>(), ringing()!!.sameTimeOtherTitles)
        assertEquals(1, ringing()!!.sameTimeTotal)
        compose.waitForIdle()
        compose.onNodeWithText("B due").assertIsDisplayed()
        compose.onNodeWithText("due now", substring = true).assertDoesNotExist()
        compose.onNodeWithText("A skipped", substring = true).assertDoesNotExist()
        assertTrue(ringNotificationShown())
    }
}
