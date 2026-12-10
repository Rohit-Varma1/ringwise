package com.rohitvarma.ringwise.mobile.sync

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.AlarmSkipController
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmController
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * Skips and moves between the real signed-in phone, the real cloud and the iPhone, on one test
 * alarm ("Sync test (Claude)", every day at 4:44, its rings skipped or moved, deleted at the end).
 * Opt in with `-e live true` and pick `-e step setup|check|cleanup`.
 * - setup: makes the alarm, skips its next ring, moves the one after by 30 minutes, syncs.
 * - check: syncs and logs what this phone now has for each of the alarm's next rings.
 * - cleanup: deletes the alarm and syncs.
 */
@RunWith(AndroidJUnit4::class)
class RingChangeLiveTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()

    private fun log(message: String) = Log.i("RingChangeLive", message)

    private suspend fun alarm(): AlarmDefinition? =
        AlarmRuntime.database(context).alarmDao().getById(ID)?.let(AlarmEntityMapper::toDomain)

    private suspend fun cloud(account: String): List<CloudRingChange> =
        FirebaseFirestore.getInstance().collection("users").document(account).collection("ringChanges")
            .get(Source.SERVER).awaitResult().documents
            .mapNotNull { CloudRingChange.fromMap(it.id, it.data.orEmpty()) }
            .filter { it.alarmId == ID }

    @Test
    fun step(): Unit = runBlocking {
        assumeTrue(args.getString("live") == "true")
        val account = FirebaseAuth.getInstance().currentUser?.uid
        assertNotNull("signed in", account)
        when (args.getString("step")) {
            "setup" -> {
                val now = Instant.now()
                val zone = ZoneId.systemDefault()
                AlarmRuntime.repository(context).save(
                    AlarmDefinition(ID, TITLE, true,
                        Schedule(zone, now.atZone(zone).toLocalDate(), RecurrenceRule.Daily(LocalTime.of(4, 44))),
                        createdAt = now, updatedAt = now),
                )
                AutomaticSyncRuntime.syncNow(context)
                val a = alarm()!!
                val first = NextOccurrenceCalculator.nextAfter(a.schedule, now)!!
                val second = NextOccurrenceCalculator.nextAfter(a.schedule, first)!!
                assertNotNull(AlarmSkipController(context, AlarmRuntime.database(context)).skipOccurrence(ID, first))
                val moved = UpcomingAlarmController(context, AlarmRuntime.database(context))
                    .adjust(ID, second.toEpochMilli(), 30)
                assertEquals(moved.message, true, moved.changed)
                AutomaticSyncRuntime.syncNow(context)
                val inCloud = cloud(account!!)
                inCloud.forEach { log("cloud ${it.kind} ${Instant.ofEpochMilli(it.scheduledAt)} -> ${it.effectiveAt?.let(Instant::ofEpochMilli)} v${it.version} by ${it.deviceId}") }
                assertEquals(setOf(RingChangeEntityKinds.SKIP to first.toEpochMilli(), RingChangeEntityKinds.MOVE to second.toEpochMilli()),
                    inCloud.map { it.kind to it.scheduledAt }.toSet())
                log("SETUP OK first=$first second=$second")
            }
            "check" -> {
                AutomaticSyncRuntime.syncNow(context)
                val a = alarm()!!
                val db = AlarmRuntime.database(context)
                val rows = UpcomingAlarmController(context, db).load(limit = 400).filter { it.alarm.id == ID }
                val skipped = db.occurrenceDao().getSkipped().filter { it.alarmId == ID && it.alarmRevision == a.revision }
                    .map { Instant.ofEpochMilli(it.scheduledAtEpochMilli) }
                log("CHECK revision=${a.revision} skipped=$skipped")
                rows.take(4).forEach { log("CHECK ring ${it.occurrence.scheduledAt} rings at ${it.occurrence.effectiveAt}") }
                db.ringChangeDao().forAlarm(ID).forEach { log("CHECK row ${it.kind} ${Instant.ofEpochMilli(it.scheduledAtEpochMilli)} -> ${it.effectiveAtEpochMilli?.let(Instant::ofEpochMilli)} v${it.serverVersion} pending=${it.pendingPush} applied=${it.applied} by ${it.deviceId}") }
                cloud(account!!).forEach { log("CHECK cloud ${it.kind} ${Instant.ofEpochMilli(it.scheduledAt)} -> ${it.effectiveAt?.let(Instant::ofEpochMilli)} v${it.version} by ${it.deviceId}") }
            }
            "history" -> {
                // Read only: what this phone did with one alarm today, and what the cloud holds for it.
                val id = args.getString("alarm") ?: throw AssertionError("pass -e alarm <id>")
                val db = AlarmRuntime.database(context)
                val since = Instant.now().minusSeconds(24 * 3600).toEpochMilli()
                val types = com.rohitvarma.ringwise.mobile.data.ReliabilityEventType.values().map { it.name }
                types.flatMap { db.reliabilityEventDao().recentOfType(it, since, 500) }.filter { it.alarmId == id }
                    .sortedBy { it.eventAtEpochMilli }
                    .forEach { log("HIST ${Instant.ofEpochMilli(it.eventAtEpochMilli)} ${it.type} ring ${Instant.ofEpochMilli(it.scheduledAtEpochMilli)} -> ${Instant.ofEpochMilli(it.effectiveAtEpochMilli)} ${it.source} ${it.detail}") }
                db.ringChangeDao().forAlarm(id).forEach { log("HIST row ${it.kind} ${Instant.ofEpochMilli(it.scheduledAtEpochMilli)} -> ${it.effectiveAtEpochMilli} v${it.serverVersion} pending=${it.pendingPush} by ${it.deviceId}") }
                FirebaseFirestore.getInstance().collection("users").document(account!!).collection("ringChanges")
                    .get(Source.SERVER).awaitResult().documents
                    .filter { it.id.startsWith("${id}_") }
                    .forEach { log("HIST cloud ${it.id} ${it.data}") }
            }
            "cleanup" -> {
                if (alarm() != null) AlarmRuntime.repository(context).delete(ID)
                AutomaticSyncRuntime.syncNow(context)
                log("CLEANUP OK alarm=${alarm()}")
            }
            else -> throw AssertionError("pick -e step setup|check|cleanup")
        }
    }

    private object RingChangeEntityKinds {
        const val SKIP = com.rohitvarma.ringwise.mobile.data.RingChangeEntity.SKIP
        const val MOVE = com.rohitvarma.ringwise.mobile.data.RingChangeEntity.MOVE
    }

    private companion object {
        const val ID = "claude-ring-sync-test"
        const val TITLE = "Sync test (Claude)"
    }
}
