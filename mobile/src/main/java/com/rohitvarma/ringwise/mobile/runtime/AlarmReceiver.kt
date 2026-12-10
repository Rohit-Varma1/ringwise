package com.rohitvarma.ringwise.mobile.runtime

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.room.withTransaction
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.sync.RingChangeSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_FIRE) return
        val occurrenceId = intent.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID) ?: return
        val expectedUpdatedAt = intent.getLongExtra(
            AlarmIntents.EXTRA_EXPECTED_UPDATED_AT,
            Long.MIN_VALUE,
        )
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val database = AlarmRuntime.database(context)
                val ringing = startRingingIfCurrent(
                    database = database,
                    occurrenceId = occurrenceId,
                    expectedUpdatedAt = expectedUpdatedAt,
                    now = Instant.now(),
                    afterStaleFire = { recoverAfterStaleFire(context, database) },
                ) ?: return@launch
                MissedAlarmCheckScheduler(context).schedule(ringing)
                AlarmNotifications.cancelUpcoming(context)
                ContextCompat.startForegroundService(
                    context,
                    AlarmRingingService.intent(context, occurrenceId),
                )
                AlarmNotifications.openRingingScreen(context, occurrenceId)
                // Lets the web remote control show it as ringing, with Snooze and Dismiss.
                com.rohitvarma.ringwise.mobile.remote.RemoteControl.requestPublish(context, "ringing")
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_FIRE = "com.rohitvarma.ringwise.action.FIRE"
        private const val TAG = "RingwiseAlarmReceiver"

        /**
         * Marks the fired ring RINGING if this fire is still the one Android was asked for, and
         * returns it. A stale fire (the ring is gone, was changed since, or isn't waiting to ring
         * any more) returns null after [afterStaleFire], which never runs for a fire that rings.
         */
        internal suspend fun startRingingIfCurrent(
            database: AlarmDatabase,
            occurrenceId: String,
            expectedUpdatedAt: Long,
            now: Instant,
            afterStaleFire: suspend () -> Unit,
        ): AlarmOccurrence? {
            val ringing = database.withTransaction {
                val dao = database.occurrenceDao()
                val entity = dao.getById(occurrenceId) ?: return@withTransaction null
                if (entity.updatedAtEpochMilli != expectedUpdatedAt) {
                    return@withTransaction null
                }
                val current = OccurrenceEntityMapper.toDomain(entity)
                if (
                    current.state !in setOf(
                        OccurrenceState.SCHEDULED,
                        OccurrenceState.SNOOZED,
                    )
                ) {
                    return@withTransaction null
                }
                val ringing = current.copy(
                    state = OccurrenceState.RINGING,
                    updatedAt = now,
                )
                val changed = dao.updateStateAndAdjustmentIfCurrent(
                    occurrenceId = occurrenceId,
                    expectedUpdatedAtEpochMilli = expectedUpdatedAt,
                    state = ringing.state.name,
                    adjustedAtEpochMilli = ringing.adjustedAt?.toEpochMilli(),
                    updatedAtEpochMilli = ringing.updatedAt.toEpochMilli(),
                )
                if (changed == 0) return@withTransaction null
                ReliabilityHistoryRecorder(database).record(
                    occurrence = ringing,
                    type = ReliabilityEventType.RANG,
                    eventAt = now,
                    source = ReliabilityEventSource.ANDROID,
                    detail = "Exact alarm delivered by Android",
                )
                ringing
            }
            if (ringing == null) afterStaleFire()
            return ringing
        }

        /**
         * After a stale fire: if another phone's skip or move was applied here and Android's alarm
         * was never re-armed after it (the app stopped in between), re-arm it now. Offline the
         * sync that would do it can't run, and the timer that just fired was the old one, so
         * without this the moved ring would never be armed. Does nothing (one read) when nothing
         * is waiting. Never throws (but cancellation). True if it re-armed.
         */
        internal suspend fun recoverAfterStaleFire(
            context: Context,
            database: AlarmDatabase? = null,
            reconcile: (suspend () -> Unit)? = null,
        ): Boolean = try {
            RingChangeSync.reconcileIfPending(
                database ?: AlarmRuntime.database(context),
                reconcile ?: RingChangeSync.reconcileFor(context, Clock.systemUTC()),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(TAG, "re-arm after a stale fire failed: ${error.javaClass.simpleName}")
            false
        }
    }
}
