package com.rohitvarma.ringwise.mobile.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.rohitvarma.ringwise.mobile.data.CloudSyncFeature
import java.time.Duration
import java.util.concurrent.TimeUnit

object AutomaticSyncScheduler {
    private val networkRequired = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun initialize(context: Context) {
        if (!CloudSyncFeature.AUTOMATIC_SYNC_ENABLED) return
        val request = PeriodicWorkRequestBuilder<AutomaticAlarmSyncWorker>(
            Duration.ofMinutes(15),
        )
            .setConstraints(networkRequired)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun enqueueNow(context: Context) {
        if (!CloudSyncFeature.AUTOMATIC_SYNC_ENABLED) return
        val request = OneTimeWorkRequestBuilder<AutomaticAlarmSyncWorker>()
            .setConstraints(networkRequired)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
    }

    private const val IMMEDIATE_WORK_NAME = "ringwise-automatic-sync-now"
    private const val PERIODIC_WORK_NAME = "ringwise-automatic-sync-periodic"
}
