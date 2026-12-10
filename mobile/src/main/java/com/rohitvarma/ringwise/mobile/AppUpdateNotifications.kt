package com.rohitvarma.ringwise.mobile

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.rohitvarma.ringwise.mobile.data.AppUpdateCheckResult
import com.rohitvarma.ringwise.mobile.data.AppUpdateChecker
import com.rohitvarma.ringwise.mobile.data.AppUpdateInfo
import com.rohitvarma.ringwise.mobile.data.AppUpdatePolicy
import com.rohitvarma.ringwise.mobile.data.AppUpdatePreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Background website check every 12 hours, so a new build is noticed without opening Ringwise. It runs in
 * its own WorkManager job and notification channel; alarm scheduling and ringing never call it.
 */
object AppUpdateScheduler {
    fun sync(context: Context, enabled: Boolean = AppUpdatePreferences(context).notificationsEnabled()) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        if (!enabled) {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }
        // No flex window, so the first run happens soon after scheduling rather than a period later.
        val request = PeriodicWorkRequestBuilder<AppUpdateWorker>(Duration.ofHours(12))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private const val PERIODIC_WORK_NAME = "ringwise-app-update-check"
}

class AppUpdateWorker(
    applicationContext: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(applicationContext, parameters) {
    override suspend fun doWork(): Result = try {
        val preferences = AppUpdatePreferences(applicationContext)
        when {
            !preferences.notificationsEnabled() -> Result.success()
            // Never alert over a ringing alarm; try again a little later.
            alarmIsRinging() -> Result.retry()
            else -> {
                withContext(Dispatchers.IO) { check(preferences) }
                Result.success()
            }
        }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        Result.success()
    }

    private suspend fun alarmIsRinging(): Boolean =
        AlarmRuntime.database(applicationContext).occurrenceDao().observeRinging().first() != null

    private fun check(preferences: AppUpdatePreferences) {
        val installedCode = BuildConfig.VERSION_CODE.toLong()
        preferences.markAttempted()
        val result = AppUpdateChecker(BuildConfig.UPDATE_MANIFEST_URL).check(installedCode)
        if (result is AppUpdateCheckResult.Failed) return
        preferences.markChecked()
        when (result) {
            is AppUpdateCheckResult.Available -> {
                preferences.saveUpdate(result.update)
                if (
                    AppUpdatePolicy.shouldNotify(
                        publishedVersionCode = result.update.versionCode,
                        installedVersionCode = installedCode,
                        lastNotifiedVersionCode = preferences.notifiedVersionCode(),
                    ) &&
                    AppUpdateNotifier.show(applicationContext, result.update)
                ) {
                    preferences.markNotified(result.update.versionCode)
                }
            }
            is AppUpdateCheckResult.UpToDate -> {
                preferences.saveUpdate(null)
                AppUpdateNotifier.cancel(applicationContext)
            }
            else -> Unit
        }
    }
}

object AppUpdateNotifier {
    /** Posts the update alert; false when notifications are blocked, so a later run can retry. */
    fun show(context: Context, update: AppUpdateInfo): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        createChannel(context)
        val download = PendingIntent.getActivity(
            context,
            DOWNLOAD_REQUEST_CODE,
            Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openRingwise = PendingIntent.getActivity(
            context,
            OPEN_APP_REQUEST_CODE,
            Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = "You have ${BuildConfig.VERSION_NAME}. Tap to download it from Rohit Downloads."
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle("Ringwise ${update.versionName} is available")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(download)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .addAction(R.drawable.ic_alarm_notification, "Get update", download)
            .addAction(R.drawable.ic_alarm_notification, "Open Ringwise", openRingwise)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        return true
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    // High importance so it peeks in and sits with alerting notifications, but silent: the check
    // can run at night, and sound or vibration belongs to alarms.
    private fun createChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "A new Ringwise version is available on Rohit Downloads"
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private const val CHANNEL_ID = "ringwise_app_updates"
    private const val NOTIFICATION_ID = 7451
    private const val DOWNLOAD_REQUEST_CODE = 7452
    private const val OPEN_APP_REQUEST_CODE = 7453
}
