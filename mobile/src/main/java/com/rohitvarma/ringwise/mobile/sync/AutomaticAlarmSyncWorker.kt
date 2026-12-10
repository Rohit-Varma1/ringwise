package com.rohitvarma.ringwise.mobile.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.CancellationException

class AutomaticAlarmSyncWorker(
    applicationContext: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(applicationContext, parameters) {
    override suspend fun doWork(): Result {
        // The web remote control's heartbeat, before and apart from the sync so a failing sync
        // never stops it: answers any command a push failed to deliver (as expired, if it waited
        // too long) and refreshes the phone's status for the page.
        try {
            com.rohitvarma.ringwise.mobile.remote.RemoteControl.processPending(applicationContext, "sync")
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            android.util.Log.w("RingwiseRemote", "Remote control check during sync failed", error)
        }
        return syncOnce()
    }

    private suspend fun syncOnce(): Result = try {
        AutomaticSyncRuntime.syncNow(applicationContext)
        Result.success()
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        AlarmRuntime.database(applicationContext).syncDao().setAutomaticSyncStatus(
            "Automatic sync is waiting safely. Local changes remain on this phone.",
        )
        if (runAttemptCount < MAX_IMMEDIATE_RETRIES) Result.retry() else Result.success()
    }

    private companion object {
        const val MAX_IMMEDIATE_RETRIES = 3
    }
}
