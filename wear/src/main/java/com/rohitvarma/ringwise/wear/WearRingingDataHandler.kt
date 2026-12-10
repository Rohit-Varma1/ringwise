package com.rohitvarma.ringwise.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.rohitvarma.ringwise.core.WearAlarmProtocol

class WearRingingListenerService : WearableListenerService() {
    override fun onCreate() {
        super.onCreate()
        WearNextAlarmSurfaceUpdater.initialize(this)
        WearPhoneConnectionMonitor.refresh(this)
    }

    override fun onCapabilityChanged(capabilityInfo: CapabilityInfo) {
        if (capabilityInfo.name == WearPhoneConnectionMonitor.PHONE_CAPABILITY) {
            WearPhoneConnectionMonitor.update(capabilityInfo)
            if (capabilityInfo.nodes.isNotEmpty()) WearBackupRingCheck.askAgainIfUnanswered(this)
        }
    }

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        dataEvents.forEach { event ->
            when (event.dataItem.uri.path) {
                WearAlarmProtocol.RINGING_STATE_PATH -> when (event.type) {
                    DataEvent.TYPE_CHANGED -> WearRingingDataHandler.apply(this, event.dataItem)
                    DataEvent.TYPE_DELETED -> WearRingingDataHandler.clear(
                        this,
                        System.currentTimeMillis(),
                    )
                }
                WearAlarmProtocol.OFFLINE_SCHEDULE_PATH -> if (event.type == DataEvent.TYPE_CHANGED) {
                    WearOfflineScheduleDataHandler.apply(this, event.dataItem)
                }
                WearAlarmProtocol.PENDING_CHECKS_PATH -> if (event.type == DataEvent.TYPE_CHANGED) {
                    WearPendingCheckDataHandler.apply(this, event.dataItem)
                }
            }
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            WearAlarmProtocol.VOICE_ALARM_RESULT_MESSAGE_PATH -> {
                applyVoiceAlarmResult(messageEvent)
                return
            }
            WearAlarmProtocol.UPCOMING_ACTION_RESULT_MESSAGE_PATH -> {
                applyUpcomingActionResult(messageEvent)
                return
            }
            WearAlarmProtocol.CHECK_ANSWER_RESULT_MESSAGE_PATH -> {
                applyCheckAnswerResult(messageEvent)
                return
            }
            WearAlarmProtocol.BACKUP_RING_CHECK_RESULT_MESSAGE_PATH -> {
                runCatching { DataMap.fromByteArray(messageEvent.data) }
                    .onFailure { Log.w(TAG, "Ignoring malformed backup ring check answer", it) }
                    .getOrNull()
                    ?.let { WearBackupRingCheck.applyResult(this, it) }
                return
            }
        }
        if (messageEvent.path != WearAlarmProtocol.RINGING_MESSAGE_PATH) return
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed immediate ringing state", it) }
            .getOrNull()
            ?: return
        WearRingingDataHandler.apply(this, data)
    }

    private fun applyVoiceAlarmResult(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed voice alarm result", it) }
            .getOrNull()
            ?: return
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            return
        }
        val requestId = data.getString(WearAlarmProtocol.KEY_REQUEST_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        WearVoiceAlarmStore.applyResult(
            requestId = requestId,
            success = data.getBoolean(WearAlarmProtocol.KEY_SUCCESS, false),
            message = data.getString(WearAlarmProtocol.KEY_RESULT_MESSAGE)
                ?.takeIf(String::isNotBlank)
                ?: "Alarm result unavailable",
            followUp = data.getBoolean(WearAlarmProtocol.KEY_FOLLOW_UP, false),
        )
    }

    private fun applyCheckAnswerResult(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed check answer result", it) }
            .getOrNull()
            ?: return
        val requestId = data.getString(WearAlarmProtocol.KEY_REQUEST_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        val success = data.getBoolean(WearAlarmProtocol.KEY_SUCCESS, false)
        Log.i(TAG, "phone answered a check answer: success=$success")
        WearCheckAnswerStore.applyResult(
            requestId = requestId,
            success = success,
            message = data.getString(WearAlarmProtocol.KEY_RESULT_MESSAGE)
                ?.takeIf(String::isNotBlank)
                ?: "No result from the phone",
        )
    }

    private fun applyUpcomingActionResult(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed upcoming-alarm action result", it) }
            .getOrNull()
            ?: return
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            return
        }
        val requestId = data.getString(WearAlarmProtocol.KEY_REQUEST_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        WearUpcomingAlarmActionStore.applyResult(
            requestId = requestId,
            success = data.getBoolean(WearAlarmProtocol.KEY_SUCCESS, false),
            message = data.getString(WearAlarmProtocol.KEY_RESULT_MESSAGE)
                ?.takeIf(String::isNotBlank)
                ?: "Alarm result unavailable",
        )
    }

    private companion object {
        const val TAG = "WearRingingListener"
    }
}

object WearRingingDataHandler {
    fun refresh(context: Context) {
        Wearable.getDataClient(context.applicationContext).dataItems
            .addOnSuccessListener { buffer ->
                try {
                    buffer
                        .asSequence()
                        .filter { it.uri.path == WearAlarmProtocol.RINGING_STATE_PATH }
                        .maxByOrNull { item ->
                            runCatching {
                                DataMapItem.fromDataItem(item).dataMap.getLong(
                                    WearAlarmProtocol.KEY_CHANGED_AT,
                                    Long.MIN_VALUE,
                                )
                            }.getOrDefault(Long.MIN_VALUE)
                        }
                        // A resume re-reads the stored item; its usual "already applied" is not news.
                        ?.let { apply(context, it, logRejection = false) }
                } finally {
                    buffer.release()
                }
            }
            .addOnFailureListener { error ->
                Log.w(TAG, "Unable to refresh phone alarm state", error)
            }
    }

    fun apply(context: Context, dataItem: DataItem, logRejection: Boolean = true) {
        val data = runCatching { DataMapItem.fromDataItem(dataItem).dataMap }
            .onFailure { Log.w(TAG, "Ignoring malformed ringing state", it) }
            .getOrNull()
            ?: return
        apply(context, data, logRejection)
    }

    internal fun apply(context: Context, data: DataMap, logRejection: Boolean = true) {
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            return
        }
        val changedAt = data.getLong(WearAlarmProtocol.KEY_CHANGED_AT, Long.MIN_VALUE)
        if (!data.getBoolean(WearAlarmProtocol.KEY_ACTIVE, false)) {
            clear(
                context = context,
                changedAtEpochMilli = changedAt,
                occurrenceId = data.getString(WearAlarmProtocol.KEY_OCCURRENCE_ID)
                    ?.takeIf(String::isNotBlank),
                expectedUpdatedAtEpochMilli = data.getLong(
                    WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
                    Long.MIN_VALUE,
                ),
            )
            return
        }
        val occurrenceId = data.getString(WearAlarmProtocol.KEY_OCCURRENCE_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        val choices = data.getIntegerArrayList(WearAlarmProtocol.KEY_SNOOZE_CHOICES)
            ?.filter { it in 1..180 }
            ?.distinct()
            .orEmpty()
        if (choices.isEmpty()) return
        val wakeConfirmationEnabled = data.getBoolean(
            WearAlarmProtocol.KEY_WAKE_CONFIRMATION_ENABLED,
            false,
        )
        val wakeConfirmationDelayMinutes = data.getInt(
            WearAlarmProtocol.KEY_WAKE_CONFIRMATION_DELAY_MINUTES,
            -1,
        ).takeIf { wakeConfirmationEnabled && it in 1..180 }
        val state = WearRingingState(
            occurrenceId = occurrenceId,
            backupId = data.getString(WearAlarmProtocol.KEY_BACKUP_ID)
                ?.takeIf(String::isNotBlank)
                ?: occurrenceId,
            alarmId = data.getString(WearAlarmProtocol.KEY_ALARM_ID).orEmpty(),
            alarmRevision = data.getLong(WearAlarmProtocol.KEY_ALARM_REVISION, 0L),
            scheduledAtEpochMilli = data.getLong(WearAlarmProtocol.KEY_SCHEDULED_AT, 0L),
            expectedUpdatedAtEpochMilli = data.getLong(
                WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
                Long.MIN_VALUE,
            ),
            effectiveAtEpochMilli = data.getLong(WearAlarmProtocol.KEY_EFFECTIVE_AT, 0L),
            title = data.getString(WearAlarmProtocol.KEY_TITLE)?.takeIf(String::isNotBlank)
                ?: "Alarm",
            sameTimeTotal = data.getInt(WearAlarmProtocol.KEY_SAME_TIME_TOTAL, 1)
                .coerceAtLeast(1),
            sameTimeOtherTitles = data.getStringArrayList(
                WearAlarmProtocol.KEY_SAME_TIME_TITLES,
            )?.filter(String::isNotBlank)?.distinct().orEmpty(),
            snoozeChoicesMinutes = choices,
            snoozeCount = data.getInt(WearAlarmProtocol.KEY_SNOOZE_COUNT, 0),
            maxSnoozes = data.getInt(WearAlarmProtocol.KEY_MAX_SNOOZES, -1)
                .takeUnless { it == -1 },
            snoozeAllowed = data.getBoolean(WearAlarmProtocol.KEY_SNOOZE_ALLOWED, true),
            offlineBackup = data.getBoolean(WearAlarmProtocol.KEY_OFFLINE_BACKUP, false),
            changedAtEpochMilli = changedAt,
            reringCheck = data.getBoolean(WearAlarmProtocol.KEY_RERING_CHECK, false),
            wakeConfirmationDelayMinutes = wakeConfirmationDelayMinutes,
            wakeConfirmationMaxRerings = data.getInt(
                WearAlarmProtocol.KEY_WAKE_CONFIRMATION_MAX_RERINGS,
                0,
            ).takeIf { wakeConfirmationDelayMinutes != null && it > 0 } ?: 0,
        )
        WearAlarmStateTransition.run {
            val clearedThroughExpectedUpdatedAt = WearPhoneClearStore.blockingExpectedUpdatedAt(
                context = context,
                occurrenceId = state.occurrenceId,
                candidateExpectedUpdatedAtEpochMilli = state.expectedUpdatedAtEpochMilli,
            )
            if (clearedThroughExpectedUpdatedAt != null) {
                val currentBeforeClear = WearRingingStore.state.value
                WearOfflineScheduleStore.removeClearedFromPhone(
                    context = context,
                    occurrenceId = state.occurrenceId,
                    expectedUpdatedAtEpochMilli = clearedThroughExpectedUpdatedAt,
                )
                val cleared = WearRingingStore.clearMatchingPhoneOccurrence(
                    context = context,
                    occurrenceId = state.occurrenceId,
                    expectedUpdatedAtEpochMilli = clearedThroughExpectedUpdatedAt,
                    changedAtEpochMilli = changedAt,
                )
                if (cleared || currentBeforeClear == null) {
                    WearAlarmNotifications.cancelRinging(context)
                }
                WearOfflineAlarmScheduler.reschedule(context)
                return@run
            }
            if (!state.offlineBackup) {
                WearOfflineScheduleStore.remove(context, state.backupId)
                WearOfflineAlarmScheduler.cancel(context)
            }
            val current = WearRingingStore.state.value
            val lastChangedAt = WearRingingStore.lastChangedAt()
            val decision = WearRingingStore.applyPhoneState(context, state)
            val journal = com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(context)
            // Phone and Watch journals use different wall clocks. This (delivery minus the
            // phone's lead) lines the two journals up when reading a ring afterwards.
            val timing = "watchClockMinusPhoneChangedAt=${System.currentTimeMillis() - changedAt}ms; " +
                "occurrence=$occurrenceId"
            when (decision) {
                PhoneRingingDecision.ACCEPT_NEWER, PhoneRingingDecision.TAKE_OVER_BACKUP -> {
                    journal.record(
                        if (decision == PhoneRingingDecision.TAKE_OVER_BACKUP) {
                            "Phone ringing state took over the watch backup ring; $timing; " +
                                "backupChangedAt=$lastChangedAt; phoneChangedAt=$changedAt"
                        } else {
                            "Phone ringing state received; $timing"
                        },
                    )
                    WearAlarmNotifications.showRinging(context, WearRingingStore.state.value ?: state)
                    WearAlarmNotifications.openRingingScreen(context)
                }
                PhoneRingingDecision.DUPLICATE -> Unit
                PhoneRingingDecision.REJECT_OLDER, PhoneRingingDecision.REJECT_STALE_REVISION -> if (logRejection) {
                    journal.record(
                        "Phone ringing state ignored ($decision); $timing; phoneChangedAt=$changedAt; " +
                            "lastChangedAt=$lastChangedAt; current=${current?.let {
                                "${if (it.offlineBackup) "backup" else "live"}:${it.occurrenceId}; " +
                                    "currentRevision=${it.expectedUpdatedAtEpochMilli}/${it.alarmRevision}"
                            } ?: "none"}; phoneRevision=${state.expectedUpdatedAtEpochMilli}/${state.alarmRevision}",
                    )
                }
            }
        }
    }

    fun clear(
        context: Context,
        changedAtEpochMilli: Long,
        occurrenceId: String? = null,
        expectedUpdatedAtEpochMilli: Long = Long.MIN_VALUE,
    ) {
        WearAlarmStateTransition.run {
            val targetOccurrenceId = occurrenceId?.takeIf {
                expectedUpdatedAtEpochMilli != Long.MIN_VALUE
            }
            val currentBeforeClear = WearRingingStore.state.value
            if (targetOccurrenceId != null) {
                WearPhoneClearStore.record(
                    context = context,
                    occurrenceId = targetOccurrenceId,
                    expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
                )
                WearOfflineScheduleStore.removeClearedFromPhone(
                    context = context,
                    occurrenceId = targetOccurrenceId,
                    expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
                )
            }
            val cleared = if (targetOccurrenceId != null) {
                WearRingingStore.clearMatchingPhoneOccurrence(
                    context = context,
                    occurrenceId = targetOccurrenceId,
                    expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
                    changedAtEpochMilli = changedAtEpochMilli,
                )
            } else {
                WearRingingStore.clear(context, changedAtEpochMilli)
            }
            if (cleared || currentBeforeClear == null) {
                WearAlarmNotifications.cancelRinging(context)
            }
            if (targetOccurrenceId != null) WearOfflineAlarmScheduler.cancel(context)
            WearOfflineAlarmScheduler.reschedule(context)
        }
    }

    private const val TAG = "WearRingingData"
}
