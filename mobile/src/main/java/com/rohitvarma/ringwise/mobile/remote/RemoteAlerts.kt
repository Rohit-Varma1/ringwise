package com.rohitvarma.ringwise.mobile.remote

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.google.firebase.auth.FirebaseAuth
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.BuildConfig
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.isWaitingWakeCheck
import com.rohitvarma.ringwise.mobile.sync.awaitResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters

/**
 * Browser alerts (phone 0.2.76). While an alarm rings on this phone, every browser that chose
 * "Alert me here" on the remote page is sent a notification as soon as the ring starts, then every
 * minute until the ring stops. When it stops, the alert is cleared from those browsers, or turns
 * into "Missed" if nobody stopped it; a missed alert is cleared once the alarm is marked done.
 *
 * Only the ring-enabled, signed-in phone sends alerts (the same rule as the remote itself).
 * The relay (`/api/alert`) does the sending; it checks this phone's Firebase ID token.
 */
object RemoteAlerts {
    private const val TAG = "RingwiseRemote"
    private const val PREFERENCES = "remote_alerts"
    private const val KEY_OUTSTANDING = "outstanding"
    private const val RECHECK_MILLIS = 5_000L
    private const val STOP_SETTLE_MILLIS = 1_500L
    private const val HTTP_TIMEOUT_MILLIS = 10_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loops = HashMap<String, Job>()

    /**
     * Every send (ringing pings and follow-ups) goes out under this lock, one at a time, and each
     * send with its bookkeeping is never cancelled half-way. So a clear can never overtake a ping
     * still on its way to the relay, which would leave "Ringing" showing in a browser for good.
     */
    private val sendLock = Mutex()

    /** Called once the ring has started (sound and banner up). */
    fun ringStarted(context: Context, occurrenceId: String) {
        val app = context.applicationContext
        synchronized(loops) {
            loops.remove(occurrenceId)?.cancel()
            loops.values.removeAll { !it.isActive }
            loops[occurrenceId] = scope.launch {
                runCatching { pingWhileRinging(app, occurrenceId) }.onFailure { error ->
                    if (error !is CancellationException) Log.w(TAG, "Alert loop for $occurrenceId failed", error)
                }
            }
        }
    }

    /** Called when the ringing service ends: stop pinging and clear (or turn into Missed). */
    fun ringStopped(context: Context, occurrenceId: String) {
        val app = context.applicationContext
        // Cancelling only stops the waiting between pings: a ping already being sent finishes
        // (and is noted) first, because sends are not cancellable and share the lock.
        synchronized(loops) { loops.remove(occurrenceId)?.cancel() }
        scope.launch {
            // The occurrence leaves RINGING a moment around the service stopping.
            delay(STOP_SETTLE_MILLIS)
            reconcileSafely(app)
        }
        // Back-up: the app may be frozen in the background right after the ring (Android's
        // cached-app freezer), so WorkManager also runs the follow-up once the network is there.
        // Harmless when the fast path already sent it: nothing is left outstanding.
        WorkManager.getInstance(app).enqueueUniqueWork(
            FOLLOW_UP_WORK,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RemoteAlertFollowUpWorker>()
                .setInitialDelay(FOLLOW_UP_BACKUP_SECONDS, TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }

    private const val FOLLOW_UP_WORK = "remote-alert-follow-up"
    private const val FOLLOW_UP_BACKUP_SECONDS = 8L

    private suspend fun pingWhileRinging(app: Context, occurrenceId: String) {
        val dao = AlarmRuntime.database(app).occurrenceDao()
        var ringStart: Long? = null
        var nextIndex = 0
        while (true) {
            val entity = dao.getById(occurrenceId) ?: break
            if (entity.state != OccurrenceState.RINGING.name) break
            val start = ringStart ?: entity.updatedAtEpochMilli.also { ringStart = it }
            val now = System.currentTimeMillis()
            val due = RemoteAlertSchedule.pingDueAt(start, nextIndex)
            if (now < due) {
                delay((due - now).coerceAtMost(RECHECK_MILLIS))
                continue
            }
            if (RemoteControl.activeAccount(app) == null) return
            withContext(NonCancellable) {
                sendLock.withLock {
                    // Checked again with the lock held: a clear may have gone out while this ping
                    // waited its turn, and a ping after its clear would never go away.
                    val stillRinging = dao.getById(occurrenceId)?.let {
                        it.state == OccurrenceState.RINGING.name && it.updatedAtEpochMilli == start
                    } == true
                    if (stillRinging) {
                        // Noted before sending: a clear for a ping that never arrived is harmless;
                        // a ping that arrived with no note would never be cleared.
                        markOutstanding(app, occurrenceId, KIND_RINGING, start)
                        sendRinging(app, occurrenceId, start)
                    }
                }
            }
            // After a long sleep (Doze), skip the pings that are already overdue: one is enough.
            nextIndex = RemoteAlertSchedule.nextIndexAfter(start, System.currentTimeMillis())
        }
        reconcileSafely(app)
    }

    private suspend fun sendRinging(app: Context, occurrenceId: String, ringStart: Long): Int {
        val database = AlarmRuntime.database(app)
        val occurrence = database.occurrenceDao().getById(occurrenceId)
            ?.let(OccurrenceEntityMapper::toDomain) ?: return 0
        val alarm = database.alarmDao().getById(occurrence.alarmId)?.let(AlarmEntityMapper::toDomain)
        val snooze = SnoozePreferences(app).load()
        val snoozeMinutes = if (snooze.canSnooze(occurrence.snoozeCount)) snooze.choices.firstOrNull() ?: 0 else 0
        return post(
            app,
            JSONObject()
                .put("kind", KIND_RINGING)
                .put("occurrenceId", occurrence.id)
                .put("title", occurrence.rotationStep?.title ?: alarm?.label ?: "Alarm")
                .put("at", occurrence.effectiveAt.toEpochMilli())
                .put("ringingSince", ringStart)
                .put("snooze", snoozeMinutes),
        ) ?: 0
    }

    /** Sends whatever follow-up each alerted alarm needs now (missed, check or clear). */
    suspend fun reconcile(context: Context) {
        val app = context.applicationContext
        if (loadOutstanding(app).isEmpty() && unalertedChecks(app).isEmpty()) return
        // Each follow-up and its note are finished even if the caller is cancelled, so a missed
        // alert is never sent twice (it would buzz again) and a clear is not repeated.
        withContext(NonCancellable) { sendLock.withLock { reconcileLocked(app) } }
    }

    /**
     * Waiting "Have you done it?" checks with no browser alert yet, each with the time to send as
     * its ring's: the dismiss it waits on, so a late ping from that ring is still ignored. A check
     * can be made after its ring's alert was already cleared, or for a ring that sent none.
     */
    private suspend fun unalertedChecks(app: Context): Map<String, Long> {
        val outstanding = loadOutstanding(app)
        val database = AlarmRuntime.database(app)
        return database.wakeConfirmationDao().getAll()
            .filter { it.occurrenceId !in outstanding }
            .filter { check ->
                database.occurrenceDao().getById(check.occurrenceId)
                    ?.let(OccurrenceEntityMapper::toDomain)?.let { isWaitingWakeCheck(check, it) } == true
            }
            .associate { it.occurrenceId to it.expectedOccurrenceUpdatedAtEpochMilli }
    }

    private suspend fun reconcileLocked(app: Context) {
        run {
            val outstanding = loadOutstanding(app) +
                unalertedChecks(app).mapValues { (_, dismissedAt) -> KIND_RINGING to dismissedAt }
            if (outstanding.isEmpty()) return
            if (RemoteControl.activeAccount(app) == null) return
            val database = AlarmRuntime.database(app)
            for ((occurrenceId, entry) in outstanding) {
                val (kind, ringingSince) = entry
                val occurrence = database.occurrenceDao().getById(occurrenceId)
                    ?.let(OccurrenceEntityMapper::toDomain)
                // A dismissed alarm that asks "Have you done it?" keeps an alert until it is answered.
                val check = occurrence?.let { o ->
                    database.wakeConfirmationDao().getByOccurrenceId(o.id)?.takeIf { isWaitingWakeCheck(it, o) }
                }
                val followUp = RemoteAlertSchedule.followUp(kind, occurrence?.state, checkWaiting = check != null)
                if (followUp == RemoteAlertFollowUp.KEEP) continue
                val title = occurrence?.let { o ->
                    o.rotationStep?.title ?: database.alarmDao().getById(o.alarmId)?.let(AlarmEntityMapper::toDomain)?.label
                } ?: "Alarm"
                val body = JSONObject()
                    .put("occurrenceId", occurrenceId)
                    .put("title", title)
                    .put("at", occurrence?.effectiveAt?.toEpochMilli() ?: 0L)
                    // Lets a browser ignore a ping from this ring that arrives after the clear.
                    .put("ringingSince", ringingSince)
                when (followUp) {
                    RemoteAlertFollowUp.MISSED -> if (post(app, body.put("kind", KIND_MISSED)) != null) {
                        markOutstanding(app, occurrenceId, KIND_MISSED, ringingSince)
                    }
                    RemoteAlertFollowUp.CHECK -> {
                        body.put("kind", KIND_CHECK).put("dueAt", check?.dueAtEpochMilli ?: 0L)
                        // Noted before sending: if some browsers get it and another refuses, the
                        // check is sent again later, or cleared everywhere once it is answered.
                        markOutstanding(app, occurrenceId, KIND_CHECK_SENDING, ringingSince)
                        if (post(app, body) != null) markOutstanding(app, occurrenceId, KIND_CHECK, ringingSince)
                    }
                    else -> {
                        val note = RemoteAlertSchedule.clearNote(kind, occurrence?.state)
                        if (post(app, body.put("kind", KIND_CLEAR).put("note", note)) != null) {
                            removeOutstanding(app, occurrenceId)
                        }
                    }
                }
            }
        }
    }

    /** Starts [reconcile] on its own, so a slow relay never holds up the caller (commands, publishing). */
    fun reconcileSoon(context: Context) {
        val app = context.applicationContext
        scope.launch { reconcileSafely(app) }
    }

    suspend fun reconcileSafely(context: Context) {
        runCatching { reconcile(context) }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Alert follow-up failed", error)
        }
    }

    /** POSTs one alert; returns how many browsers it reached, or null when it did not go out. */
    private suspend fun post(app: Context, body: JSONObject): Int? = withContext(Dispatchers.IO) {
        val user = FirebaseAuth.getInstance().currentUser ?: return@withContext null
        val idToken = runCatching { user.getIdToken(false).awaitResult().token }.getOrNull()
            ?: return@withContext null.also { Log.w(TAG, "No ID token for the alert") }
        body.put("device", remoteDeviceName()).put("zoneId", ZoneId.systemDefault().id)
        runCatching {
            val connection = (URL("${BuildConfig.REMOTE_RELAY_URL}/api/alert").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = HTTP_TIMEOUT_MILLIS
                readTimeout = HTTP_TIMEOUT_MILLIS
                doOutput = true
                setRequestProperty("authorization", "Bearer $idToken")
                setRequestProperty("content-type", "application/json")
            }
            try {
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = connection.responseCode
                val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                Log.i(TAG, "alert ${body.optString("kind")} ${body.optString("occurrenceId")} -> $code $text")
                if (code in 200..299) JSONObject(text).optInt("sent", 0) else null
            } finally {
                connection.disconnect()
            }
        }.getOrElse { error ->
            Log.w(TAG, "Alert ${body.optString("kind")} not sent", error)
            null
        }
    }

    // ---------- alarms with an alert showing in browsers ----------

    /** occurrence id -> (kind, ringingSince), oldest note first. */
    private fun loadOutstanding(context: Context): Map<String, Pair<String, Long>> {
        val raw = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(KEY_OUTSTANDING, null)
            ?: return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            json.keys().asSequence().associateWith { key ->
                val entry = json.getJSONObject(key)
                entry.getString("kind") to entry.optLong("ringingSince", 0L)
            }
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    private fun markOutstanding(context: Context, occurrenceId: String, kind: String, ringingSince: Long) {
        // Removed first so a re-noted alarm moves to the end: the oldest notes are dropped first.
        val next = LinkedHashMap(loadOutstanding(context)).apply {
            remove(occurrenceId)
            put(occurrenceId, kind to ringingSince)
        }
        save(context, next.entries.toList().takeLast(MAX_OUTSTANDING).associate { it.key to it.value })
    }

    @Synchronized
    private fun removeOutstanding(context: Context, occurrenceId: String) {
        save(context, loadOutstanding(context) - occurrenceId)
    }

    private fun save(context: Context, value: Map<String, Pair<String, Long>>) {
        val json = JSONObject()
        value.forEach { (id, entry) -> json.put(id, JSONObject().put("kind", entry.first).put("ringingSince", entry.second)) }
        // commit: the note must be on disk before (or right after) the alert goes out.
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit(commit = true) {
            putString(KEY_OUTSTANDING, json.toString())
        }
    }

    private const val MAX_OUTSTANDING = 20
    const val KIND_RINGING = "ringing"
    const val KIND_MISSED = "missed"
    const val KIND_CLEAR = "clear"
    const val KIND_CHECK = "check"

    /** A check noted before it went out, not yet accepted by every browser. Never sent as a kind. */
    const val KIND_CHECK_SENDING = "check-sending"
}

enum class RemoteAlertFollowUp { KEEP, MISSED, CHECK, CLEAR }

/** The back-up run of [RemoteAlerts.reconcile] after a ring ends. */
class RemoteAlertFollowUpWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        RemoteAlerts.reconcileSafely(applicationContext)
        return Result.success()
    }
}

/** The timing and follow-up rules, kept apart so they can be unit tested. */
object RemoteAlertSchedule {
    const val FIRST_PING_MILLIS = 0L
    const val REPEAT_MILLIS = 60_000L

    /** When ping [index] (0 = the first) is due for a ring that started at [ringStart]. */
    fun pingDueAt(ringStart: Long, index: Int): Long = ringStart + FIRST_PING_MILLIS + index * REPEAT_MILLIS

    /** The index of the next ping still in the future after [now]. */
    fun nextIndexAfter(ringStart: Long, now: Long): Int {
        val sinceFirst = now - ringStart - FIRST_PING_MILLIS
        return if (sinceFirst < 0) 0 else (sinceFirst / REPEAT_MILLIS).toInt() + 1
    }

    /**
     * What an alarm's browser alert of [kind] should become now. [checkWaiting]: the alarm was
     * dismissed and asks "Have you done it?" ([com.rohitvarma.ringwise.mobile.runtime.isWaitingWakeCheck]).
     */
    fun followUp(kind: String, state: OccurrenceState?, checkWaiting: Boolean = false): RemoteAlertFollowUp = when (kind) {
        RemoteAlerts.KIND_RINGING -> when {
            state == OccurrenceState.RINGING -> RemoteAlertFollowUp.KEEP
            state == OccurrenceState.MISSED_UNRESOLVED -> RemoteAlertFollowUp.MISSED
            checkWaiting -> RemoteAlertFollowUp.CHECK
            else -> RemoteAlertFollowUp.CLEAR
        }
        RemoteAlerts.KIND_MISSED -> when (state) {
            // Ringing again: its next ping replaces the Missed note (same notification).
            OccurrenceState.MISSED_UNRESOLVED, OccurrenceState.RINGING -> RemoteAlertFollowUp.KEEP
            else -> RemoteAlertFollowUp.CLEAR
        }
        // Ringing again: its pings replace the check (same notification) and take over the note.
        RemoteAlerts.KIND_CHECK -> if (checkWaiting || state == OccurrenceState.RINGING) RemoteAlertFollowUp.KEEP
            else RemoteAlertFollowUp.CLEAR
        // Not yet accepted everywhere: send it again while it waits.
        RemoteAlerts.KIND_CHECK_SENDING -> when {
            state == OccurrenceState.RINGING -> RemoteAlertFollowUp.KEEP
            checkWaiting -> RemoteAlertFollowUp.CHECK
            else -> RemoteAlertFollowUp.CLEAR
        }
        else -> RemoteAlertFollowUp.CLEAR
    }

    fun clearNote(kind: String, state: OccurrenceState?): String = when (state) {
        OccurrenceState.COMPLETED, OccurrenceState.VERIFYING -> when (kind) {
            RemoteAlerts.KIND_MISSED, RemoteAlerts.KIND_CHECK, RemoteAlerts.KIND_CHECK_SENDING -> "Marked done"
            else -> "Stopped"
        }
        OccurrenceState.SNOOZED -> "Snoozed"
        OccurrenceState.SKIPPED -> "Skipped"
        null -> "Removed"
        else -> "Handled"
    }
}
