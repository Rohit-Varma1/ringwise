package com.rohitvarma.ringwise.mobile.sync

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.core.RotationPlan
import com.rohitvarma.ringwise.core.RotationStep
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.RingChangeEntity
import com.rohitvarma.ringwise.mobile.runtime.AlarmReceiver
import com.rohitvarma.ringwise.mobile.runtime.AlarmReconciler
import com.rohitvarma.ringwise.mobile.runtime.AlarmSkipController
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmController
import com.rohitvarma.ringwise.mobile.runtime.chooseNextOccurrence
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Skips and moves shared between two phones ("pixel" and "oppo"), each with its own in-memory
 * database, through one fake cloud that keeps Firestore's version rule. The Pixel's changes are
 * made through the app's own controllers, so these also check that every path records them.
 */
@RunWith(AndroidJUnit4::class)
class RingChangeSyncTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val zone = ZoneId.systemDefault()

    /** Every write that reached either fake cloud, in order. */
    private val writes = mutableListOf<String>()
    private val cloud = FakeCloud(writes)
    private val pixel = Room.inMemoryDatabaseBuilder(context, AlarmDatabase::class.java).build()
    private val oppo = Room.inMemoryDatabaseBuilder(context, AlarmDatabase::class.java).build()

    @After
    fun close() {
        pixel.close()
        oppo.close()
    }

    // An alarm three hours from now, every day: its ring tomorrow is never prepared yet.
    private val start: Instant = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MINUTES)

    private fun daily(id: String, revision: Long = 1, rotation: Boolean = false) = AlarmDefinition(
        id = id,
        label = "Test $id",
        enabled = true,
        schedule = Schedule(zone, start.atZone(zone).toLocalDate(),
            RecurrenceRule.Daily(LocalTime.from(start.atZone(zone)))),
        rotationPlan = if (rotation) RotationPlan(listOf(RotationStep("a", "A"), RotationStep("b", "B")),
            RotationAdvanceMode.EACH_OCCURRENCE) else null,
        revision = revision,
        createdAt = Instant.now(),
        updatedAt = Instant.now(),
    )

    private suspend fun put(db: AlarmDatabase, alarm: AlarmDefinition) {
        val (entity, steps) = AlarmEntityMapper.toEntities(alarm)
        db.alarmDao().replace(entity, steps)
    }

    private fun tomorrow(alarm: AlarmDefinition): Instant =
        NextOccurrenceCalculator.nextAfter(alarm.schedule, start)!!

    private fun sync(db: AlarmDatabase, device: String, clock: Clock = Clock.systemUTC()) = runBlocking {
        RingChangeSync(db, cloud, "account", device, clock, reconcile = {}).run()
    }

    /** What this phone's list shows for [alarmId]'s ring at [at]: skipped, a time, or nothing. */
    private suspend fun shown(db: AlarmDatabase, alarmId: String, at: Instant): String {
        val skipped = db.occurrenceDao().getSkipped().any { it.alarmId == alarmId && it.scheduledAtEpochMilli == at.toEpochMilli() &&
            it.alarmRevision == db.alarmDao().getById(alarmId)!!.alarm.revision }
        if (skipped) return "skipped"
        val row = UpcomingAlarmController(context, db).load(limit = 10)
            .firstOrNull { it.alarm.id == alarmId && it.occurrence.scheduledAt == at }
            ?: return "missing"
        return if (row.occurrence.effectiveAt == at) "normal" else "+${(row.occurrence.effectiveAt.epochSecond - at.epochSecond) / 60}"
    }

    @Test
    fun aSkipOnThePixelReachesTheOtherPhone() = runBlocking {
        val alarm = daily("a")
        put(pixel, alarm); put(oppo, alarm)
        sync(pixel, "pixel"); sync(oppo, "oppo")
        assertNotNull(AlarmSkipController(context, pixel).skipOccurrence("a", tomorrow(alarm), reconcile = false))
        assertEquals(1, sync(pixel, "pixel").sent)
        assertEquals("normal", shown(oppo, "a", tomorrow(alarm)))
        val result = sync(oppo, "oppo")
        assertEquals(1, result.applied)
        assertEquals("skipped", shown(oppo, "a", tomorrow(alarm)))
        // Nothing goes back and forth after that.
        assertEquals(RingChangeSync.Result(0, 0, 0, 0), sync(oppo, "oppo"))
        assertEquals(RingChangeSync.Result(0, 0, 0, 0), sync(pixel, "pixel"))
    }

    @Test
    fun aMoveArrivesAsTheExactTimeAndUndoOfAMovedSkipKeepsIt() = runBlocking {
        val alarm = daily("b")
        put(pixel, alarm); put(oppo, alarm)
        val at = tomorrow(alarm)
        // The Oppo had its own small move; the Pixel's 90 minutes must win as 9:30, not 90 more.
        UpcomingAlarmController(context, oppo).adjust("b", at.toEpochMilli(), 20, reconcile = false)
        sync(oppo, "oppo")
        UpcomingAlarmController(context, pixel).adjust("b", at.toEpochMilli(), 90, reconcile = false)
        sync(pixel, "pixel")
        sync(oppo, "oppo")
        assertEquals("+90", shown(oppo, "b", at))
        // Skip the moved ring, then undo: the moved time comes back on both.
        AlarmSkipController(context, pixel).skipOccurrence("b", at, reconcile = false)
        sync(pixel, "pixel"); sync(oppo, "oppo")
        assertEquals("skipped", shown(oppo, "b", at))
        val revision = pixel.alarmDao().getById("b")!!.alarm.revision
        assertNotNull(AlarmSkipController(context, pixel).undoSkipOccurrence("b", at, revision, reconcile = false))
        sync(pixel, "pixel"); sync(oppo, "oppo")
        assertEquals("+90", shown(pixel, "b", at))
        assertEquals("+90", shown(oppo, "b", at))
        // Normal time.
        UpcomingAlarmController(context, pixel).restore("b", at.toEpochMilli())
        sync(pixel, "pixel"); sync(oppo, "oppo")
        assertEquals("normal", shown(oppo, "b", at))
    }

    @Test
    fun aChangeWaitsForItsAlarmAndForTheEditItWasMadeOn() = runBlocking {
        val alarm = daily("c")
        put(pixel, alarm.copy(revision = 2))
        AlarmSkipController(context, pixel).skipOccurrence("c", tomorrow(alarm), reconcile = false)
        sync(pixel, "pixel")
        // No alarm on the Oppo yet: waits, and keeps waiting.
        assertEquals(1, sync(oppo, "oppo").waiting)
        assertEquals(1, sync(oppo, "oppo").waiting)
        // The older revision: still waits (that edit may have moved the ring).
        put(oppo, alarm.copy(revision = 1))
        assertEquals(1, sync(oppo, "oppo").waiting)
        put(oppo, alarm.copy(revision = 2))
        val result = sync(oppo, "oppo")
        assertEquals(1, result.applied)
        assertEquals(0, result.waiting)
        assertEquals("skipped", shown(oppo, "c", tomorrow(alarm)))
    }

    @Test
    fun whenBothPhonesChangeTheSameRingTheLaterTapWins() = runBlocking {
        val alarm = daily("d")
        put(pixel, alarm); put(oppo, alarm)
        val at = tomorrow(alarm)
        // Both offline: the Pixel skips first, the Oppo moves a minute later.
        AlarmSkipController(context, pixel).skipOccurrence("d", at, reconcile = false)
        Thread.sleep(5)
        UpcomingAlarmController(context, oppo).adjust("d", at.toEpochMilli(), 30, reconcile = false)
        // The Pixel reaches the cloud first; the Oppo's later tap still wins.
        sync(pixel, "pixel")
        sync(oppo, "oppo")
        // The winning tap goes out in the same sync, on top of the Pixel's version.
        assertEquals(RingChangeEntity.MOVE, cloud.records.getValue(RingChangeEntity.keyOf("d", at.toEpochMilli())).kind)
        sync(oppo, "oppo")
        sync(pixel, "pixel")
        assertEquals("+30", shown(oppo, "d", at))
        assertEquals("+30", shown(pixel, "d", at))
        assertEquals(RingChangeEntity.MOVE, cloud.records.getValue(RingChangeEntity.keyOf("d", at.toEpochMilli())).kind)
    }

    @Test
    fun anEarlierTapThatSyncsLateDoesNotUndoANewerOne() = runBlocking {
        val alarm = daily("e")
        put(pixel, alarm); put(oppo, alarm)
        val at = tomorrow(alarm)
        UpcomingAlarmController(context, oppo).adjust("e", at.toEpochMilli(), 30, reconcile = false)
        Thread.sleep(5)
        AlarmSkipController(context, pixel).skipOccurrence("e", at, reconcile = false)
        sync(pixel, "pixel")
        sync(oppo, "oppo")
        sync(pixel, "pixel")
        assertEquals("skipped", shown(oppo, "e", at))
        assertEquals("skipped", shown(pixel, "e", at))
    }

    @Test
    fun skipsAndMovesFromBeforeTheUpdateAreShared() = runBlocking {
        val alarm = daily("f")
        val other = daily("g")
        put(pixel, alarm); put(oppo, alarm); put(pixel, other); put(oppo, other)
        val at = tomorrow(alarm)
        // Made by the old app: no ring_changes rows.
        val now = Instant.now()
        pixel.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(
            id = OccurrencePlanner.stableId("f", 1, at), alarmId = "f", alarmRevision = 1, scheduledAt = at,
            state = OccurrenceState.SKIPPED, createdAt = now, updatedAt = now)))
        pixel.occurrenceAdjustmentDao().upsert(com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity(
            id = "adj", alarmId = "g", alarmRevision = 1,
            scheduleFingerprint = com.rohitvarma.ringwise.mobile.runtime.scheduleFingerprint(other),
            scheduledAtEpochMilli = at.toEpochMilli(), adjustedAtEpochMilli = at.plusSeconds(600).toEpochMilli(),
            updatedAtEpochMilli = now.toEpochMilli()))
        assertEquals(2, sync(pixel, "pixel").sent)
        sync(oppo, "oppo")
        assertEquals("skipped", shown(oppo, "f", at))
        assertEquals("+10", shown(oppo, "g", at))
        // Seeding happens once per account.
        assertEquals(0, sync(pixel, "pixel").sent)
    }

    @Test
    fun aStaleSkipFromBeforeTheUpdateLosesToANewerChange() = runBlocking {
        val alarm = daily("h")
        put(pixel, alarm); put(oppo, alarm)
        val at = tomorrow(alarm)
        val old = Instant.now().minusSeconds(3600)
        // The Oppo's old app skipped this an hour ago; the Pixel moved it just now.
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(
            id = OccurrencePlanner.stableId("h", 1, at), alarmId = "h", alarmRevision = 1, scheduledAt = at,
            state = OccurrenceState.SKIPPED, createdAt = old, updatedAt = old)))
        UpcomingAlarmController(context, pixel).adjust("h", at.toEpochMilli(), 15, reconcile = false)
        sync(pixel, "pixel")
        sync(oppo, "oppo")
        assertEquals("+15", shown(oppo, "h", at))
    }

    @Test
    fun passedChangesAreForgottenEverywhere() = runBlocking {
        val alarm = daily("i")
        put(pixel, alarm); put(oppo, alarm)
        AlarmSkipController(context, pixel).skipOccurrence("i", tomorrow(alarm), reconcile = false)
        sync(pixel, "pixel"); sync(oppo, "oppo")
        assertEquals(1, cloud.records.size)
        val later = Clock.offset(Clock.systemUTC(), java.time.Duration.ofDays(4))
        sync(pixel, "pixel", later)
        assertEquals(0, cloud.records.size)
        assertEquals(0, pixel.ringChangeDao().count())
        sync(oppo, "oppo", later)
        assertEquals(0, oppo.ringChangeDao().count())
    }

    @Test
    fun aSkipOfARotatingAlarmDoesNotAdvanceTheOtherPhonesRotationAgain() = runBlocking {
        val alarm = daily("r", rotation = true)
        put(pixel, alarm); put(oppo, alarm)
        // A rotating alarm can only skip its next ring.
        assertNotNull(AlarmSkipController(context, pixel).skipOccurrence("r", start, reconcile = false))
        val advanced = AlarmEntityMapper.toDomain(pixel.alarmDao().getById("r")!!)
        sync(pixel, "pixel")
        // The Pixel's skip advanced its rotation (a new revision): the Oppo waits for that alarm.
        assertEquals(1, sync(oppo, "oppo").waiting)
        put(oppo, advanced)
        assertEquals(1, sync(oppo, "oppo").applied)
        val after = AlarmEntityMapper.toDomain(oppo.alarmDao().getById("r")!!)
        assertEquals(advanced.rotationPosition, after.rotationPosition)
        assertEquals(advanced.revision, after.revision)
        assertEquals("skipped", shown(oppo, "r", start))
        assertTrue(advanced.revision > alarm.revision)
    }

    @Test
    fun aSnoozeStaysThisPhonesOwn() = runBlocking {
        val alarm = daily("s")
        put(pixel, alarm); put(oppo, alarm)
        val now = Instant.now()
        val at = start
        // Snoozed on the Oppo; the Pixel restores the (unmoved) normal time: the snooze stays.
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(
            id = OccurrencePlanner.stableId("s", 1, at), alarmId = "s", alarmRevision = 1, scheduledAt = at,
            adjustedAt = at.plusSeconds(600), state = OccurrenceState.SNOOZED, createdAt = now, updatedAt = now)))
        sync(oppo, "oppo")
        assertTrue(cloud.records.isEmpty())
        UpcomingAlarmController(context, pixel).adjust("s", at.toEpochMilli(), 30, reconcile = false)
        UpcomingAlarmController(context, pixel).restore("s", at.toEpochMilli())
        sync(pixel, "pixel"); sync(oppo, "oppo")
        val row = oppo.occurrenceDao().getById(OccurrencePlanner.stableId("s", 1, at))!!
        assertEquals(OccurrenceState.SNOOZED.name, row.state)
        assertEquals(at.plusSeconds(600).toEpochMilli(), row.adjustedAtEpochMilli)
    }

    @Test
    fun aRingThatLeftTheScheduleIsSettledNotApplied() = runBlocking {
        val alarm = daily("t")
        put(pixel, alarm)
        AlarmSkipController(context, pixel).skipOccurrence("t", tomorrow(alarm), reconcile = false)
        sync(pixel, "pixel")
        // On the Oppo the alarm (same revision, an older app's edit) rings at another time.
        put(oppo, alarm.copy(schedule = alarm.schedule.copy(rule = RecurrenceRule.Daily(LocalTime.of(4, 44)))))
        val result = sync(oppo, "oppo")
        assertEquals(0, result.applied)
        assertEquals(0, result.waiting)
        assertTrue(oppo.occurrenceDao().getSkipped().isEmpty())
    }

    @Test
    fun anEditThatRemovesTheRingCancelsItsSkipEverywhere() = runBlocking {
        val alarm = daily("u")
        put(pixel, alarm); put(oppo, alarm)
        val at = tomorrow(alarm)
        AlarmSkipController(context, pixel).skipOccurrence("u", at, reconcile = false)
        sync(pixel, "pixel"); sync(oppo, "oppo")
        assertEquals("skipped", shown(oppo, "u", at))
        // A new time on the Pixel: its own reconcile retires the skip and tells the others.
        put(pixel, alarm.copy(revision = 2, schedule = alarm.schedule.copy(rule = RecurrenceRule.Daily(LocalTime.of(4, 44)))))
        com.rohitvarma.ringwise.mobile.runtime.AlarmReconciler(context, pixel).reconcile()
        assertEquals(RingChangeEntity.NORMAL, pixel.ringChangeDao().get(RingChangeEntity.keyOf("u", at.toEpochMilli()))!!.kind)
        sync(pixel, "pixel")
        assertEquals(RingChangeEntity.NORMAL, cloud.records.getValue(RingChangeEntity.keyOf("u", at.toEpochMilli())).kind)
        // The Oppo, offline meanwhile, waits for that edit before cancelling.
        sync(oppo, "oppo")
        assertEquals("skipped", shown(oppo, "u", at))
        // The Pixel changes the time back; the Oppo gets only that version: the skip stays cancelled.
        put(oppo, alarm.copy(revision = 3))
        sync(oppo, "oppo")
        assertEquals("normal", shown(oppo, "u", at))
        com.rohitvarma.ringwise.mobile.runtime.AlarmReconciler(context, oppo).reconcile()
        assertEquals("normal", shown(oppo, "u", at))
    }

    private fun fromPixel(alarmId: String, at: Instant, kind: String, moved: Instant? = null, revision: Long = 1) {
        val key = RingChangeEntity.keyOf(alarmId, at.toEpochMilli())
        cloud.records[key] = CloudRingChange(alarmId, at.toEpochMilli(), kind, moved?.toEpochMilli(), revision,
            (cloud.records[key]?.version ?: 0) + 1, "pixel", System.currentTimeMillis())
    }

    /** Everything this phone stores for [alarmId]'s ring at [at]: its rows (any state) and its move. */
    private suspend fun stored(db: AlarmDatabase, alarmId: String, at: Instant): Pair<List<OccurrenceEntity>, OccurrenceAdjustmentEntity?> =
        (db.occurrenceDao().getAllActive() + db.occurrenceDao().getSkipped())
            .filter { it.alarmId == alarmId && it.scheduledAtEpochMilli == at.toEpochMilli() }
            .sortedBy { it.id } to db.occurrenceAdjustmentDao().get(alarmId, at.toEpochMilli())

    @Test
    fun aLateEarlierMoveKeepsThisPhonesOwnRing() = runBlocking {
        // The Pixel moved the 3-hours-away ring to a minute ago; the Oppo hears late. Only the Pixel
        // knows whether it rang there (it may be a phone that doesn't ring): the Oppo keeps its ring.
        val alarm = daily("v")
        put(oppo, alarm)
        val before = stored(oppo, "v", start)
        fromPixel("v", start, RingChangeEntity.MOVE, Instant.now().minusSeconds(60))
        val result = sync(oppo, "oppo")
        assertEquals(0, result.applied)
        assertEquals(0, result.waiting) // settled, not retried
        assertEquals("normal", shown(oppo, "v", start))
        assertEquals(before, stored(oppo, "v", start))
        assertNull(oppo.syncDao().ringChangesReconcileToken())
    }

    @Test
    fun aLateNormalTimeKeepsThisPhonesLaterMovedRing() = runBlocking {
        // A ring ten minutes ago, moved here to an hour from now; the Pixel restored it to the normal
        // time, which has passed: the Oppo still rings an hour from now (else nobody might ring).
        val past = Instant.now().minusSeconds(600).truncatedTo(ChronoUnit.MINUTES)
        val alarm = AlarmDefinition("w", "Test w", true,
            Schedule(zone, past.atZone(zone).toLocalDate(), RecurrenceRule.Daily(LocalTime.from(past.atZone(zone)))),
            createdAt = Instant.now(), updatedAt = Instant.now())
        put(oppo, alarm)
        assertTrue(UpcomingAlarmController(context, oppo).adjust("w", past.toEpochMilli(), 70, reconcile = false).changed)
        sync(oppo, "oppo")
        val before = stored(oppo, "w", past)
        val movedTo = past.plusSeconds(70 * 60).toEpochMilli()
        assertEquals(movedTo, before.second?.adjustedAtEpochMilli ?: before.first.single().adjustedAtEpochMilli)
        fromPixel("w", past, RingChangeEntity.NORMAL)
        assertEquals(0, sync(oppo, "oppo").applied)
        assertTrue(oppo.occurrenceDao().getSkipped().none { it.alarmId == "w" && it.scheduledAtEpochMilli == past.toEpochMilli() })
        assertEquals(before, stored(oppo, "w", past))
    }

    @Test
    fun aMoveToAnEarlierTimeReadAfterItKeepsThisPhonesRingArmed() = runBlocking {
        // 9:00 here (start). A phone that doesn't ring moved it to 8:50 at 8:48; this phone reads
        // it at 8:52. Turning the 9:00 ring off here would leave nobody ringing.
        val alarm = daily("y")
        put(oppo, alarm)
        AlarmReconciler(context, oppo).reconcile()
        val row = oppo.occurrenceDao().getAllActive()
            .single { it.alarmId == "y" && it.scheduledAtEpochMilli == start.toEpochMilli() }
        assertEquals(OccurrenceState.SCHEDULED.name, row.state)
        assertNull(row.adjustedAtEpochMilli)
        fromPixel("y", start, RingChangeEntity.MOVE, start.minusSeconds(10 * 60))
        val at852 = Clock.fixed(start.minusSeconds(8 * 60), zone)
        val result = sync(oppo, "oppo", at852)
        assertEquals(0, result.applied)
        assertEquals(0, result.waiting)
        // Untouched: SCHEDULED at 9:00, same timestamp, so the timer Android holds for it still rings.
        assertEquals(row, oppo.occurrenceDao().getById(row.id))
        assertNull(oppo.occurrenceAdjustmentDao().get("y", start.toEpochMilli()))
        assertNull(oppo.syncDao().ringChangesReconcileToken())
        // And it is the ring this phone arms next, at 9:00.
        val armed = chooseNextOccurrence(active(oppo), planned = null)!!
        assertEquals(row.id, armed.id)
        assertEquals(start, armed.effectiveAt)
    }

    @Test
    fun aLateSkipStillStopsAnOverdueRingThatHasNotFired() = runBlocking {
        // A ring a minute ago that hasn't fired here (Doze): a skip arriving now still stops it.
        val at = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MINUTES)
        put(oppo, AlarmDefinition("z", "Test z", true,
            Schedule(zone, at.atZone(zone).toLocalDate(), RecurrenceRule.Daily(LocalTime.from(at.atZone(zone)))),
            createdAt = Instant.now(), updatedAt = Instant.now()))
        val now = Instant.now()
        val id = OccurrencePlanner.stableId("z", 1, at)
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(id = id, alarmId = "z",
            alarmRevision = 1, scheduledAt = at, state = OccurrenceState.SCHEDULED, createdAt = now, updatedAt = now)))
        fromPixel("z", at, RingChangeEntity.SKIP)
        assertEquals(1, sync(oppo, "oppo").applied)
        assertEquals(OccurrenceState.SKIPPED.name, oppo.occurrenceDao().getById(id)!!.state)
    }

    @Test
    fun anotherPhonesSkipOrMoveNeverTouchesASnooze() = runBlocking {
        val alarm = daily("x")
        put(oppo, alarm)
        val now = Instant.now()
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(
            id = OccurrencePlanner.stableId("x", 1, start), alarmId = "x", alarmRevision = 1, scheduledAt = start,
            adjustedAt = start.plusSeconds(600), state = OccurrenceState.SNOOZED, createdAt = now, updatedAt = now)))
        fromPixel("x", start, RingChangeEntity.SKIP)
        sync(oppo, "oppo")
        fromPixel("x", start, RingChangeEntity.MOVE, start.plusSeconds(1800))
        sync(oppo, "oppo")
        val row = oppo.occurrenceDao().getById(OccurrencePlanner.stableId("x", 1, start))!!
        assertEquals(OccurrenceState.SNOOZED.name, row.state)
        assertEquals(start.plusSeconds(600).toEpochMilli(), row.adjustedAtEpochMilli)
    }

    @Test
    fun aMalformedCloudRecordIsIgnored() {
        assertNull(CloudRingChange.fromMap("x_1", mapOf("alarmId" to "x", "scheduledAt" to 1L, "kind" to "snooze",
            "alarmRevision" to 1L, "version" to 1L, "deviceId" to "d", "changedAt" to 1L)))
        assertNull(CloudRingChange.fromMap("x_2", mapOf("alarmId" to "x", "scheduledAt" to 1L, "kind" to "skip",
            "alarmRevision" to 1L, "version" to 1L, "deviceId" to "d", "changedAt" to 1L)))
        assertNull(CloudRingChange.fromMap("x_1", mapOf("alarmId" to "x", "scheduledAt" to 1L, "kind" to "move",
            "effectiveAt" to null, "alarmRevision" to 1L, "version" to 1L, "deviceId" to "d", "changedAt" to 1L)))
        val ok = CloudRingChange.fromMap("x_1", mapOf("alarmId" to "x", "scheduledAt" to 1L, "kind" to "move",
            "effectiveAt" to 5L, "alarmRevision" to 1L, "version" to 1L, "deviceId" to "d", "changedAt" to 1L))
        assertNotNull(ok)
        assertFalse(ok!!.kind == "move") // stored upper-case, like the phone's own rows
    }

    @Test
    fun aMoveAppliedButNotReArmedIsReArmedFirstOnTheNextRun() = runBlocking {
        val alarm = daily("m")
        put(oppo, alarm)
        fromPixel("m", start, RingChangeEntity.MOVE, start.plusSeconds(1800))
        // The move is written here, then the app dies before Android's alarm is re-armed.
        val died = runCatching {
            RingChangeSync(oppo, cloud, "account", "oppo", Clock.systemUTC(),
                reconcile = { throw IllegalStateException("app stopped") }).run()
        }
        assertTrue(died.isFailure)
        assertEquals("+30", shown(oppo, alarm.id, start))
        assertNotNull(oppo.syncDao().ringChangesReconcileToken())
        // Nothing is left to apply, but the next run re-arms first, before it reads the cloud.
        val events = mutableListOf<String>()
        cloud.onRead = { events += "read" }
        val result = RingChangeSync(oppo, cloud, "account", "oppo", Clock.systemUTC(),
            reconcile = { events += "reconcile" }).run()
        assertEquals(0, result.applied)
        assertEquals(listOf("reconcile", "read"), events)
        assertNull(oppo.syncDao().ringChangesReconcileToken())
        // Once: the run after that has nothing to re-arm.
        events.clear()
        RingChangeSync(oppo, cloud, "account", "oppo", Clock.systemUTC(), reconcile = { events += "reconcile" }).run()
        assertEquals(listOf("read"), events)
    }

    @Test
    fun aPendingReArmNeedsNoNetworkAndAFailedOneIsTriedAgain() = runBlocking {
        // What AutomaticSyncRuntime runs before any network call.
        val alarm = daily("n")
        put(oppo, alarm)
        fromPixel("n", tomorrow(alarm), RingChangeEntity.SKIP)
        runCatching {
            RingChangeSync(oppo, cloud, "account", "oppo", Clock.systemUTC(),
                reconcile = { throw IllegalStateException("app stopped") }).run()
        }
        assertNotNull(oppo.syncDao().ringChangesReconcileToken())
        // A re-arm that fails is swallowed and the flag stays for the next try.
        assertFalse(RingChangeSync.reconcileIfPending(oppo) { throw IllegalStateException("failed") })
        assertNotNull(oppo.syncDao().ringChangesReconcileToken())
        var calls = 0
        assertTrue(RingChangeSync.reconcileIfPending(oppo) { calls++ })
        assertEquals(1, calls)
        assertNull(oppo.syncDao().ringChangesReconcileToken())
        assertFalse(RingChangeSync.reconcileIfPending(oppo) { calls++ })
        assertEquals(1, calls)
    }

    @Test
    fun aSkipThatArrivesAfterTheTimeStopsAQueuedSameTimeRing() = runBlocking {
        // Two alarms at the same time a minute ago: the first is ringing, the second waits its turn.
        val at = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MINUTES)
        fun sameTime(id: String) = AlarmDefinition(id, "Test $id", true,
            Schedule(zone, at.atZone(zone).toLocalDate(), RecurrenceRule.Daily(LocalTime.from(at.atZone(zone)))),
            createdAt = Instant.now(), updatedAt = Instant.now())
        put(oppo, sameTime("q1")); put(oppo, sameTime("q2"))
        val now = Instant.now()
        val firstId = OccurrencePlanner.stableId("q1", 1, at)
        val secondId = OccurrencePlanner.stableId("q2", 1, at)
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(id = firstId, alarmId = "q1",
            alarmRevision = 1, scheduledAt = at, state = OccurrenceState.RINGING, createdAt = now, updatedAt = now)))
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(id = secondId, alarmId = "q2",
            alarmRevision = 1, scheduledAt = at, state = OccurrenceState.QUEUED, createdAt = now, updatedAt = now)))
        // The Pixel skipped the second; it reaches here after its time.
        fromPixel("q2", at, RingChangeEntity.SKIP)
        assertEquals(1, sync(oppo, "oppo").applied)
        assertEquals(OccurrenceState.SKIPPED.name, oppo.occurrenceDao().getById(secondId)!!.state)
        // The first keeps ringing.
        AlarmReconciler(context, oppo).reconcile()
        assertEquals(OccurrenceState.RINGING.name, oppo.occurrenceDao().getById(firstId)!!.state)
        assertEquals(OccurrenceState.SKIPPED.name, oppo.occurrenceDao().getById(secondId)!!.state)
        // The first is dismissed (done): the second never takes its turn.
        oppo.occurrenceDao().updateStateAndAdjustment(firstId, OccurrenceState.COMPLETED.name, null,
            Instant.now().toEpochMilli())
        AlarmReconciler(context, oppo).reconcile()
        assertEquals(OccurrenceState.SKIPPED.name, oppo.occurrenceDao().getById(secondId)!!.state)
        val active = oppo.occurrenceDao().getAllActive().map(OccurrenceEntityMapper::toDomain)
        assertTrue(active.none { it.scheduledAt == at })
        val armed = chooseNextOccurrence(active, planned = null)!!
        assertTrue(armed.effectiveAt > Instant.now())
    }

    @Test
    fun aSkipTappedWhileAMoveUploadsGoesOutInTheSameSync() = runBlocking {
        val alarm = daily("w")
        put(oppo, alarm)
        val at = tomorrow(alarm)
        UpcomingAlarmController(context, oppo).adjust("w", at.toEpochMilli(), 30, reconcile = false)
        var once = true
        cloud.onWrite = {
            if (once) { once = false; AlarmSkipController(context, oppo).skipOccurrence("w", at, reconcile = false) }
        }
        sync(oppo, "oppo")
        assertEquals(RingChangeEntity.SKIP, cloud.records.getValue(RingChangeEntity.keyOf("w", at.toEpochMilli())).kind)
        assertTrue(oppo.ringChangeDao().getAll().none { it.pendingPush })
    }

    @Test
    fun aLateMoveNeverSilencesAQueuedSameTimeRing() = runBlocking {
        // Two alarms at the same time a minute ago: the first rings, the second waits its turn.
        val at = Instant.now().minusSeconds(60).truncatedTo(ChronoUnit.MINUTES)
        fun sameTime(id: String) = AlarmDefinition(id, "Test $id", true,
            Schedule(zone, at.atZone(zone).toLocalDate(), RecurrenceRule.Daily(LocalTime.from(at.atZone(zone)))),
            createdAt = Instant.now(), updatedAt = Instant.now())
        put(oppo, sameTime("m1")); put(oppo, sameTime("m2"))
        val now = Instant.now()
        val firstId = OccurrencePlanner.stableId("m1", 1, at)
        val secondId = OccurrencePlanner.stableId("m2", 1, at)
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(id = firstId, alarmId = "m1",
            alarmRevision = 1, scheduledAt = at, state = OccurrenceState.RINGING, createdAt = now, updatedAt = now)))
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(id = secondId, alarmId = "m2",
            alarmRevision = 1, scheduledAt = at, state = OccurrenceState.QUEUED, createdAt = now, updatedAt = now)))
        // Another phone moved the second 10 minutes earlier; it reaches here after both times.
        fromPixel("m2", at, RingChangeEntity.MOVE, moved = at.minusSeconds(600))
        assertEquals(0, sync(oppo, "oppo").applied)
        // It still waits its turn: a late move keeps this phone's ring, only a skip silences it.
        assertEquals(OccurrenceState.QUEUED.name, oppo.occurrenceDao().getById(secondId)!!.state)
    }

    // Case 3: a ringing Pixel and a silent Oppo; the Oppo skips a rotating alarm's next ring.

    private val alarmCloud = FakeAlarmCloud(writes)

    private fun reconcilerFor(db: AlarmDatabase): suspend () -> Unit = { AlarmReconciler(context, db).reconcile() }

    /** The real alarm sync pass (download, upload, local apply), against a fake Firestore. */
    private suspend fun alarmSync(db: AlarmDatabase): AutomaticSyncResult = AutomaticSyncExecutor(
        alarmCloud = alarmCloud,
        localStore = FirstSyncLocalApplier(db),
        stateStore = RoomAutomaticSyncStateStore(db),
        accountId = "account",
        // Must be this install's id: the reconciler binds the database to it.
        deviceId = InstallIdentity(context).id(),
        heldRecordIds = { AutomaticSyncRuntime.unsentSkips(db, Clock.systemUTC()) },
    ).execute()

    /**
     * One sync the way AutomaticSyncRuntime runs it: this phone's own skips and moves sent, its
     * alarms synced, then the whole ring-change sync, then arming.
     */
    private suspend fun fullSync(db: AlarmDatabase, device: String): AutomaticSyncResult {
        val result = AutomaticSyncRuntime.sendRingChangesThenSyncAlarms(
            sendRingChanges = {
                RingChangeSync(db, cloud, "account", device, Clock.systemUTC(), reconcilerFor(db)).sendPendingSafely()
            },
        ) { alarmSync(db) }
        val ringChanges: suspend (Boolean) -> Boolean = { reconcileAnyway ->
            RingChangeSync(db, cloud, "account", device, Clock.systemUTC(), reconcilerFor(db)).runSafely(reconcileAnyway)
        }
        AutomaticSyncRuntime.reconcileAfterSync(
            downloaded = result.downloadedChanges,
            ringChanges = ringChanges,
            reconcile = reconcilerFor(db),
        )
        return result
    }

    private suspend fun active(db: AlarmDatabase): List<AlarmOccurrence> =
        db.occurrenceDao().getAllActive().map(OccurrenceEntityMapper::toDomain)

    private suspend fun rotationOf(db: AlarmDatabase, alarmId: String): Long =
        AlarmEntityMapper.toDomain(db.alarmDao().getById(alarmId)!!).rotationPosition

    /**
     * A rotating alarm (steps a, b, c) on both phones through the alarm sync. The Pixel rings: it
     * prepares today's ring with step a (its rotation moves on to b) and sends that. The Oppo
     * only shows alarms: it skips today's ring (recorded as step b; its rotation moves on to c)
     * and sends both. Nothing has reached the Pixel yet.
     */
    private suspend fun rotatingRingSkippedOnTheOppo(): AlarmDefinition {
        val alarm = daily("rot").copy(rotationPlan = RotationPlan(
            listOf(RotationStep("a", "A"), RotationStep("b", "B"), RotationStep("c", "C")),
            RotationAdvanceMode.EACH_OCCURRENCE))
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        alarmCloud.records[alarm.id] = CloudAlarmRecord(alarm.id, 1, null, false, encoded.value, encoded.sha256,
            "seed-command", "seed-device", Instant.now(), Instant.now())
        pixel.syncDao().activateAutomaticSync("account")
        oppo.syncDao().activateAutomaticSync("account")
        oppo.syncDao().setRingEnabledOnThisDevice(false)

        assertEquals(AutomaticSyncResult.Applied(0, 1, 0), fullSync(pixel, "pixel"))
        val prepared = active(pixel).single()
        assertEquals(start, prepared.scheduledAt)
        assertEquals("a", prepared.rotationStep?.id)
        assertEquals(1L, rotationOf(pixel, alarm.id))
        assertEquals(AutomaticSyncResult.Applied(1, 0, 0), fullSync(pixel, "pixel"))

        assertEquals(AutomaticSyncResult.Applied(0, 1, 0), fullSync(oppo, "oppo"))
        assertTrue(active(oppo).isEmpty())
        val skipped = AlarmSkipController(context, oppo).skipOccurrence(alarm.id, start, reconcile = false)
        assertEquals("b", skipped!!.rotationStep?.id)
        assertEquals(2L, rotationOf(oppo, alarm.id))
        assertEquals(AutomaticSyncResult.Applied(1, 0, 0), fullSync(oppo, "oppo"))
        assertEquals(RingChangeEntity.SKIP,
            cloud.records.getValue(RingChangeEntity.keyOf(alarm.id, start.toEpochMilli())).kind)
        return alarm
    }

    @Test
    fun aRotatingRingSkippedOnTheSilentPhoneArmsTheNextStepOnceOnTheRingingPhone() = runBlocking {
        val alarm = rotatingRingSkippedOnTheOppo()
        // The Pixel's next sync brings the Oppo's rotation and its skip together.
        assertEquals(AutomaticSyncResult.Applied(0, 1, 0), fullSync(pixel, "pixel"))
        // Today's ring is skipped, and nothing is armed for it.
        assertTrue(pixel.occurrenceDao().getSkipped()
            .any { it.alarmId == alarm.id && it.scheduledAtEpochMilli == start.toEpochMilli() })
        val rows = active(pixel).filter { it.alarmId == alarm.id }
        assertTrue(rows.none { it.scheduledAt == start })
        // Armed next: tomorrow's ring with the step after the skipped b, prepared once.
        val armed = chooseNextOccurrence(active(pixel), planned = null)!!
        assertEquals(alarm.id, armed.alarmId)
        assertEquals(tomorrow(alarm), armed.scheduledAt)
        assertEquals("c", armed.rotationStep?.id)
        assertEquals(2L, armed.rotationPosition)
        assertEquals(1, rows.size)
        // The rotation moved on once for it (to 3), not twice.
        assertEquals(3L, rotationOf(pixel, alarm.id))
    }

    @Test
    fun reconcilingBeforeTheSkipArrivesArmsTheWrongStep() = runBlocking {
        // Why AutomaticSyncRuntime imports skips before arming downloads: the order it used before.
        val alarm = rotatingRingSkippedOnTheOppo()
        assertEquals(AutomaticSyncResult.Applied(0, 1, 0), alarmSync(pixel))
        AlarmReconciler(context, pixel).reconcile()
        RingChangeSync(pixel, cloud, "account", "pixel", Clock.systemUTC(), reconcilerFor(pixel)).run()
        // Today's ring was prepared again (as c) before the skip arrived, so tomorrow got a.
        val armed = chooseNextOccurrence(active(pixel), planned = null)!!
        assertEquals(tomorrow(alarm), armed.scheduledAt)
        assertEquals("a", armed.rotationStep?.id)
        assertEquals(4L, rotationOf(pixel, alarm.id))
    }

    @Test
    fun aSkipReachesTheCloudBeforeTheAlarmRevisionItMade() = runBlocking {
        // A silent Oppo with a rotating alarm from the cloud.
        val alarm = daily("snd", rotation = true)
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        alarmCloud.records[alarm.id] = CloudAlarmRecord(alarm.id, 1, null, false, encoded.value, encoded.sha256,
            "seed-command", "seed-device", Instant.now(), Instant.now())
        oppo.syncDao().activateAutomaticSync("account")
        oppo.syncDao().setRingEnabledOnThisDevice(false)
        assertEquals(AutomaticSyncResult.Applied(0, 1, 0), fullSync(oppo, "oppo"))
        // Skipping its next ring advances the rotation: a skip and a new alarm revision wait to go.
        assertNotNull(AlarmSkipController(context, oppo).skipOccurrence(alarm.id, start, reconcile = false))
        val revision = oppo.alarmDao().getById(alarm.id)!!.alarm.revision
        assertTrue(revision > alarm.revision)
        val key = RingChangeEntity.keyOf(alarm.id, start.toEpochMilli())
        assertTrue(oppo.ringChangeDao().get(key)!!.pendingPush)
        writes.clear()
        assertEquals(AutomaticSyncResult.Applied(1, 0, 0), fullSync(oppo, "oppo"))
        // The skip first, then the revision: no phone can get the revision without the skip.
        assertEquals(2, writes.size)
        assertEquals("ringChange ${RingChangeEntity.SKIP} $key r$revision", writes[0])
        assertTrue(writes[1], writes[1].startsWith("alarm ${alarm.id} "))
        assertFalse(oppo.ringChangeDao().get(key)!!.pendingPush)
    }

    @Test
    fun anAlarmRevisionWaitsWhileItsSkipCouldNotBeSent() = runBlocking {
        val alarm = daily("hold", rotation = true)
        val encoded = AlarmSyncPayloadCodec.encode(alarm)
        alarmCloud.records[alarm.id] = CloudAlarmRecord(alarm.id, 1, null, false, encoded.value, encoded.sha256,
            "seed-command", "seed-device", Instant.now(), Instant.now())
        oppo.syncDao().activateAutomaticSync("account")
        oppo.syncDao().setRingEnabledOnThisDevice(false)
        fullSync(oppo, "oppo")
        assertNotNull(AlarmSkipController(context, oppo).skipOccurrence(alarm.id, start, reconcile = false))
        val revision = oppo.alarmDao().getById(alarm.id)!!.alarm.revision
        val key = RingChangeEntity.keyOf(alarm.id, start.toEpochMilli())
        // Every skip write of this sync fails: the alarm's new version stays on the phone too.
        cloud.failWrites = 10
        writes.clear()
        fullSync(oppo, "oppo")
        assertTrue(writes.toString(), writes.none { it.startsWith("alarm ${alarm.id} ") })
        assertEquals(1L, alarmCloud.records.getValue(alarm.id).revision)
        // Still waiting 40 minutes later: the hold lasts as long as the skip does (a day at most).
        oppo.ringChangeDao().get(key)!!.let { oppo.ringChangeDao().upsert(it.copy(changedAtEpochMilli = it.changedAtEpochMilli - 40 * 60_000L)) }
        writes.clear()
        fullSync(oppo, "oppo")
        assertTrue(writes.toString(), writes.none { it.startsWith("alarm ${alarm.id} ") })
        // Connection back: the skip goes first, then the version.
        cloud.failWrites = 0
        writes.clear()
        fullSync(oppo, "oppo")
        assertEquals("ringChange ${RingChangeEntity.SKIP} $key r$revision", writes.first())
        assertTrue(writes.toString(), writes.any { it.startsWith("alarm ${alarm.id} ") })
    }

    @Test
    fun sendingAheadOfTheAlarmsNeverAppliesOrReArms() = runBlocking {
        val mine = daily("own")
        val theirs = daily("their")
        put(oppo, mine); put(oppo, theirs)
        assertNotNull(AlarmSkipController(context, oppo).skipOccurrence("own", tomorrow(mine), reconcile = false))
        fromPixel("their", tomorrow(theirs), RingChangeEntity.SKIP)
        oppo.syncDao().setRingChangesReconcileToken("left-by-an-earlier-run")
        var reconciles = 0
        var reads = 0
        cloud.onRead = { reads++ }
        val sent = RingChangeSync(oppo, cloud, "account", "oppo", Clock.systemUTC(), reconcile = { reconciles++ })
            .sendPendingSafely()
        assertEquals(1, sent)
        assertEquals(RingChangeEntity.SKIP, cloud.records.getValue(RingChangeEntity.keyOf("own", tomorrow(mine).toEpochMilli())).kind)
        // The other phone's skip isn't read or applied, and nothing is re-armed: that is run()'s job.
        assertEquals(0, reads)
        assertEquals("normal", shown(oppo, "their", tomorrow(theirs)))
        assertEquals(0, reconciles)
        assertEquals("left-by-an-earlier-run", oppo.syncDao().ringChangesReconcileToken())
        // A failing cloud is swallowed.
        assertEquals(0, RingChangeSync(oppo, object : RingChangeCloud {
            override suspend fun readAll(): List<CloudRingChange> = error("offline")
            override suspend fun writeIfAt(change: CloudRingChange, expectedVersion: Long): CloudRingChange? = error("offline")
            override suspend fun delete(key: String) {
                error("offline")
            }
        }, "other-account", "oppo", Clock.systemUTC(), reconcile = {}).sendPendingSafely())
    }

    /** The alarm receiver's handling of one fire, with a counted re-arm in place of the real one. */
    private suspend fun fire(db: AlarmDatabase, occurrenceId: String, expectedUpdatedAt: Long, onReArm: () -> Unit) =
        AlarmReceiver.startRingingIfCurrent(db, occurrenceId, expectedUpdatedAt, Instant.now()) {
            AlarmReceiver.recoverAfterStaleFire(context, db) { onReArm() }
        }

    @Test
    fun aStaleFireReArmsAMoveAppliedBeforeTheAppStopped() = runBlocking {
        // Another phone's move (to 9:30) was written here, then the app stopped before the re-arm.
        // Offline, no sync comes; Android's old 9:00 timer fires with the row's old timestamp.
        val alarm = daily("sf")
        put(oppo, alarm)
        val now = Instant.now()
        val id = OccurrencePlanner.stableId("sf", 1, start)
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(id = id, alarmId = "sf",
            alarmRevision = 1, scheduledAt = start, adjustedAt = start.plusSeconds(1800),
            state = OccurrenceState.SCHEDULED, createdAt = now, updatedAt = now)))
        val oldTimer = now.minusSeconds(60).toEpochMilli()
        oppo.syncDao().setRingChangesReconcileToken("applied-before-the-app-stopped")
        var reArms = 0
        assertNull(fire(oppo, id, oldTimer) { reArms++ })
        assertEquals(1, reArms)
        assertNull(oppo.syncDao().ringChangesReconcileToken())
        val row = oppo.occurrenceDao().getById(id)!!
        assertEquals(OccurrenceState.SCHEDULED.name, row.state)
        assertEquals(start.plusSeconds(1800).toEpochMilli(), row.adjustedAtEpochMilli)
        // Nothing waiting: a stale fire re-arms nothing.
        assertNull(fire(oppo, id, oldTimer) { reArms++ })
        assertEquals(1, reArms)
        // A fire for a ring that is gone is stale too.
        oppo.syncDao().setRingChangesReconcileToken("again")
        assertNull(fire(oppo, "gone", oldTimer) { reArms++ })
        assertEquals(2, reArms)
        assertNull(oppo.syncDao().ringChangesReconcileToken())
        // So is a fire for a ring that was skipped meanwhile (timestamp still matching).
        oppo.occurrenceDao().updateStateAndAdjustment(id, OccurrenceState.SKIPPED.name, null, now.toEpochMilli())
        oppo.syncDao().setRingChangesReconcileToken("once-more")
        assertNull(fire(oppo, id, now.toEpochMilli()) { reArms++ })
        assertEquals(3, reArms)
        assertNull(oppo.syncDao().ringChangesReconcileToken())
        // A failing re-arm is swallowed and leaves the flag for the next try.
        oppo.syncDao().setRingChangesReconcileToken("fails")
        assertNull(fire(oppo, "gone", oldTimer) { throw IllegalStateException("re-arm failed") })
        assertEquals("fails", oppo.syncDao().ringChangesReconcileToken())
    }

    @Test
    fun aFireThatRingsNeverRunsTheStaleFireReArm() = runBlocking {
        val alarm = daily("rf")
        put(oppo, alarm)
        val now = Instant.now()
        val id = OccurrencePlanner.stableId("rf", 1, start)
        oppo.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(id = id, alarmId = "rf",
            alarmRevision = 1, scheduledAt = start, state = OccurrenceState.SCHEDULED, createdAt = now, updatedAt = now)))
        oppo.syncDao().setRingChangesReconcileToken("still-waiting")
        var reArms = 0
        val ringing = fire(oppo, id, now.toEpochMilli()) { reArms++ }
        assertEquals(OccurrenceState.RINGING, ringing!!.state)
        assertEquals(OccurrenceState.RINGING.name, oppo.occurrenceDao().getById(id)!!.state)
        assertEquals(0, reArms)
        assertEquals("still-waiting", oppo.syncDao().ringChangesReconcileToken())
    }

    /** Alarm records as Firestore keeps them, read back whole (server timestamps filled in). */
    private class FakeAlarmCloud(private val writes: MutableList<String>) : AlarmCloudGateway {
        val records = linkedMapOf<String, CloudAlarmRecord>()

        override suspend fun fetchServerSnapshot(): CloudAlarmSnapshot =
            CloudAlarmSnapshot(records.values.toList(), Instant.now())

        override suspend fun write(record: CloudAlarmRecord) = writeAllAtomically(listOf(record))

        override suspend fun writeAllAtomically(records: List<CloudAlarmRecord>) {
            records.forEach {
                this.records[it.recordId] = it.copy(serverUpdatedAt = Instant.now())
                writes += "alarm ${it.recordId} r${it.revision}"
            }
        }
    }

    /** Firestore's rule: a write lands only on top of the version it names. */
    private class FakeCloud(private val writes: MutableList<String>) : RingChangeCloud {
        val records = linkedMapOf<String, CloudRingChange>()
        var onRead: () -> Unit = {}
        /** Runs after each accepted write (a tap here while an upload is on its way). */
        var onWrite: suspend () -> Unit = {}

        override suspend fun readAll(): List<CloudRingChange> {
            onRead()
            return records.values.toList()
        }

        /** The next this many writes fail (a dropped connection). */
        var failWrites = 0

        override suspend fun writeIfAt(change: CloudRingChange, expectedVersion: Long): CloudRingChange? {
            if (failWrites > 0) { failWrites--; throw java.io.IOException("offline") }
            val held = records[change.key]
            if ((held?.version ?: 0) != expectedVersion) return held
            records[change.key] = change
            writes += "ringChange ${change.kind} ${change.key} r${change.alarmRevision}"
            onWrite()
            return null
        }

        override suspend fun delete(key: String) {
            records.remove(key)
        }
    }
}
