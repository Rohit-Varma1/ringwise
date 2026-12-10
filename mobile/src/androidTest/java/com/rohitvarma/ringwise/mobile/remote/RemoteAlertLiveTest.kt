package com.rohitvarma.ringwise.mobile.remote

import android.content.Intent
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.mobile.runtime.AlarmActionReceiver
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Opt-in real ring. Never changes account/settings or deletes an existing alarm.
 * Run only this class with -e liveRemoteAlert true -e holdSeconds 3 (or 65 for a repeat).
 * Its ring and HTTP timestamps can be compared to Mac NotificationCenter logs.
 */
@RunWith(AndroidJUnit4::class)
class RemoteAlertLiveTest {
    @Test fun ringAndStopOnlyOurTestAlarm() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("liveRemoteAlert") == "true")
        val hold = (args.getString("holdSeconds")?.toLong() ?: 3L).coerceIn(1, 70)
        val stopAction = if (args.getString("stopAction") == "snooze")
            AlarmActionReceiver.ACTION_SNOOZE else AlarmActionReceiver.ACTION_DISMISS
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = AlarmRuntime.database(context)
        val repo = AlarmRuntime.repository(context)
        assertNotNull("Must already be signed in and ring-enabled", RemoteControl.activeAccount(context))
        val before = repo.snapshot()
        val now = Instant.now()
        // Persistence stores minute precision; always schedule 30–90 seconds ahead.
        val at = now.plusSeconds(90).atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.MINUTES)
        val safeUntil = at.toInstant().plusSeconds(hold + 150)
        val next = OccurrencePlanner.next(before, now)
        assumeTrue("A real alarm is due soon; leave it alone", next == null || next.effectiveAt > safeUntil)
        assumeTrue("A real alarm is active; leave it alone", db.occurrenceDao().getAllActive().none {
            it.state == OccurrenceState.RINGING.name || it.state == OccurrenceState.QUEUED.name ||
                Instant.ofEpochMilli(it.adjustedAtEpochMilli ?: it.scheduledAtEpochMilli) <= safeUntil
        })
        val id = "remote-latency-${UUID.randomUUID()}"
        val alarm = AlarmDefinition(id, "Browser timing test (${hold}s)", true,
            Schedule(at.zone, at.toLocalDate(), RecurrenceRule.Once(at.toLocalDate(), at.toLocalTime())),
            wakeConfirmationMode = WakeConfirmationMode.NEVER, createdAt = now, updatedAt = now)
        var occurrenceId: String? = null
        fun ownIds(): List<String> = db.openHelper.readableDatabase.query(
            "SELECT id FROM occurrences WHERE alarmId = ?", arrayOf(id),
        ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }
        fun log(message: String) {
            val line = "epoch=${System.currentTimeMillis()} id=$occurrenceId alarm=$id $message"
            Log.i("RemoteAlertLive", line)
            println("RemoteAlertLive: $line")
        }
        suspend fun stopIfRinging(action: String = AlarmActionReceiver.ACTION_DISMISS) {
          for (ownId in ownIds()) {
            val current = db.occurrenceDao().getById(ownId) ?: continue
            if (current.state != OccurrenceState.RINGING.name) continue
            log("stop requested action=$action ringStart=${current.updatedAtEpochMilli}")
            context.sendBroadcast(Intent(context, AlarmActionReceiver::class.java).apply {
                this.action = action
                putExtra("occurrence_id", ownId)
                putExtra("expected_updated_at", current.updatedAtEpochMilli)
                // Use a non-preset duration so this does not alter last-used snooze.
                if (action == AlarmActionReceiver.ACTION_SNOOZE) putExtra("minutes", snoozeMinutes(context))
            })
            withTimeout(15_000) {
                while (db.occurrenceDao().getById(ownId)?.state == OccurrenceState.RINGING.name) delay(100)
            }
          }
        }
        try {
            repo.save(alarm)
            AlarmRuntime.reconciler(context).reconcile()
            occurrenceId = ownIds().single()
            val testId = requireNotNull(occurrenceId)
            log("scheduled at=${at.toInstant().toEpochMilli()} hold=$hold")
            val ring = withTimeout(120_000) {
                var current = db.occurrenceDao().getById(testId)
                while (current?.state != OccurrenceState.RINGING.name) {
                    delay(50)
                    current = db.occurrenceDao().getById(testId)
                }
                requireNotNull(current)
            }
            log("ring observed ringStart=${ring.updatedAtEpochMilli}")
            delay(hold * 1000)
            assertTrue("Ring ended before the planned test stop", db.occurrenceDao().getById(testId)?.state == OccurrenceState.RINGING.name)
            stopIfRinging(stopAction)
            log("stopped state=${db.occurrenceDao().getById(testId)?.state}")
            // Observe the production clear path; do not call reconcile directly to speed it up.
            delay(12_000)
            assertFalse("Alert clear still outstanding", context.getSharedPreferences("remote_alerts", 0)
                .getString("outstanding", "{}").orEmpty().contains(testId))
        } finally {
                // Do not delete a ringing row if stopping failed: retain its real dismiss controls.
                stopIfRinging()
                val cleanupIds = ownIds()
                repo.delete(id)
                cleanupIds.forEach { db.occurrenceDao().deleteById(it) }
                AlarmRuntime.reconciler(context).reconcile()
                // Settle only this deleted test's outstanding browser alert, if needed.
                RemoteAlerts.reconcile(context)
                db.openHelper.writableDatabase.execSQL("DELETE FROM reliability_events WHERE alarmId = ?", arrayOf(id))
                assertTrue("Test alarm still exists", repo.alarm(id) == null)
                assertTrue("Test occurrence still exists", ownIds().isEmpty())
                val after = repo.snapshot().associateBy { it.id }
                assertTrue("Existing alarm definitions changed", before.all { after[it.id] == it })
                log("cleanup complete; original alarm definitions unchanged")
        }
    }

    private fun snoozeMinutes(context: android.content.Context): Int {
        val choices = com.rohitvarma.ringwise.mobile.data.SnoozePreferences(context).load().choices
        return (1..59).first { it !in choices }
    }
}
