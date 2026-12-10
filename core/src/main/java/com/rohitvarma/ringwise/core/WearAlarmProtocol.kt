package com.rohitvarma.ringwise.core

/** Shared private protocol used between Ringwise's phone and Wear OS apps. */
object WearAlarmProtocol {
    const val SCHEMA_VERSION = 1
    const val RINGING_STATE_PATH = "/ringwise/ringing"
    const val RINGING_MESSAGE_PATH = "/ringwise/ringing-now"
    const val ACTION_MESSAGE_PATH = "/ringwise/action"
    const val OFFLINE_SCHEDULE_PATH = "/ringwise/offline-schedule"
    const val OFFLINE_ACTION_PATH_PREFIX = "/ringwise/offline-action/"
    const val VOICE_ALARM_MESSAGE_PATH = "/ringwise/voice-alarm"
    const val VOICE_TRANSCRIPT_MESSAGE_PATH = "/ringwise/voice-transcript"
    const val VOICE_ALARM_RESULT_MESSAGE_PATH = "/ringwise/voice-alarm-result"
    const val UPCOMING_ACTION_MESSAGE_PATH = "/ringwise/upcoming-action"
    const val UPCOMING_ACTION_RESULT_MESSAGE_PATH = "/ringwise/upcoming-action-result"
    const val SCHEDULE_REFRESH_MESSAGE_PATH = "/ringwise/schedule-refresh"
    /**
     * The questions the phone is waiting on an answer to: "Have you done it?" after a dismiss, and
     * "Did you complete it?" after a missed ring. The watch shows them and can answer them.
     */
    const val PENDING_CHECKS_PATH = "/ringwise/pending-checks"
    const val CHECK_ANSWER_MESSAGE_PATH = "/ringwise/check-answer"
    const val CHECK_ANSWER_RESULT_MESSAGE_PATH = "/ringwise/check-answer-result"
    /**
     * The watch asks the phone about a ring it is about to give (or has just started) from its own
     * copy of the schedule: is it still due? The phone answers on
     * [BACKUP_RING_CHECK_RESULT_MESSAGE_PATH] with a [KEY_VERDICT]. No answer always means ring, so
     * an older phone build, or a phone out of reach, leaves the watch's backup as it was.
     */
    const val BACKUP_RING_CHECK_MESSAGE_PATH = "/ringwise/backup-ring-check"
    const val BACKUP_RING_CHECK_RESULT_MESSAGE_PATH = "/ringwise/backup-ring-check-result"

    const val KEY_SCHEMA_VERSION = "schemaVersion"
    const val KEY_ACTIVE = "active"
    const val KEY_OCCURRENCE_ID = "occurrenceId"
    const val KEY_BACKUP_ID = "backupId"
    const val KEY_ALARM_ID = "alarmId"
    const val KEY_ALARM_REVISION = "alarmRevision"
    const val KEY_SCHEDULED_AT = "scheduledAtEpochMilli"
    const val KEY_EXPECTED_UPDATED_AT = "expectedUpdatedAtEpochMilli"
    const val KEY_EFFECTIVE_AT = "effectiveAtEpochMilli"
    const val KEY_TITLE = "title"
    const val KEY_SAME_TIME_TOTAL = "sameTimeTotal"
    const val KEY_SAME_TIME_TITLES = "sameTimeOtherTitles"
    const val KEY_SNOOZE_CHOICES = "snoozeChoicesMinutes"
    const val KEY_SNOOZE_ALLOWED = "snoozeAllowed"
    const val KEY_WAKE_CONFIRMATION_ENABLED = "wakeConfirmationEnabled"
    const val KEY_WAKE_CONFIRMATION_DELAY_MINUTES = "wakeConfirmationDelayMinutes"
    const val KEY_WAKE_CONFIRMATION_MAX_RERINGS = "wakeConfirmationMaxRerings"
    const val KEY_CHANGED_AT = "changedAtEpochMilli"
    const val KEY_GENERATED_AT = "generatedAtEpochMilli"
    const val KEY_HORIZON_THROUGH = "horizonThroughEpochMilli"
    const val KEY_OCCURRENCES = "occurrences"
    /**
     * Optional single occurrence describing the phone's true next alarm, even
     * when it falls outside the bounded offline-ringing horizon.
     *
     * Older phone builds omit this key and older watch builds safely ignore it,
     * so adding it does not require a schema-version break.
     */
    const val KEY_NEXT_ALARM = "nextAlarm"
    const val KEY_SNOOZE_COUNT = "snoozeCount"
    const val KEY_MAX_SNOOZES = "maxSnoozes"
    const val KEY_UPCOMING_ADJUSTMENT_MINUTES = "upcomingAdjustmentMinutes"
    /**
     * The longest move-later the phone accepts, in minutes. A phone build from before the dial
     * went past two hours omits it, and the watch then stops at [LEGACY_MOVE_LATER_MAX_MINUTES].
     */
    const val KEY_MOVE_LATER_MAX_MINUTES = "moveLaterMaxMinutes"
    /**
     * True from a phone that accepts [ACTION_UNDO_SKIP]. An older phone build omits it, and the
     * watch then offers no Undo on a skipped card rather than one that phone would refuse.
     */
    const val KEY_CAN_UNDO_SKIP = "canUndoSkip"
    /**
     * Optional, on each occurrence: when its alarm next rings after this one, for the ↻ badge and
     * so the dial can stop short of it. Absent for a one-time alarm and from older phone builds;
     * older watch builds ignore it.
     */
    const val KEY_NEXT_SCHEDULED_AT = "nextScheduledAtEpochMilli"
    const val KEY_OFFLINE_BACKUP = "offlineBackup"
    const val KEY_ACTION_AT = "actionAtEpochMilli"
    const val KEY_ACTION = "action"
    const val KEY_MINUTES = "minutes"
    const val KEY_REQUEST_ID = "requestId"
    const val KEY_HOUR = "hour"
    const val KEY_ALARM_MINUTE = "alarmMinute"
    const val KEY_DAYS = "days"
    const val KEY_MESSAGE = "message"
    const val KEY_TRANSCRIPT = "transcript"
    /** Other things the Watch's speech engine thought the request might have been, best first. */
    const val KEY_ALTERNATIVES = "alternatives"
    /** Spoken answers to the phone's follow-up questions so far; present (even empty) when the Watch can answer. */
    const val KEY_ANSWERS = "answers"
    /** On a failed voice result: the message is a question the Watch should listen for an answer to. */
    const val KEY_FOLLOW_UP = "followUp"
    const val KEY_SUCCESS = "success"
    const val KEY_RESULT_MESSAGE = "resultMessage"
    const val KEY_CHECKS = "checks"
    /** [CHECK_KIND_DONE] or [CHECK_KIND_MISSED]. */
    const val KEY_CHECK_KIND = "checkKind"
    /** When a "Have you done it?" check rings again unless answered. */
    const val KEY_DUE_AT = "dueAtEpochMilli"
    /** [ANSWER_DONE] or [ANSWER_REMIND]. */
    const val KEY_ANSWER = "answer"
    /**
     * On a ringing state: this ring is a "Have you done it?" check ringing again, and the phone
     * accepts [ACTION_DISMISS_DONE] for it. Absent on a first ring and from older phone builds.
     */
    const val KEY_RERING_CHECK = "reringCheck"

    /** [VERDICT_RING], [VERDICT_QUIET] or [VERDICT_LATER], on a backup ring check's answer. */
    const val KEY_VERDICT = "verdict"
    /** On a [VERDICT_LATER] answer: the ring as the phone has it now, in a schedule occurrence's keys. */
    const val KEY_OCCURRENCE = "occurrence"

    /** The ring is due on the phone too (or it rang there unanswered): ring. */
    const val VERDICT_RING = "ring"
    /** Skipped, already answered, deleted, switched off or changed on the phone: do not ring. */
    const val VERDICT_QUIET = "quiet"
    /** Moved later or snoozed on the phone: do not ring now; [KEY_OCCURRENCE] has the new time. */
    const val VERDICT_LATER = "later"

    const val CHECK_KIND_DONE = "done"
    const val CHECK_KIND_MISSED = "missed"
    const val ANSWER_DONE = "done"
    const val ANSWER_REMIND = "remind"

    const val ACTION_SNOOZE = "snooze"
    const val ACTION_DISMISS = "dismiss"
    /**
     * "Yes, done" on a check that is ringing again: stops the ring and ends the check, so it does
     * not ask again. On a first ring the phone treats it as a plain dismiss (the check still runs).
     */
    const val ACTION_DISMISS_DONE = "dismissDone"
    const val ACTION_SKIP = "skip"
    const val ACTION_DELETE = "delete"
    const val ACTION_MOVE_LATER = "moveLater"
    const val ACTION_RESTORE_NORMAL = "restoreNormal"
    /** Takes back a skip sent from the watch's list, while that alarm's time is still ahead. */
    const val ACTION_UNDO_SKIP = "undoSkip"

    /** Every amount the watch's move-later dial can send; the phone accepts exactly these. */
    val MOVE_LATER_MINUTES = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120, 180, 240, 360, 480, 720)

    /** The dial's last stop before it grew, which is all an older phone build accepts. */
    const val LEGACY_MOVE_LATER_MAX_MINUTES = 120
}
