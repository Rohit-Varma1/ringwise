package com.rohitvarma.ringwise.mobile.tasks

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

class GoogleTasksRefreshWorker(
    applicationContext: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(applicationContext, parameters) {
    override suspend fun doWork(): Result {
        val alarmId = inputData.getString(KEY_ALARM_ID) ?: return Result.failure()
        val accountEmail = GoogleTasksPreferences(applicationContext).connectedAccountEmail()
            ?: return Result.success()
        val authorization = try {
            GoogleTasksAuthorizationController().authorize(applicationContext, accountEmail)
        } catch (error: Exception) {
            return if (error is IOException) Result.retry() else Result.success()
        }
        val token = (authorization as? GoogleTasksAuthorization.Granted)?.accessToken
            ?: return Result.success()
        val repository = AlarmRuntime.repository(applicationContext)
        val alarm = repository.alarm(alarmId) ?: return Result.success()
        if (alarm.googleTaskLink == null) return Result.success()
        val after = inputData.getLong(KEY_AFTER_EPOCH_MILLI, Long.MIN_VALUE)
            .takeUnless { it == Long.MIN_VALUE }
            ?.let(Instant::ofEpochMilli)
            ?: Instant.now()
        val refreshed = try {
            GoogleTasksAlarmLinker(GoogleTasksRestGateway()).synchronize(
                alarm = alarm,
                accessToken = token,
                after = after,
            )
        } catch (error: GoogleTasksApiException) {
            return if (error.statusCode == 429 || error.statusCode >= 500) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (_: IOException) {
            return Result.retry()
        } catch (_: Exception) {
            return Result.success()
        }
        if (refreshed.googleTaskLink != alarm.googleTaskLink) {
            val latest = repository.alarm(alarmId) ?: return Result.success()
            if (latest.revision == alarm.revision && latest.googleTaskLink == alarm.googleTaskLink) {
                val now = Instant.now()
                repository.save(
                    latest.copy(
                        googleTaskLink = refreshed.googleTaskLink,
                        revision = latest.revision + 1,
                        updatedAt = maxOf(now, latest.createdAt),
                    ),
                )
            }
        }
        return Result.success()
    }

    companion object {
        internal const val KEY_ALARM_ID = "alarm_id"
        internal const val KEY_AFTER_EPOCH_MILLI = "after_epoch_milli"
    }
}

object GoogleTasksRefreshScheduler {
    fun enqueue(
        context: Context,
        alarmId: String,
        after: Instant? = null,
    ) {
        if (alarmId.isBlank()) return
        val input = Data.Builder()
            .putString(GoogleTasksRefreshWorker.KEY_ALARM_ID, alarmId)
            .apply {
                after?.let {
                    putLong(GoogleTasksRefreshWorker.KEY_AFTER_EPOCH_MILLI, it.toEpochMilli())
                }
            }
            .build()
        val request = OneTimeWorkRequestBuilder<GoogleTasksRefreshWorker>()
            .setInputData(input)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                30,
                TimeUnit.SECONDS,
            )
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            "google-task-$alarmId",
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }
}
