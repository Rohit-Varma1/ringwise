package com.rohitvarma.ringwise.wear

import android.os.Bundle

/**
 * The fixed set of alarm cards for one complication visit.
 *
 * Cards never move, disappear, or change size during the visit, even when the phone sends a new
 * schedule or Android recreates the activity, so the next tap always lands on the card the user
 * is looking at. Actions sent during the visit are shown on the card's pill instead.
 */
internal data class WearComplicationSession(
    val occurrences: List<WearOfflineOccurrence>,
    val marks: Map<String, WearComplicationSessionMark> = emptyMap(),
    /** The "Have you done it?" and missed-alarm cards above the alarms, fixed for the visit too. */
    val checks: List<WearPendingCheck> = emptyList(),
) {
    fun markFor(occurrence: WearOfflineOccurrence): WearComplicationSessionMark? =
        marks[occurrence.backupId]

    fun withSent(request: WearUpcomingAlarmActionRequest): WearComplicationSession {
        val backupId = request.occurrence.backupId
        val previous = marks[backupId]
        val movedMinutes = when (request.action) {
            WearUpcomingAlarmAction.MOVE_LATER ->
                (previous?.movedMinutes ?: 0) + request.adjustmentMinutes
            WearUpcomingAlarmAction.RESTORE_NORMAL -> 0
            else -> previous?.movedMinutes ?: 0
        }
        val mark = WearComplicationSessionMark(
            action = request.action,
            requestId = request.requestId,
            movedMinutes = movedMinutes,
            failedMinutes = if (request.action == WearUpcomingAlarmAction.MOVE_LATER) {
                request.adjustmentMinutes
            } else {
                0
            },
        )
        return copy(marks = marks + (backupId to mark))
    }

    fun withFailed(requestId: String): WearComplicationSession {
        val entry = marks.entries.firstOrNull { it.value.requestId == requestId } ?: return this
        val mark = entry.value
        val failed = mark.copy(
            failed = true,
            movedMinutes = (mark.movedMinutes - mark.failedMinutes).coerceAtLeast(0),
        )
        return copy(marks = marks + (entry.key to failed))
    }

    fun writeTo(bundle: Bundle) {
        bundle.putString(KEY_OCCURRENCES, WearOfflineOccurrenceCodec.encode(occurrences))
        bundle.putString(KEY_CHECKS, WearPendingCheckCodec.encode(checks))
        val backupIds = ArrayList(marks.keys)
        bundle.putStringArrayList(KEY_MARK_BACKUP_IDS, backupIds)
        bundle.putStringArrayList(
            KEY_MARK_ACTIONS,
            backupIds.mapTo(ArrayList()) { marks.getValue(it).action.name },
        )
        bundle.putStringArrayList(
            KEY_MARK_REQUEST_IDS,
            backupIds.mapTo(ArrayList()) { marks.getValue(it).requestId },
        )
        bundle.putIntArray(
            KEY_MARK_MOVED_MINUTES,
            backupIds.map { marks.getValue(it).movedMinutes }.toIntArray(),
        )
        bundle.putIntArray(
            KEY_MARK_FAILED_MINUTES,
            backupIds.map { marks.getValue(it).failedMinutes }.toIntArray(),
        )
        bundle.putBooleanArray(
            KEY_MARK_FAILED,
            backupIds.map { marks.getValue(it).failed }.toBooleanArray(),
        )
    }

    companion object {
        fun readFrom(bundle: Bundle?): WearComplicationSession? {
            val encoded = bundle?.getString(KEY_OCCURRENCES) ?: return null
            val occurrences = WearOfflineOccurrenceCodec.decode(encoded)
            val backupIds = bundle.getStringArrayList(KEY_MARK_BACKUP_IDS).orEmpty()
            val actions = bundle.getStringArrayList(KEY_MARK_ACTIONS).orEmpty()
            val requestIds = bundle.getStringArrayList(KEY_MARK_REQUEST_IDS).orEmpty()
            val movedMinutes = bundle.getIntArray(KEY_MARK_MOVED_MINUTES) ?: IntArray(0)
            val failedMinutes = bundle.getIntArray(KEY_MARK_FAILED_MINUTES) ?: IntArray(0)
            val failed = bundle.getBooleanArray(KEY_MARK_FAILED) ?: BooleanArray(0)
            val marks = backupIds.indices.mapNotNull { index ->
                val action = actions.getOrNull(index)
                    ?.let { name -> WearUpcomingAlarmAction.entries.firstOrNull { it.name == name } }
                    ?: return@mapNotNull null
                backupIds[index] to WearComplicationSessionMark(
                    action = action,
                    requestId = requestIds.getOrNull(index) ?: return@mapNotNull null,
                    movedMinutes = movedMinutes.getOrElse(index) { 0 },
                    failedMinutes = failedMinutes.getOrElse(index) { 0 },
                    failed = failed.getOrElse(index) { false },
                )
            }.toMap()
            return WearComplicationSession(
                occurrences,
                marks,
                WearPendingCheckCodec.decode(bundle.getString(KEY_CHECKS)),
            )
        }

        private const val KEY_OCCURRENCES = "complication_session_occurrences"
        private const val KEY_CHECKS = "complication_session_checks"
        private const val KEY_MARK_BACKUP_IDS = "complication_session_mark_backup_ids"
        private const val KEY_MARK_ACTIONS = "complication_session_mark_actions"
        private const val KEY_MARK_REQUEST_IDS = "complication_session_mark_request_ids"
        private const val KEY_MARK_MOVED_MINUTES = "complication_session_mark_moved_minutes"
        private const val KEY_MARK_FAILED_MINUTES = "complication_session_mark_failed_minutes"
        private const val KEY_MARK_FAILED = "complication_session_mark_failed"
    }
}

internal data class WearComplicationSessionMark(
    val action: WearUpcomingAlarmAction,
    val requestId: String,
    val movedMinutes: Int = 0,
    val failedMinutes: Int = 0,
    val failed: Boolean = false,
) {
    /**
     * True while the alarm is skipped as far as this visit knows: after a skip was sent, and again
     * after an Undo of it failed. Such a card offers Undo and nothing else.
     */
    val skipStands: Boolean
        get() = (action == WearUpcomingAlarmAction.SKIP && !failed) ||
            (action == WearUpcomingAlarmAction.UNDO_SKIP && failed)

    /** Skip and delete remove the occurrence, so its card stays in place but inert. */
    val locksCard: Boolean
        get() = skipStands || (!failed && action == WearUpcomingAlarmAction.DELETE)

    val label: String
        get() = when {
            // The skip is still in force, which "not sent" alone would not say.
            failed && action == WearUpcomingAlarmAction.UNDO_SKIP -> "NOT UNDONE"
            failed -> "NOT SENT"
            action == WearUpcomingAlarmAction.SKIP -> "SKIPPED"
            action == WearUpcomingAlarmAction.UNDO_SKIP -> "UNDONE"
            action == WearUpcomingAlarmAction.DELETE -> "DELETED"
            action == WearUpcomingAlarmAction.RESTORE_NORMAL -> "RESTORED"
            else -> wearMoveLaterMark(movedMinutes)
        }
}

/** "+45 MIN", "+1 HR", "+1H 30M": short enough for the pill beside the card's time. */
internal fun wearMoveLaterMark(minutes: Int): String = when {
    minutes < 60 -> "+$minutes MIN"
    minutes % 60 == 0 -> "+${minutes / 60} HR"
    else -> "+${minutes / 60}H ${minutes % 60}M"
}
