package com.rohitvarma.ringwise.mobile.runtime

import android.Manifest
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.RingingActivity
import com.rohitvarma.ringwise.mobile.RingingPopupActivity
import com.rohitvarma.ringwise.mobile.UpcomingAlarmsActivity
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.data.UpcomingAdjustmentPreferences
import android.app.KeyguardManager
import com.rohitvarma.ringwise.mobile.data.BannerAppearancePreferences
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.RingingPresentationMode
import com.rohitvarma.ringwise.mobile.data.RingingPresentationPreferences
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationEntity
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationPreferences
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object AlarmNotifications {
    const val RINGING_NOTIFICATION_ID = 51_001
    private const val UPCOMING_NOTIFICATION_ID = 51_002
    private const val RINGING_CHANNEL = "ringing_alarms"
    private const val RINGING_BANNER_CHANNEL = "ringing_alarms_banner"
    private const val UPCOMING_CHANNEL = "upcoming_alarms"
    private const val MISSED_CHANNEL = "missed_alarm_follow_ups"
    private const val WAKE_CONFIRMATION_CHANNEL = "wake_confirmations"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val ringing = NotificationChannel(
            RINGING_CHANNEL,
            "Ringing alarms",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alarms that are currently ringing"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val upcoming = NotificationChannel(
            UPCOMING_CHANNEL,
            "Upcoming alarms",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "The next scheduled alarm and quick adjustments"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val missed = NotificationChannel(
            MISSED_CHANNEL,
            "Missed alarm follow-ups",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Persistent follow-ups for alarms that received no response"
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val wakeConfirmation = NotificationChannel(
            WAKE_CONFIRMATION_CHANNEL,
            "Follow-up checks",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Check whether you have completed the task after dismissing selected alarms"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        // Used only while the sleek banner is showing, so Android does not also peek a heads-up.
        val ringingBanner = NotificationChannel(
            RINGING_BANNER_CHANNEL,
            "Ringing alarms (banner)",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Alarms ringing behind the sleek top banner"
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannels(
            listOf(ringing, ringingBanner, upcoming, missed, wakeConfirmation),
        )
    }

    /** Whether the user picked the sleek banner, whatever the lock state makes this ring use. */
    fun bannerStyleSelected(context: Context): Boolean =
        RingingPresentationPreferences(context).load() == RingingPresentationMode.POPUP_CARD

    /**
     * The placeholder the service must post the instant it starts, before it can load the alarm.
     * On a high-importance alarm channel this is peeked as a heads-up that covers the banner for a
     * few seconds, so with the banner selected it is posted quietly instead.
     */
    /**
     * The style actually used for this ring. A locked phone keeps the full-screen takeover, because
     * that surface is built for the keyguard (large targets, visible without unlocking) while the
     * banner exists for when the phone is already in use.
     */
    private fun effectiveRingingMode(context: Context): RingingPresentationMode {
        val mode = RingingPresentationPreferences(context).load()
        if (mode != RingingPresentationMode.POPUP_CARD) return mode
        if (!BannerAppearancePreferences(context).load().fullScreenWhenLocked) return mode
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        return if (keyguard?.isKeyguardLocked == true) {
            RingingPresentationMode.FULL_SCREEN
        } else {
            mode
        }
    }

    fun startingNotification(context: Context): Notification {
        val bannerStyle = effectiveRingingMode(context) == RingingPresentationMode.POPUP_CARD
        return NotificationCompat.Builder(
            context,
            if (bannerStyle) RINGING_BANNER_CHANNEL else RINGING_CHANNEL,
        )
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle("Alarm is starting")
            .setCategory(
                if (bannerStyle) {
                    NotificationCompat.CATEGORY_SERVICE
                } else {
                    NotificationCompat.CATEGORY_ALARM
                },
            )
            .setPriority(
                if (bannerStyle) {
                    NotificationCompat.PRIORITY_LOW
                } else {
                    NotificationCompat.PRIORITY_MAX
                },
            )
            .setOngoing(true)
            .build()
    }

    fun ringingNotification(
        context: Context,
        occurrence: AlarmOccurrence,
        alarm: AlarmDefinition,
        snoozeAllowed: Boolean = SnoozePreferences(context).load()
            .canSnooze(occurrence.snoozeCount),
        bannerBuried: Boolean = false,
    ): Notification {
        val title = occurrence.rotationStep?.title ?: alarm.label
        val snoozeChoices = SnoozePreferences(context).load().choices.take(2)
        val wakeConfirmation = activeWakeConfirmation(
            alarm = alarm,
            configuration = WakeConfirmationPreferences(context).load(),
        )
        // Rich content: the system still draws the card around it, but this supplies the hierarchy.
        val richContent = RemoteViews(context.packageName, R.layout.notification_ringing).apply {
            setTextViewText(
                R.id.notification_time,
                occurrence.effectiveAt.atZone(ZoneId.systemDefault()).format(TIME_FORMAT),
            )
            setTextViewText(R.id.notification_label, title)
        }
        val alarmStyle = effectiveRingingMode(context)
        // With the banner on screen the notification is only a fallback, so it must not peek. Once
        // the ringing service reports the banner buried, it alerts like a normal alarm instead:
        // quiet, it sat collapsed under "Next alarm" at the bottom of the shade.
        val bannerStyle = alarmStyle == RingingPresentationMode.POPUP_CARD && !bannerBuried
        val channelId = if (bannerStyle) RINGING_BANNER_CHANNEL else RINGING_CHANNEL
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle(title)
            .setContentText(
                wakeConfirmation?.let { "Alarm is ringing · follow-up check after Dismiss" }
                    ?: "Alarm is ringing",
            )
            // CATEGORY_ALARM is treated as alerting whatever the channel says, so in banner mode
            // the fallback notification is posted as a plain ongoing service notification.
            .setCategory(
                if (bannerStyle) {
                    NotificationCompat.CATEGORY_SERVICE
                } else {
                    NotificationCompat.CATEGORY_ALARM
                },
            )
            .setPriority(
                if (bannerStyle) {
                    NotificationCompat.PRIORITY_LOW
                } else {
                    NotificationCompat.PRIORITY_MAX
                },
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(ringingActivityIntent(context, occurrence.id))
        if (bannerStyle) {
            // Keep this instance plain. Supplying a custom heads-up layout asks the system to
            // peek it, which would stack a second card next to the banner.
            builder.setSilent(true)
        } else {
            builder
                // A live "ringing for" timer in the header while the alarm is going off.
                .setUsesChronometer(true)
                .setWhen(occurrence.updatedAt.toEpochMilli())
                .setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setCustomContentView(richContent)
                .setCustomHeadsUpContentView(richContent)
                .setCustomBigContentView(richContent)
        }
        if (snoozeAllowed) {
            snoozeChoices.forEach { minutes ->
                builder.addAction(
                    R.drawable.ic_notif_snooze,
                    "Snooze $minutes",
                    actionIntent(
                        context,
                        occurrence,
                        AlarmActionReceiver.ACTION_SNOOZE,
                        minutes,
                        ReliabilityEventSource.NOTIFICATION,
                    ),
                )
            }
        }
        builder.addAction(
            R.drawable.ic_notif_dismiss,
            wakeConfirmation?.let { "Dismiss · check ${it.delayMinutes} min" } ?: "Dismiss",
            actionIntent(
                context,
                occurrence,
                AlarmActionReceiver.ACTION_DISMISS,
                source = ReliabilityEventSource.NOTIFICATION,
            ),
        )
        // The alarm style decides how much of the screen the ring takes over.
        val takeover = when (alarmStyle) {
            RingingPresentationMode.FULL_SCREEN -> ringingActivityIntent(context, occurrence.id)
            // The banner is opened directly by openRingingScreen below, so no full-screen intent.
            RingingPresentationMode.POPUP_CARD -> null
            RingingPresentationMode.NOTIFICATION_ONLY -> null
        }
        android.util.Log.d(
            "RingwiseRing",
            "ringing style=$alarmStyle takeover=${takeover != null} fullScreenAllowed=${canUseFullScreenIntent(context)}",
        )
        if (takeover != null && canUseFullScreenIntent(context)) {
            builder.setFullScreenIntent(takeover, true)
        }
        return builder.build()
    }

    fun showUpcoming(
        context: Context,
        occurrence: AlarmOccurrence,
        alarm: AlarmDefinition,
    ) {
        val time = occurrence.effectiveAt.atZone(ZoneId.systemDefault()).format(TIME_FORMAT)
        val normalTime = occurrence.scheduledAt.atZone(ZoneId.systemDefault()).format(TIME_FORMAT)
        val adjustmentMinutes = UpcomingAdjustmentPreferences(context).load()
        val content = if (occurrence.adjustedAt == null) {
            "$time · ${alarm.label}"
        } else {
            "$time (normally $normalTime) · ${alarm.label}"
        }
        val notification = NotificationCompat.Builder(context, UPCOMING_CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle("Next alarm")
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setContentIntent(upcomingAlarmsIntent(context))
            .addAction(
                0,
                "Skip",
                actionIntent(
                    context,
                    occurrence,
                    AlarmActionReceiver.ACTION_SKIP,
                    source = ReliabilityEventSource.NOTIFICATION,
                ),
            )
            .addAction(
                0,
                "−$adjustmentMinutes min",
                actionIntent(
                    context,
                    occurrence,
                    AlarmActionReceiver.ACTION_ADJUST,
                    -adjustmentMinutes,
                    ReliabilityEventSource.NOTIFICATION,
                ),
            )
            .addAction(
                0,
                "+$adjustmentMinutes min",
                actionIntent(
                    context,
                    occurrence,
                    AlarmActionReceiver.ACTION_ADJUST,
                    adjustmentMinutes,
                    ReliabilityEventSource.NOTIFICATION,
                ),
            )
            .build()
        notifySafely(context, UPCOMING_NOTIFICATION_ID, notification)
    }

    fun showRinging(context: Context, notification: Notification) {
        notifySafely(context, RINGING_NOTIFICATION_ID, notification)
    }

    fun showMissedFollowUp(
        context: Context,
        occurrence: AlarmOccurrence,
        alarm: AlarmDefinition?,
    ) {
        val title = occurrence.rotationStep?.title ?: alarm?.label ?: "Alarm"
        val time = occurrence.effectiveAt.atZone(ZoneId.systemDefault()).format(TIME_FORMAT)
        val notification = NotificationCompat.Builder(context, MISSED_CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle("Missed: $title")
            .setContentText("Scheduled $time · Did you complete it?")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("Scheduled $time · Did you complete it?"),
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mainActivityIntent(context))
            .addAction(
                0,
                "Done",
                actionIntent(
                    context,
                    occurrence,
                    AlarmActionReceiver.ACTION_MISSED_DONE,
                    source = ReliabilityEventSource.NOTIFICATION,
                ),
            )
            .addAction(
                0,
                "Remind in $MISSED_FOLLOW_UP_REMINDER_MINUTES min",
                actionIntent(
                    context,
                    occurrence,
                    AlarmActionReceiver.ACTION_MISSED_REMIND,
                    MISSED_FOLLOW_UP_REMINDER_MINUTES,
                    ReliabilityEventSource.NOTIFICATION,
                ),
            )
            .build()
        notifySafely(context, missedFollowUpNotificationId(occurrence.id), notification)
    }

    fun showWakeConfirmation(
        context: Context,
        confirmation: WakeConfirmationEntity,
        occurrence: AlarmOccurrence,
        alarm: AlarmDefinition,
    ) {
        val title = occurrence.rotationStep?.title ?: alarm.label
        val ringAgainAt = Instant.ofEpochMilli(confirmation.dueAtEpochMilli)
            .atZone(ZoneId.systemDefault())
            .format(WAKE_TIME_FORMAT)
        val retryLabel = if (confirmation.attemptsRemaining == 1) {
            "1 re-ring left"
        } else {
            "${confirmation.attemptsRemaining} re-rings left"
        }
        val content = "$title · Ringwise will ring again at $ringAgainAt unless you confirm."
        val notification = NotificationCompat.Builder(context, WAKE_CONFIRMATION_CHANNEL)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle("Have you done it?")
            .setContentText(content)
            .setSubText(retryLabel)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mainActivityIntent(context))
            .addAction(
                0,
                "Yes, done",
                actionIntent(
                    context,
                    occurrence,
                    AlarmActionReceiver.ACTION_WAKE_CONFIRMED,
                    source = ReliabilityEventSource.NOTIFICATION,
                ),
            )
            .addAction(
                0,
                "Remind me again now",
                actionIntent(
                    context,
                    occurrence,
                    AlarmActionReceiver.ACTION_WAKE_RING_NOW,
                    source = ReliabilityEventSource.NOTIFICATION,
                ),
            )
            .build()
        notifySafely(context, wakeConfirmationNotificationId(occurrence.id), notification)
    }

    /**
     * Opens the ringing surface the user picked. This is the real launcher: the alarm broadcast
     * arrives here from [AlarmReceiver] and the app sends the pending intent itself, so selecting an
     * alarm style has to be honoured here and not only in the notification's full-screen intent.
     */
    fun openRingingScreen(context: Context, occurrenceId: String) {
        val alarmStyle = effectiveRingingMode(context)
        val target = when (alarmStyle) {
            RingingPresentationMode.FULL_SCREEN -> RingingActivity::class.java
            RingingPresentationMode.POPUP_CARD -> RingingPopupActivity::class.java
            // The heads-up notification with snooze and dismiss is the whole experience.
            RingingPresentationMode.NOTIFICATION_ONLY -> {
                Log.d(TAG, "openRingingScreen skipped for style=$alarmStyle")
                return
            }
        }
        Log.d(TAG, "openRingingScreen style=$alarmStyle target=${target.simpleName}")
        val pendingIntent = ringingTargetIntent(
            context = context,
            occurrenceId = occurrenceId,
            target = target,
            requestSalt = if (target == RingingPopupActivity::class.java) "ringBanner" else "ring",
        )
        val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(
                    backgroundActivityStartMode(),
                )
                .toBundle()
        } else {
            null
        }
        try {
            pendingIntent.send(context, 0, null, null, null, null, options)
        } catch (error: PendingIntent.CanceledException) {
            Log.w(TAG, "Unable to open the ringing screen", error)
        }
    }

    fun cancelUpcoming(context: Context) {
        NotificationManagerCompat.from(context).cancel(UPCOMING_NOTIFICATION_ID)
    }

    fun cancelRinging(context: Context) {
        NotificationManagerCompat.from(context).cancel(RINGING_NOTIFICATION_ID)
    }

    fun cancelMissedFollowUp(context: Context, occurrenceId: String) {
        NotificationManagerCompat.from(context).cancel(missedFollowUpNotificationId(occurrenceId))
    }

    fun cancelWakeConfirmation(context: Context, occurrenceId: String) {
        NotificationManagerCompat.from(context).cancel(wakeConfirmationNotificationId(occurrenceId))
    }

    private fun notifySafely(context: Context, id: Int, notification: Notification) {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    private fun canUseFullScreenIntent(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    private fun ringingActivityIntent(context: Context, occurrenceId: String): PendingIntent =
        ringingTargetIntent(context, occurrenceId, RingingActivity::class.java, "ring")

    private fun ringingTargetIntent(
        context: Context,
        occurrenceId: String,
        target: Class<out android.app.Activity>,
        requestSalt: String,
    ): PendingIntent {
        val creatorOptions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic()
                .setPendingIntentCreatorBackgroundActivityStartMode(
                    backgroundActivityStartMode(),
                )
                .toBundle()
        } else {
            null
        }
        return PendingIntent.getActivity(
            context,
            ("$requestSalt:$occurrenceId").hashCode(),
            Intent(context, target).apply {
                putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, occurrenceId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            creatorOptions,
        )
    }

    private fun upcomingAlarmsIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        51_004,
        Intent(context, UpcomingAlarmsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun mainActivityIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        51_005,
        Intent(context, com.rohitvarma.ringwise.mobile.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun actionIntent(
        context: Context,
        occurrence: AlarmOccurrence,
        action: String,
        minutes: Int = 0,
        source: ReliabilityEventSource,
    ): PendingIntent {
        val requestKey = "$action:${occurrence.id}:$minutes:${occurrence.updatedAt.toEpochMilli()}"
        return PendingIntent.getBroadcast(
            context,
            requestKey.hashCode(),
            Intent(context, AlarmActionReceiver::class.java).apply {
                this.action = action
                putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, occurrence.id)
                putExtra(AlarmIntents.EXTRA_MINUTES, minutes)
                putExtra(AlarmIntents.EXTRA_ACTION_SOURCE, source.name)
                putExtra(
                    AlarmIntents.EXTRA_EXPECTED_UPDATED_AT,
                    occurrence.updatedAt.toEpochMilli(),
                )
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE h:mm a")
    private val WAKE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")

    @Suppress("DEPRECATION")
    private fun backgroundActivityStartMode(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }

    private const val TAG = "AlarmNotifications"
}

internal fun missedFollowUpNotificationId(occurrenceId: String): Int =
    0x5A000000 or (occurrenceId.hashCode() and 0x00FFFFFF)

internal fun wakeConfirmationNotificationId(occurrenceId: String): Int =
    0x5B000000 or (occurrenceId.hashCode() and 0x00FFFFFF)
