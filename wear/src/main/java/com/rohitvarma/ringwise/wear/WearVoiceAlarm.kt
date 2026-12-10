package com.rohitvarma.ringwise.wear

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale
import java.util.UUID

data class WearVoiceAlarmRequest(
    val requestId: String = UUID.randomUUID().toString(),
    val hour: Int,
    val minute: Int,
    val message: String,
    val calendarDays: List<Int>,
) {
    init {
        require(requestId.isNotBlank())
        require(hour in 0..23)
        require(minute in 0..59)
    }

    val label: String
        get() = message.trim().ifBlank { "Voice alarm" }

    val validCalendarDays: List<Int>
        get() = calendarDays
            .filter { it in Calendar.SUNDAY..Calendar.SATURDAY }
            .distinct()

    val recurrenceLabel: String
        get() = when (validCalendarDays.size) {
            0 -> "One time"
            7 -> "Daily"
            else -> "Selected days"
        }

    val summary: String
        get() = "$label · $recurrenceLabel · ${LocalTime.of(hour, minute).format(TIME_FORMAT)}"

    private companion object {
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    }
}

data class WearVoiceTranscriptRequest(
    val requestId: String = UUID.randomUUID().toString(),
    val transcript: String,
    /** The speech engine's other guesses at [transcript]; the phone may prefer one with the wearer's own words. */
    val alternatives: List<String> = emptyList(),
    /** Spoken answers to the phone's follow-up questions about [transcript], oldest first. */
    val answers: List<String> = emptyList(),
) {
    init {
        require(requestId.isNotBlank())
        require(transcript.isNotBlank())
    }

    val summary: String
        get() = "“${(answers.lastOrNull() ?: transcript).trim().take(MAX_SUMMARY_LENGTH)}”"

    private companion object {
        const val MAX_SUMMARY_LENGTH = 100
    }
}

sealed interface WearVoiceAlarmStatus {
    /** The mic is opening; speech is not captured yet. [question] is the phone's follow-up, if any. */
    data class Starting(val question: String? = null) : WearVoiceAlarmStatus
    data class Listening(val question: String? = null) : WearVoiceAlarmStatus
    /** The phone understood [request] but needs [question] answered before it can make the alarm. */
    data class Asked(val request: WearVoiceTranscriptRequest, val question: String) : WearVoiceAlarmStatus
    data class Sending(val request: WearVoiceAlarmRequest) : WearVoiceAlarmStatus
    data class SendingTranscript(val request: WearVoiceTranscriptRequest) : WearVoiceAlarmStatus
    data class Saved(val requestId: String, val message: String) : WearVoiceAlarmStatus
    data class Failed(val requestId: String, val message: String) : WearVoiceAlarmStatus
}

object WearVoiceAlarmStore {
    private val mutableStatus = MutableStateFlow<WearVoiceAlarmStatus?>(null)
    val status: StateFlow<WearVoiceAlarmStatus?> = mutableStatus.asStateFlow()

    fun starting(question: String? = null) {
        mutableStatus.value = WearVoiceAlarmStatus.Starting(question)
    }

    fun listen(question: String? = null) {
        mutableStatus.value = WearVoiceAlarmStatus.Listening(question)
    }

    fun begin(request: WearVoiceAlarmRequest) {
        mutableStatus.value = WearVoiceAlarmStatus.Sending(request)
    }

    fun begin(request: WearVoiceTranscriptRequest) {
        mutableStatus.value = WearVoiceAlarmStatus.SendingTranscript(request)
    }

    fun fail(requestId: String, message: String) {
        if (pendingRequestId() == requestId) {
            mutableStatus.value = WearVoiceAlarmStatus.Failed(requestId, message)
        }
    }

    fun showFailure(message: String) {
        mutableStatus.value = WearVoiceAlarmStatus.Failed(UUID.randomUUID().toString(), message)
    }

    fun applyResult(requestId: String, success: Boolean, message: String, followUp: Boolean = false) {
        if (pendingRequestId() != requestId) return
        val asked = (mutableStatus.value as? WearVoiceAlarmStatus.SendingTranscript)?.request
            ?.takeIf { followUp && !success && it.answers.size < MAX_FOLLOW_UP_QUESTIONS }
        mutableStatus.value = when {
            success -> WearVoiceAlarmStatus.Saved(requestId, message)
            asked != null -> WearVoiceAlarmStatus.Asked(asked, message)
            else -> WearVoiceAlarmStatus.Failed(requestId, message)
        }
    }

    fun clear() {
        mutableStatus.value = null
    }

    private const val MAX_FOLLOW_UP_QUESTIONS = 3

    private fun pendingRequestId(): String? = when (val current = mutableStatus.value) {
        is WearVoiceAlarmStatus.Sending -> current.request.requestId
        is WearVoiceAlarmStatus.SendingTranscript -> current.request.requestId
        else -> null
    }
}

object WearVoiceAlarmSender {
    fun send(
        context: Context,
        request: WearVoiceAlarmRequest,
        onMessageSent: (Boolean) -> Unit,
    ) {
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_REQUEST_ID, request.requestId)
            putInt(WearAlarmProtocol.KEY_HOUR, request.hour)
            putInt(WearAlarmProtocol.KEY_ALARM_MINUTE, request.minute)
            putString(WearAlarmProtocol.KEY_MESSAGE, request.message)
            putIntegerArrayList(
                WearAlarmProtocol.KEY_DAYS,
                ArrayList(request.validCalendarDays),
            )
        }.toByteArray()
        sendPayload(
            context = context,
            path = WearAlarmProtocol.VOICE_ALARM_MESSAGE_PATH,
            payload = payload,
            onMessageSent = onMessageSent,
        )
    }

    fun send(
        context: Context,
        request: WearVoiceTranscriptRequest,
        onMessageSent: (Boolean) -> Unit,
    ) {
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_REQUEST_ID, request.requestId)
            putString(WearAlarmProtocol.KEY_TRANSCRIPT, request.transcript.trim())
            putStringArrayList(WearAlarmProtocol.KEY_ALTERNATIVES, ArrayList(request.alternatives))
            // Always present, so the phone knows this Watch can answer a follow-up question.
            putStringArrayList(WearAlarmProtocol.KEY_ANSWERS, ArrayList(request.answers))
        }.toByteArray()
        sendPayload(
            context = context,
            path = WearAlarmProtocol.VOICE_TRANSCRIPT_MESSAGE_PATH,
            payload = payload,
            onMessageSent = onMessageSent,
        )
    }

    private fun sendPayload(
        context: Context,
        path: String,
        payload: ByteArray,
        onMessageSent: (Boolean) -> Unit,
    ) {
        val applicationContext = context.applicationContext
        Wearable.getNodeClient(applicationContext).connectedNodes
            .addOnSuccessListener { nodes ->
                if (nodes.isEmpty()) {
                    onMessageSent(false)
                    return@addOnSuccessListener
                }
                val messageClient = Wearable.getMessageClient(applicationContext)
                val tasks = nodes.map { node ->
                    messageClient.sendMessage(
                        node.id,
                        path,
                        payload,
                    )
                }
                Tasks.whenAllComplete(tasks).addOnSuccessListener { results ->
                    onMessageSent(results.any { it.isSuccessful })
                }.addOnFailureListener {
                    onMessageSent(false)
                }
            }
            .addOnFailureListener {
                onMessageSent(false)
            }
    }
}
