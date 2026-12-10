package com.rohitvarma.ringwise.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.WearAlarmProtocol

object WearOfflineScheduleDataHandler {
    fun refresh(context: Context) {
        Wearable.getDataClient(context.applicationContext).dataItems
            .addOnSuccessListener { buffer ->
                try {
                    buffer.asSequence()
                        .filter { it.uri.path == WearAlarmProtocol.OFFLINE_SCHEDULE_PATH }
                        .maxByOrNull { item ->
                            runCatching {
                                DataMapItem.fromDataItem(item).dataMap.getLong(
                                    WearAlarmProtocol.KEY_GENERATED_AT,
                                    Long.MIN_VALUE,
                                )
                            }.getOrDefault(Long.MIN_VALUE)
                        }
                        ?.let { apply(context, it) }
                } finally {
                    buffer.release()
                }
            }
            .addOnFailureListener { error ->
                Log.w(TAG, "Unable to refresh offline alarm schedule", error)
            }
    }

    fun apply(context: Context, dataItem: DataItem) {
        val data = runCatching { DataMapItem.fromDataItem(dataItem).dataMap }
            .onFailure { Log.w(TAG, "Ignoring malformed offline alarm schedule", it) }
            .getOrNull()
            ?: return
        apply(context, data)
    }

    internal fun apply(context: Context, data: DataMap) {
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            return
        }
        val generatedAt = data.getLong(WearAlarmProtocol.KEY_GENERATED_AT, Long.MIN_VALUE)
        if (generatedAt == Long.MIN_VALUE) return
        val horizonThrough = data.getLong(WearAlarmProtocol.KEY_HORIZON_THROUGH, generatedAt)
        val choices = data.getIntegerArrayList(WearAlarmProtocol.KEY_SNOOZE_CHOICES)
            ?.filter { it in 1..180 }
            ?.distinct()
            .orEmpty()
            .ifEmpty { listOf(5, 10, 15, 20, 30) }
        val maxSnoozes = data.getInt(WearAlarmProtocol.KEY_MAX_SNOOZES, UNLIMITED_SNOOZES)
            .takeUnless { it == UNLIMITED_SNOOZES }
        val upcomingAdjustmentMinutes = normalizeUpcomingAdjustmentMinutes(
            data.getInt(
                WearAlarmProtocol.KEY_UPCOMING_ADJUSTMENT_MINUTES,
                DEFAULT_UPCOMING_ADJUSTMENT_MINUTES,
            ),
        )
        val occurrences = data.getDataMapArrayList(WearAlarmProtocol.KEY_OCCURRENCES)
            .orEmpty()
            .asSequence()
            .mapNotNull(::parseOccurrence)
            .filterNot { occurrence ->
                WearPhoneClearStore.blocks(
                    context = context,
                    occurrenceId = occurrence.occurrenceId,
                    candidateExpectedUpdatedAtEpochMilli = occurrence.expectedUpdatedAtEpochMilli,
                )
            }
            .distinctBy(WearOfflineOccurrence::backupId)
            .sortedBy(WearOfflineOccurrence::effectiveAtEpochMilli)
            .take(MAX_OCCURRENCES)
            .toList()
        val nextAlarm = data.getDataMap(WearAlarmProtocol.KEY_NEXT_ALARM)
            ?.let(::parseOccurrence)
            ?.takeUnless { occurrence ->
                WearPhoneClearStore.blocks(
                    context = context,
                    occurrenceId = occurrence.occurrenceId,
                    candidateExpectedUpdatedAtEpochMilli = occurrence.expectedUpdatedAtEpochMilli,
                )
            }
            // A new watch remains useful with an older phone build that does
            // not publish the optional unbounded summary yet.
            ?: occurrences.firstOrNull()
        if (
            WearOfflineScheduleStore.replacePhoneSnapshot(
                context = context,
                generatedAtEpochMilli = generatedAt,
                horizonThroughEpochMilli = horizonThrough,
                configuration = WearOfflineScheduleConfiguration(
                    choices,
                    maxSnoozes,
                    upcomingAdjustmentMinutes,
                    // An older phone omits it and only accepts the dial's old stops.
                    normalizeMoveLaterMaxMinutes(data.getInt(WearAlarmProtocol.KEY_MOVE_LATER_MAX_MINUTES,
                        WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES)),
                    data.getBoolean(WearAlarmProtocol.KEY_CAN_UNDO_SKIP, false),
                ),
                phoneOccurrences = occurrences,
                nextAlarm = nextAlarm,
            )
        ) {
            WearOfflineAlarmScheduler.reschedule(context)
            // A schedule just arrived, so the phone is in reach: a backup ring still waiting for
            // its answer, or ringing without one, is asked about again.
            WearBackupRingCheck.askAgainIfUnanswered(context)
        }
    }

    internal fun parseOccurrence(data: DataMap): WearOfflineOccurrence? {
        val backupId = data.getString(WearAlarmProtocol.KEY_BACKUP_ID)
            ?.takeIf(String::isNotBlank)
            ?: return null
        val occurrenceId = data.getString(WearAlarmProtocol.KEY_OCCURRENCE_ID)
            ?.takeIf(String::isNotBlank)
            ?: return null
        val alarmId = data.getString(WearAlarmProtocol.KEY_ALARM_ID)
            ?.takeIf(String::isNotBlank)
            ?: return null
        val scheduledAt = data.getLong(WearAlarmProtocol.KEY_SCHEDULED_AT, 0L)
        val effectiveAt = data.getLong(WearAlarmProtocol.KEY_EFFECTIVE_AT, 0L)
        val title = data.getString(WearAlarmProtocol.KEY_TITLE)?.takeIf(String::isNotBlank)
            ?: return null
        if (scheduledAt <= 0L || effectiveAt <= 0L) return null
        return WearOfflineOccurrence(
            backupId = backupId,
            occurrenceId = occurrenceId,
            alarmId = alarmId,
            alarmRevision = data.getLong(WearAlarmProtocol.KEY_ALARM_REVISION, 0L),
            scheduledAtEpochMilli = scheduledAt,
            effectiveAtEpochMilli = effectiveAt,
            expectedUpdatedAtEpochMilli = data.getLong(
                WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
                Long.MIN_VALUE,
            ),
            title = title,
            snoozeCount = data.getInt(WearAlarmProtocol.KEY_SNOOZE_COUNT, 0).coerceAtLeast(0),
            // Only a time after this occurrence can be its alarm's next ring.
            nextScheduledAtEpochMilli = data.getLong(WearAlarmProtocol.KEY_NEXT_SCHEDULED_AT, 0L)
                .takeIf { it > scheduledAt },
        )
    }

    private const val UNLIMITED_SNOOZES = -1
    private const val MAX_OCCURRENCES = 256
    private const val TAG = "WearOfflineSchedule"
}
