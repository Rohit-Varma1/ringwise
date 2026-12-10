package com.rohitvarma.ringwise.mobile.sync

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.RingChangeEntity
import com.rohitvarma.ringwise.mobile.runtime.AlarmNotifications
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.scheduleFingerprint
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One ring change as the cloud holds it (`users/{uid}/ringChanges/{alarmId}_{scheduledAt}`). */
internal data class CloudRingChange(
    val alarmId: String,
    val scheduledAt: Long,
    val kind: String,
    val effectiveAt: Long?,
    val alarmRevision: Long,
    val version: Long,
    val deviceId: String,
    val changedAt: Long,
) {
    val key: String get() = RingChangeEntity.keyOf(alarmId, scheduledAt)

    fun toMap(baseVersion: Long?): Map<String, Any?> = mapOf(
        "schemaVersion" to 1L,
        "alarmId" to alarmId,
        "scheduledAt" to scheduledAt,
        "kind" to kind.lowercase(),
        "effectiveAt" to effectiveAt,
        "alarmRevision" to alarmRevision,
        "version" to version,
        "baseVersion" to baseVersion,
        "deviceId" to deviceId,
        "changedAt" to changedAt,
        "serverUpdatedAt" to FieldValue.serverTimestamp(),
    )

    companion object {
        /** Null for anything malformed: one bad record must never stop the others (or alarm sync). */
        fun fromMap(id: String, data: Map<String, Any?>): CloudRingChange? = runCatching {
            val kind = (data["kind"] as String).uppercase()
            require(kind in setOf(RingChangeEntity.SKIP, RingChangeEntity.MOVE, RingChangeEntity.NORMAL))
            val change = CloudRingChange(
                alarmId = data["alarmId"] as String,
                scheduledAt = (data["scheduledAt"] as Number).toLong(),
                kind = kind,
                effectiveAt = (data["effectiveAt"] as Number?)?.toLong(),
                alarmRevision = (data["alarmRevision"] as Number).toLong(),
                version = (data["version"] as Number).toLong(),
                deviceId = data["deviceId"] as String,
                changedAt = (data["changedAt"] as Number).toLong(),
            )
            require(change.key == id && change.version > 0 && change.alarmRevision > 0)
            require(kind != RingChangeEntity.MOVE || change.effectiveAt != null)
            change
        }.getOrNull()

        fun of(row: RingChangeEntity, version: Long) = CloudRingChange(
            alarmId = row.alarmId,
            scheduledAt = row.scheduledAtEpochMilli,
            kind = row.kind,
            effectiveAt = row.effectiveAtEpochMilli,
            alarmRevision = row.alarmRevision,
            version = version,
            deviceId = row.deviceId,
            changedAt = row.changedAtEpochMilli,
        )
    }
}

/** The cloud side, behind an interface so the merge rules can be tested without Firestore. */
internal interface RingChangeCloud {
    suspend fun readAll(): List<CloudRingChange>

    /**
     * Writes [change] only if the cloud still holds [expectedVersion] (0: nothing). Returns null
     * when written, or what the cloud holds instead.
     */
    suspend fun writeIfAt(change: CloudRingChange, expectedVersion: Long): CloudRingChange?

    suspend fun delete(key: String)
}

internal class FirestoreRingChangeCloud(firestore: FirebaseFirestore, userId: String) : RingChangeCloud {
    private val collection = firestore.collection("users").document(userId).collection("ringChanges")

    override suspend fun readAll(): List<CloudRingChange> =
        collection.get(Source.SERVER).awaitResult().documents.mapNotNull { doc ->
            CloudRingChange.fromMap(doc.id, doc.data.orEmpty()).also {
                if (it == null) Log.w(TAG, "ignored malformed ring change ${doc.id}")
            }
        }

    override suspend fun writeIfAt(change: CloudRingChange, expectedVersion: Long): CloudRingChange? {
        val doc = collection.document(change.key)
        return collection.firestore.runTransaction { transaction ->
            val snapshot = transaction.get(doc)
            val held = if (snapshot.exists()) CloudRingChange.fromMap(doc.id, snapshot.data.orEmpty()) else null
            val heldVersion = if (snapshot.exists()) held?.version ?: -1L else 0L
            if (heldVersion != expectedVersion) {
                held ?: change.copy(version = Long.MAX_VALUE) // malformed: never overwrite blindly
            } else {
                transaction.set(doc, change.toMap(baseVersion = expectedVersion.takeIf { it > 0 }))
                null
            }
        }.awaitResult()
    }

    override suspend fun delete(key: String) {
        collection.document(key).delete().awaitResult()
    }

    private companion object { const val TAG = "RingwiseRingChanges" }
}

/**
 * Brings this phone's skips and moves and the cloud's together (see [RingChangeEntity]):
 * 1. read the cloud; a newer version from another phone replaces what this phone knew;
 * 2. send this phone's own changes, each only on top of the version it last saw; when another
 *    phone changed the same ring meanwhile, the later tap wins;
 * 3. apply other phones' changes that haven't been applied here yet (waiting ones are retried);
 * 4. forget changes two days past their ring.
 * Runs after every alarm sync (the alarms themselves arrive first) and whether or not this phone
 * rings, so a view-only phone is ready before it is switched to ringing. This phone's own changes
 * are also sent just before its alarms are uploaded ([sendPending]), so a skip never reaches the
 * cloud after the alarm revision it made.
 *
 * Android's alarm is re-armed ([reconcile]) once at the end when anything was applied. A change
 * applied before the process died, before that re-arm, is re-armed first thing on the next run
 * (see [SyncDao.ringChangesReconcileToken][com.rohitvarma.ringwise.mobile.data.SyncDao.ringChangesReconcileToken]).
 */
internal class RingChangeSync(
    private val database: AlarmDatabase,
    private val cloud: RingChangeCloud,
    private val accountId: String,
    private val deviceId: String,
    private val clock: Clock,
    private val reconcile: suspend () -> Unit,
) {
    data class Result(val received: Int, val sent: Int, val applied: Int, val waiting: Int)

    /** True once the last [run] has re-armed Android's alarm (even if it failed afterwards). */
    var reconciled: Boolean = false
        private set

    /**
     * [reconcileAnyway]: re-arm at the end even if nothing was applied (alarms were downloaded just
     * before this run, and are armed together with the skips and moves that came with them).
     */
    suspend fun run(reconcileAnyway: Boolean = false): Result = RUN_LOCK.withLock {
        reconciled = false
        // 0. A change applied on an earlier run whose re-arm never happened: re-arm before anything else.
        reconciled = reconcileIfPending(database, reconcile)
        val dao = database.ringChangeDao()
        val now = clock.instant()
        seedOnce(now)
        var received = 0
        var appliedCount = 0

        // 1. Read.
        val remote = cloud.readAll()
        for (change in remote) {
            if (change.toRow(applied = false).longPast(now)) {
                runCatching { cloud.delete(change.key) }
                dao.delete(change.key)
                continue
            }
            if (merge(change)) received++
        }

        // 2. Send.
        val sending = sendWaiting(now)
        val sent = sending.sent
        received += sending.received

        // 3. Apply.
        for (row in dao.getAll().filter { !it.applied && !it.pendingPush }) {
            val outcome = try {
                RingChangeImporter.applyIfCurrent(database, row, clock.instant()) // the time it is applied, not when the sync began
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "apply ${row.key} failed: ${error.javaClass.simpleName}")
                RingChangeOutcome.WAIT
            }
            if (outcome == RingChangeOutcome.APPLIED) appliedCount++
        }

        // 4. Forget.
        dao.getAll().filter { !it.pendingPush && it.longPast(now) }.forEach { dao.delete(it.key) }

        val pending = database.syncDao().ringChangesReconcileToken()
        if (appliedCount > 0 || pending != null || (reconcileAnyway && !reconciled)) {
            reconcile()
            reconciled = true
            // Only after the re-arm returned normally: if it threw, the next run tries again.
            pending?.let { database.syncDao().clearRingChangesReconcileToken(it) }
        }
        val waiting = dao.getAll().count { !it.applied }
        Result(received, sent, appliedCount, waiting).also {
            if (received + sent + appliedCount > 0 || waiting > 0) Log.d(TAG, "ring changes: $it")
        }
    }

    /**
     * Only sends this phone's own waiting changes (the seeding and step 2 of [run], the same
     * versioned writes): never reads the whole cloud, applies or re-arms. Run before this phone
     * uploads its alarms, so a skip that advanced a rotation is in the cloud before the alarm
     * revision it made: a phone that got the revision without the skip would prepare the skipped
     * ring and advance the rotation a second time. Sending early is safe: on a phone that hasn't
     * got that revision yet the skip waits ([RingChangeOutcome.WAIT]).
     */
    suspend fun sendPending(): Int = RUN_LOCK.withLock {
        val now = clock.instant()
        seedOnce(now)
        sendWaiting(now).sent.also { if (it > 0) Log.d(TAG, "ring changes sent before alarms: $it") }
    }

    /** [sendPending] that never throws (but cancellation). How many changes it sent. */
    suspend fun sendPendingSafely(): Int = try {
        sendPending()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.w(TAG, "ring change send failed: ${error.javaClass.simpleName}")
        0
    }

    private data class Sending(val sent: Int, val received: Int)

    /**
     * Step 2: sends each waiting change only on top of the version this phone last saw. When
     * another phone changed the same ring meanwhile, the later tap wins: a later one there is
     * taken (to be applied by [run]), a later one here goes out again on the next run.
     */
    private suspend fun sendWaiting(now: Instant): Sending {
        val dao = database.ringChangeDao()
        var sent = 0
        var received = 0
        // A tap that wins a race goes out again at once (on top of the cloud's version), so a skip
        // is in the cloud before this phone uploads the alarm version it made. A few rounds at most.
        var round = 0
        var rebased = true
        while (rebased && round < 3) {
        rebased = false
        round++
        for (row in dao.getAll().filter { it.pendingPush }) {
            if (row.longPast(now)) { dao.delete(row.key); continue }
            val outgoing = CloudRingChange.of(row, row.serverVersion + 1)
            val held = try {
                cloud.writeIfAt(outgoing, row.serverVersion)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "send ${row.key} failed: ${error.javaClass.simpleName}")
                continue
            }
            database.withTransaction {
                val current = dao.get(row.key) ?: return@withTransaction
                if (held == null) {
                    sent++
                    // A newer tap here while this was on its way goes out next, in this same sync
                    // (a Skip tapped while a Move was uploading lands before the alarm version it made).
                    val newer = current.changedAtEpochMilli != row.changedAtEpochMilli
                    dao.upsert(current.copy(serverVersion = outgoing.version, pendingPush = newer))
                    if (newer) rebased = true
                } else if (held.version != Long.MAX_VALUE) {
                    if (held.changedAt >= current.changedAtEpochMilli) {
                        dao.upsert(held.toRow(applied = false))
                        received++
                    } else {
                        // This phone's tap is the later one: send it again on top of the cloud's.
                        dao.upsert(current.copy(serverVersion = held.version))
                        rebased = true
                    }
                }
            }
        }
        }
        return Sending(sent, received)
    }

    /** Takes [change] from the cloud if it is newer than what this phone knows. True if it did. */
    private suspend fun merge(change: CloudRingChange): Boolean = database.withTransaction {
        val dao = database.ringChangeDao()
        val local = dao.get(change.key)
        when {
            local == null -> {
                dao.upsert(change.toRow(applied = false))
                true
            }
            change.version <= local.serverVersion -> false
            local.pendingPush && local.changedAtEpochMilli > change.changedAt -> {
                // This phone's later tap goes out on top of the newer cloud version.
                dao.upsert(local.copy(serverVersion = change.version))
                false
            }
            else -> {
                dao.upsert(change.toRow(applied = false))
                true
            }
        }
    }

    /**
     * The first run after the update shares the skips and moves this phone already had, so
     * changes made before the update reach the other phones too. Read first, so the cloud's own
     * (another phone's) record of a ring wins over a stale local one: see [merge].
     */
    private suspend fun seedOnce(now: Instant) {
        val syncDao = database.syncDao()
        if (syncDao.ringChangesAccountId() == accountId) return
        database.withTransaction {
            database.ringChangeDao().clear()
            val alarms = database.alarmDao().getEnabled().map(AlarmEntityMapper::toDomain).associateBy { it.id }
            val occurrences = database.occurrenceDao()
            occurrences.getSkipped().map(OccurrenceEntityMapper::toDomain)
                .filter { it.effectiveAt > now && alarms[it.alarmId]?.revision == it.alarmRevision }
                .forEach {
                    RingChangeLog.record(database, it.alarmId, it.scheduledAt, RingChangeEntity.SKIP, it.adjustedAt,
                        it.alarmRevision, deviceId, now, madeAt = it.updatedAt)
                }
            occurrences.getAllActive().map(OccurrenceEntityMapper::toDomain)
                .filter {
                    it.adjustedAt != null && it.effectiveAt > now && it.state != OccurrenceState.SNOOZED &&
                        it.state != OccurrenceState.RINGING && alarms[it.alarmId]?.revision == it.alarmRevision
                }
                .forEach {
                    RingChangeLog.recordMove(database, it.alarmId, it.scheduledAt, it.adjustedAt,
                        it.alarmRevision, deviceId, now, madeAt = it.updatedAt)
                }
            database.occurrenceAdjustmentDao().getAll()
                .filter { a ->
                    a.adjustedAtEpochMilli > now.toEpochMilli() &&
                        alarms[a.alarmId]?.let { scheduleFingerprint(it) == a.scheduleFingerprint } == true
                }
                .forEach { a ->
                    RingChangeLog.recordMove(database, a.alarmId, Instant.ofEpochMilli(a.scheduledAtEpochMilli),
                        Instant.ofEpochMilli(a.adjustedAtEpochMilli), alarms.getValue(a.alarmId).revision, deviceId, now,
                        madeAt = Instant.ofEpochMilli(a.updatedAtEpochMilli))
                }
            syncDao.setRingChangesAccountId(accountId)
        }
    }

    /** [run] that never throws (but cancellation). True if it re-armed Android's alarm. */
    suspend fun runSafely(reconcileAnyway: Boolean = false): Boolean {
        try {
            run(reconcileAnyway)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "ring change sync failed: ${error.javaClass.simpleName}")
        }
        return reconciled
    }

    companion object {
        private const val TAG = "RingwiseRingChanges"
        private val RUN_LOCK = Mutex()

        /** How this phone re-arms its alarms after another phone's skip or move. */
        fun reconcileFor(context: Context, clock: Clock): suspend () -> Unit {
            val app = context.applicationContext
            return {
                AlarmNotifications.cancelUpcoming(app)
                AlarmRuntime.reconciler(app, clock).reconcile()
            }
        }

        /**
         * After an alarm sync; never throws (skips and moves must not stop alarm sync). True if it
         * re-armed Android's alarm; see [run] for [reconcileAnyway].
         */
        suspend fun runSafely(
            context: Context,
            userId: String,
            clock: Clock = Clock.systemUTC(),
            reconcileAnyway: Boolean = false,
        ): Boolean = create(context, userId, clock)?.runSafely(reconcileAnyway) ?: false

        /**
         * Sends this phone's own waiting skips and moves, before its alarms are uploaded (see
         * [sendPending]). Never throws (but cancellation); how many it sent.
         */
        suspend fun sendPendingSafely(
            context: Context,
            userId: String,
            clock: Clock = Clock.systemUTC(),
        ): Int = create(context, userId, clock)?.sendPendingSafely() ?: 0

        /** The real sync for [userId]; null (logged) if it can't be set up. */
        private fun create(context: Context, userId: String, clock: Clock): RingChangeSync? {
            val app = context.applicationContext
            return try {
                RingChangeSync(
                    database = AlarmRuntime.database(app),
                    cloud = FirestoreRingChangeCloud(FirebaseFirestore.getInstance(), userId),
                    accountId = userId,
                    deviceId = InstallIdentity(app).id(),
                    clock = clock,
                    reconcile = reconcileFor(app, clock),
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "ring change sync failed: ${error.javaClass.simpleName}")
                null
            }
        }

        /**
         * Re-arms Android's alarm if another phone's change was applied here and the re-arm after
         * it never happened (the process died in between), then clears the flag. Needs no network.
         * Never throws (but cancellation): a failed re-arm leaves the flag for the next try. True
         * if it re-armed.
         */
        suspend fun reconcileIfPending(database: AlarmDatabase, reconcile: suspend () -> Unit): Boolean = try {
            val syncDao = database.syncDao()
            val token = syncDao.ringChangesReconcileToken()
            if (token == null) {
                false
            } else {
                Log.i(TAG, "re-arming after a ring change applied before the app stopped")
                reconcile()
                syncDao.clearRingChangesReconcileToken(token)
                true
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "pending re-arm failed: ${error.javaClass.simpleName}")
            false
        }
    }
}

internal fun CloudRingChange.toRow(applied: Boolean) = RingChangeEntity(
    key = key,
    alarmId = alarmId,
    scheduledAtEpochMilli = scheduledAt,
    kind = kind,
    effectiveAtEpochMilli = effectiveAt,
    alarmRevision = alarmRevision,
    serverVersion = version,
    pendingPush = false,
    applied = applied,
    changedAtEpochMilli = changedAt,
    deviceId = deviceId,
)
