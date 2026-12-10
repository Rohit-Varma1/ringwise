package com.rohitvarma.ringwise.mobile.remote

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.WakeConfirmationController
import com.rohitvarma.ringwise.mobile.sync.awaitResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * The "Have you done it?" check on the remote, live on the signed-in phone, without ringing: a test
 * alarm a few minutes away is marked dismissed with a check waiting, then confirmed. Checks the phone
 * publishes the check for the page, sends the "check" browser alert, and after the confirm drops
 * the check and clears the alert. Opt in with `-e live true`; the alarm is deleted at the end.
 */
@RunWith(AndroidJUnit4::class)
class WakeCheckRemoteLiveTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun log(message: String) {
        Log.i("WakeCheckLive", "epoch=${System.currentTimeMillis()} $message")
    }

    private fun outstanding(): JSONObject = JSONObject(
        context.getSharedPreferences("remote_alerts", android.content.Context.MODE_PRIVATE)
            .getString("outstanding", null) ?: "{}",
    )

    private suspend fun publishedCheckIds(account: String): List<String> {
        val state = FirebaseFirestore.getInstance().collection("users").document(account)
            .collection("remote").document("state").get(Source.SERVER).awaitResult()
        @Suppress("UNCHECKED_CAST")
        return (state.get("checks") as? List<Map<String, Any?>>).orEmpty().mapNotNull { it["occurrenceId"] as? String }
    }

    private suspend fun waitFor(what: String, seconds: Int, condition: suspend () -> Boolean): Long {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < seconds * 1000L) {
            if (condition()) {
                val took = System.currentTimeMillis() - start
                log("$what after ${took} ms")
                return took
            }
            delay(500)
        }
        throw AssertionError("$what did not happen within $seconds s")
    }

    @Test
    fun checkIsPublishedAndAlertedThenClearedOnConfirm(): Unit = runBlocking<Unit> {
        assumeTrue("opt in with -e live true",
            InstrumentationRegistry.getArguments().getString("live") == "true")
        val account = RemoteControl.activeAccount(context)
        assertNotNull("this phone must be the signed-in ringing phone", account)
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        // Near the front of the queue (the phone plans a limited number of rings); never reached: the
        // test takes under a minute and always deletes it.
        val at = now.plus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MINUTES).plus(1, ChronoUnit.MINUTES).atZone(zone)
        val id = "remote-check-${UUID.randomUUID()}"
        val repo = AlarmRuntime.repository(context)
        val db = AlarmRuntime.database(context)
        try {
            repo.save(AlarmDefinition(id, "Ringwise check test (ignore)", true,
                Schedule(zone, at.toLocalDate(), RecurrenceRule.Once(at.toLocalDate(), at.toLocalTime())),
                wakeConfirmationMode = WakeConfirmationMode.ALWAYS, createdAt = now, updatedAt = now))
            AlarmRuntime.reconciler(context).reconcile()
            waitFor("test alarm planned", 15) { db.occurrenceDao().getAllActive().any { it.alarmId == id } }
            val entity = db.occurrenceDao().getAllActive().first { it.alarmId == id }
            // As a dismiss leaves it: done, with a fresh update time.
            val dismissedAt = System.currentTimeMillis()
            assertTrue(db.occurrenceDao().updateStateAndAdjustmentIfCurrent(entity.id, entity.updatedAtEpochMilli,
                OccurrenceState.COMPLETED.name, entity.adjustedAtEpochMilli, dismissedAt) == 1)
            val occurrence = OccurrenceEntityMapper.toDomain(requireNotNull(db.occurrenceDao().getById(entity.id)))
            val alarm = db.alarmDao().getById(id)?.let(AlarmEntityMapper::toDomain)
            assertTrue("check made", WakeConfirmationController(context).afterDismiss(occurrence, alarm))
            log("check made for ${occurrence.id}")

            waitFor("check published for the page", 30) { occurrence.id in publishedCheckIds(account!!) }
            waitFor("check alert sent to browsers", 30) {
                outstanding().optJSONObject(occurrence.id)?.optString("kind") == RemoteAlerts.KIND_CHECK
            }

            assertTrue("confirmed", WakeConfirmationController(context).confirmAwake(
                occurrence.id, dismissedAt, ReliabilityEventSource.ANDROID))
            log("confirmed on the phone")
            waitFor("check gone from the page", 30) { occurrence.id !in publishedCheckIds(account!!) }
            waitFor("browser alert cleared", 30) { !outstanding().has(occurrence.id) }
        } finally {
            repo.delete(id)
            AlarmRuntime.reconciler(context).reconcile()
            log("test alarm deleted")
        }
    }
}
