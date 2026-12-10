package com.rohitvarma.ringwise.wear

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class WearUpcomingAlarmAction(val protocolValue: String) {
    SKIP(WearAlarmProtocol.ACTION_SKIP),
    DELETE(WearAlarmProtocol.ACTION_DELETE),
    MOVE_LATER(WearAlarmProtocol.ACTION_MOVE_LATER),
    RESTORE_NORMAL(WearAlarmProtocol.ACTION_RESTORE_NORMAL),
    UNDO_SKIP(WearAlarmProtocol.ACTION_UNDO_SKIP),
}

data class WearUpcomingAlarmActionRequest(
    val occurrence: WearOfflineOccurrence,
    val action: WearUpcomingAlarmAction,
    val adjustmentMinutes: Int = 0,
    val requestId: String = UUID.randomUUID().toString(),
) {
    init {
        if (action == WearUpcomingAlarmAction.MOVE_LATER) {
            require(adjustmentMinutes in 1..WearAlarmProtocol.MOVE_LATER_MINUTES.max())
        }
    }
}

sealed interface WearUpcomingAlarmActionStatus {
    data class Sending(val request: WearUpcomingAlarmActionRequest) : WearUpcomingAlarmActionStatus
    data class AwaitingConfirmation(
        val request: WearUpcomingAlarmActionRequest,
        val message: String,
    ) : WearUpcomingAlarmActionStatus
    data class Unconfirmed(
        val request: WearUpcomingAlarmActionRequest,
        val message: String,
    ) : WearUpcomingAlarmActionStatus
    data class Succeeded(
        val request: WearUpcomingAlarmActionRequest,
        val message: String,
    ) : WearUpcomingAlarmActionStatus
    data class Failed(
        val request: WearUpcomingAlarmActionRequest,
        val message: String,
    ) : WearUpcomingAlarmActionStatus
}

internal val WearUpcomingAlarmActionStatus.request: WearUpcomingAlarmActionRequest
    get() = when (this) {
        is WearUpcomingAlarmActionStatus.Sending -> request
        is WearUpcomingAlarmActionStatus.AwaitingConfirmation -> request
        is WearUpcomingAlarmActionStatus.Unconfirmed -> request
        is WearUpcomingAlarmActionStatus.Succeeded -> request
        is WearUpcomingAlarmActionStatus.Failed -> request
    }

internal fun WearUpcomingAlarmActionStatus.targets(occurrence: WearOfflineOccurrence?): Boolean =
    request.occurrence.backupId == occurrence?.backupId

object WearUpcomingAlarmActionStore {
    private val mutableStatus = MutableStateFlow<WearUpcomingAlarmActionStatus?>(null)
    val status: StateFlow<WearUpcomingAlarmActionStatus?> = mutableStatus.asStateFlow()

    fun begin(request: WearUpcomingAlarmActionRequest) {
        mutableStatus.value = WearUpcomingAlarmActionStatus.Sending(request)
    }

    fun fail(requestId: String, message: String) {
        val request = activeRequest()?.takeIf { it.requestId == requestId } ?: return
        mutableStatus.value = WearUpcomingAlarmActionStatus.Failed(request, message)
    }

    fun awaitConfirmation(requestId: String, message: String) {
        val request = activeRequest()?.takeIf { it.requestId == requestId } ?: return
        mutableStatus.value = WearUpcomingAlarmActionStatus.AwaitingConfirmation(request, message)
    }

    fun markUnconfirmed(requestId: String, message: String) {
        val request = activeRequest()?.takeIf { it.requestId == requestId } ?: return
        mutableStatus.value = WearUpcomingAlarmActionStatus.Unconfirmed(request, message)
    }

    fun applyResult(requestId: String, success: Boolean, message: String) {
        val request = activeRequest()?.takeIf { it.requestId == requestId } ?: return
        mutableStatus.value = if (success) {
            WearUpcomingAlarmActionStatus.Succeeded(request, message)
        } else {
            WearUpcomingAlarmActionStatus.Failed(request, message)
        }
    }

    fun applyPhoneSnapshot(
        occurrences: List<WearOfflineOccurrence>,
        nextAlarm: WearOfflineOccurrence?,
    ) {
        val request = activeRequest() ?: return
        if (!upcomingActionConfirmedBySnapshot(request, occurrences, nextAlarm)) return
        mutableStatus.value = WearUpcomingAlarmActionStatus.Succeeded(
            request = request,
            message = request.confirmedMessage(),
        )
    }

    fun clearTerminal(requestId: String) {
        val current = mutableStatus.value ?: return
        if (
            current.request.requestId == requestId &&
            (current is WearUpcomingAlarmActionStatus.Succeeded ||
                current is WearUpcomingAlarmActionStatus.Failed)
        ) {
            mutableStatus.value = null
        }
    }

    fun clearTerminalIfForDifferentOccurrence(backupId: String?) {
        val current = mutableStatus.value ?: return
        if (
            current.request.occurrence.backupId != backupId &&
            (current is WearUpcomingAlarmActionStatus.Succeeded ||
                current is WearUpcomingAlarmActionStatus.Failed)
        ) {
            mutableStatus.value = null
        }
    }

    fun clear() {
        mutableStatus.value = null
    }

    private fun activeRequest(): WearUpcomingAlarmActionRequest? = when (
        val current = mutableStatus.value
    ) {
        is WearUpcomingAlarmActionStatus.Sending -> current.request
        is WearUpcomingAlarmActionStatus.AwaitingConfirmation -> current.request
        is WearUpcomingAlarmActionStatus.Unconfirmed -> current.request
        else -> null
    }
}

internal fun upcomingActionConfirmedBySnapshot(
    request: WearUpcomingAlarmActionRequest,
    occurrences: List<WearOfflineOccurrence>,
    nextAlarm: WearOfflineOccurrence?,
): Boolean {
    val candidates = (occurrences + listOfNotNull(nextAlarm))
        .distinctBy(WearOfflineOccurrence::backupId)
    val updatedTarget = candidates.firstOrNull { it.backupId == request.occurrence.backupId }
    return when (request.action) {
        WearUpcomingAlarmAction.MOVE_LATER -> updatedTarget != null &&
            updatedTarget.expectedUpdatedAtEpochMilli >
            request.occurrence.expectedUpdatedAtEpochMilli &&
            updatedTarget.effectiveAtEpochMilli ==
            request.occurrence.effectiveAtEpochMilli + request.adjustmentMinutes * 60_000L
        WearUpcomingAlarmAction.RESTORE_NORMAL -> updatedTarget != null &&
            updatedTarget.expectedUpdatedAtEpochMilli >
            request.occurrence.expectedUpdatedAtEpochMilli &&
            updatedTarget.effectiveAtEpochMilli == request.occurrence.scheduledAtEpochMilli
        // The skipped alarm is back in the phone's schedule, in a newer version than the one skipped.
        WearUpcomingAlarmAction.UNDO_SKIP -> updatedTarget != null &&
            updatedTarget.expectedUpdatedAtEpochMilli >
            request.occurrence.expectedUpdatedAtEpochMilli
        WearUpcomingAlarmAction.SKIP,
        WearUpcomingAlarmAction.DELETE,
        -> updatedTarget == null
    }
}

private fun WearUpcomingAlarmActionRequest.confirmedMessage(): String = when (action) {
    WearUpcomingAlarmAction.SKIP -> "Skipped once on phone."
    WearUpcomingAlarmAction.DELETE -> "Alarm deleted on phone."
    WearUpcomingAlarmAction.MOVE_LATER -> "Moved +$adjustmentMinutes min on phone."
    WearUpcomingAlarmAction.RESTORE_NORMAL -> "Restored normal time on phone."
    WearUpcomingAlarmAction.UNDO_SKIP -> "Skip undone on phone."
}

object WearUpcomingAlarmActionSender {
    fun send(
        context: Context,
        request: WearUpcomingAlarmActionRequest,
        onMessageSent: (Boolean) -> Unit,
    ) {
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_REQUEST_ID, request.requestId)
            putString(WearAlarmProtocol.KEY_ACTION, request.action.protocolValue)
            putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, request.occurrence.occurrenceId)
            putString(WearAlarmProtocol.KEY_ALARM_ID, request.occurrence.alarmId)
            putLong(WearAlarmProtocol.KEY_ALARM_REVISION, request.occurrence.alarmRevision)
            putLong(WearAlarmProtocol.KEY_SCHEDULED_AT, request.occurrence.scheduledAtEpochMilli)
            putLong(
                WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
                request.occurrence.expectedUpdatedAtEpochMilli,
            )
            putString(WearAlarmProtocol.KEY_TITLE, request.occurrence.title)
            putInt(WearAlarmProtocol.KEY_MINUTES, request.adjustmentMinutes)
        }.toByteArray()
        sendToConnectedNodes(
            context = context,
            path = WearAlarmProtocol.UPCOMING_ACTION_MESSAGE_PATH,
            payload = payload,
            onMessageSent = onMessageSent,
        )
    }
}

object WearScheduleRefreshRequester {
    fun request(context: Context) {
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
        }.toByteArray()
        sendToConnectedNodes(
            context = context,
            path = WearAlarmProtocol.SCHEDULE_REFRESH_MESSAGE_PATH,
            payload = payload,
            onMessageSent = {},
        )
    }
}

internal fun sendToConnectedNodes(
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
            val tasks = nodes.map { node -> messageClient.sendMessage(node.id, path, payload) }
            Tasks.whenAllComplete(tasks)
                .addOnSuccessListener { results ->
                    onMessageSent(results.any { it.isSuccessful })
                }
                .addOnFailureListener { onMessageSent(false) }
        }
        .addOnFailureListener { onMessageSent(false) }
}
