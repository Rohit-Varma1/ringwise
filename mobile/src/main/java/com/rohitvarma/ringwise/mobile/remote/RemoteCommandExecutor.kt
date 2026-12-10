package com.rohitvarma.ringwise.mobile.remote

import android.content.Context
import android.content.Intent
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.runtime.AlarmActionReceiver
import com.rohitvarma.ringwise.mobile.runtime.AlarmIntents
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.MissedAlarmFollowUpController
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksRefreshScheduler
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

data class RemoteCommandOutcome(
    val status: String,
    val message: String,
    /** More than a line, for the page: what a typed alarm would be, or what was set. */
    val reply: Map<String, Any?>? = null,
) {
    companion object {
        fun done(message: String, reply: Map<String, Any?>? = null) =
            RemoteCommandOutcome(RemoteControlProtocol.STATUS_DONE, message, reply)
        fun failed(message: String) = RemoteCommandOutcome(RemoteControlProtocol.STATUS_FAILED, message)
    }
}

/**
 * Carries out one checked command through the code the widget and the Watch already use, so
 * Undo, the Watch, Google Tasks and the history all follow as they do for a tap.
 */
internal class RemoteCommandExecutor(private val context: Context) {

    suspend fun execute(command: RemoteCommand): RemoteCommandOutcome {
        val name = command.title.ifBlank { "alarm" }
        return when (command.action) {
            RemoteAction.PING -> RemoteCommandOutcome.done("Phone answered.")
            RemoteAction.SKIP -> {
                if (!revisionIsCurrent(command)) return changedSince()
                val skipped = AlarmRuntime.skipController(context).skipOccurrence(
                    alarmId = command.alarmId,
                    scheduledAt = Instant.ofEpochMilli(command.scheduledAt),
                    expectedRevision = command.revision,
                    source = ReliabilityEventSource.REMOTE,
                )
                if (skipped != null) {
                    GoogleTasksRefreshScheduler.enqueue(context, command.alarmId, skipped.scheduledAt)
                    RemoteCommandOutcome.done("Skipped “$name” once.")
                } else {
                    RemoteCommandOutcome.failed("That ring is no longer there to skip.")
                }
            }
            RemoteAction.UNDO_SKIP -> {
                // The same restore the widget's and the Watch's Undo use: that ring only, only
                // while the alarm is unchanged and its time is still ahead.
                val restored = AlarmRuntime.skipController(context).undoSkipOccurrence(
                    alarmId = command.alarmId,
                    scheduledAt = Instant.ofEpochMilli(command.scheduledAt),
                    expectedRevision = command.revision,
                    source = ReliabilityEventSource.REMOTE,
                )
                if (restored != null) {
                    RemoteCommandOutcome.done("Skip undone. “$name” will ring.")
                } else {
                    RemoteCommandOutcome.failed("That skip can no longer be undone.")
                }
            }
            RemoteAction.MOVE_LATER -> {
                // Applies only while the alarm still rings at the time the page showed, so two
                // quick presses (or a retry) can never move it twice.
                val result = AlarmRuntime.upcomingAlarmController(context).adjust(
                    alarmId = command.alarmId,
                    scheduledAtEpochMilli = command.scheduledAt,
                    deltaMinutes = command.minutes,
                    expectedRevision = command.revision,
                    expectedCurrentEpochMilli = command.expectedEffectiveAt,
                    source = ReliabilityEventSource.REMOTE,
                )
                if (result.changed) {
                    RemoteCommandOutcome.done("Moved “$name” ${remoteMinutesLabel(command.minutes)} later.")
                } else {
                    RemoteCommandOutcome.failed(result.message)
                }
            }
            RemoteAction.RESTORE -> {
                if (!revisionIsCurrent(command)) return changedSince()
                // A snooze is stored as a move; restoring it would put the alarm back to a time
                // already past, so a snoozed alarm is never restored from the page.
                val snoozed = AlarmRuntime.database(context).occurrenceDao().getAllActive().any {
                    it.alarmId == command.alarmId && it.scheduledAtEpochMilli == command.scheduledAt &&
                        it.state == OccurrenceState.SNOOZED.name
                }
                if (snoozed) return RemoteCommandOutcome.failed("“$name” is snoozed. Use Later to push it back instead.")
                // Its normal time has passed (a moved snooze, for one): restoring would ring it now.
                if (command.scheduledAt <= System.currentTimeMillis() + RESTORE_LEAD_MILLIS) {
                    return RemoteCommandOutcome.failed("“$name”'s normal time has already passed, so it stays where it is.")
                }
                val result = AlarmRuntime.upcomingAlarmController(context)
                    .restore(command.alarmId, command.scheduledAt, ReliabilityEventSource.REMOTE)
                if (result.changed) RemoteCommandOutcome.done("“$name” is back at its normal time.")
                else RemoteCommandOutcome.failed(result.message)
            }
            RemoteAction.SNOOZE, RemoteAction.DISMISS -> stopRinging(command, name)
            RemoteAction.CONFIRM_AWAKE -> {
                val confirmed = com.rohitvarma.ringwise.mobile.runtime.WakeConfirmationController(context).confirmAwake(
                    occurrenceId = command.occurrenceId,
                    expectedOccurrenceUpdatedAtEpochMilli = command.expectedUpdatedAt,
                    source = ReliabilityEventSource.REMOTE,
                )
                // "This time": the alarm's later rings are untouched, only this follow-up ends.
                if (confirmed) RemoteCommandOutcome.done("Done. “$name” won't ask again this time.")
                else RemoteCommandOutcome.failed("That check has already ended: it was answered, or the alarm is ringing again.")
            }
            RemoteAction.DELETE -> {
                // Only the alarm as the page showed it (an edit since means the page asked about
                // something else) and never while it rings: checked in the delete's own transaction.
                if (AlarmRuntime.database(context).alarmDao().getById(command.alarmId) == null) {
                    return RemoteCommandOutcome.failed("“$name” was already deleted.")
                }
                val result = AlarmRuntime.upcomingAlarmController(context)
                    .delete(command.alarmId, expectedRevision = command.revision)
                if (result.changed) RemoteCommandOutcome.done(result.message)
                else RemoteCommandOutcome.failed(result.message)
            }
            RemoteAction.CREATE -> {
                // A one-time alarm on that date and minute, saved as the editor saves one, so the
                // Watch, sync and the widget follow; the answer carries its id for a later delete.
                val zone = ZoneId.systemDefault()
                val at = Instant.ofEpochMilli(command.scheduledAt).atZone(zone).withSecond(0).withNano(0)
                val now = Instant.now()
                val alarm = AlarmDefinition(
                    id = UUID.randomUUID().toString(),
                    label = command.title.trim().take(RemoteControlProtocol.MAX_CREATED_LABEL),
                    enabled = true,
                    schedule = Schedule(
                        zoneId = zone,
                        startDate = at.toLocalDate(),
                        rule = RecurrenceRule.Once(at.toLocalDate(), at.toLocalTime()),
                    ),
                    createdAt = now,
                    updatedAt = now,
                )
                AlarmRuntime.repository(context).save(alarm)
                AlarmRuntime.reconciler(context).reconcile()
                val day = java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d", java.util.Locale.US).format(at)
                RemoteCommandOutcome.done("Set “${alarm.label}” for $day, ${timeText(at.toInstant().toEpochMilli())}. id:${alarm.id}")
            }
            RemoteAction.DRAFT_ALARM -> draftAlarm(requireNotNull(command.request))
            RemoteAction.SET_ALARM -> setAlarm(requireNotNull(command.request))
            RemoteAction.UNDO_ALARM -> undoAlarm(requireNotNull(command.request))
            RemoteAction.DONE -> {
                val marked = MissedAlarmFollowUpController(context).markDone(
                    occurrenceId = command.occurrenceId,
                    expectedUpdatedAtEpochMilli = command.expectedUpdatedAt,
                    source = ReliabilityEventSource.REMOTE,
                )
                if (marked) RemoteCommandOutcome.done("Marked “$name” done.")
                else RemoteCommandOutcome.failed("That missed alarm was already handled.")
            }
        }
    }

    private fun draftAlarm(request: RemoteAlarmRequest): RemoteCommandOutcome {
        val zone = ZoneId.systemDefault()
        // Whole milliseconds: Set reads the words again at exactly this moment.
        val readAt = Instant.ofEpochMilli(System.currentTimeMillis())
        val reading = RemoteTypedAlarm.read(request.text, request.answers, readAt, zone)
        com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(context).record(
            com.rohitvarma.ringwise.mobile.voiceAlarmJournalLine(
                "Web typed, preview only", listOf(request.text), null, reading.resolved, request.answers))
        return when (reading) {
            is RemoteTypedAlarm.Reading.Ask ->
                RemoteCommandOutcome.done(reading.question, mapOf("kind" to "ask", "question" to reading.question))
            is RemoteTypedAlarm.Reading.Refused -> RemoteCommandOutcome.failed(reading.message)
            is RemoteTypedAlarm.Reading.Understood ->
                RemoteCommandOutcome.done(reading.confirmation, RemoteTypedAlarm.previewReply(reading, readAt, zone))
        }
    }

    private suspend fun setAlarm(request: RemoteAlarmRequest): RemoteCommandOutcome {
        // Already set by this same press (its answer was lost): say so, never again.
        settledSet(request)?.let { return it }
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val reading = RemoteTypedAlarm.read(request.text, request.answers, Instant.ofEpochMilli(request.readAt), zone)
        RemoteTypedAlarm.refuseSet(request, reading, now)?.let { return RemoteCommandOutcome.failed(it) }
        val understood = reading as RemoteTypedAlarm.Reading.Understood
        val alarms = RemoteTypedAlarm.withIds(understood.alarms, request.key, now)
        runCatching { AlarmRuntime.repository(context).saveAll(alarms) }.onFailure { error ->
            android.util.Log.e("RingwiseRemote", "Saving a typed alarm failed", error)
        }
        return settledSet(request) ?: RemoteCommandOutcome.failed("The phone could not save it, so nothing was set. Try again.")
    }

    /** The alarms this Set made, as they are now; null when it has made none. */
    private suspend fun settledSet(request: RemoteAlarmRequest): RemoteCommandOutcome? {
        val dao = AlarmRuntime.database(context).alarmDao()
        val ids = (0 until RemoteTypedAlarm.MAX_ALARMS).map { RemoteTypedAlarm.alarmId(request.key, it) }
        val slots = ids.map { id -> dao.getById(id)?.let(AlarmEntityMapper::toDomain) }
        val alarms = slots.filterNotNull()
        if (alarms.isEmpty()) {
            val syncDao = AlarmRuntime.database(context).syncDao()
            return if (ids.any { syncDao.tombstone(it) != null }) {
                RemoteCommandOutcome.failed("It was set, and has been deleted since. Check it again to set it anew.")
            } else {
                null
            }
        }
        val scheduled = runCatching { AlarmRuntime.reconciler(context).reconcile() }.isSuccess
        val what = if (alarms.size == 1) "“${alarms.single().label.take(120)}”" else "${alarms.size} alarms"
        return RemoteCommandOutcome.done(
            if (scheduled) "Set $what." else "Saved $what, but the phone could not schedule it yet. Open Ringwise on the phone.",
            // In the alarms' own order; 0 stands for one deleted since.
            mapOf("kind" to "set", "revisions" to slots.dropLastWhile { it == null }.map { it?.revision ?: 0L }),
        )
    }

    private suspend fun undoAlarm(request: RemoteAlarmRequest): RemoteCommandOutcome {
        val dao = AlarmRuntime.database(context).alarmDao()
        var gone = 0
        val refusals = mutableListOf<String>()
        request.revisions.forEachIndexed { index, revision ->
            val id = RemoteTypedAlarm.alarmId(request.key, index)
            if (revision <= 0L || dao.getById(id) == null) {
                gone += 1
            } else {
                val result = AlarmRuntime.upcomingAlarmController(context).delete(id, expectedRevision = revision)
                if (result.changed) gone += 1 else refusals += result.message
            }
        }
        val total = request.revisions.size
        return when {
            refusals.isEmpty() ->
                RemoteCommandOutcome.done(if (total == 1) "Undone. The alarm is gone." else "Undone. All $total alarms are gone.")
            gone > 0 -> RemoteCommandOutcome.failed("$gone of $total alarms removed. ${refusals.first()}")
            else -> RemoteCommandOutcome.failed(refusals.first())
        }
    }

    /**
     * For a command an earlier pass started but never answered: what came of it, where the phone
     * can tell; null where it can't.
     */
    suspend fun settleInterrupted(command: RemoteCommand): RemoteCommandOutcome? {
        val request = command.request ?: return null
        return when (command.action) {
            RemoteAction.DRAFT_ALARM -> RemoteCommandOutcome.failed("The phone was interrupted while reading that. Check it again.")
            RemoteAction.SET_ALARM -> settledSet(request)
                ?: RemoteCommandOutcome.failed("The phone was interrupted before saving it, so nothing was set. Try again.")
            else -> null
        }
    }

    /**
     * Snooze and dismiss go through the alarm's own action receiver (the path the notification,
     * the ringing screen and the Watch use, which also stops the sound and the Watch). It answers
     * nothing, so the phone watches the alarm's record for the change before replying.
     */
    private suspend fun stopRinging(command: RemoteCommand, name: String): RemoteCommandOutcome {
        val dao = AlarmRuntime.database(context).occurrenceDao()
        val before = dao.getById(command.occurrenceId)
            ?: return RemoteCommandOutcome.failed("That alarm is no longer ringing.")
        if (before.state != OccurrenceState.RINGING.name) {
            return RemoteCommandOutcome.failed("That alarm is no longer ringing.")
        }
        // Only the ring the page showed: after a snooze it rings again with a new record time,
        // and a press meant for the first ring must not land on the next one.
        if (command.expectedUpdatedAt != 0L && command.expectedUpdatedAt != before.updatedAtEpochMilli) {
            return RemoteCommandOutcome.failed("“$name” has rung again since. Check the page and try again.")
        }
        val snoozing = command.action == RemoteAction.SNOOZE
        context.sendBroadcast(
            Intent(context, AlarmActionReceiver::class.java).apply {
                action = if (snoozing) AlarmActionReceiver.ACTION_SNOOZE else AlarmActionReceiver.ACTION_DISMISS
                putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, command.occurrenceId)
                putExtra(AlarmIntents.EXTRA_EXPECTED_UPDATED_AT, before.updatedAtEpochMilli)
                putExtra(AlarmIntents.EXTRA_MINUTES, command.minutes)
                putExtra(AlarmIntents.EXTRA_ACTION_SOURCE, ReliabilityEventSource.REMOTE.name)
            },
        )
        repeat(STOP_CHECKS) {
            delay(STOP_CHECK_MILLIS)
            val after = dao.getById(command.occurrenceId)
            if (after == null || after.state != OccurrenceState.RINGING.name) {
                // Credit only the change this command makes: a snooze adds one to the count, a
                // dismiss completes it. Anything else (a snooze from the Watch during a remote
                // dismiss, the ring timing out) is reported as what it is.
                val snoozedHere = after?.state == OccurrenceState.SNOOZED.name &&
                    after.snoozeCount == before.snoozeCount + 1
                val dismissedHere = after?.state == OccurrenceState.COMPLETED.name ||
                    after?.state == OccurrenceState.VERIFYING.name
                return when {
                    snoozing && snoozedHere -> {
                        val until = after?.adjustedAtEpochMilli
                        RemoteCommandOutcome.done(
                            if (until != null) "Snoozed “$name” until ${timeText(until)}." else "Snoozed “$name”.",
                        )
                    }
                    !snoozing && dismissedHere -> {
                        val check = AlarmRuntime.database(context).wakeConfirmationDao()
                            .getByOccurrenceId(command.occurrenceId)
                        RemoteCommandOutcome.done(
                            if (check != null) {
                                "Dismissed “$name”. Wake check is on: it rings again at " +
                                    "${timeText(check.dueAtEpochMilli)} unless you confirm."
                            } else "Dismissed “$name”.",
                        )
                    }
                    else -> RemoteCommandOutcome.failed(
                        "“$name” stopped ringing, but not from this page (now ${
                            after?.state?.lowercase()?.replace('_', ' ') ?: "gone"
                        }).",
                    )
                }
            }
        }
        return RemoteCommandOutcome.failed(
            if (snoozing) "“$name” is still ringing: the phone did not snooze it (snooze limit reached?)."
            else "“$name” is still ringing: the phone did not stop it.",
        )
    }

    private fun timeText(epochMilli: Long): String =
        java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)
            .format(Instant.ofEpochMilli(epochMilli).atZone(java.time.ZoneId.systemDefault()))

    private suspend fun revisionIsCurrent(command: RemoteCommand): Boolean =
        AlarmRuntime.database(context).alarmDao().getById(command.alarmId)
            ?.let(AlarmEntityMapper::toDomain)
            ?.let { it.enabled && it.revision == command.revision } == true

    private fun changedSince() =
        RemoteCommandOutcome.failed("That alarm was changed or turned off since the page loaded.")

    private companion object {
        const val STOP_CHECKS = 20
        const val STOP_CHECK_MILLIS = 250L
        const val RESTORE_LEAD_MILLIS = 60_000L
    }
}
