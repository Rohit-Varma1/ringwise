package com.rohitvarma.ringwise.mobile.runtime

import android.content.Context
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** One ring the watch is about to give (or is giving) from its own copy of the schedule. */
internal data class WearBackupRingQuestion(
    val backupId: String,
    val alarmId: String,
    /** The alarm's version in the watch's copy. */
    val alarmRevision: Long,
    val scheduledAtEpochMilli: Long,
)

internal sealed interface WearBackupRingVerdict {
    /** Due on the phone too, or the phone cannot tell: the watch rings, as it always did. */
    data object Ring : WearBackupRingVerdict

    /** The phone knows this ring should not happen; [reason] is for the watch's journal. */
    data class Quiet(val reason: String) : WearBackupRingVerdict

    /** Moved later or snoozed on the phone: quiet now, and the backup belongs at the new time. */
    data class Later(val occurrence: WearOfflineOccurrenceSnapshot) : WearBackupRingVerdict
}

/** What the phone has for the alarm the watch asked about; null when the alarm is gone. */
internal data class WearBackupRingAlarm(val enabled: Boolean, val revision: Long)

/** What the phone has stored for that one ring, if anything. */
internal data class WearBackupRingRecord(val state: OccurrenceState, val effectiveAt: Instant)

/**
 * Answers the watch. Only what the phone positively knows makes a ring quiet: a skip, an answer,
 * a later time, a deleted, switched-off or changed alarm, or ringing switched off on this phone.
 * Anything it cannot tell stays a ring, which is what the watch did before it could ask.
 *
 * [upcoming] is the same list the phone publishes to the watch. It only holds rings whose time is
 * still ahead, so it answers for a ring that was moved or snoozed (and for a watch whose clock
 * runs a little ahead); a ring whose time has passed is answered from what is stored for it.
 */
internal fun wearBackupRingVerdict(
    question: WearBackupRingQuestion,
    ringingEnabledOnPhone: Boolean,
    alarm: WearBackupRingAlarm?,
    upcoming: List<WearOfflineOccurrenceSnapshot>,
    record: WearBackupRingRecord?,
    now: Instant,
): WearBackupRingVerdict {
    if (!ringingEnabledOnPhone) return WearBackupRingVerdict.Quiet("ringing is switched off on the phone")
    if (alarm == null) return WearBackupRingVerdict.Quiet("the alarm was deleted")
    if (!alarm.enabled) return WearBackupRingVerdict.Quiet("the alarm is switched off")
    val dueBy = now.plus(DUE_TOLERANCE)
    upcoming.firstOrNull { it.backupId == question.backupId }?.let { planned ->
        return if (planned.effectiveAt > dueBy) WearBackupRingVerdict.Later(planned) else WearBackupRingVerdict.Ring
    }
    return when (record?.state) {
        OccurrenceState.SKIPPED -> WearBackupRingVerdict.Quiet("skipped on the phone")
        OccurrenceState.COMPLETED, OccurrenceState.VERIFYING ->
            WearBackupRingVerdict.Quiet("already answered on the phone")
        OccurrenceState.CANCELLED -> WearBackupRingVerdict.Quiet("cancelled on the phone")
        // Rang on the phone and nobody answered: the wrist is exactly where it should still ring.
        OccurrenceState.RINGING, OccurrenceState.MISSED, OccurrenceState.MISSED_UNRESOLVED ->
            WearBackupRingVerdict.Ring
        OccurrenceState.SCHEDULED, OccurrenceState.QUEUED, OccurrenceState.SNOOZED ->
            if (record.effectiveAt > dueBy) {
                WearBackupRingVerdict.Quiet("moved to a later time on the phone")
            } else {
                WearBackupRingVerdict.Ring
            }
        // Nothing stored for that time. An alarm changed since the watch's copy no longer rings
        // then (a ring it still planned would be in [upcoming]); otherwise the phone cannot tell.
        null -> if (alarm.revision > question.alarmRevision) {
            WearBackupRingVerdict.Quiet("the alarm was changed on the phone")
        } else {
            WearBackupRingVerdict.Ring
        }
    }
}

/**
 * The watch's clock and the phone's differ by a second or two, and the watch asks at the ring's
 * time by its own clock. Shorter than any snooze or move (those are a minute or more).
 */
private val DUE_TOLERANCE: Duration = Duration.ofSeconds(30)

/**
 * Reads what [wearBackupRingVerdict] needs from the phone's own data. It changes no alarm and no
 * ring (loading the upcoming list tidies away expired moves, as every load of it does).
 */
internal class WearBackupRingChecker(
    context: Context,
    private val database: AlarmDatabase = AlarmRuntime.database(context),
    private val clock: Clock = Clock.systemUTC(),
) {
    private val applicationContext = context.applicationContext

    suspend fun answer(question: WearBackupRingQuestion): WearBackupRingVerdict {
        val ringingEnabled = database.syncDao().isRingEnabledOnThisDevice()
        val alarm = database.alarmDao().getById(question.alarmId)?.let(AlarmEntityMapper::toDomain)
        val upcoming = if (ringingEnabled && alarm?.enabled == true) {
            val rows = AlarmRuntime.upcomingAlarmController(applicationContext, clock).load(MAX_OCCURRENCES)
            val activeIds = database.occurrenceDao().getAllActive()
                .map(OccurrenceEntityMapper::toDomain)
                .mapTo(mutableSetOf()) { it.id }
            buildWearOfflineSnapshots(rows, activeIds)
        } else {
            emptyList()
        }
        val record = database.occurrenceDao()
            .getLatestForAlarmAt(question.alarmId, question.scheduledAtEpochMilli)
            ?.let(OccurrenceEntityMapper::toDomain)
            ?.let { WearBackupRingRecord(it.state, it.effectiveAt) }
        return wearBackupRingVerdict(
            question = question,
            ringingEnabledOnPhone = ringingEnabled,
            alarm = alarm?.let { WearBackupRingAlarm(it.enabled, it.revision) },
            upcoming = upcoming,
            record = record,
            now = clock.instant(),
        )
    }

    private companion object {
        /** The same number of rows the published schedule is built from. */
        const val MAX_OCCURRENCES = 256
    }
}
