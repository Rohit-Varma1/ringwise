package com.rohitvarma.ringwise.wear

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.WearAlarmProtocol

object WearCommandSender {
    fun send(
        context: Context,
        state: WearRingingState,
        action: RingAction,
        onComplete: (Boolean) -> Unit,
    ) {
        val applicationContext = context.applicationContext
        WearAlarmVibration.stop(applicationContext)
        val completedLocally = shouldCompleteLocallyBeforeDelivery(state)
        if (completedLocally) {
            completeLocally(applicationContext, state, action)
        }
        if (state.offlineBackup) {
            onComplete(true)
            return
        }
        fun complete(success: Boolean) {
            if (success && !completedLocally) {
                completeOnWatch(applicationContext, state)
            }
            if (
                !success &&
                !completedLocally &&
                WearRingingStore.state.value?.occurrenceId == state.occurrenceId
            ) {
                WearAlarmVibration.start(applicationContext)
            }
            onComplete(success || completedLocally)
        }
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, state.occurrenceId)
            putLong(
                WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
                state.expectedUpdatedAtEpochMilli,
            )
            putString(
                WearAlarmProtocol.KEY_ACTION,
                when (action) {
                    is RingAction.Snooze -> WearAlarmProtocol.ACTION_SNOOZE
                    RingAction.Dismiss -> WearAlarmProtocol.ACTION_DISMISS
                    RingAction.DismissDone -> WearAlarmProtocol.ACTION_DISMISS_DONE
                    RingAction.Delete -> WearAlarmProtocol.ACTION_DELETE
                },
            )
            putInt(
                WearAlarmProtocol.KEY_MINUTES,
                (action as? RingAction.Snooze)?.minutes ?: 0,
            )
        }.toByteArray()

        Wearable.getNodeClient(applicationContext).connectedNodes
            .addOnSuccessListener { nodes ->
                if (nodes.isEmpty()) {
                    complete(false)
                    return@addOnSuccessListener
                }
                val messageClient = Wearable.getMessageClient(applicationContext)
                val tasks = nodes.map { node ->
                    messageClient.sendMessage(
                        node.id,
                        WearAlarmProtocol.ACTION_MESSAGE_PATH,
                        payload,
                    )
                }
                Tasks.whenAllComplete(tasks).addOnSuccessListener { results ->
                    complete(results.any { it.isSuccessful })
                }.addOnFailureListener {
                    complete(false)
                }
            }
            .addOnFailureListener {
                complete(false)
            }
    }

    private fun hasDurableActionIdentity(state: WearRingingState): Boolean =
        state.backupId.isNotBlank() &&
            state.alarmId.isNotBlank() &&
            state.scheduledAtEpochMilli > 0L

    private fun completeLocally(
        context: Context,
        state: WearRingingState,
        action: RingAction,
    ) {
        val changedAt = maxOf(System.currentTimeMillis(), state.changedAtEpochMilli + 1L)
        if (action is RingAction.Snooze) {
            WearOfflineScheduleStore.snooze(context, state, action.minutes, changedAt)
        } else if (action == RingAction.Delete) {
            WearOfflineScheduleStore.deleteAlarm(context, state, changedAt)
        }
        WearOfflineActionPublisher.publish(context, state, action)
        WearRingingStore.clear(context, changedAt)
        WearAlarmNotifications.cancelRinging(context)
        WearOfflineAlarmScheduler.reschedule(context)
    }

    private fun completeOnWatch(context: Context, state: WearRingingState) {
        val changedAt = maxOf(System.currentTimeMillis(), state.changedAtEpochMilli + 1L)
        WearRingingStore.clear(context, changedAt)
        WearAlarmNotifications.cancelRinging(context)
        WearOfflineAlarmScheduler.reschedule(context)
    }

    internal fun shouldCompleteLocallyBeforeDelivery(state: WearRingingState): Boolean =
        state.offlineBackup || hasDurableActionIdentity(state)
}
