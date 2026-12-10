package com.rohitvarma.ringwise.mobile.runtime

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationPreferences
import java.time.Clock
import java.util.concurrent.Executor

class WearAlarmPublisher(
    context: Context,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val applicationContext = context.applicationContext
    private val dataClient = Wearable.getDataClient(applicationContext)
    private val messageClient = Wearable.getMessageClient(applicationContext)
    private val nodeClient = Wearable.getNodeClient(applicationContext)

    fun publishRinging(
        occurrence: AlarmOccurrence,
        alarm: AlarmDefinition,
        snoozeAllowed: Boolean,
        sameTimeQueue: SameTimeAlarmQueue = SameTimeAlarmQueue(),
        /** This ring is a "Have you done it?" check ringing again: the watch offers "Yes, done". */
        reringCheck: Boolean = false,
    ) {
        val snoozeConfiguration = SnoozePreferences(applicationContext).load()
        val wakeConfirmation = activeWakeConfirmation(
            alarm = alarm,
            configuration = WakeConfirmationPreferences(applicationContext).load(),
        )
        val state = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putBoolean(WearAlarmProtocol.KEY_ACTIVE, true)
            putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, occurrence.id)
            putString(
                WearAlarmProtocol.KEY_BACKUP_ID,
                wearBackupId(alarm.id, occurrence.scheduledAt),
            )
            putString(WearAlarmProtocol.KEY_ALARM_ID, alarm.id)
            putLong(WearAlarmProtocol.KEY_ALARM_REVISION, occurrence.alarmRevision)
            putLong(WearAlarmProtocol.KEY_SCHEDULED_AT, occurrence.scheduledAt.toEpochMilli())
            putLong(
                WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT,
                occurrence.updatedAt.toEpochMilli(),
            )
            putLong(
                WearAlarmProtocol.KEY_EFFECTIVE_AT,
                occurrence.effectiveAt.toEpochMilli(),
            )
            putString(
                WearAlarmProtocol.KEY_TITLE,
                occurrence.rotationStep?.title ?: alarm.label,
            )
            putInt(WearAlarmProtocol.KEY_SAME_TIME_TOTAL, sameTimeQueue.total)
            putStringArrayList(
                WearAlarmProtocol.KEY_SAME_TIME_TITLES,
                ArrayList(sameTimeQueue.otherTitles),
            )
            putIntegerArrayList(
                WearAlarmProtocol.KEY_SNOOZE_CHOICES,
                ArrayList(snoozeConfiguration.choices),
            )
            putInt(WearAlarmProtocol.KEY_SNOOZE_COUNT, occurrence.snoozeCount)
            putInt(
                WearAlarmProtocol.KEY_MAX_SNOOZES,
                snoozeConfiguration.maxSnoozes ?: -1,
            )
            putBoolean(WearAlarmProtocol.KEY_SNOOZE_ALLOWED, snoozeAllowed)
            putBoolean(
                WearAlarmProtocol.KEY_WAKE_CONFIRMATION_ENABLED,
                wakeConfirmation != null,
            )
            wakeConfirmation?.let { wakeCheck ->
                putInt(
                    WearAlarmProtocol.KEY_WAKE_CONFIRMATION_DELAY_MINUTES,
                    wakeCheck.delayMinutes,
                )
                putInt(
                    WearAlarmProtocol.KEY_WAKE_CONFIRMATION_MAX_RERINGS,
                    wakeCheck.maxReringAttempts,
                )
            }
            if (reringCheck) putBoolean(WearAlarmProtocol.KEY_RERING_CHECK, true)
            putBoolean(WearAlarmProtocol.KEY_OFFLINE_BACKUP, false)
            putLong(WearAlarmProtocol.KEY_CHANGED_AT, clock.millis())
        }
        publish(state)
    }

    fun clearRinging(
        occurrenceId: String? = null,
        expectedUpdatedAtEpochMilli: Long? = null,
    ) {
        publish(
            DataMap().apply {
                putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
                putBoolean(WearAlarmProtocol.KEY_ACTIVE, false)
                occurrenceId?.takeIf(String::isNotBlank)?.let {
                    putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, it)
                }
                expectedUpdatedAtEpochMilli?.let {
                    putLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, it)
                }
                putLong(WearAlarmProtocol.KEY_CHANGED_AT, clock.millis())
            },
        )
    }

    private fun publish(state: DataMap) {
        val request = PutDataMapRequest.create(WearAlarmProtocol.RINGING_STATE_PATH).apply {
            dataMap.putAll(state)
        }.asPutDataRequest().setUrgent()
        ringingDataItemWrites.enqueue { dataClient.putDataItem(request) }.addOnFailureListener { error ->
            Log.w(TAG, "Unable to publish durable ringing state to Wear OS", error)
        }

        val payload = state.toByteArray()
        nodeClient.connectedNodes
            .addOnSuccessListener { nodes ->
                nodes.forEach { node ->
                    messageClient.sendMessage(
                        node.id,
                        WearAlarmProtocol.RINGING_MESSAGE_PATH,
                        payload,
                    ).addOnFailureListener { error ->
                        Log.w(TAG, "Unable to send immediate ringing state to ${node.displayName}", error)
                    }
                }
            }
            .addOnFailureListener { error ->
                Log.w(TAG, "Unable to find a connected Wear OS node", error)
            }
    }

    private companion object {
        const val TAG = "WearAlarmPublisher"
        val ringingDataItemWrites = OrderedTaskQueue<DataItem>()
    }
}

/** Keeps rapid ring/clear writes ordered so a late ring cannot replace its newer durable clear. */
internal class OrderedTaskQueue<T> {
    private data class PendingWrite<T>(
        val operation: () -> Task<T>,
        val result: TaskCompletionSource<T>,
    )

    private val pending = ArrayDeque<PendingWrite<T>>()
    private var running = false

    @Synchronized
    fun enqueue(operation: () -> Task<T>): Task<T> {
        val result = TaskCompletionSource<T>()
        pending.addLast(PendingWrite(operation, result))
        startNextIfIdle()
        return result.task
    }

    @Synchronized
    private fun startNextIfIdle() {
        if (running) return
        val next = pending.removeFirstOrNull() ?: return
        running = true
        val task = runCatching(next.operation).getOrElse { error ->
            next.result.setException(error as? Exception ?: RuntimeException(error))
            running = false
            startNextIfIdle()
            return
        }
        task.addOnCompleteListener(DIRECT_EXECUTOR) { completed ->
            if (completed.isSuccessful) {
                next.result.setResult(completed.result)
            } else {
                next.result.setException(
                    completed.exception ?: IllegalStateException("Wear data write failed"),
                )
            }
            synchronized(this) {
                running = false
                startNextIfIdle()
            }
        }
    }

    private companion object {
        val DIRECT_EXECUTOR = Executor(Runnable::run)
    }
}
