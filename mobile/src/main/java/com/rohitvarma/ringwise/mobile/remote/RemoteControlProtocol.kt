package com.rohitvarma.ringwise.mobile.remote

import com.rohitvarma.ringwise.core.RingingVoiceCommandParser
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import java.time.Duration
import java.time.Instant

/**
 * The web remote control: the page writes one command to `users/{uid}/remoteCommands/{id}` and
 * asks the relay to wake this phone with a push; the phone then reads every pending command,
 * carries out each one through the same code the widget and the Watch use, and answers it.
 * The push itself carries nothing: Firestore (owner-only rules) is the only source of commands.
 */
object RemoteControlProtocol {
    const val SCHEMA_VERSION = 1L

    const val USERS = "users"
    const val REMOTE = "remote"
    const val STATE_DOC = "state"
    const val PUSH_DOC = "push"
    const val COMMANDS = "remoteCommands"

    const val STATUS_PENDING = "pending"
    const val STATUS_DONE = "done"
    const val STATUS_FAILED = "failed"
    const val STATUS_EXPIRED = "expired"

    /** A command older than this when the phone first sees it is answered, never carried out. */
    val MAX_COMMAND_AGE: Duration = Duration.ofMinutes(3)

    /** Allows for the phone's clock running behind the server's. */
    val MAX_CLOCK_AHEAD: Duration = Duration.ofSeconds(30)

    /** Answered commands are removed after this, so the collection stays small. */
    val ANSWERED_RETENTION: Duration = Duration.ofDays(2)

    /** A created alarm rings at least this far ahead, and at most a year ahead. */
    val MIN_CREATE_LEAD: Duration = Duration.ofMinutes(1)
    val MAX_CREATE_AHEAD: Duration = Duration.ofDays(400)
    const val MAX_CREATED_LABEL = 80

    const val MAX_PUBLISHED_ALARMS = 12
    const val MAX_MESSAGE_LENGTH = 300
}

enum class RemoteAction(val wire: String) {
    PING("ping"),
    SKIP("skip"),
    UNDO_SKIP("undoSkip"),
    MOVE_LATER("moveLater"),
    RESTORE("restore"),
    SNOOZE("snooze"),
    DISMISS("dismiss"),
    DONE("done"),
    /** A wake check after a dismiss: "yes, I'm up", so it does not ring again. */
    CONFIRM_AWAKE("confirmAwake"),
    /** Deletes the whole alarm (every repeat), as the widget's Delete does. */
    DELETE("delete"),
    /**
     * Sets a new one-time alarm at [RemoteCommand.scheduledAt] named [RemoteCommand.title] (2026-11-20: Rohit's ai
     * sets one two days before a plan's reset runs out). Sent by ai on his Mac, signed in as him.
     */
    CREATE("create"),
    /** Reads words typed on the page and answers what they mean; saves nothing ([RemoteTypedAlarm]). */
    DRAFT_ALARM("draftAlarm"),
    /** Saves what a [DRAFT_ALARM] answer showed. */
    SET_ALARM("setAlarm"),
    /** Deletes the alarms a [SET_ALARM] made, while they are still as it made them. */
    UNDO_ALARM("undoAlarm"),
    ;

    companion object {
        fun fromWire(value: String?): RemoteAction? = entries.firstOrNull { it.wire == value }
    }
}

data class RemoteCommand(
    val id: String,
    val action: RemoteAction,
    val alarmId: String,
    val occurrenceId: String,
    val scheduledAt: Long,
    val revision: Long,
    val expectedUpdatedAt: Long,
    val expectedEffectiveAt: Long,
    val minutes: Int,
    val title: String,
    val createdAt: Instant?,
    /** When it was tapped, by the page's clock (the rules keep that near the server's). */
    val confirmedAt: Instant? = null,
    val request: RemoteAlarmRequest? = null,
)

/** Reads a command document; null when it is not a command this build understands. */
fun decodeRemoteCommand(id: String, data: Map<String, Any?>): RemoteCommand? {
    if ((data["schemaVersion"] as? Number)?.toLong() != RemoteControlProtocol.SCHEMA_VERSION) return null
    val action = RemoteAction.fromWire(data["action"] as? String) ?: return null
    fun long(key: String): Long? = (data[key] as? Number)?.toLong()
    return RemoteCommand(
        id = id,
        action = action,
        alarmId = data["alarmId"] as? String ?: return null,
        occurrenceId = data["occurrenceId"] as? String ?: return null,
        scheduledAt = long("scheduledAt") ?: return null,
        revision = long("revision") ?: return null,
        expectedUpdatedAt = long("expectedUpdatedAt") ?: return null,
        expectedEffectiveAt = long("expectedEffectiveAt") ?: return null,
        minutes = long("minutes")?.toInt() ?: return null,
        title = (data["title"] as? String).orEmpty(),
        createdAt = data["createdAt"] as? Instant,
        confirmedAt = data["confirmedAt"] as? Instant,
        request = RemoteTypedAlarm.decode(data["request"]),
    )
}

sealed interface RemoteCommandCheck {
    data object Ok : RemoteCommandCheck
    data class Refuse(val status: String, val message: String) : RemoteCommandCheck
}

/**
 * Whether a command may be carried out now: fresh, and complete for its action. A command the
 * phone sees late (the push was held back, or the phone was off) is answered as expired and never
 * applied, so a skip or dismiss can never land long after it was meant.
 */
fun checkRemoteCommand(command: RemoteCommand, now: Instant): RemoteCommandCheck {
    val createdAt = command.createdAt
        ?: return RemoteCommandCheck.Refuse(RemoteControlProtocol.STATUS_FAILED, "The command had no time on it.")
    if (createdAt.isAfter(now.plus(RemoteControlProtocol.MAX_CLOCK_AHEAD))) {
        return RemoteCommandCheck.Refuse(
            RemoteControlProtocol.STATUS_FAILED,
            "The phone's clock disagrees with the server's, so nothing was changed.",
        )
    }
    if (Duration.between(createdAt, now) > RemoteControlProtocol.MAX_COMMAND_AGE) {
        return RemoteCommandCheck.Refuse(
            RemoteControlProtocol.STATUS_EXPIRED,
            "Reached the phone too late (over ${RemoteControlProtocol.MAX_COMMAND_AGE.toMinutes()} min), so nothing was changed.",
        )
    }
    val incomplete = RemoteCommandCheck.Refuse(RemoteControlProtocol.STATUS_FAILED, "That command was incomplete.")
    when (command.action) {
        RemoteAction.PING -> Unit
        RemoteAction.SKIP, RemoteAction.UNDO_SKIP, RemoteAction.RESTORE, RemoteAction.DELETE ->
            if (command.alarmId.isBlank() || command.scheduledAt <= 0L || command.revision <= 0L) return incomplete
        RemoteAction.MOVE_LATER -> {
            if (command.alarmId.isBlank() || command.scheduledAt <= 0L || command.revision <= 0L ||
                command.expectedEffectiveAt <= 0L) return incomplete
            if (command.minutes !in WearAlarmProtocol.MOVE_LATER_MINUTES) {
                return RemoteCommandCheck.Refuse(RemoteControlProtocol.STATUS_FAILED, "That move is not one the phone offers.")
            }
        }
        RemoteAction.SNOOZE -> {
            if (command.occurrenceId.isBlank()) return incomplete
            if (command.minutes !in 1..RingingVoiceCommandParser.MAX_SNOOZE_MINUTES) {
                return RemoteCommandCheck.Refuse(RemoteControlProtocol.STATUS_FAILED, "That snooze length is not allowed.")
            }
        }
        RemoteAction.DISMISS, RemoteAction.DONE ->
            if (command.occurrenceId.isBlank()) return incomplete
        RemoteAction.CONFIRM_AWAKE ->
            if (command.occurrenceId.isBlank() || command.expectedUpdatedAt <= 0L) return incomplete
        RemoteAction.CREATE -> {
            if (command.title.isBlank()) return incomplete
            val at = Instant.ofEpochMilli(command.scheduledAt)
            if (command.scheduledAt <= 0L || !at.isAfter(now.plus(RemoteControlProtocol.MIN_CREATE_LEAD))) {
                return RemoteCommandCheck.Refuse(RemoteControlProtocol.STATUS_FAILED, "That alarm time has already passed.")
            }
            if (at.isAfter(now.plus(RemoteControlProtocol.MAX_CREATE_AHEAD))) {
                return RemoteCommandCheck.Refuse(RemoteControlProtocol.STATUS_FAILED, "That alarm is too far ahead.")
            }
        }
        RemoteAction.DRAFT_ALARM -> {
            val request = command.request ?: return incomplete
            if (request.text.isBlank() || request.text.length > RemoteTypedAlarm.MAX_TEXT ||
                request.answers.size > RemoteTypedAlarm.MAX_ANSWERS) return incomplete
        }
        RemoteAction.SET_ALARM, RemoteAction.UNDO_ALARM -> {
            val request = command.request ?: return incomplete
            if (request.key.length < MIN_ALARM_KEY) return incomplete
            // From the tap, not only from reaching the server, so a held-back Set is never late.
            val tapped = command.confirmedAt ?: return incomplete
            if (Duration.between(tapped, now) > RemoteControlProtocol.MAX_COMMAND_AGE) {
                return RemoteCommandCheck.Refuse(
                    RemoteControlProtocol.STATUS_EXPIRED,
                    "Reached the phone too late (over ${RemoteControlProtocol.MAX_COMMAND_AGE.toMinutes()} min), so nothing was changed.",
                )
            }
            if (command.action == RemoteAction.SET_ALARM &&
                (request.text.isBlank() || request.readAt <= 0L || request.fingerprint.isBlank() ||
                    request.answers.size > RemoteTypedAlarm.MAX_ANSWERS)) return incomplete
            if (command.action == RemoteAction.UNDO_ALARM &&
                (request.revisions.isEmpty() || request.revisions.size > RemoteTypedAlarm.MAX_ALARMS)) return incomplete
        }
    }
    return RemoteCommandCheck.Ok
}

private const val MIN_ALARM_KEY = 16

/** Plain words for a minute count, as the page shows them: "15 min", "2 h", "1 h 30 min". */
fun remoteMinutesLabel(minutes: Int): String {
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0 -> "$rest min"
        rest == 0 -> "$hours h"
        else -> "$hours h $rest min"
    }
}
