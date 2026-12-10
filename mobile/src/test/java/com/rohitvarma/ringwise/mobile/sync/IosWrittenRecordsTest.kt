package com.rohitvarma.ringwise.mobile.sync

import com.google.firebase.Timestamp
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.mobile.data.SyncMergeDecision
import com.rohitvarma.ringwise.mobile.data.SyncRecordVersion
import kotlinx.serialization.json.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.Date

/** Reads what the iPhone app writes (ios/Checks/run.sh sets the file) with this app's own sync code. */
class IosWrittenRecordsTest {
    @Test
    fun thisAppTakesEveryRecordTheIphoneWrites() {
        val file = System.getenv("RINGWISE_IOS_WRITTEN") ?: return
        val cases = Json.parseToJsonElement(File(file).readText()).jsonArray
        val now = Instant.parse("2026-11-30T22:00:00Z")
        val counts = sortedMapOf<String, Int>()
        for (element in cases) {
            val c = element.jsonObject
            val what = c["what"]!!.jsonPrimitive.content
            val raw = c["record"]!!.jsonObject
            fun ts(v: String) = Timestamp(Date.from(Instant.parse(v)))
            val fields: Map<String, Any?> = raw.entries.associate { (k, v) ->
                k to when {
                    v is JsonNull -> null
                    k == "clientUpdatedAt" -> ts(v.jsonPrimitive.content)
                    v.jsonPrimitive.isString -> v.jsonPrimitive.content
                    v.jsonPrimitive.booleanOrNull != null -> v.jsonPrimitive.boolean
                    else -> v.jsonPrimitive.long
                }
            } + ("serverUpdatedAt" to ts("2026-11-30T22:00:01Z")) // the server's own stamp
            val id = fields["recordId"] as String
            val record = FirestoreAlarmCodec.decode(id, fields)
            val old: AlarmDefinition? = c["old"]!!.takeUnless { it is JsonNull }
                ?.let { com.rohitvarma.ringwise.mobile.data.AlarmBackupCodec.decodeAlarmPayload(it.jsonPrimitive.content) }
            // The phone holds the version the iPhone edited, as it was last synced.
            val local = old?.let { SyncRecordVersion(id, it.revision, null, false, AlarmSyncPayloadCodec.encode(it).sha256, it.revision) }
            val prepared = FirstSyncPreparation.prepare(listOfNotNull(local), CloudAlarmSnapshot(listOf(record), now))
            assertTrue("$what $id rejected", prepared.rejectedCloudRecords.isEmpty())
            assertEquals("$what $id", SyncMergeDecision.APPLY_REMOTE, prepared.preview.entries.single().decision)
            if (what == "delete") assertTrue(record.deleted) else {
                val alarm = AlarmSyncPayloadCodec.decode(record)
                val rings = c["rings"]!!.jsonArray.map { it.jsonPrimitive.long }
                var cursor = now
                val mine = buildList { while (size < 8) { val n = NextOccurrenceCalculator.nextAfter(alarm.schedule, cursor) ?: break; add(n.epochSecond); cursor = n } }
                assertEquals("$what $id rings", mine, rings)
                c["label"]!!.takeUnless { it is JsonNull }?.let { assertEquals(it.jsonPrimitive.content, alarm.label) }
                c["enabled"]!!.takeUnless { it is JsonNull }?.let { assertEquals(it.jsonPrimitive.boolean, alarm.enabled) }
                assertTrue(alarm.updatedAt >= alarm.createdAt)
                if (old != null) {
                    assertEquals(old.revision + 1, alarm.revision)
                    val carried = old.copy(label = alarm.label, enabled = alarm.enabled, revision = alarm.revision, updatedAt = alarm.updatedAt,
                        schedule = if (c["sameSchedule"]!!.jsonPrimitive.boolean) old.schedule else alarm.schedule)
                    assertEquals("$what $id carried over", carried, alarm)
                    assertEquals(old.schedule.zoneId, alarm.schedule.zoneId)
                    assertEquals(old.schedule.excludedDates, alarm.schedule.excludedDates)
                }
            }
            counts.merge(what, 1, Int::plus)
        }
        println("IOSWRITTEN $counts")
        assertTrue(cases.size > 5000)
    }
}
