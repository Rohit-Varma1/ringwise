package com.rohitvarma.ringwise.mobile.runtime

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.data.UpcomingAdjustmentPreferences
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps a bounded, durable copy of upcoming occurrences on the paired watch.
 * The watch copies this DataItem into its own storage and can therefore ring
 * even after the phone disconnects or powers off.
 */
class WearOfflineSchedulePublisher(
    context: Context,
    private val database: AlarmDatabase = AlarmRuntime.database(context),
    private val clock: Clock = Clock.systemUTC(),
) {
    private val applicationContext = context.applicationContext
    private val dataClient = Wearable.getDataClient(applicationContext)

    /**
     * Sends the current schedule to the paired watch's offline copy. True once Play services has
     * answered that it took the snapshot; that is not an acknowledgement from the watch itself.
     * False when it refused, did not answer in time, or the snapshot could not be built: the
     * caller should then keep a retry (see [WearScheduleRetry]).
     */
    suspend fun publishCurrentSnapshot(ringingEnabledOnPhone: Boolean): Boolean = runCatching {
        publishOrThrow(ringingEnabledOnPhone)
    }.getOrElse { error ->
        Log.w(TAG, "Unable to publish offline alarm schedule to Wear OS", error)
        false
    }

    private suspend fun publishOrThrow(ringingEnabledOnPhone: Boolean): Boolean {
        // Reconciles can happen within the same wall-clock millisecond after a
        // series of notification actions. A strictly increasing timestamp lets
        // the watch reject an older DataItem even if Play services completes
        // those writes out of order.
        val generatedAt = Instant.ofEpochMilli(nextGeneratedAt(clock.instant().toEpochMilli()))
        val snooze = SnoozePreferences(applicationContext).load()
        val upcomingAdjustmentMinutes = UpcomingAdjustmentPreferences(applicationContext).load()
        val rows = if (ringingEnabledOnPhone) {
            AlarmRuntime.upcomingAlarmController(applicationContext, clock)
                .load(MAX_OCCURRENCES)
        } else {
            emptyList()
        }
        val activeIds = if (ringingEnabledOnPhone) {
            database.occurrenceDao().getAllActive()
                .map(OccurrenceEntityMapper::toDomain)
                .mapTo(mutableSetOf()) { it.id }
        } else {
            emptySet()
        }
        val snapshot = buildWearOfflineSchedulePayload(
            rows = rows,
            activeOccurrenceIds = activeIds,
            horizonThrough = generatedAt.plus(HORIZON),
        )
        val request = PutDataMapRequest.create(WearAlarmProtocol.OFFLINE_SCHEDULE_PATH).apply {
            dataMap.putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            dataMap.putLong(WearAlarmProtocol.KEY_GENERATED_AT, generatedAt.toEpochMilli())
            dataMap.putLong(
                WearAlarmProtocol.KEY_HORIZON_THROUGH,
                generatedAt.plus(HORIZON).toEpochMilli(),
            )
            dataMap.putIntegerArrayList(
                WearAlarmProtocol.KEY_SNOOZE_CHOICES,
                ArrayList(snooze.choices),
            )
            dataMap.putInt(
                WearAlarmProtocol.KEY_MAX_SNOOZES,
                snooze.maxSnoozes ?: UNLIMITED_SNOOZES,
            )
            dataMap.putInt(
                WearAlarmProtocol.KEY_UPCOMING_ADJUSTMENT_MINUTES,
                upcomingAdjustmentMinutes,
            )
            dataMap.putBoolean(WearAlarmProtocol.KEY_CAN_UNDO_SKIP, true)
            // The watch's dial stops here, so it never offers a move this build would refuse.
            dataMap.putInt(
                WearAlarmProtocol.KEY_MOVE_LATER_MAX_MINUTES,
                WearAlarmProtocol.MOVE_LATER_MINUTES.max(),
            )
            // Always write the key. An empty map explicitly clears an older
            // next-alarm summary while remaining safe for older watch builds.
            dataMap.putDataMap(
                WearAlarmProtocol.KEY_NEXT_ALARM,
                snapshot.nextAlarm?.toDataMap() ?: DataMap(),
            )
            dataMap.putDataMapArrayList(
                WearAlarmProtocol.KEY_OCCURRENCES,
                ArrayList(snapshot.offlineOccurrences.map(WearOfflineOccurrenceSnapshot::toDataMap)),
            )
        }.asPutDataRequest().setUrgent()
        // The wait for Play services' answer is bounded: this runs inside the lock every alarm
        // change takes, so a call that never answered would hold up all of them. Giving up the
        // wait does not cancel the request; the caller retries all the same.
        val answered = withTimeoutOrNull(PUBLISH_WAIT_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                dataClient.putDataItem(request)
                    .addOnSuccessListener {
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                    .addOnFailureListener { error ->
                        if (continuation.isActive) continuation.resumeWithException(error)
                        else Log.w(TAG, "Wear OS refused the offline alarm schedule after the wait ended", error)
                    }
            }
        }
        if (answered == null) Log.w(TAG, "No answer from Wear OS after ${PUBLISH_WAIT_MILLIS}ms; not waiting longer")
        return answered != null
    }

    private companion object {
        const val TAG = "WearOfflineSchedule"
        const val MAX_OCCURRENCES = 256
        const val UNLIMITED_SNOOZES = -1

        /** About ten times what a publish normally takes on the phone. */
        const val PUBLISH_WAIT_MILLIS = 5_000L
        val HORIZON: Duration = Duration.ofDays(7)
        private var lastGeneratedAtEpochMilli: Long = Long.MIN_VALUE

        @Synchronized
        fun nextGeneratedAt(candidateEpochMilli: Long): Long {
            val next = maxOf(candidateEpochMilli, lastGeneratedAtEpochMilli + 1L)
            lastGeneratedAtEpochMilli = next
            return next
        }
    }
}

internal data class WearOfflineSchedulePayload(
    val nextAlarm: WearOfflineOccurrenceSnapshot?,
    val offlineOccurrences: List<WearOfflineOccurrenceSnapshot>,
)

internal data class WearOfflineOccurrenceSnapshot(
    val backupId: String,
    val occurrenceId: String,
    val alarmId: String,
    val alarmRevision: Long,
    val scheduledAt: Instant,
    val effectiveAt: Instant,
    val expectedUpdatedAt: Instant,
    val title: String,
    val snoozeCount: Int,
    /** When the alarm next rings after this occurrence; null for a one-time alarm. */
    val nextScheduledAt: Instant? = null,
) {
    fun toDataMap(): DataMap = DataMap().apply {
        putString(WearAlarmProtocol.KEY_BACKUP_ID, backupId)
        putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, occurrenceId)
        putString(WearAlarmProtocol.KEY_ALARM_ID, alarmId)
        putLong(WearAlarmProtocol.KEY_ALARM_REVISION, alarmRevision)
        putLong(WearAlarmProtocol.KEY_SCHEDULED_AT, scheduledAt.toEpochMilli())
        putLong(WearAlarmProtocol.KEY_EFFECTIVE_AT, effectiveAt.toEpochMilli())
        putLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, expectedUpdatedAt.toEpochMilli())
        putString(WearAlarmProtocol.KEY_TITLE, title)
        putInt(WearAlarmProtocol.KEY_SNOOZE_COUNT, snoozeCount)
        nextScheduledAt?.let { putLong(WearAlarmProtocol.KEY_NEXT_SCHEDULED_AT, it.toEpochMilli()) }
    }
}

/** Applies the real persisted rotation cursor to future preview rows. */
internal fun buildWearOfflineSnapshots(
    rows: List<UpcomingAlarmRow>,
    activeOccurrenceIds: Set<String>,
): List<WearOfflineOccurrenceSnapshot> {
    val titleByBackupId = mutableMapOf<String, String>()
    rows.groupBy { it.alarm.id }.values.forEach { alarmRows ->
        val sorted = alarmRows.sortedBy { it.occurrence.scheduledAt }
        val alarm = sorted.first().alarm
        val rotationPlan = alarm.rotationPlan
        var futureRotationPosition = alarm.rotationPosition
        sorted.forEach { row ->
            val occurrence = row.occurrence
            val backupId = wearBackupId(alarm.id, occurrence.scheduledAt)
            val isPersistedActive = occurrence.id in activeOccurrenceIds
            val title = when {
                rotationPlan == null -> alarm.label
                isPersistedActive -> occurrence.rotationStep?.title ?: alarm.label
                else -> rotationPlan.stepAt(futureRotationPosition).title
            }
            titleByBackupId[backupId] = title
            if (!isPersistedActive && rotationPlan?.advanceMode == RotationAdvanceMode.EACH_OCCURRENCE) {
                futureRotationPosition += 1
            }
        }
    }
    return rows.map { row ->
        val occurrence = row.occurrence
        val backupId = wearBackupId(row.alarm.id, occurrence.scheduledAt)
        WearOfflineOccurrenceSnapshot(
            backupId = backupId,
            occurrenceId = occurrence.id,
            alarmId = row.alarm.id,
            alarmRevision = occurrence.alarmRevision,
            scheduledAt = occurrence.scheduledAt,
            effectiveAt = occurrence.effectiveAt,
            expectedUpdatedAt = occurrence.updatedAt,
            title = titleByBackupId[backupId] ?: row.alarm.label,
            snoozeCount = occurrence.snoozeCount,
            // The same rule the phone's own move uses to refuse crossing the next ring.
            nextScheduledAt = NextOccurrenceCalculator.nextAfter(row.alarm.schedule, occurrence.scheduledAt),
        )
    }
}

/**
 * Keeps display accuracy separate from offline ringing coverage. The first
 * snapshot is the true next phone alarm with no time horizon; only the bounded
 * list is eligible to ring independently on the watch.
 */
internal fun buildWearOfflineSchedulePayload(
    rows: List<UpcomingAlarmRow>,
    activeOccurrenceIds: Set<String>,
    horizonThrough: Instant,
): WearOfflineSchedulePayload {
    val snapshots = buildWearOfflineSnapshots(rows, activeOccurrenceIds)
    val ordered = snapshots.sortedWith(
        compareBy<WearOfflineOccurrenceSnapshot>(
            WearOfflineOccurrenceSnapshot::effectiveAt,
            WearOfflineOccurrenceSnapshot::scheduledAt,
            WearOfflineOccurrenceSnapshot::alarmId,
        ),
    )
    return WearOfflineSchedulePayload(
        nextAlarm = ordered.firstOrNull(),
        offlineOccurrences = ordered.filter { it.effectiveAt <= horizonThrough },
    )
}

internal fun wearBackupId(alarmId: String, scheduledAt: Instant): String =
    "$alarmId:${scheduledAt.toEpochMilli()}"
