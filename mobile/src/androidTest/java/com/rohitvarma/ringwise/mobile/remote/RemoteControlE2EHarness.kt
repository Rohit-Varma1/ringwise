package com.rohitvarma.ringwise.mobile.remote

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.VoiceAlarmDraftFactory
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * End-to-end harness for the web remote control against the Firebase Local Emulator Suite (not a
 * unit test: it only runs when asked). It plays the phone: signs in on the emulators, makes test
 * alarms (one rings during the run, one is already missed), publishes its state, then answers
 * pending commands every second, standing in for the wake push, while a browser drives the page.
 *
 * adb shell am instrument -w -e remoteE2E true -e seconds 420 -e email e2e@ringwise.test \
 *   -e password secret123 -e class com.rohitvarma.ringwise.mobile.remote.RemoteControlE2EHarness \
 *   com.rohitvarma.ringwise.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class RemoteControlE2EHarness {
    private val arguments = InstrumentationRegistry.getArguments()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun playThePhone() {
        assumeTrue(arguments.getString("remoteE2E") == "true")
        val seconds = arguments.getString("seconds")?.toLong() ?: 300L
        val email = arguments.getString("email") ?: "e2e@ringwise.test"
        val password = arguments.getString("password") ?: "secret123"
        val ringInMinutes = arguments.getString("ringInMinutes")?.toLong() ?: 2L

        FirebaseFirestore.getInstance().useEmulator("10.0.2.2", 8088)
        FirebaseAuth.getInstance().useEmulator("10.0.2.2", 9099)
        val auth = FirebaseAuth.getInstance()
        auth.signOut()
        val user = runCatching {
            Tasks.await(auth.signInWithEmailAndPassword(email, password), 30, TimeUnit.SECONDS).user
        }.getOrElse {
            Tasks.await(auth.createUserWithEmailAndPassword(email, password), 30, TimeUnit.SECONDS).user
        }!!
        log("signed in uid=${user.uid}")

        runBlocking {
            val database = AlarmRuntime.database(context)
            database.syncDao().activateAutomaticSync(user.uid)
            val repository = AlarmRuntime.repository(context)
            database.alarmDao().getAll().forEach { repository.delete(it.alarm.id) }

            val zone = ZoneId.systemDefault()
            val now = ZonedDateTime.now(zone)
            fun at(minutesFromNow: Long) = now.plusMinutes(minutesFromNow).withSecond(0).withNano(0)
            val everyDay = listOf(1, 2, 3, 4, 5, 6, 7)
            // A daily alarm 40 minutes out (skip, undo), a one-time one 2 hours out (move, normal
            // time), one that rings during the run (snooze, then dismiss) and one already missed.
            val meds = VoiceAlarmDraftFactory.create(at(40).hour, at(40).minute, "E2E Meds", everyDay)!!.toAlarmDefinition()
            val walk = VoiceAlarmDraftFactory.create(at(120).hour, at(120).minute, "E2E Walk", emptyList())!!.toAlarmDefinition()
            val ring = VoiceAlarmDraftFactory.create(at(ringInMinutes).hour, at(ringInMinutes).minute, "E2E Ring", emptyList())!!.toAlarmDefinition()
            val missed = VoiceAlarmDraftFactory.create(at(300).hour, at(300).minute, "E2E Missed", everyDay)!!.toAlarmDefinition()
            listOf(meds, walk, ring, missed).forEach { repository.save(it) }
            val missedAt = now.minusMinutes(20).withSecond(0).withNano(0).toInstant()
            val stamp = Instant.now()
            database.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(
                id = OccurrencePlanner.stableId(missed.id, missed.revision, missedAt),
                alarmId = missed.id,
                alarmRevision = missed.revision,
                scheduledAt = missedAt,
                state = OccurrenceState.MISSED_UNRESOLVED,
                createdAt = stamp,
                updatedAt = stamp,
            )))
            AlarmRuntime.reconciler(context).reconcile()
            RemoteStatePublisher(context).publish(user.uid, "e2e-start")
            log("ready: alarms published")

            val until = System.currentTimeMillis() + seconds * 1000
            while (System.currentTimeMillis() < until) {
                val handled = runCatching { RemoteControl.processPending(context, "e2e") }
                    .onFailure { Log.e(TAG, "processPending failed", it) }
                    .getOrDefault(0)
                if (handled > 0) log("handled $handled command(s)")
                Thread.sleep(1000)
            }
            database.alarmDao().getAll().forEach { repository.delete(it.alarm.id) }
            AlarmRuntime.reconciler(context).reconcile()
            log("finished")
        }
    }

    private fun log(message: String) {
        Log.i(TAG, message)
        println("$TAG: $message")
    }

    private companion object {
        const val TAG = "RemoteE2E"
    }
}
