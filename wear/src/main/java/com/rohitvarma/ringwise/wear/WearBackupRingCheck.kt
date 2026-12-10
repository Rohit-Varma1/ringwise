package com.rohitvarma.ringwise.wear

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.google.android.gms.wearable.DataMap
import com.rohitvarma.ringwise.core.RingingVoiceDiagnostics
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import java.util.UUID

/** What the watch remembers about asking the phone whether one backup ring is still due. */
internal data class BackupRingCheckEntry(
    /** The version of the ring that was asked about. An answer for another version is not for it. */
    val expectedUpdatedAtEpochMilli: Long,
    /** For a ring found late: when it rings anyway if the phone has not answered. 0 for a ring on time. */
    val ringAnywayAtEpochMilli: Long,
    /** The phone said ring. */
    val confirmed: Boolean,
    val firstAskedAtEpochMilli: Long,
    val lastAskedAtEpochMilli: Long,
    val asks: Int,
)

internal data class BackupRingTimePlan(
    val triggerAtEpochMilli: Long,
    /** Set when this call started the wait for a late ring: store it and ask the phone. */
    val newEntry: BackupRingCheckEntry?,
)

/**
 * When the next backup ring may happen. A ring whose time is still ahead, or has only just passed,
 * is never held: the wrist buzzes at the alarm's time. A ring found more than [BACKUP_RING_LATE_AFTER_MILLIS]
 * late means the watch was not running at its time (it was off, restarting, or its clock was
 * set), so its copy of the schedule may be old: the phone is asked first, and the ring happens
 * when the phone says so or after [BACKUP_RING_LATE_WAIT_MILLIS], whichever is first. Asking again
 * for the same ring keeps the first deadline, so the wait cannot grow. (Android would not ring a
 * ring found late any sooner than 5 s anyway: an alarm clock cannot be set nearer than that.)
 */
internal fun planBackupRingTime(
    effectiveAtEpochMilli: Long,
    expectedUpdatedAtEpochMilli: Long,
    nowEpochMilli: Long,
    entry: BackupRingCheckEntry?,
): BackupRingTimePlan {
    val soonest = nowEpochMilli + BACKUP_RING_SOONEST_MILLIS
    if (nowEpochMilli - effectiveAtEpochMilli <= BACKUP_RING_LATE_AFTER_MILLIS) {
        return BackupRingTimePlan(maxOf(effectiveAtEpochMilli, soonest), newEntry = null)
    }
    val known = entry?.takeIf { it.expectedUpdatedAtEpochMilli == expectedUpdatedAtEpochMilli }
    if (known == null) {
        val ringAnywayAt = nowEpochMilli + BACKUP_RING_LATE_WAIT_MILLIS
        return BackupRingTimePlan(
            triggerAtEpochMilli = ringAnywayAt,
            newEntry = BackupRingCheckEntry(
                expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
                ringAnywayAtEpochMilli = ringAnywayAt,
                confirmed = false,
                firstAskedAtEpochMilli = nowEpochMilli,
                lastAskedAtEpochMilli = nowEpochMilli,
                asks = 1,
            ),
        )
    }
    if (known.confirmed) return BackupRingTimePlan(soonest, newEntry = null)
    // Never later than a full wait from now either, should the watch's clock be set back meanwhile.
    return BackupRingTimePlan(
        known.ringAnywayAtEpochMilli.coerceIn(soonest, nowEpochMilli + BACKUP_RING_LATE_WAIT_MILLIS),
        newEntry = null,
    )
}

/**
 * True while a ring found late is waiting for the phone's answer (until its ring-anyway time,
 * and a moment more for the alarm clock to deliver it). While it waits, only the phone's answer
 * or that deadline decides it: a schedule arriving meanwhile never lists a ring whose time has
 * passed, skipped or not, and the two-minute limit on late rings was already passed on the way in.
 */
internal fun backupRingAwaitsAnswer(
    entry: BackupRingCheckEntry?,
    expectedUpdatedAtEpochMilli: Long,
    nowEpochMilli: Long,
): Boolean = entry != null &&
    entry.expectedUpdatedAtEpochMilli == expectedUpdatedAtEpochMilli &&
    entry.ringAnywayAtEpochMilli > 0L &&
    nowEpochMilli <= entry.ringAnywayAtEpochMilli + BACKUP_RING_DELIVERY_GRACE_MILLIS

internal enum class BackupRingAnswer {
    /** Not about the ring the watch holds now (another ring, an older version, a live phone ring). */
    IGNORE,
    /** The phone says it is due: ring, or keep ringing. */
    CONFIRM,
    /** The phone says it should not ring: stay quiet or stop, and do not offer it again. */
    QUIET,
    /** The phone moved it: stay quiet or stop now, and keep the backup at the phone's new time. */
    LATER,
}

/**
 * What an answer from the phone does. It only ever acts on the watch's own backup of that exact
 * ring and version, waiting or ringing; a ring the phone itself is driving on the watch is the
 * phone's to stop.
 */
internal fun backupRingAnswer(
    verdict: String?,
    backupId: String,
    askedExpectedUpdatedAtEpochMilli: Long,
    ringing: WearRingingState?,
    queued: WearOfflineOccurrence?,
    later: WearOfflineOccurrence?,
    nowEpochMilli: Long,
): BackupRingAnswer {
    val ringingBackup = ringing?.takeIf { it.offlineBackup && it.backupId == backupId }
    val heldVersion = ringingBackup?.expectedUpdatedAtEpochMilli
        ?: queued?.takeIf { it.backupId == backupId }?.expectedUpdatedAtEpochMilli
        ?: return BackupRingAnswer.IGNORE
    if (heldVersion != askedExpectedUpdatedAtEpochMilli) return BackupRingAnswer.IGNORE
    return when (verdict) {
        WearAlarmProtocol.VERDICT_RING -> BackupRingAnswer.CONFIRM
        WearAlarmProtocol.VERDICT_QUIET -> BackupRingAnswer.QUIET
        // Without a new time that is still ahead there is nothing to set the backup to: keep the ring.
        WearAlarmProtocol.VERDICT_LATER -> if (
            later != null && later.backupId == backupId && later.effectiveAtEpochMilli > nowEpochMilli
        ) {
            BackupRingAnswer.LATER
        } else {
            BackupRingAnswer.IGNORE
        }
        else -> BackupRingAnswer.IGNORE
    }
}

/**
 * How far past its time a backup ring must be found before the phone is asked first. A watch that
 * is running rings from the alarm clock it set beforehand, at the ring's time, and never comes
 * through here late; only a watch that was not running then (or whose clock was set) finds a ring
 * already past. The two seconds are for the alarm clock's own delivery.
 */
internal const val BACKUP_RING_LATE_AFTER_MILLIS = 2_000L

/** The longest a late backup ring waits for the phone's answer. */
internal const val BACKUP_RING_LATE_WAIT_MILLIS = 8_000L
private const val BACKUP_RING_SOONEST_MILLIS = 500L
private const val BACKUP_RING_DELIVERY_GRACE_MILLIS = 5_000L

/**
 * Asks the phone whether a ring from the watch's own copy of the schedule is still due, and acts
 * on the answer. A watch that was off when a ring was skipped (2026-12-09) rang it from its old
 * copy a minute after its time, with the phone in reach, and nothing could stop it.
 *
 * No answer always means ring: an out-of-reach phone or an older phone build leaves the backup
 * exactly as dependable as it was.
 */
object WearBackupRingCheck {
    private val main = Handler(Looper.getMainLooper())

    /** When [occurrence], the next backup ring, may happen. Starts the wait and the question for a late one. */
    internal fun ringTime(context: Context, occurrence: WearOfflineOccurrence, nowEpochMilli: Long): Long {
        val applicationContext = context.applicationContext
        val plan = planBackupRingTime(
            effectiveAtEpochMilli = occurrence.effectiveAtEpochMilli,
            expectedUpdatedAtEpochMilli = occurrence.expectedUpdatedAtEpochMilli,
            nowEpochMilli = nowEpochMilli,
            entry = readEntry(applicationContext, occurrence.backupId),
        )
        plan.newEntry?.let { entry ->
            writeEntry(applicationContext, occurrence.backupId, entry, nowEpochMilli)
            RingingVoiceDiagnostics(applicationContext).record(
                "Watch backup ring found ${nowEpochMilli - occurrence.effectiveAtEpochMilli}ms late: asking the phone, " +
                    "ringing in ${BACKUP_RING_LATE_WAIT_MILLIS}ms without an answer; occurrence=${occurrence.occurrenceId}",
            )
            send(applicationContext, Asked.of(occurrence), attemptsLeft = SEND_ATTEMPTS)
        }
        return plan.triggerAtEpochMilli
    }

    /** Whether [occurrence], found late, is still waiting for the phone's answer or its deadline. */
    internal fun awaitsAnswer(context: Context, occurrence: WearOfflineOccurrence, nowEpochMilli: Long): Boolean =
        backupRingAwaitsAnswer(
            readEntry(context.applicationContext, occurrence.backupId),
            occurrence.expectedUpdatedAtEpochMilli,
            nowEpochMilli,
        )

    /** A backup ring has just started: ask about it too, unless the phone already said ring. */
    internal fun askAboutRing(context: Context, state: WearRingingState) {
        if (!state.offlineBackup) return
        val applicationContext = context.applicationContext
        val now = System.currentTimeMillis()
        val known = readEntry(applicationContext, state.backupId)
            ?.takeIf { it.expectedUpdatedAtEpochMilli == state.expectedUpdatedAtEpochMilli }
        if (known?.confirmed == true) return
        writeEntry(
            applicationContext,
            state.backupId,
            known?.copy(lastAskedAtEpochMilli = now, asks = known.asks + 1) ?: BackupRingCheckEntry(
                expectedUpdatedAtEpochMilli = state.expectedUpdatedAtEpochMilli,
                ringAnywayAtEpochMilli = 0L,
                confirmed = false,
                firstAskedAtEpochMilli = now,
                lastAskedAtEpochMilli = now,
                asks = 1,
            ),
            now,
        )
        send(applicationContext, Asked.of(state), attemptsLeft = SEND_ATTEMPTS)
    }

    /**
     * The phone has just shown it is in reach (a schedule arrived, the connection came back):
     * ask again about a backup ring that is waiting or ringing without the phone's answer.
     */
    fun askAgainIfUnanswered(context: Context) {
        val applicationContext = context.applicationContext
        val now = System.currentTimeMillis()
        val ringing = WearRingingStore.state.value?.takeIf { it.offlineBackup }
        val asked = ringing?.let(Asked::of)
            ?: WearOfflineScheduleStore.next(applicationContext, now)
                ?.takeIf { now - it.effectiveAtEpochMilli > BACKUP_RING_LATE_AFTER_MILLIS }
                ?.let(Asked::of)
            ?: return
        val entry = readEntry(applicationContext, asked.backupId)
            ?.takeIf { it.expectedUpdatedAtEpochMilli == asked.expectedUpdatedAtEpochMilli }
            ?: return
        if (entry.confirmed || entry.asks >= MAX_ASKS || now - entry.lastAskedAtEpochMilli < ASK_AGAIN_AFTER_MILLIS) return
        writeEntry(applicationContext, asked.backupId, entry.copy(lastAskedAtEpochMilli = now, asks = entry.asks + 1), now)
        send(applicationContext, asked, attemptsLeft = 1)
    }

    /** The phone's answer. */
    internal fun applyResult(context: Context, data: DataMap) {
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) return
        val applicationContext = context.applicationContext
        val backupId = data.getString(WearAlarmProtocol.KEY_BACKUP_ID)?.takeIf(String::isNotBlank) ?: return
        val askedExpectedUpdatedAt = data.getLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, Long.MIN_VALUE)
        val verdict = data.getString(WearAlarmProtocol.KEY_VERDICT)
        val reason = data.getString(WearAlarmProtocol.KEY_RESULT_MESSAGE)?.takeIf(String::isNotBlank) ?: "no reason given"
        val later = data.getDataMap(WearAlarmProtocol.KEY_OCCURRENCE)?.let(WearOfflineScheduleDataHandler::parseOccurrence)
        WearRingingStore.initialize(applicationContext)
        WearAlarmStateTransition.run {
            val now = System.currentTimeMillis()
            val ringing = WearRingingStore.state.value
            val ringingBackup = ringing?.takeIf { it.offlineBackup && it.backupId == backupId }
            val queued = WearOfflineScheduleStore.get(applicationContext, backupId)
            val entry = readEntry(applicationContext, backupId)
                ?.takeIf { it.expectedUpdatedAtEpochMilli == askedExpectedUpdatedAt }
            val journal = RingingVoiceDiagnostics(applicationContext)
            val about = "occurrence=${ringingBackup?.occurrenceId ?: queued?.occurrenceId ?: "none"}; " +
                "answered ${entry?.let { now - it.firstAskedAtEpochMilli } ?: "?"}ms after the first ask"
            when (backupRingAnswer(verdict, backupId, askedExpectedUpdatedAt, ringing, queued, later, now)) {
                BackupRingAnswer.IGNORE -> journal.record(
                    "Watch backup check answer not used ($verdict: $reason); $about",
                )
                BackupRingAnswer.CONFIRM -> {
                    if (entry?.confirmed == true) return@run
                    writeEntry(
                        applicationContext,
                        backupId,
                        (entry ?: unaskedEntry(askedExpectedUpdatedAt, now)).copy(confirmed = true),
                        now,
                    )
                    journal.record(
                        "Watch backup check: the phone says ring; " +
                            "${if (ringingBackup != null) "already ringing" else "ringing now"}; $about",
                    )
                    // A late ring waiting on this answer rings now, not at the end of its wait. Rung
                    // directly: the alarm clock cannot be set less than 5 s ahead.
                    if (ringingBackup == null && queued != null && queued.effectiveAtEpochMilli <= now) {
                        WearOfflineAlarmScheduler.cancel(applicationContext)
                        WearOfflineAlarmScheduler.ring(applicationContext, backupId)
                    }
                }
                BackupRingAnswer.QUIET -> {
                    WearOfflineScheduleStore.markHandled(applicationContext, backupId, askedExpectedUpdatedAt, now)
                    stopBackupRing(applicationContext, ringingBackup, now)
                    if (ringingBackup == null) dropFromRingingGroup(applicationContext, now)
                    journal.record(
                        "Watch backup ring ${if (ringingBackup != null) "stopped" else "kept quiet"}: $reason; $about",
                    )
                    WearOfflineAlarmScheduler.reschedule(applicationContext)
                    WearOfflineScheduleDataHandler.refresh(applicationContext)
                }
                BackupRingAnswer.LATER -> {
                    WearOfflineScheduleStore.adoptPhoneOccurrence(applicationContext, later!!)
                    stopBackupRing(applicationContext, ringingBackup, now)
                    if (ringingBackup == null) dropFromRingingGroup(applicationContext, now)
                    journal.record(
                        "Watch backup ring ${if (ringingBackup != null) "stopped" else "kept quiet"}: $reason, " +
                            "now at ${later.effectiveAtEpochMilli}; $about",
                    )
                    WearOfflineAlarmScheduler.reschedule(applicationContext)
                    WearOfflineScheduleDataHandler.refresh(applicationContext)
                }
            }
        }
    }

    private fun stopBackupRing(context: Context, ringingBackup: WearRingingState?, nowEpochMilli: Long) {
        if (ringingBackup == null) return
        WearRingingStore.clear(context, maxOf(nowEpochMilli, WearRingingStore.lastChangedAt() + 1L))
        WearAlarmNotifications.cancelRinging(context)
    }

    /**
     * A ring that was waiting has just been made quiet or moved. If a backup ring for the same
     * time is already buzzing and names it ("2 due now · …"), the ring keeps going and shows
     * only the alarms still due with it.
     */
    private fun dropFromRingingGroup(context: Context, nowEpochMilli: Long) {
        val ringing = WearRingingStore.state.value?.takeIf { it.offlineBackup && it.sameTimeTotal > 1 } ?: return
        val others = WearOfflineScheduleStore.occurrencesAt(context, ringing.effectiveAtEpochMilli)
            .filterNot { it.backupId == ringing.backupId }
            .map(WearOfflineOccurrence::title)
        if (others == ringing.sameTimeOtherTitles) return
        WearRingingStore.update(
            context,
            ringing.copy(
                sameTimeTotal = others.size + 1,
                sameTimeOtherTitles = others,
                changedAtEpochMilli = maxOf(nowEpochMilli, WearRingingStore.lastChangedAt() + 1L),
            ),
        )
    }

    private fun send(context: Context, asked: Asked, attemptsLeft: Int) {
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_REQUEST_ID, UUID.randomUUID().toString())
            putString(WearAlarmProtocol.KEY_BACKUP_ID, asked.backupId)
            putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, asked.occurrenceId)
            putString(WearAlarmProtocol.KEY_ALARM_ID, asked.alarmId)
            putLong(WearAlarmProtocol.KEY_ALARM_REVISION, asked.alarmRevision)
            putLong(WearAlarmProtocol.KEY_SCHEDULED_AT, asked.scheduledAtEpochMilli)
            putLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, asked.expectedUpdatedAtEpochMilli)
        }.toByteArray()
        sendToConnectedNodes(
            context = context,
            path = WearAlarmProtocol.BACKUP_RING_CHECK_MESSAGE_PATH,
            payload = payload,
            onMessageSent = { sent ->
                // Just after the watch starts, the phone can take a moment to show as connected.
                if (!sent && attemptsLeft > 1) {
                    main.postDelayed(
                        { if (stillUnanswered(context, asked)) send(context, asked, attemptsLeft - 1) },
                        SEND_RETRY_MILLIS,
                    )
                }
            },
        )
    }

    private fun stillUnanswered(context: Context, asked: Asked): Boolean {
        val entry = readEntry(context, asked.backupId)
            ?.takeIf { it.expectedUpdatedAtEpochMilli == asked.expectedUpdatedAtEpochMilli }
            ?: return false
        if (entry.confirmed) return false
        val ringing = WearRingingStore.state.value?.takeIf { it.offlineBackup && it.backupId == asked.backupId }
        return ringing != null || WearOfflineScheduleStore.get(context, asked.backupId) != null
    }

    private fun unaskedEntry(expectedUpdatedAtEpochMilli: Long, nowEpochMilli: Long) = BackupRingCheckEntry(
        expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
        ringAnywayAtEpochMilli = 0L,
        confirmed = false,
        firstAskedAtEpochMilli = nowEpochMilli,
        lastAskedAtEpochMilli = nowEpochMilli,
        asks = 0,
    )

    /** The identity of a ring as sent to the phone. */
    private data class Asked(
        val backupId: String,
        val occurrenceId: String,
        val alarmId: String,
        val alarmRevision: Long,
        val scheduledAtEpochMilli: Long,
        val expectedUpdatedAtEpochMilli: Long,
    ) {
        companion object {
            fun of(occurrence: WearOfflineOccurrence) = Asked(
                backupId = occurrence.backupId,
                occurrenceId = occurrence.occurrenceId,
                alarmId = occurrence.alarmId,
                alarmRevision = occurrence.alarmRevision,
                scheduledAtEpochMilli = occurrence.scheduledAtEpochMilli,
                expectedUpdatedAtEpochMilli = occurrence.expectedUpdatedAtEpochMilli,
            )

            fun of(state: WearRingingState) = Asked(
                backupId = state.backupId,
                occurrenceId = state.occurrenceId,
                alarmId = state.alarmId,
                alarmRevision = state.alarmRevision,
                scheduledAtEpochMilli = state.scheduledAtEpochMilli,
                expectedUpdatedAtEpochMilli = state.expectedUpdatedAtEpochMilli,
            )
        }
    }

    @Synchronized
    internal fun readEntry(context: Context, backupId: String): BackupRingCheckEntry? =
        decodeBackupRingCheckEntry(preferences(context).getString(backupId, null))

    @Synchronized
    private fun writeEntry(context: Context, backupId: String, entry: BackupRingCheckEntry, nowEpochMilli: Long) {
        val preferences = preferences(context)
        val expired = preferences.all.mapNotNull { (key, value) ->
            val firstAskedAt = decodeBackupRingCheckEntry(value as? String)?.firstAskedAtEpochMilli
            key.takeIf { it != backupId && (firstAskedAt == null || nowEpochMilli - firstAskedAt > ENTRY_RETENTION_MILLIS) }
        }
        preferences.edit().apply {
            expired.forEach(::remove)
            putString(backupId, encodeBackupRingCheckEntry(entry))
        }.apply()
    }

    /** Forgets every question asked. For tests that start from a clean watch. */
    @Synchronized
    internal fun forgetAll(context: Context) {
        preferences(context).edit().clear().commit()
    }

    private fun preferences(context: Context) = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    private const val PREFERENCES_NAME = "wear_backup_ring_checks"
    private const val SEND_ATTEMPTS = 3
    private const val SEND_RETRY_MILLIS = 2_000L
    private const val ASK_AGAIN_AFTER_MILLIS = 3_000L
    private const val MAX_ASKS = 8
    private const val ENTRY_RETENTION_MILLIS = 30 * 60_000L
}

internal fun encodeBackupRingCheckEntry(entry: BackupRingCheckEntry): String = listOf(
    entry.expectedUpdatedAtEpochMilli,
    entry.ringAnywayAtEpochMilli,
    if (entry.confirmed) 1 else 0,
    entry.firstAskedAtEpochMilli,
    entry.lastAskedAtEpochMilli,
    entry.asks,
).joinToString("\t")

internal fun decodeBackupRingCheckEntry(value: String?): BackupRingCheckEntry? {
    val parts = value?.split('\t') ?: return null
    if (parts.size != 6) return null
    return BackupRingCheckEntry(
        expectedUpdatedAtEpochMilli = parts[0].toLongOrNull() ?: return null,
        ringAnywayAtEpochMilli = parts[1].toLongOrNull() ?: return null,
        confirmed = parts[2] == "1",
        firstAskedAtEpochMilli = parts[3].toLongOrNull() ?: return null,
        lastAskedAtEpochMilli = parts[4].toLongOrNull() ?: return null,
        asks = parts[5].toIntOrNull() ?: return null,
    )
}
