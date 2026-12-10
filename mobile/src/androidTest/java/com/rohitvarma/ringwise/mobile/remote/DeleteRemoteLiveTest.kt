package com.rohitvarma.ringwise.mobile.remote

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.Timestamp
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.sync.awaitResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Delete from the remote page, live on the signed-in phone through the real path: a command written
 * to Firestore as the page writes it, then the real relay's wake push. A daily test alarm and a
 * one-time one with the same name, a few minutes away (never reached: the run takes about a minute
 * and deletes both). Checks an edit since the page loaded refuses, a delete removes the alarm with
 * every repeat and drops it from the page's state, the other alarm stays, and a repeat says so.
 * Opt in with `-e live true`.
 */
@RunWith(AndroidJUnit4::class)
class DeleteRemoteLiveTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val firestore = FirebaseFirestore.getInstance()

    private fun log(message: String) {
        Log.i("DeleteLive", "epoch=${System.currentTimeMillis()} $message")
    }

    private suspend fun publishedAlarmIds(account: String): List<String> {
        val state = firestore.collection("users").document(account)
            .collection("remote").document("state").get(Source.SERVER).awaitResult()
        @Suppress("UNCHECKED_CAST")
        return (state.get("alarms") as? List<Map<String, Any?>>).orEmpty().mapNotNull { it["alarmId"] as? String }
    }

    private suspend fun waitFor(what: String, seconds: Int, condition: suspend () -> Boolean) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < seconds * 1000L) {
            if (condition()) {
                log("$what after ${System.currentTimeMillis() - start} ms")
                return
            }
            delay(500)
        }
        throw AssertionError("$what did not happen within $seconds s")
    }

    /** Writes a delete as the page does, wakes the phone through the real relay and returns its answer. */
    private suspend fun deleteFromPage(account: String, alarmId: String, revision: Long, scheduledAt: Long): Pair<String, String> {
        val id = "live_" + UUID.randomUUID().toString().replace("-", "")
        val reference = firestore.collection("users").document(account).collection("remoteCommands").document(id)
        reference.set(mapOf(
            "schemaVersion" to 1L, "action" to "delete", "alarmId" to alarmId, "occurrenceId" to "",
            "scheduledAt" to scheduledAt, "revision" to revision, "expectedUpdatedAt" to 0L,
            "expectedEffectiveAt" to scheduledAt, "minutes" to 0L, "title" to TITLE,
            "status" to "pending", "createdAt" to FieldValue.serverTimestamp(),
            // As the page sends it: the server refuses a delete reaching it over 60 s later.
            "confirmedAt" to Timestamp.now(),
        )).awaitResult()
        val token = requireNotNull(FirebaseAuth.getInstance().currentUser).getIdToken(false).awaitResult().token
        val code = withContext(Dispatchers.IO) {
            (URL("https://ringwise-remote.pages.dev/api/wake").openConnection() as HttpURLConnection).run {
                requestMethod = "POST"
                setRequestProperty("authorization", "Bearer $token")
                doOutput = true
                outputStream.close()
                responseCode.also { disconnect() }
            }
        }
        log("command $id rev $revision sent, relay answered $code")
        assertEquals("relay accepted the wake", 200, code)
        var answer: Pair<String, String>? = null
        waitFor("phone answered $id", 45) {
            val data = reference.get(Source.SERVER).awaitResult()
            val status = data.getString("status")
            if (status != null && status != "pending") answer = status to data.getString("message").orEmpty()
            answer != null
        }
        log("answer: $answer")
        return answer!!
    }

    @Test
    fun deleteFromThePageRemovesOnlyThatAlarm(): Unit = runBlocking<Unit> {
        assumeTrue("opt in with -e live true",
            InstrumentationRegistry.getArguments().getString("live") == "true")
        val account = RemoteControl.activeAccount(context)
        assertNotNull("this phone must be the signed-in ringing phone", account)
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val at = now.plus(6, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MINUTES).atZone(zone)
        val daily = "remote-delete-${UUID.randomUUID()}"
        val other = "remote-delete-other-${UUID.randomUUID()}"
        val repo = AlarmRuntime.repository(context)
        val db = AlarmRuntime.database(context)
        try {
            repo.save(AlarmDefinition(daily, TITLE, true,
                Schedule(zone, at.toLocalDate(), RecurrenceRule.Daily(at.toLocalTime())), createdAt = now, updatedAt = now))
            repo.save(AlarmDefinition(other, TITLE, true,
                Schedule(zone, at.toLocalDate(), RecurrenceRule.Once(at.toLocalDate(), at.toLocalTime())),
                createdAt = now, updatedAt = now))
            AlarmRuntime.reconciler(context).reconcile()
            log("saved: daily=${db.alarmDao().getById(daily) != null} other=${db.alarmDao().getById(other) != null}; " +
                "active for them: ${db.occurrenceDao().getAllActive().filter { it.alarmId == daily || it.alarmId == other }
                    .map { "${it.alarmId.take(20)} ${it.state} ${it.scheduledAtEpochMilli}" }}; active total ${db.occurrenceDao().getAllActive().size}")
            // The phone plans only its next few rings, so the other alarm may not be planned yet.
            waitFor("daily planned", 15) { db.occurrenceDao().getAllActive().any { it.alarmId == daily } }
            waitFor("daily on the page", 30) { daily in publishedAlarmIds(account!!) }
            val otherShown = other in publishedAlarmIds(account!!)
            log("other alarm on the page: $otherShown")
            val revision = requireNotNull(db.alarmDao().getById(daily)).let(AlarmEntityMapper::toDomain).revision
            val scheduledAt = db.occurrenceDao().getAllActive().first { it.alarmId == daily }.scheduledAtEpochMilli

            // A delete reaching the server over 60 s after its tap is refused there: never stored.
            val late = firestore.collection("users").document(account!!).collection("remoteCommands")
                .document("live_late_" + UUID.randomUUID().toString().replace("-", ""))
            val lateError = runCatching {
                late.set(mapOf(
                    "schemaVersion" to 1L, "action" to "delete", "alarmId" to daily, "occurrenceId" to "",
                    "scheduledAt" to scheduledAt, "revision" to revision, "expectedUpdatedAt" to 0L,
                    "expectedEffectiveAt" to scheduledAt, "minutes" to 0L, "title" to TITLE,
                    "status" to "pending", "createdAt" to FieldValue.serverTimestamp(),
                    "confirmedAt" to Timestamp(java.util.Date(System.currentTimeMillis() - 120_000)),
                )).awaitResult()
            }.exceptionOrNull()
            // Refused by the rules (not any other failure), and nothing stored.
            val denied = generateSequence(lateError) { it.cause }
                .filterIsInstance<com.google.firebase.firestore.FirebaseFirestoreException>()
                .any { it.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED }
            val stored = late.get(Source.SERVER).awaitResult().exists()
            log("late delete: error=${lateError?.javaClass?.simpleName} permissionDenied=$denied storedOnServer=$stored")
            assertTrue("server refuses a delete confirmed 2 min ago with PERMISSION_DENIED", denied)
            assertTrue("the late delete is not on the server", !stored)
            assertNotNull("alarm kept after the refused late delete", db.alarmDao().getById(daily))

            // The page saw an older version of the alarm: nothing is deleted.
            val stale = deleteFromPage(account, daily, revision + 1, scheduledAt)
            assertEquals("failed", stale.first)
            assertTrue(stale.second, stale.second.contains("changed on the phone"))
            assertNotNull("alarm kept after a stale delete", db.alarmDao().getById(daily))

            val done = deleteFromPage(account, daily, revision, scheduledAt)
            assertEquals(done.second, "done", done.first)
            assertEquals("Deleted “$TITLE” permanently.", done.second)
            assertNull("alarm gone", db.alarmDao().getById(daily))
            assertTrue("no rings left for it", db.occurrenceDao().getAllActive().none { it.alarmId == daily })
            waitFor("gone from the page", 30) { daily !in publishedAlarmIds(account) }
            assertNotNull("the same-named alarm stays", db.alarmDao().getById(other))
            if (otherShown) assertTrue("and stays on the page", other in publishedAlarmIds(account))

            val again = deleteFromPage(account, daily, revision, scheduledAt)
            assertEquals("failed", again.first)
            assertTrue(again.second, again.second.contains("already deleted"))
        } finally {
            repo.delete(daily)
            repo.delete(other)
            AlarmRuntime.reconciler(context).reconcile()
            log("test alarms deleted")
        }
    }

    private companion object {
        const val TITLE = "Ringwise delete test (ignore)"
    }
}
