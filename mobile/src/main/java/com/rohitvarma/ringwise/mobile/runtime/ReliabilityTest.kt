package com.rohitvarma.ringwise.mobile.runtime

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.ReliabilityHistoryActivity
import com.rohitvarma.ringwise.mobile.ReliabilityTestActivity
import java.time.Clock
import java.time.Duration
import java.time.Instant

data class ReliabilityTestStatus(
    val scheduledAt: Instant?,
    val deliveredAt: Instant?,
    val dismissedAt: Instant?,
) {
    val hasResult: Boolean
        get() = deliveredAt != null

    val deliveryDelay: Duration?
        get() = scheduledAt?.let { scheduled ->
            deliveredAt?.let { delivered -> Duration.between(scheduled, delivered) }
        }
}

data class ReliabilityTestScheduleResult(
    val scheduled: Boolean,
    val message: String,
    val status: ReliabilityTestStatus,
)

class ReliabilityTestPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        FILE_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): ReliabilityTestStatus = ReliabilityTestStatus(
        scheduledAt = preferences.instant(KEY_SCHEDULED_AT),
        deliveredAt = preferences.instant(KEY_DELIVERED_AT),
        dismissedAt = preferences.instant(KEY_DISMISSED_AT),
    )

    fun markScheduled(at: Instant): ReliabilityTestStatus {
        preferences.edit()
            .putLong(KEY_SCHEDULED_AT, at.toEpochMilli())
            .remove(KEY_DELIVERED_AT)
            .remove(KEY_DISMISSED_AT)
            .apply()
        return load()
    }

    fun markDelivered(at: Instant): ReliabilityTestStatus {
        preferences.edit().putLong(KEY_DELIVERED_AT, at.toEpochMilli()).apply()
        return load()
    }

    fun markDismissed(at: Instant): ReliabilityTestStatus {
        preferences.edit().putLong(KEY_DISMISSED_AT, at.toEpochMilli()).apply()
        return load()
    }

    private fun android.content.SharedPreferences.instant(key: String): Instant? =
        getLong(key, Long.MIN_VALUE)
            .takeUnless { it == Long.MIN_VALUE }
            ?.let(Instant::ofEpochMilli)

    private companion object {
        const val FILE_NAME = "reliability_test"
        const val KEY_SCHEDULED_AT = "scheduled_at"
        const val KEY_DELIVERED_AT = "delivered_at"
        const val KEY_DISMISSED_AT = "dismissed_at"
    }
}

class ReliabilityTestScheduler(
    context: Context,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val applicationContext = context.applicationContext

    fun schedule(delay: Duration = DEFAULT_DELAY): ReliabilityTestScheduleResult {
        require(!delay.isNegative && !delay.isZero) { "Reliability test delay must be positive" }
        val alarmManager = applicationContext.getSystemService(AlarmManager::class.java)
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !alarmManager.canScheduleExactAlarms()
        ) {
            return ReliabilityTestScheduleResult(
                scheduled = false,
                message = "Allow exact alarms before scheduling the test.",
                status = ReliabilityTestPreferences(applicationContext).load(),
            )
        }
        val triggerAt = clock.instant().plus(delay)
        return runCatching {
            ReliabilityTestNotifications.createChannel(applicationContext)
            alarmManager.setAlarmClock(
                AlarmManager.AlarmClockInfo(
                    triggerAt.toEpochMilli(),
                    ReliabilityTestNotifications.historyPendingIntent(applicationContext),
                ),
                ReliabilityTestNotifications.deliveryPendingIntent(applicationContext),
            )
            ReliabilityTestScheduleResult(
                scheduled = true,
                message = "Test scheduled for one minute from now. Lock the phone if you want.",
                status = ReliabilityTestPreferences(applicationContext).markScheduled(triggerAt),
            )
        }.getOrElse {
            ReliabilityTestScheduleResult(
                scheduled = false,
                message = "Android could not schedule the reliability test.",
                status = ReliabilityTestPreferences(applicationContext).load(),
            )
        }
    }

    companion object {
        val DEFAULT_DELAY: Duration = Duration.ofMinutes(1)
    }
}

class ReliabilityTestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_DELIVER -> {
                ReliabilityTestPreferences(context).markDelivered(Instant.now())
                ReliabilityTestNotifications.show(context)
            }
            ACTION_DISMISS -> ReliabilityTestNotifications.dismiss(context)
        }
    }

    companion object {
        const val ACTION_DELIVER = "com.rohitvarma.ringwise.action.RELIABILITY_TEST_DELIVER"
        const val ACTION_DISMISS = "com.rohitvarma.ringwise.action.RELIABILITY_TEST_DISMISS"
    }
}

object ReliabilityTestNotifications {
    private const val CHANNEL_ID = "reliability_delivery_tests"
    private const val NOTIFICATION_ID = 51_009
    private const val REQUEST_DELIVER = 51_010
    private const val REQUEST_OPEN = 51_011
    private const val REQUEST_DISMISS = 51_012

    fun createChannel(context: Context) {
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Reliability delivery tests",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "User-scheduled one-minute tests of exact alarm delivery"
            setSound(alarmSound, audioAttributes)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 450, 250, 450)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    fun show(context: Context) {
        createChannel(context)
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle("Ringwise reliability test delivered")
            .setContentText("Android delivered the exact test alarm. Tap Dismiss test.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Android delivered the exact test alarm. This confirms the scheduled broadcast and alert path on this phone.",
                ),
            )
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setTimeoutAfter(Duration.ofMinutes(5).toMillis())
            .setContentIntent(testActivityPendingIntent(context))
            .addAction(0, "Dismiss test", dismissPendingIntent(context))
        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            notificationManager.canUseFullScreenIntent()
        ) {
            builder.setFullScreenIntent(testActivityPendingIntent(context), true)
        }
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
    }

    fun dismiss(context: Context) {
        ReliabilityTestPreferences(context).markDismissed(Instant.now())
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    fun deliveryPendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_DELIVER,
        Intent(context, ReliabilityTestReceiver::class.java).apply {
            action = ReliabilityTestReceiver.ACTION_DELIVER
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun historyPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN,
        Intent(context, ReliabilityHistoryActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun testActivityPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_OPEN,
        Intent(context, ReliabilityTestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun dismissPendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_DISMISS,
        Intent(context, ReliabilityTestReceiver::class.java).apply {
            action = ReliabilityTestReceiver.ACTION_DISMISS
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
