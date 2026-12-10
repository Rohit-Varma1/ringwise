package com.rohitvarma.ringwise.wear

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import java.util.UUID

object WearOfflineActionPublisher {
    fun publish(context: Context, state: WearRingingState, action: RingAction) {
        val actionId = UUID.randomUUID().toString()
        val request = PutDataMapRequest.create(
            WearAlarmProtocol.OFFLINE_ACTION_PATH_PREFIX + actionId,
        ).apply {
            dataMap.putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            dataMap.putString(WearAlarmProtocol.KEY_REQUEST_ID, actionId)
            dataMap.putString(WearAlarmProtocol.KEY_BACKUP_ID, state.backupId)
            dataMap.putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, state.occurrenceId)
            dataMap.putString(WearAlarmProtocol.KEY_ALARM_ID, state.alarmId)
            dataMap.putLong(WearAlarmProtocol.KEY_ALARM_REVISION, state.alarmRevision)
            dataMap.putLong(WearAlarmProtocol.KEY_SCHEDULED_AT, state.scheduledAtEpochMilli)
            dataMap.putLong(
                WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
                state.expectedUpdatedAtEpochMilli,
            )
            dataMap.putString(
                WearAlarmProtocol.KEY_ACTION,
                when (action) {
                    is RingAction.Snooze -> WearAlarmProtocol.ACTION_SNOOZE
                    RingAction.Dismiss -> WearAlarmProtocol.ACTION_DISMISS
                    RingAction.DismissDone -> WearAlarmProtocol.ACTION_DISMISS_DONE
                    RingAction.Delete -> WearAlarmProtocol.ACTION_DELETE
                },
            )
            dataMap.putInt(
                WearAlarmProtocol.KEY_MINUTES,
                (action as? RingAction.Snooze)?.minutes ?: 0,
            )
            dataMap.putLong(WearAlarmProtocol.KEY_ACTION_AT, System.currentTimeMillis())
        }.asPutDataRequest().setUrgent()
        Wearable.getDataClient(context.applicationContext).putDataItem(request)
            .addOnFailureListener { error ->
                Log.w(TAG, "Unable to queue offline watch action", error)
            }
    }

    private const val TAG = "WearOfflineAction"
}
