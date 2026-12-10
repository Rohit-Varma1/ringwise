package com.rohitvarma.ringwise.wear

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import com.rohitvarma.ringwise.core.RingingVoiceDiagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the watch does with a ring, given the wrist sensor. */
internal enum class WristRingDecision {
    /** Worn, setting off, no sensor, or no answer in time: ring as before. */
    RING,
    /** Off the wrist (or on the charger): no buzz, no screen, no microphone. */
    HOLD,
    /** The sensor has not answered yet: show nothing until it does, briefly. */
    WAIT,
}

internal fun wristRingDecision(
    enabled: Boolean,
    sensorAvailable: Boolean,
    onCharger: Boolean,
    onWrist: Boolean?,
): WristRingDecision = when {
    !enabled -> WristRingDecision.RING
    onCharger -> WristRingDecision.HOLD
    !sensorAvailable -> WristRingDecision.RING
    onWrist == null -> WristRingDecision.WAIT
    onWrist -> WristRingDecision.RING
    else -> WristRingDecision.HOLD
}

/**
 * A watch backup ring held while the watch was off the wrist rings when it is put on, but not once
 * it is more than [WearWristGate.HELD_BACKUP_LIMIT_MILLIS] late: by then it is a missed alarm.
 * Phone rings need no limit; the phone ends them.
 */
internal fun heldBackupTooLate(state: WearRingingState, nowEpochMilli: Long): Boolean =
    state.offlineBackup &&
        nowEpochMilli - state.effectiveAtEpochMilli > WearWristGate.HELD_BACKUP_LIMIT_MILLIS

/** Local watch setting, on by default. */
internal class WearWristPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "wrist_gate",
        Context.MODE_PRIVATE,
    )
    var quietOffWrist: Boolean
        get() = preferences.getBoolean("quiet_off_wrist", true)
        set(value) { preferences.edit().putBoolean("quiet_off_wrist", value).apply() }
}

/**
 * Keeps the watch from ringing while it is off the wrist: no vibration, no ringing screen, no
 * microphone, for phone rings and the watch's own backup rings alike. It watches the off-body
 * sensor (the one that locks the watch when taken off) only while a ring exists. Taking the watch
 * off silences a ring after [OFF_SETTLE_MILLIS]; putting it on rings at once.
 */
internal object WearWristGate {
    const val HELD_BACKUP_LIMIT_MILLIS = 30 * 60_000L
    private const val OFF_SETTLE_MILLIS = 5_000L
    private const val FIRST_READING_TIMEOUT_MILLIS = 1_000L
    private const val TAG = "WearWristGate"

    private val handler = Handler(Looper.getMainLooper())
    private val mutableQuiet = MutableStateFlow(false)

    /** True while the current ring is held silent (or waiting for the sensor's first answer). */
    val quiet: StateFlow<Boolean> = mutableQuiet.asStateFlow()

    private val mutableSilencedCount = MutableStateFlow(0)

    /** Counts rings silenced by taking the watch off; the ringing screen closes when it rises. */
    val silencedCount: StateFlow<Int> = mutableSilencedCount.asStateFlow()

    private var appContext: Context? = null
    private var listening = false
    private var onWrist: Boolean? = null
    private var waitingForFirstReading = false
    /** The sensor gave no first answer in time for this ring: treat the watch as worn. */
    private var assumeWorn = false
    private var settleWakeLock: PowerManager.WakeLock? = null

    /** The occurrence held past [HELD_BACKUP_LIMIT_MILLIS]: worn again, it stays silent. */
    @Volatile
    private var tooLateOccurrenceId: String? = null

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val worn = event.values.firstOrNull()?.let { it >= 0.5f } ?: true
            onReading(worn)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private val firstReadingTimeout = Runnable {
        val ring = synchronized(this) {
            if (!waitingForFirstReading) return@synchronized false
            waitingForFirstReading = false
            assumeWorn = true
            mutableQuiet.value = false
            true
        }
        if (ring) {
            journal("Wrist sensor gave no answer in ${FIRST_READING_TIMEOUT_MILLIS}ms; ringing as usual")
            present()
        }
    }

    private val settleOff = Runnable {
        val silence = synchronized(this) {
            if (onWrist != false || mutableQuiet.value) return@synchronized false
            mutableQuiet.value = true
            true
        }
        releaseSettleWakeLock()
        if (silence) silenceCurrentRing()
    }

    /**
     * Called before a ring is shown, and starts watching the sensor for this ring. [WristRingDecision.HOLD]
     * means show only the silent card, [WristRingDecision.WAIT] means show nothing until the sensor
     * answers (at most [FIRST_READING_TIMEOUT_MILLIS]), and [WristRingDecision.RING] rings as before.
     */
    fun decide(context: Context, state: WearRingingState): WristRingDecision {
        var newlyHeld = false
        val decision = synchronized(this) {
            // Always the application context: a SensorManager from the short-lived Data Layer
            // service's context is dropped with that service, silently taking the listener with it
            // (seen on the watch 2026-10-23: the "on wrist" reading never arrived).
            val app = context.applicationContext
            appContext = app
            val enabled = WearWristPreferences(app).quietOffWrist
            val sensor = offBodySensor(app)
            if (enabled && sensor != null) startListening(app, sensor)
            val decided = wristRingDecision(
                enabled = enabled,
                sensorAvailable = sensor != null,
                onCharger = context.isOnCharger(),
                onWrist = onWrist ?: if (assumeWorn) true else null,
            ).let { if (it == WristRingDecision.RING && state.occurrenceId == tooLateOccurrenceId) WristRingDecision.HOLD else it }
            when (decided) {
                WristRingDecision.RING -> mutableQuiet.value = false
                WristRingDecision.HOLD -> {
                    newlyHeld = !mutableQuiet.value
                    mutableQuiet.value = true
                }
                WristRingDecision.WAIT -> if (!waitingForFirstReading) {
                    waitingForFirstReading = true
                    mutableQuiet.value = true
                    handler.postDelayed(firstReadingTimeout, FIRST_READING_TIMEOUT_MILLIS)
                }
            }
            decided
        }
        if (newlyHeld && state.occurrenceId != tooLateOccurrenceId) {
            journal("Watch off wrist: ring held silent; occurrence=${state.occurrenceId}")
        }
        return decision
    }

    /** True while the watch may buzz for the current ring. */
    fun allowsAlarmVibration(): Boolean {
        if (mutableQuiet.value) return false
        val occurrenceId = WearRingingStore.state.value?.occurrenceId ?: return true
        return occurrenceId != tooLateOccurrenceId
    }

    /** The ring is over (handled, cleared or replaced): stop watching the sensor. */
    fun end(context: Context) {
        synchronized(this) {
            handler.removeCallbacks(firstReadingTimeout)
            handler.removeCallbacks(settleOff)
            waitingForFirstReading = false
            assumeWorn = false
            mutableQuiet.value = false
            tooLateOccurrenceId = null
            if (listening) {
                context.applicationContext.getSystemService(SensorManager::class.java)
                    ?.unregisterListener(listener)
                listening = false
            }
            onWrist = null
        }
        releaseSettleWakeLock()
    }

    private fun startListening(context: Context, sensor: Sensor) {
        if (listening) return
        listening = context.getSystemService(SensorManager::class.java)?.registerListener(
            listener,
            sensor,
            SensorManager.SENSOR_DELAY_NORMAL,
            handler,
        ) == true
        if (!listening) Log.w(TAG, "Unable to watch the off-body sensor")
    }

    private fun onReading(worn: Boolean) {
        var ring = false
        var silenceAfterSettle = false
        var heldOnFirstReading = false
        synchronized(this) {
            val first = waitingForFirstReading
            onWrist = worn
            if (first) {
                waitingForFirstReading = false
                handler.removeCallbacks(firstReadingTimeout)
            }
            if (worn) {
                handler.removeCallbacks(settleOff)
                if (mutableQuiet.value) {
                    mutableQuiet.value = false
                    ring = true
                }
            } else if (first) {
                // Already silent while waiting; stay that way without a settle.
                heldOnFirstReading = true
            } else if (!mutableQuiet.value) {
                silenceAfterSettle = true
            }
        }
        when {
            ring -> {
                releaseSettleWakeLock()
                present()
            }
            heldOnFirstReading -> {
                journal("Watch off wrist: ring held silent")
                appContext?.let { context ->
                    WearRingingStore.state.value?.let { WearAlarmNotifications.showHeldCard(context, it) }
                }
            }
            silenceAfterSettle -> {
                handler.removeCallbacks(settleOff)
                acquireSettleWakeLock()
                handler.postDelayed(settleOff, OFF_SETTLE_MILLIS)
            }
        }
    }

    /** Rings the current state for real: watch put on, or the sensor's first answer was "worn". */
    private fun present() {
        val context = appContext ?: return
        WearAlarmStateTransition.run {
            val state = WearRingingStore.state.value ?: return@run
            if (heldBackupTooLate(state, System.currentTimeMillis())) {
                tooLateOccurrenceId = state.occurrenceId
                journal("Watch put on, but the held backup ring is over 30 minutes late: left silent; " +
                    "occurrence=${state.occurrenceId}")
                WearAlarmNotifications.showHeldCard(context, state)
                return@run
            }
            journal("Watch on wrist: ringing; occurrence=${state.occurrenceId}")
            WearAlarmNotifications.showRinging(context, state)
            WearAlarmNotifications.openRingingScreen(context)
        }
    }

    private fun silenceCurrentRing() {
        val context = appContext ?: return
        WearAlarmStateTransition.run {
            val state = WearRingingStore.state.value ?: return@run
            journal("Watch taken off: ring silenced after ${OFF_SETTLE_MILLIS / 1000}s; " +
                "occurrence=${state.occurrenceId}")
            WearAlarmVibration.stop(context)
            WearAlarmNotifications.showHeldCard(context, state)
            mutableSilencedCount.value += 1
        }
    }

    private fun acquireSettleWakeLock() {
        val context = appContext ?: return
        val lock = settleWakeLock ?: context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ringwise:wristSettle")
            .apply { setReferenceCounted(false) }
            .also { settleWakeLock = it }
        lock.acquire(OFF_SETTLE_MILLIS + 2_000L)
    }

    private fun releaseSettleWakeLock() {
        settleWakeLock?.takeIf { it.isHeld }?.release()
    }

    private fun journal(line: String) {
        Log.i(TAG, line)
        appContext?.let { RingingVoiceDiagnostics(it).record(line) }
    }

    private fun offBodySensor(context: Context): Sensor? {
        val manager = context.applicationContext.getSystemService(SensorManager::class.java) ?: return null
        return manager.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT, true)
            ?: manager.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)
    }

    internal fun hasSensor(context: Context): Boolean = offBodySensor(context) != null
}

/** Plugged in at all, including a full battery that has stopped charging. */
private fun Context.isOnCharger(): Boolean {
    val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
    return battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
}
