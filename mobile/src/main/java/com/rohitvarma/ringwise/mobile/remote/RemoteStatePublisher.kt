package com.rohitvarma.ringwise.mobile.remote

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import com.rohitvarma.ringwise.mobile.BuildConfig
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.isWaitingWakeCheck
import com.rohitvarma.ringwise.mobile.runtime.buildWearOfflineSnapshots
import com.rohitvarma.ringwise.mobile.sync.awaitResult
import java.time.Clock
import java.time.ZoneId

/**
 * Writes `users/{uid}/remote/state`: the phone's battery and the alarms the page can act on.
 * Every value the page sends back in a command (ids, revision, times) comes from here, and the
 * phone checks each against its own data again before acting.
 */
internal class RemoteStatePublisher(
    private val context: Context,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val clock: Clock = Clock.systemUTC(),
) {
    suspend fun publish(userId: String, reason: String) {
        val state = buildState(reason)
        firestore.collection(RemoteControlProtocol.USERS).document(userId)
            .collection(RemoteControlProtocol.REMOTE).document(RemoteControlProtocol.STATE_DOC)
            .set(state)
            .awaitResult()
    }

    internal suspend fun buildState(reason: String): Map<String, Any?> {
        val database = AlarmRuntime.database(context)
        val alarmsById = database.alarmDao().getAll()
            .map(AlarmEntityMapper::toDomain)
            .associateBy { it.id }
        val activeEntities = database.occurrenceDao().getAllActive()
        val active = activeEntities.map(OccurrenceEntityMapper::toDomain)
        val rows = AlarmRuntime.upcomingAlarmController(context, clock)
            .load(RemoteControlProtocol.MAX_PUBLISHED_ALARMS)
        val snapshots = buildWearOfflineSnapshots(rows, active.mapTo(mutableSetOf()) { it.id })
        val upcoming = rows.zip(snapshots).map { (row, snapshot) ->
            mapOf(
                "occurrenceId" to snapshot.occurrenceId,
                "alarmId" to snapshot.alarmId,
                "revision" to snapshot.alarmRevision,
                "scheduledAt" to snapshot.scheduledAt.toEpochMilli(),
                "effectiveAt" to snapshot.effectiveAt.toEpochMilli(),
                "nextScheduledAt" to snapshot.nextScheduledAt?.toEpochMilli(),
                "updatedAt" to snapshot.expectedUpdatedAt.toEpochMilli(),
                "title" to snapshot.title.take(TITLE_LIMIT),
                "state" to row.occurrence.state.name,
                "moved" to (row.occurrence.adjustedAt != null),
                "snoozeCount" to snapshot.snoozeCount,
            )
        }
        val ringing = active.filter { it.state == OccurrenceState.RINGING }.take(MAX_RINGING).map { occurrence ->
            val alarm = alarmsById[occurrence.alarmId]
            mapOf(
                "occurrenceId" to occurrence.id,
                "alarmId" to occurrence.alarmId,
                "revision" to occurrence.alarmRevision,
                "scheduledAt" to occurrence.scheduledAt.toEpochMilli(),
                "effectiveAt" to occurrence.effectiveAt.toEpochMilli(),
                "updatedAt" to occurrence.updatedAt.toEpochMilli(),
                "title" to (occurrence.rotationStep?.title ?: alarm?.label ?: "Alarm").take(TITLE_LIMIT),
                "snoozeCount" to occurrence.snoozeCount,
            )
        }
        // Missed rings of alarms that have since been deleted are left out: nothing to act on.
        val missed = database.occurrenceDao().getMissed()
            .filter { alarmsById.containsKey(it.alarmId) }
            .take(MAX_MISSED)
            .map(OccurrenceEntityMapper::toDomain)
            .map { occurrence ->
                val alarm = alarmsById[occurrence.alarmId]
                mapOf(
                    "occurrenceId" to occurrence.id,
                    "alarmId" to occurrence.alarmId,
                    "revision" to occurrence.alarmRevision,
                    "scheduledAt" to occurrence.scheduledAt.toEpochMilli(),
                    "effectiveAt" to occurrence.effectiveAt.toEpochMilli(),
                    "updatedAt" to occurrence.updatedAt.toEpochMilli(),
                    "title" to (occurrence.rotationStep?.title ?: alarm?.label ?: "Alarm").take(TITLE_LIMIT),
                )
            }
        // "Have you done it?" checks waiting after a dismiss: the page offers "Yes, done" before they
        // ring again. Only checks still waiting on this dismiss: a record kept while the alarm rings
        // again, or one whose alarm is gone, has nothing to confirm.
        val checks = database.wakeConfirmationDao().getAll().mapNotNull { check ->
            val occurrence = database.occurrenceDao().getById(check.occurrenceId)
                ?.let(OccurrenceEntityMapper::toDomain) ?: return@mapNotNull null
            if (!isWaitingWakeCheck(check, occurrence) || !alarmsById.containsKey(check.alarmId)) return@mapNotNull null
            check to occurrence
        }.take(MAX_MISSED).map { (check, occurrence) ->
            val alarm = alarmsById[check.alarmId]
            mapOf(
                "occurrenceId" to check.occurrenceId,
                "alarmId" to check.alarmId,
                "updatedAt" to check.expectedOccurrenceUpdatedAtEpochMilli,
                "dueAt" to check.dueAtEpochMilli,
                "effectiveAt" to occurrence.effectiveAt.toEpochMilli(),
                "title" to (occurrence.rotationStep?.title ?: alarm?.label ?: "Alarm").take(TITLE_LIMIT),
            )
        }
        val snooze = SnoozePreferences(context).load()
        val battery = batteryStatus()
        return mapOf(
            "schemaVersion" to RemoteControlProtocol.SCHEMA_VERSION,
            "deviceId" to InstallIdentity(context).id(),
            "deviceName" to deviceName(),
            "appVersion" to BuildConfig.VERSION_NAME.take(40),
            "zoneId" to ZoneId.systemDefault().id.take(64),
            "battery" to battery.first,
            "charging" to battery.second,
            "reason" to reason.take(40).ifBlank { "update" },
            "moveChoices" to WearAlarmProtocol.MOVE_LATER_MINUTES,
            "snoozeChoices" to snooze.choices.take(16),
            "alarms" to upcoming,
            "ringing" to ringing,
            "missed" to missed,
            "checks" to checks,
            "publishedAt" to FieldValue.serverTimestamp(),
        )
    }

    /** Percent (or -1 when unknown) and whether it is plugged in. */
    private fun batteryStatus(): Pair<Int, Boolean> {
        val sticky = context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return -1 to false
        val level = sticky.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = sticky.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
        val plugged = sticky.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return percent to plugged
    }

    private fun deviceName(): String = remoteDeviceName()

    private companion object {
        const val TITLE_LIMIT = 120
        const val MAX_RINGING = 8
        const val MAX_MISSED = 8
    }
}

/** "Pixel 11 Pro", "Samsung SM-F976B": how the page and alerts name this phone. */
internal fun remoteDeviceName(): String =
    "${Build.MANUFACTURER.replaceFirstChar(Char::uppercaseChar)} ${Build.MODEL}"
        .let { if (Build.MODEL.startsWith(Build.MANUFACTURER, ignoreCase = true)) Build.MODEL else it }
        .replace('_', ' ')
        .take(80)
        .ifBlank { "Phone" }
