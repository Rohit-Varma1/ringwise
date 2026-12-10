package com.rohitvarma.ringwise.mobile.runtime

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.rohitvarma.ringwise.core.RingingVoiceCommandParser
import com.rohitvarma.ringwise.core.RingingVoiceDiagnostics
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import com.rohitvarma.ringwise.mobile.ScheduleKind
import com.rohitvarma.ringwise.mobile.VoiceAlarmDraftFactory
import com.rohitvarma.ringwise.mobile.VoiceTranscriptAlarmParser
import com.rohitvarma.ringwise.mobile.VoiceTranscriptParseResult
import com.rohitvarma.ringwise.mobile.VoiceTranscriptRefiner
import com.rohitvarma.ringwise.mobile.VoiceVocabulary
import com.rohitvarma.ringwise.mobile.resolveVoiceTranscript
import com.rohitvarma.ringwise.mobile.voiceAlarmJournalLine
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class WearCommandListenerService : WearableListenerService() {
    override fun onDataChanged(dataEvents: DataEventBuffer) {
        dataEvents.forEach { event ->
            val path = event.dataItem.uri.path.orEmpty()
            if (
                event.type != DataEvent.TYPE_CHANGED ||
                !path.startsWith(WearAlarmProtocol.OFFLINE_ACTION_PATH_PREFIX)
            ) {
                return@forEach
            }
            val data = runCatching { DataMapItem.fromDataItem(event.dataItem).dataMap }
                .onFailure { Log.w(TAG, "Ignoring malformed durable Wear OS action", it) }
                .getOrNull()
            if (data != null) dispatchRingingAction(data, offlineAction = true)
            Wearable.getDataClient(this).deleteDataItems(event.dataItem.uri)
                .addOnFailureListener { error ->
                    Log.w(TAG, "Unable to acknowledge durable Wear OS action", error)
                }
        }
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            WearAlarmProtocol.ACTION_MESSAGE_PATH -> handleRingingAction(messageEvent)
            WearAlarmProtocol.VOICE_ALARM_MESSAGE_PATH -> handleVoiceAlarm(messageEvent)
            WearAlarmProtocol.VOICE_TRANSCRIPT_MESSAGE_PATH -> handleVoiceTranscript(messageEvent)
            WearAlarmProtocol.UPCOMING_ACTION_MESSAGE_PATH -> handleUpcomingAction(messageEvent)
            WearAlarmProtocol.SCHEDULE_REFRESH_MESSAGE_PATH -> refreshWearSchedule()
            WearAlarmProtocol.CHECK_ANSWER_MESSAGE_PATH -> handleCheckAnswer(messageEvent)
            WearAlarmProtocol.BACKUP_RING_CHECK_MESSAGE_PATH -> handleBackupRingCheck(messageEvent)
        }
    }

    /**
     * The watch is about to ring (or is ringing) from its own copy of the schedule and asks
     * whether that ring is still due. Read-only. Anything that goes wrong here sends no answer,
     * and the watch then rings as it did before it could ask.
     */
    private fun handleBackupRingCheck(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed backup ring check", it) }
            .getOrNull()
            ?: return
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) return
        val requestId = data.getString(WearAlarmProtocol.KEY_REQUEST_ID)?.takeIf(String::isNotBlank) ?: return
        val question = WearBackupRingQuestion(
            backupId = data.getString(WearAlarmProtocol.KEY_BACKUP_ID)?.takeIf(String::isNotBlank) ?: return,
            alarmId = data.getString(WearAlarmProtocol.KEY_ALARM_ID)?.takeIf(String::isNotBlank) ?: return,
            alarmRevision = data.getLong(WearAlarmProtocol.KEY_ALARM_REVISION, 0L),
            scheduledAtEpochMilli = data.getLong(WearAlarmProtocol.KEY_SCHEDULED_AT, 0L)
                .takeIf { it > 0L } ?: return,
        )
        val verdict = runCatching {
            runBlocking { WearBackupRingChecker(this@WearCommandListenerService).answer(question) }
        }.onFailure { Log.w(TAG, "Unable to answer a backup ring check", it) }
            .getOrNull()
            ?: return
        Log.i(TAG, "backup ring check for ${question.backupId}: $verdict")
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_REQUEST_ID, requestId)
            putString(WearAlarmProtocol.KEY_BACKUP_ID, question.backupId)
            // Sent back as asked, so the watch can tell an answer about an older copy of the ring.
            putLong(
                WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
                data.getLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, Long.MIN_VALUE),
            )
            when (verdict) {
                WearBackupRingVerdict.Ring -> putString(WearAlarmProtocol.KEY_VERDICT, WearAlarmProtocol.VERDICT_RING)
                is WearBackupRingVerdict.Quiet -> {
                    putString(WearAlarmProtocol.KEY_VERDICT, WearAlarmProtocol.VERDICT_QUIET)
                    putString(WearAlarmProtocol.KEY_RESULT_MESSAGE, verdict.reason)
                }
                is WearBackupRingVerdict.Later -> {
                    putString(WearAlarmProtocol.KEY_VERDICT, WearAlarmProtocol.VERDICT_LATER)
                    putString(WearAlarmProtocol.KEY_RESULT_MESSAGE, "moved to a later time on the phone")
                    putDataMap(WearAlarmProtocol.KEY_OCCURRENCE, verdict.occurrence.toDataMap())
                }
            }
        }.toByteArray()
        Wearable.getMessageClient(this)
            .sendMessage(messageEvent.sourceNodeId, WearAlarmProtocol.BACKUP_RING_CHECK_RESULT_MESSAGE_PATH, payload)
            .addOnFailureListener { error -> Log.w(TAG, "Unable to send a backup ring check's answer", error) }
    }

    private fun handleRingingAction(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed Wear OS alarm command", it) }
            .getOrNull()
            ?: return
        dispatchRingingAction(data, offlineAction = false)
    }

    private fun dispatchRingingAction(data: DataMap, offlineAction: Boolean) {
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            return
        }
        val occurrenceId = data.getString(WearAlarmProtocol.KEY_OCCURRENCE_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        val expectedUpdatedAt = data.getLong(
            WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
            Long.MIN_VALUE,
        )
        val action = ringingActionFromProtocol(
            data.getString(WearAlarmProtocol.KEY_ACTION),
        ) ?: return
        val minutes = data.getInt(WearAlarmProtocol.KEY_MINUTES, 0)
        if (action == AlarmActionReceiver.ACTION_SNOOZE &&
            minutes !in 1..RingingVoiceCommandParser.MAX_SNOOZE_MINUTES
        ) {
            return
        }

        sendBroadcast(
            Intent(this, AlarmActionReceiver::class.java).apply {
                this.action = action
                putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, occurrenceId)
                putExtra(AlarmIntents.EXTRA_EXPECTED_UPDATED_AT, expectedUpdatedAt)
                putExtra(AlarmIntents.EXTRA_MINUTES, minutes)
                putExtra(AlarmIntents.EXTRA_ACTION_SOURCE, ReliabilityEventSource.WATCH.name)
                if (offlineAction) {
                    putExtra(AlarmIntents.EXTRA_OFFLINE_WEAR_ACTION, true)
                    putExtra(
                        AlarmIntents.EXTRA_ALARM_ID,
                        data.getString(WearAlarmProtocol.KEY_ALARM_ID).orEmpty(),
                    )
                    putExtra(
                        AlarmIntents.EXTRA_ALARM_REVISION,
                        data.getLong(WearAlarmProtocol.KEY_ALARM_REVISION, Long.MIN_VALUE),
                    )
                    putExtra(
                        AlarmIntents.EXTRA_SCHEDULED_AT,
                        data.getLong(WearAlarmProtocol.KEY_SCHEDULED_AT, Long.MIN_VALUE),
                    )
                    putExtra(
                        AlarmIntents.EXTRA_ACTION_AT,
                        data.getLong(WearAlarmProtocol.KEY_ACTION_AT, Long.MIN_VALUE),
                    )
                }
            },
        )
    }

    private fun handleVoiceAlarm(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed Wear OS voice alarm", it) }
            .getOrNull()
            ?: return
        val requestId = data.getString(WearAlarmProtocol.KEY_REQUEST_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            sendVoiceAlarmResult(
                nodeId = messageEvent.sourceNodeId,
                requestId = requestId,
                success = false,
                message = "Update Ringwise on both devices",
            )
            return
        }
        val draft = VoiceAlarmDraftFactory.create(
            hour = data.getInt(WearAlarmProtocol.KEY_HOUR, -1),
            minute = data.getInt(WearAlarmProtocol.KEY_ALARM_MINUTE, 0),
            message = data.getString(WearAlarmProtocol.KEY_MESSAGE),
            calendarDays = data.getIntegerArrayList(WearAlarmProtocol.KEY_DAYS).orEmpty(),
        )
        if (draft == null) {
            sendVoiceAlarmResult(
                nodeId = messageEvent.sourceNodeId,
                requestId = requestId,
                success = false,
                message = "Gemini did not provide a valid time",
            )
            return
        }

        runCatching {
            runBlocking {
                AlarmRuntime.repository(this@WearCommandListenerService)
                    .save(draft.toAlarmDefinition())
                AlarmRuntime.reconciler(this@WearCommandListenerService).reconcile()
            }
        }.onSuccess {
            val recurrence = when (draft.scheduleKind) {
                ScheduleKind.DAILY -> "Daily"
                ScheduleKind.WEEKLY -> "Selected days"
                else -> "One time"
            }
            val time = LocalTime.of(draft.hour, draft.minute).format(VOICE_TIME_FORMAT)
            sendVoiceAlarmResult(
                nodeId = messageEvent.sourceNodeId,
                requestId = requestId,
                success = true,
                message = "${draft.label} · $recurrence · $time",
            )
        }.onFailure { error ->
            Log.e(TAG, "Unable to save Wear OS voice alarm", error)
            sendVoiceAlarmResult(
                nodeId = messageEvent.sourceNodeId,
                requestId = requestId,
                success = false,
                message = "Phone could not save the alarm",
            )
        }
    }

    private fun handleVoiceTranscript(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed Wear OS voice transcript", it) }
            .getOrNull()
            ?: return
        val requestId = data.getString(WearAlarmProtocol.KEY_REQUEST_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            sendVoiceAlarmResult(
                nodeId = messageEvent.sourceNodeId,
                requestId = requestId,
                success = false,
                message = "Update Ringwise on both devices",
            )
            return
        }
        val transcript = data.getString(WearAlarmProtocol.KEY_TRANSCRIPT)
            ?.trim()
            ?.takeIf(String::isNotBlank)
        if (transcript == null) {
            sendVoiceAlarmResult(
                nodeId = messageEvent.sourceNodeId,
                requestId = requestId,
                success = false,
                message = "I did not hear an alarm request",
            )
            return
        }

        // The Watch's other guesses let the phone prefer the one with the user's own words.
        val heard = (
            listOf(transcript) + data.getStringArrayList(WearAlarmProtocol.KEY_ALTERNATIVES).orEmpty()
                .map(String::trim)
                .filter(String::isNotBlank)
            ).distinct().take(MAX_VOICE_ALTERNATIVES)
        // An older Watch cannot answer a question, so it is told to say the whole request again.
        val watchCanAnswer = data.containsKey(WearAlarmProtocol.KEY_ANSWERS)
        val answers = data.getStringArrayList(WearAlarmProtocol.KEY_ANSWERS).orEmpty()
            .map(String::trim)
            .filter(String::isNotBlank)
            .take(MAX_VOICE_ANSWERS)

        // The same vocabulary and on-device cleanup as the phone mic; if Gemini Nano is not
        // available to a background service this simply falls back to what the Watch heard.
        val parsed = runBlocking {
            val vocabulary = runCatching {
                VoiceVocabulary.fromLabels(
                    AlarmRuntime.database(this@WearCommandListenerService).alarmDao().getAll()
                        .map { it.alarm.label },
                )
            }.getOrDefault(emptyList())
            val refined = VoiceTranscriptRefiner.refine(heard, vocabulary)
            resolveVoiceTranscript(heard, vocabulary.toSet(), refined, ZonedDateTime.now(), answers)
                .also { Log.i(TAG, "Watch voice alarm resolved from ${it.source}") }
                .also {
                    RingingVoiceDiagnostics(this@WearCommandListenerService)
                        .record(voiceAlarmJournalLine("Watch", heard, refined, it, answers))
                }
                .result
        }
        when (parsed) {
            is VoiceTranscriptParseResult.Failure -> when {
                parsed.asksFollowUp && watchCanAnswer -> sendVoiceAlarmResult(
                    nodeId = messageEvent.sourceNodeId,
                    requestId = requestId,
                    success = false,
                    message = parsed.message,
                    followUp = true,
                )
                else -> {
                    val message = if (parsed.asksFollowUp) {
                        "${parsed.message} Say it all again with the time, like 9 AM or in 20 minutes."
                    } else {
                        parsed.message
                    }
                    sendVoiceAlarmResult(
                        nodeId = messageEvent.sourceNodeId,
                        requestId = requestId,
                        success = false,
                        message = "$message\nHeard: “${transcript.take(MAX_HEARD_LENGTH)}”",
                    )
                }
            }
            is VoiceTranscriptParseResult.Success -> runCatching {
                runBlocking {
                    val repository = AlarmRuntime.repository(this@WearCommandListenerService)
                    parsed.drafts.forEach { draft ->
                        repository.save(draft.toAlarmDefinition())
                    }
                    AlarmRuntime.reconciler(this@WearCommandListenerService).reconcile()
                }
            }.onSuccess {
                sendVoiceAlarmResult(
                    nodeId = messageEvent.sourceNodeId,
                    requestId = requestId,
                    success = true,
                    message = parsed.confirmation,
                )
            }.onFailure { error ->
                Log.e(TAG, "Unable to save Wear OS transcript alarm", error)
                sendVoiceAlarmResult(
                    nodeId = messageEvent.sourceNodeId,
                    requestId = requestId,
                    success = false,
                    message = "Phone could not save the alarm",
                )
            }
        }
    }

    private fun handleUpcomingAction(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed upcoming-alarm action", it) }
            .getOrNull()
            ?: return
        val requestId = data.getString(WearAlarmProtocol.KEY_REQUEST_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            sendUpcomingActionResult(
                nodeId = messageEvent.sourceNodeId,
                requestId = requestId,
                success = false,
                message = "Update Ringwise on both devices",
            )
            return
        }
        val alarmId = data.getString(WearAlarmProtocol.KEY_ALARM_ID)
            ?.takeIf(String::isNotBlank)
        val action = data.getString(WearAlarmProtocol.KEY_ACTION)
        if (alarmId == null || action !in UPCOMING_ACTIONS) {
            sendUpcomingActionResult(
                nodeId = messageEvent.sourceNodeId,
                requestId = requestId,
                success = false,
                message = "That alarm action was incomplete",
            )
            return
        }
        val title = data.getString(WearAlarmProtocol.KEY_TITLE)
            ?.takeIf(String::isNotBlank)
            ?: "alarm"
        val result = runCatching {
            runBlocking {
                when (action) {
                    WearAlarmProtocol.ACTION_SKIP -> {
                        val scheduledAt = data.getLong(
                            WearAlarmProtocol.KEY_SCHEDULED_AT,
                            Long.MIN_VALUE,
                        )
                        if (scheduledAt == Long.MIN_VALUE) {
                            UpcomingAdjustmentResult(false, "That occurrence is no longer available.")
                        } else {
                            AlarmRuntime.upcomingAlarmController(this@WearCommandListenerService)
                                .skip(alarmId, scheduledAt)
                        }
                    }
                    WearAlarmProtocol.ACTION_UNDO_SKIP -> {
                        val scheduledAt = data.getLong(
                            WearAlarmProtocol.KEY_SCHEDULED_AT,
                            Long.MIN_VALUE,
                        )
                        val revision = data.getLong(WearAlarmProtocol.KEY_ALARM_REVISION, Long.MIN_VALUE)
                        // The same restore the phone widget's Undo uses: only that occurrence, only
                        // while the alarm is unchanged and its time is still ahead.
                        val restored = if (scheduledAt == Long.MIN_VALUE || revision == Long.MIN_VALUE) {
                            null
                        } else {
                            AlarmRuntime.skipController(this@WearCommandListenerService)
                                .undoSkipOccurrence(alarmId, Instant.ofEpochMilli(scheduledAt), revision)
                        }
                        if (restored != null) {
                            UpcomingAdjustmentResult(true, "Skip undone. “$title” will ring.")
                        } else {
                            UpcomingAdjustmentResult(false, "That skip can no longer be undone.")
                        }
                    }
                    WearAlarmProtocol.ACTION_DELETE ->
                        AlarmRuntime.upcomingAlarmController(this@WearCommandListenerService)
                            .delete(alarmId)
                    WearAlarmProtocol.ACTION_MOVE_LATER -> {
                        val scheduledAt = data.getLong(
                            WearAlarmProtocol.KEY_SCHEDULED_AT,
                            Long.MIN_VALUE,
                        )
                        val minutes = data.getInt(WearAlarmProtocol.KEY_MINUTES, 0)
                        if (
                            scheduledAt == Long.MIN_VALUE ||
                            minutes !in WearAlarmProtocol.MOVE_LATER_MINUTES
                        ) {
                            UpcomingAdjustmentResult(false, "That time change is no longer available.")
                        } else {
                            AlarmRuntime.upcomingAlarmController(this@WearCommandListenerService)
                                .adjust(alarmId, scheduledAt, minutes)
                        }
                    }
                    WearAlarmProtocol.ACTION_RESTORE_NORMAL -> {
                        val scheduledAt = data.getLong(
                            WearAlarmProtocol.KEY_SCHEDULED_AT,
                            Long.MIN_VALUE,
                        )
                        if (scheduledAt == Long.MIN_VALUE) {
                            UpcomingAdjustmentResult(false, "That time change is no longer available.")
                        } else {
                            AlarmRuntime.upcomingAlarmController(this@WearCommandListenerService)
                                .restore(alarmId, scheduledAt)
                        }
                    }
                    else -> error("Unsupported upcoming-alarm action")
                }
            }
        }.getOrElse { error ->
            Log.e(TAG, "Unable to apply upcoming-alarm action from watch", error)
            UpcomingAdjustmentResult(false, "Phone could not change the alarm")
        }
        val message = when {
            result.changed && action == WearAlarmProtocol.ACTION_SKIP -> "Skipped “$title” once."
            else -> result.message
        }
        sendUpcomingActionResult(
            nodeId = messageEvent.sourceNodeId,
            requestId = requestId,
            success = result.changed,
            message = message,
        )
    }

    /**
     * The watch's answer to one waiting question. It names the occurrence and the version of the
     * question it showed, so a late tap never answers a newer question of the same alarm; the
     * watch says "done" only on this reply.
     */
    private fun handleCheckAnswer(messageEvent: MessageEvent) {
        val data = runCatching { DataMap.fromByteArray(messageEvent.data) }
            .onFailure { Log.w(TAG, "Ignoring malformed check answer", it) }
            .getOrNull()
            ?: return
        val requestId = data.getString(WearAlarmProtocol.KEY_REQUEST_ID)
            ?.takeIf(String::isNotBlank)
            ?: return
        fun reply(success: Boolean, message: String) = sendResult(
            path = WearAlarmProtocol.CHECK_ANSWER_RESULT_MESSAGE_PATH,
            nodeId = messageEvent.sourceNodeId,
            requestId = requestId,
            success = success,
            message = message,
        )
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) {
            reply(false, "Update Ringwise on both devices")
            return
        }
        val occurrenceId = data.getString(WearAlarmProtocol.KEY_OCCURRENCE_ID)?.takeIf(String::isNotBlank)
        val expectedUpdatedAt = data.getLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, Long.MIN_VALUE)
        val kind = data.getString(WearAlarmProtocol.KEY_CHECK_KIND)
        val answer = data.getString(WearAlarmProtocol.KEY_ANSWER)
        val title = data.getString(WearAlarmProtocol.KEY_TITLE)?.takeIf(String::isNotBlank) ?: "alarm"
        if (occurrenceId == null || expectedUpdatedAt == Long.MIN_VALUE) {
            reply(false, "That answer was incomplete")
            return
        }
        val outcome = runCatching {
            runBlocking {
                when (wearCheckAnswerRoute(kind, answer)) {
                    WearCheckAnswerRoute.CONFIRM_DONE ->
                        if (WakeConfirmationController(this@WearCommandListenerService)
                                .confirmAwake(occurrenceId, expectedUpdatedAt, ReliabilityEventSource.WATCH)
                        ) {
                            true to "Done. “$title” won't ask again this time."
                        } else {
                            false to "That check has ended. Nothing was changed."
                        }
                    WearCheckAnswerRoute.MISSED_DONE ->
                        if (MissedAlarmFollowUpController(this@WearCommandListenerService)
                                .markDone(occurrenceId, expectedUpdatedAt, ReliabilityEventSource.WATCH)
                        ) {
                            true to "“$title” marked done."
                        } else {
                            false to "That missed alarm was already answered."
                        }
                    WearCheckAnswerRoute.MISSED_REMIND ->
                        if (MissedAlarmFollowUpController(this@WearCommandListenerService)
                                .remindInTenMinutes(occurrenceId, expectedUpdatedAt, ReliabilityEventSource.WATCH)
                        ) {
                            true to "“$title” rings again in $MISSED_FOLLOW_UP_REMINDER_MINUTES min."
                        } else {
                            false to "That missed alarm was already answered."
                        }
                    null -> false to "Update Ringwise on the phone"
                }
            }
        }.getOrElse { error ->
            Log.e(TAG, "Unable to apply the watch's check answer", error)
            false to "Phone could not save the answer"
        }
        reply(outcome.first, outcome.second)
    }

    private fun refreshWearSchedule() {
        if (!scheduleRefreshRateLimiter.shouldAccept(SystemClock.elapsedRealtime())) {
            Log.d(TAG, "Ignoring repeated Wear OS schedule refresh request")
            return
        }
        runCatching {
            runBlocking {
                AlarmRuntime.reconciler(this@WearCommandListenerService).reconcile()
            }
        }.onFailure { error ->
            Log.w(TAG, "Unable to refresh the Wear OS alarm snapshot", error)
        }
    }

    private fun sendUpcomingActionResult(
        nodeId: String,
        requestId: String,
        success: Boolean,
        message: String,
    ) = sendResult(
        WearAlarmProtocol.UPCOMING_ACTION_RESULT_MESSAGE_PATH,
        nodeId,
        requestId,
        success,
        message,
    )

    private fun sendResult(
        path: String,
        nodeId: String,
        requestId: String,
        success: Boolean,
        message: String,
    ) {
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_REQUEST_ID, requestId)
            putBoolean(WearAlarmProtocol.KEY_SUCCESS, success)
            putString(WearAlarmProtocol.KEY_RESULT_MESSAGE, message)
        }.toByteArray()
        Wearable.getMessageClient(this)
            .sendMessage(nodeId, path, payload)
            .addOnFailureListener { error ->
                Log.w(TAG, "Unable to send a result to the watch ($path)", error)
            }
    }

    private fun sendVoiceAlarmResult(
        nodeId: String,
        requestId: String,
        success: Boolean,
        message: String,
        followUp: Boolean = false,
    ) {
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_REQUEST_ID, requestId)
            putBoolean(WearAlarmProtocol.KEY_SUCCESS, success)
            putString(WearAlarmProtocol.KEY_RESULT_MESSAGE, message)
            putBoolean(WearAlarmProtocol.KEY_FOLLOW_UP, followUp)
        }.toByteArray()
        Wearable.getMessageClient(this)
            .sendMessage(nodeId, WearAlarmProtocol.VOICE_ALARM_RESULT_MESSAGE_PATH, payload)
            .addOnFailureListener { error ->
                Log.w(TAG, "Unable to confirm voice alarm to watch", error)
            }
    }

    private companion object {
        const val TAG = "WearCommandListener"
        const val MAX_HEARD_LENGTH = 72
        const val MAX_VOICE_ANSWERS = 4
        const val MAX_VOICE_ALTERNATIVES = 5
        const val MIN_SCHEDULE_REFRESH_INTERVAL_MILLIS = 5 * 60 * 1_000L
        val scheduleRefreshRateLimiter = WearScheduleRefreshRateLimiter(
            MIN_SCHEDULE_REFRESH_INTERVAL_MILLIS,
        )
        val VOICE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        val UPCOMING_ACTIONS = setOf(
            WearAlarmProtocol.ACTION_SKIP,
            WearAlarmProtocol.ACTION_DELETE,
            WearAlarmProtocol.ACTION_MOVE_LATER,
            WearAlarmProtocol.ACTION_RESTORE_NORMAL,
            WearAlarmProtocol.ACTION_UNDO_SKIP,
        )
    }
}

internal enum class WearCheckAnswerRoute { CONFIRM_DONE, MISSED_DONE, MISSED_REMIND }

/** Which of the phone's own answers a watch answer means; null for one this build does not know. */
internal fun wearCheckAnswerRoute(kind: String?, answer: String?): WearCheckAnswerRoute? = when {
    kind == WearAlarmProtocol.CHECK_KIND_DONE && answer == WearAlarmProtocol.ANSWER_DONE ->
        WearCheckAnswerRoute.CONFIRM_DONE
    kind == WearAlarmProtocol.CHECK_KIND_MISSED && answer == WearAlarmProtocol.ANSWER_DONE ->
        WearCheckAnswerRoute.MISSED_DONE
    kind == WearAlarmProtocol.CHECK_KIND_MISSED && answer == WearAlarmProtocol.ANSWER_REMIND ->
        WearCheckAnswerRoute.MISSED_REMIND
    else -> null
}

internal fun ringingActionFromProtocol(action: String?): String? = when (action) {
    WearAlarmProtocol.ACTION_SNOOZE -> AlarmActionReceiver.ACTION_SNOOZE
    WearAlarmProtocol.ACTION_DISMISS -> AlarmActionReceiver.ACTION_DISMISS
    WearAlarmProtocol.ACTION_DISMISS_DONE -> AlarmActionReceiver.ACTION_DISMISS_DONE
    WearAlarmProtocol.ACTION_DELETE -> AlarmActionReceiver.ACTION_DELETE
    else -> null
}

internal class WearScheduleRefreshRateLimiter(
    private val minimumIntervalMillis: Long,
) {
    private var lastAcceptedAtElapsedRealtime: Long? = null

    init {
        require(minimumIntervalMillis >= 0L)
    }

    @Synchronized
    fun shouldAccept(nowElapsedRealtime: Long): Boolean {
        val lastAccepted = lastAcceptedAtElapsedRealtime
        if (
            lastAccepted != null &&
            nowElapsedRealtime >= lastAccepted &&
            nowElapsedRealtime - lastAccepted < minimumIntervalMillis
        ) {
            return false
        }
        lastAcceptedAtElapsedRealtime = nowElapsedRealtime
        return true
    }
}
