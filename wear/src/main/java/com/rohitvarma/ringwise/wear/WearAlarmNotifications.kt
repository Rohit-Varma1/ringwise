package com.rohitvarma.ringwise.wear

import android.Manifest
import android.app.ActivityOptions
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

object WearAlarmNotifications {
    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Ringing alarms",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Alarm alerts mirrored from your phone"
            // Ringwise owns the repeating alarm waveform so it can continue until snooze/dismiss.
            enableVibration(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            setSound(null, null)
        }
        val heldChannel = NotificationChannel(
            HELD_CHANNEL_ID,
            "Alarms while off your wrist",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "A silent card for an alarm the watch holds back while it is off your wrist"
            enableVibration(false)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            setSound(null, null)
        }
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannels(listOf(channel, heldChannel))
    }

    /** Rings on the watch, unless it is off the wrist (see [WearWristGate]). */
    fun showRinging(context: Context, state: WearRingingState) {
        createChannel(context)
        when (WearWristGate.decide(context, state)) {
            WristRingDecision.HOLD -> {
                WearAlarmVibration.stop(context)
                showHeldCard(context, state)
                return
            }
            // The sensor answers within a second; it then rings or holds.
            WristRingDecision.WAIT -> return
            WristRingDecision.RING -> Unit
        }
        WearAlarmVibration.start(context)
        if (!canPostNotifications(context)) return
        val openIntent = openIntent(context)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle(state.title)
            .setContentText("Alarm ringing · turn the crown for snooze choices")
            .setContentIntent(openIntent)
            .setFullScreenIntent(openIntent, true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
        if (state.snoozeAllowed) {
            val usualMinutes = state.snoozeActions().first().minutes
            builder.addAction(
                R.drawable.ic_alarm_notification,
                "Snooze $usualMinutes min",
                actionIntent(context, state, RingAction.Snooze(usualMinutes), SNOOZE_REQUEST_CODE),
            )
        }
        val notification = builder.addAction(
                R.drawable.ic_alarm_notification,
                state.dismissLabel(),
                actionIntent(context, state, RingAction.Dismiss, DISMISS_REQUEST_CODE),
            )
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    /**
     * The alarm, silently, for a watch that is off the wrist: no vibration, no full-screen screen.
     * It keeps Snooze and Dismiss, and is replaced by the ringing notification once the watch is worn.
     */
    fun showHeldCard(context: Context, state: WearRingingState) {
        createChannel(context)
        if (!canPostNotifications(context)) return
        val builder = NotificationCompat.Builder(context, HELD_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle(state.title)
            .setContentText(
                if (state.offlineBackup) {
                    "Alarm due · silent while the watch is off your wrist"
                } else {
                    "Ringing on your phone · watch off your wrist"
                },
            )
            .setContentIntent(openIntent(context))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .setOngoing(true)
            .setAutoCancel(false)
        if (state.snoozeAllowed) {
            val usualMinutes = state.snoozeActions().first().minutes
            builder.addAction(
                R.drawable.ic_alarm_notification,
                "Snooze $usualMinutes min",
                actionIntent(context, state, RingAction.Snooze(usualMinutes), SNOOZE_REQUEST_CODE),
            )
        }
        val notification = builder.addAction(
            R.drawable.ic_alarm_notification,
            state.dismissLabel(),
            actionIntent(context, state, RingAction.Dismiss, DISMISS_REQUEST_CODE),
        ).build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }

    private fun canPostNotifications(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    // Ringwise's own screen while it is in front (resumed), or on its way there (created, first
    // resume not reached yet). It follows WearRingingStore, so it shows a ring (or the next one)
    // without being opened again. A screen that is paused under another window does not count:
    // a ring must bring it forward.
    @Volatile private var frontScreen: android.app.Activity? = null
    @Volatile private var frontScreenResumed = false
    @Volatile private var frontScreenOpeningSinceUptime = 0L

    fun screenOpening(screen: android.app.Activity) {
        frontScreen = screen
        frontScreenResumed = false
        frontScreenOpeningSinceUptime = android.os.SystemClock.uptimeMillis()
    }

    fun screenResumed(screen: android.app.Activity) {
        frontScreen = screen
        frontScreenResumed = true
    }

    fun screenLeft(screen: android.app.Activity) {
        if (frontScreen === screen) {
            frontScreen = null
            frontScreenResumed = false
        }
    }

    // A screen that is closing itself (the last ring just ended) does not count: the next ring
    // needs a new one. Nor does one whose opening has taken longer than a launch ever does.
    internal val screenIsOpen: Boolean
        get() {
            val screen = frontScreen ?: return false
            if (screen.isFinishing || screen.isDestroyed) return false
            return frontScreenResumed ||
                android.os.SystemClock.uptimeMillis() - frontScreenOpeningSinceUptime <= SCREEN_OPENING_MAX_MILLIS
        }

    private const val SCREEN_OPENING_MAX_MILLIS = 3_000L

    fun openRingingScreen(context: Context) {
        // Held off the wrist (or waiting for the sensor): the screen opens once the watch is worn.
        if (WearWristGate.quiet.value) return
        // Already open (or opening) and following the ring: opening it again pauses and resumes
        // it, and the crown is dead for that moment. The phone's ring state reaches the watch
        // about a second after the watch's own backup opened the screen, right as the crown turns.
        if (screenIsOpen && WearRingingStore.state.value != null) {
            com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(context)
                .record("Watch ring screen already open: not opened again")
            return
        }
        val pendingIntent = openIntent(context)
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
            Log.w(TAG, "Unable to open the watch ringing screen", error)
        }
    }

    fun cancelRinging(context: Context) {
        WearWristGate.end(context)
        WearAlarmVibration.stop(context)
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    private fun openIntent(context: Context): PendingIntent {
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
            OPEN_REQUEST_CODE,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            creatorOptions,
        )
    }

    private fun actionIntent(
        context: Context,
        state: WearRingingState,
        action: RingAction,
        requestCode: Int,
    ): PendingIntent = PendingIntent.getBroadcast(
        context,
        requestCode,
        Intent(context, WearAlarmActionReceiver::class.java).apply {
            this.action = when (action) {
                is RingAction.Snooze -> ACTION_SNOOZE
                // The notification never offers "Yes, done"; it is only on the ringing screen.
                RingAction.Dismiss, RingAction.DismissDone -> ACTION_DISMISS
                RingAction.Delete -> ACTION_DELETE
            }
            putExtra(EXTRA_OCCURRENCE_ID, state.occurrenceId)
            putExtra(EXTRA_MINUTES, (action as? RingAction.Snooze)?.minutes ?: 0)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    internal const val ACTION_SNOOZE = "com.rohitvarma.ringwise.wear.SNOOZE"
    internal const val ACTION_DISMISS = "com.rohitvarma.ringwise.wear.DISMISS"
    internal const val ACTION_DELETE = "com.rohitvarma.ringwise.wear.DELETE"
    internal const val EXTRA_OCCURRENCE_ID = "occurrence_id"
    internal const val EXTRA_MINUTES = "minutes"
    private const val CHANNEL_ID = "ringwise_wear_ringing_v2"
    private const val HELD_CHANNEL_ID = "ringwise_wear_held_off_wrist_v1"
    private const val NOTIFICATION_ID = 7101
    private const val OPEN_REQUEST_CODE = 7102
    private const val SNOOZE_REQUEST_CODE = 7103
    private const val DISMISS_REQUEST_CODE = 7104

    @Suppress("DEPRECATION")
    private fun backgroundActivityStartMode(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }

    private const val TAG = "WearAlarmNotifications"
}

class WearAlarmActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WearRingingStore.initialize(context)
        val state = WearRingingStore.state.value ?: return
        if (intent.getStringExtra(WearAlarmNotifications.EXTRA_OCCURRENCE_ID) != state.occurrenceId) {
            return
        }
        val action = when (intent.action) {
            WearAlarmNotifications.ACTION_SNOOZE -> {
                if (!state.snoozeAllowed) return
                val minutes = intent.getIntExtra(WearAlarmNotifications.EXTRA_MINUTES, 0)
                if (state.snoozeActions().none { it.minutes == minutes }) return
                RingAction.Snooze(minutes)
            }
            WearAlarmNotifications.ACTION_DISMISS -> RingAction.Dismiss
            WearAlarmNotifications.ACTION_DELETE -> RingAction.Delete
            else -> return
        }
        com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(context)
            .record("Watch ${action.title} requested via NOTIFICATION; occurrence=${state.occurrenceId}")
        val pendingResult = goAsync()
        WearCommandSender.send(context, state, action) {
            pendingResult.finish()
        }
    }
}
