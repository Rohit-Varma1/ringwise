package com.rohitvarma.ringwise.wear

data class WearRingingState(
    val occurrenceId: String,
    val backupId: String = occurrenceId,
    val alarmId: String = "",
    val alarmRevision: Long = 0L,
    val scheduledAtEpochMilli: Long = 0L,
    val expectedUpdatedAtEpochMilli: Long,
    val effectiveAtEpochMilli: Long,
    val title: String,
    val sameTimeTotal: Int = 1,
    val sameTimeOtherTitles: List<String> = emptyList(),
    val snoozeChoicesMinutes: List<Int>,
    val snoozeCount: Int = 0,
    val maxSnoozes: Int? = null,
    val snoozeAllowed: Boolean = true,
    val offlineBackup: Boolean = false,
    val changedAtEpochMilli: Long,
    val wakeConfirmationDelayMinutes: Int? = null,
    val wakeConfirmationMaxRerings: Int = 0,
    /**
     * This ring is a "Have you done it?" check ringing again, from a phone that accepts
     * [RingAction.DismissDone]. Never set on a first ring or on the watch's own backup ring.
     */
    val reringCheck: Boolean = false,
) {
    /** "Yes, done" is offered only where the phone will take it as the answer to its question. */
    val offersYesDone: Boolean get() = reringCheck && !offlineBackup

    /** Crown navigation intentionally contains snooze durations only. */
    fun snoozeActions(): List<RingAction.Snooze> {
        val configured = snoozeChoicesMinutes
            .asSequence()
            .filter { it in 1..180 }
            .distinct()
            .map(RingAction::Snooze)
            .toList()
        return configured.ifEmpty { listOf(RingAction.Snooze(DEFAULT_SNOOZE_MINUTES)) }
    }

    fun dismissLabel(): String = wakeConfirmationDelayMinutes?.let { delay ->
        "Dismiss · check ${delay}m"
    } ?: RingAction.Dismiss.shortTitle

    fun wakeConfirmationSummary(): String? = wakeConfirmationDelayMinutes?.let { delay ->
        "Follow-up check in ${delay}m · up to $wakeConfirmationMaxRerings×"
    }

    private companion object {
        const val DEFAULT_SNOOZE_MINUTES = 10
    }
}

sealed interface RingAction {
    val title: String
    val shortTitle: String

    data class Snooze(val minutes: Int) : RingAction {
        override val title: String = "Snooze $minutes min"
        override val shortTitle: String = "$minutes min"
    }

    data object Dismiss : RingAction {
        override val title: String = "Dismiss"
        override val shortTitle: String = "Dismiss"
    }

    /** "Yes, done" on a check that is ringing again: stops the ring and ends the check. */
    data object DismissDone : RingAction {
        override val title: String = "Yes, done"
        override val shortTitle: String = "Yes, done"
    }

    data object Delete : RingAction {
        override val title: String = "Delete permanently"
        override val shortTitle: String = "Delete"
    }
}
