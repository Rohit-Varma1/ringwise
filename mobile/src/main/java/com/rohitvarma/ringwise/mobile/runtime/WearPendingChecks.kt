package com.rohitvarma.ringwise.mobile.runtime

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationEntity
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One question the phone is waiting on: "Have you done it?" after a dismiss ([WearAlarmProtocol.CHECK_KIND_DONE])
 * or "Did you complete it?" after a missed ring ([WearAlarmProtocol.CHECK_KIND_MISSED]).
 *
 * [expectedUpdatedAtEpochMilli] is the version of the question: the same alarm asks again with a
 * new one after it rings again, so an answer to an older question never settles a newer one.
 */
internal data class WearPendingCheckSnapshot(
    val kind: String,
    val occurrenceId: String,
    val alarmId: String,
    val expectedUpdatedAtEpochMilli: Long,
    val title: String,
    val effectiveAtEpochMilli: Long,
    /** When it rings again unless answered; 0 for a missed alarm, which does not. */
    val dueAtEpochMilli: Long,
) {
    fun toDataMap(): DataMap = DataMap().apply {
        putString(WearAlarmProtocol.KEY_CHECK_KIND, kind)
        putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, occurrenceId)
        putString(WearAlarmProtocol.KEY_ALARM_ID, alarmId)
        putLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, expectedUpdatedAtEpochMilli)
        putString(WearAlarmProtocol.KEY_TITLE, title)
        putLong(WearAlarmProtocol.KEY_EFFECTIVE_AT, effectiveAtEpochMilli)
        putLong(WearAlarmProtocol.KEY_DUE_AT, dueAtEpochMilli)
    }
}

/**
 * The questions to show on the watch, soonest to ring again first, then missed alarms newest first.
 * Only what the phone itself would still accept an answer to: a check kept while its alarm rings
 * again, one out of re-rings, and anything whose alarm was deleted are left out.
 */
internal fun buildWearPendingChecks(
    wakeChecks: List<Pair<WakeConfirmationEntity, AlarmOccurrence>>,
    missed: List<AlarmOccurrence>,
    titleByAlarmId: Map<String, String>,
): List<WearPendingCheckSnapshot> {
    val done = wakeChecks
        .filter { (check, occurrence) ->
            isWaitingWakeCheck(check, occurrence) && titleByAlarmId.containsKey(check.alarmId)
        }
        .sortedBy { (check, _) -> check.dueAtEpochMilli }
        .map { (check, occurrence) ->
            WearPendingCheckSnapshot(
                kind = WearAlarmProtocol.CHECK_KIND_DONE,
                occurrenceId = check.occurrenceId,
                alarmId = check.alarmId,
                expectedUpdatedAtEpochMilli = check.expectedOccurrenceUpdatedAtEpochMilli,
                title = occurrence.rotationStep?.title ?: titleByAlarmId.getValue(check.alarmId),
                effectiveAtEpochMilli = occurrence.effectiveAt.toEpochMilli(),
                dueAtEpochMilli = check.dueAtEpochMilli,
            )
        }
    val missedChecks = missed
        .filter { titleByAlarmId.containsKey(it.alarmId) }
        .sortedByDescending { it.effectiveAt }
        .map { occurrence ->
            WearPendingCheckSnapshot(
                kind = WearAlarmProtocol.CHECK_KIND_MISSED,
                occurrenceId = occurrence.id,
                alarmId = occurrence.alarmId,
                expectedUpdatedAtEpochMilli = occurrence.updatedAt.toEpochMilli(),
                title = occurrence.rotationStep?.title ?: titleByAlarmId.getValue(occurrence.alarmId),
                effectiveAtEpochMilli = occurrence.effectiveAt.toEpochMilli(),
                dueAtEpochMilli = 0L,
            )
        }
    return (done + missedChecks).take(MAX_WEAR_PENDING_CHECKS)
}

internal const val MAX_WEAR_PENDING_CHECKS = 6

/**
 * Keeps the paired watch's copy of the waiting questions current. Called after every schedule
 * reconcile and whenever a check is made, answered or rings again.
 */
class WearPendingCheckPublisher(
    context: Context,
    private val database: AlarmDatabase = AlarmRuntime.database(context),
) {
    private val applicationContext = context.applicationContext

    /**
     * Sends the list on its own, without the caller waiting: a ring, a dismiss and the schedule
     * lock never wait on Play services for it. Each run reads the database afresh, so whichever
     * run comes last sends the latest state; a run lost with the process is made up by the next
     * reconcile.
     */
    fun request() {
        publishScope.launch { publish() }
    }

    suspend fun publish() {
        runCatching { publishOrThrow() }
            .onFailure { Log.w(TAG, "Unable to publish waiting checks to Wear OS: $it") }
    }

    private suspend fun publishOrThrow() = publishLock.withLock {
        val ringsHere = database.syncDao().isRingEnabledOnThisDevice()
        val checks = if (ringsHere) {
            val titles = database.alarmDao().getAll().associate { it.alarm.id to it.alarm.label }
            buildWearPendingChecks(
                wakeChecks = database.wakeConfirmationDao().getAll().mapNotNull { check ->
                    database.occurrenceDao().getById(check.occurrenceId)
                        ?.let(OccurrenceEntityMapper::toDomain)
                        ?.let { check to it }
                },
                missed = database.occurrenceDao().getMissed().map(OccurrenceEntityMapper::toDomain),
                titleByAlarmId = titles,
            )
        } else {
            emptyList()
        }
        // The same list again is not news: the watch already has it (or will, once Play services
        // syncs the stored item), and a fresh write would only wake it.
        if (checks == lastPublished) return@withLock
        val generatedAt = nextGeneratedAt(System.currentTimeMillis())
        val request = PutDataMapRequest.create(WearAlarmProtocol.PENDING_CHECKS_PATH).apply {
            dataMap.putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            dataMap.putLong(WearAlarmProtocol.KEY_GENERATED_AT, generatedAt)
            dataMap.putDataMapArrayList(
                WearAlarmProtocol.KEY_CHECKS,
                ArrayList(checks.map(WearPendingCheckSnapshot::toDataMap)),
            )
        }.asPutDataRequest().setUrgent()
        val stored = withTimeoutOrNull(PUBLISH_WAIT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                Wearable.getDataClient(applicationContext).putDataItem(request)
                    .addOnSuccessListener { if (continuation.isActive) continuation.resume(true) }
                    .addOnFailureListener { error ->
                        Log.w(TAG, "Wear OS refused the waiting checks: $error")
                        if (continuation.isActive) continuation.resume(false)
                    }
            }
        }
        // Only a write Play services took counts; otherwise the next change or reconcile tries again.
        if (stored == true) {
            lastPublished = checks
            Log.i(TAG, "published ${checks.size} waiting check(s) to Wear OS")
        }
    }

    private companion object {
        const val TAG = "WearPendingChecks"
        const val PUBLISH_WAIT_MILLIS = 5_000L
        val publishLock = Mutex()
        val publishScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var lastPublished: List<WearPendingCheckSnapshot>? = null
        private var lastGeneratedAt = Long.MIN_VALUE

        fun nextGeneratedAt(candidate: Long): Long {
            val next = maxOf(candidate, lastGeneratedAt + 1L)
            lastGeneratedAt = next
            return next
        }
    }
}
