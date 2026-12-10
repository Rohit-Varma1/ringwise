package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.mobile.data.ReliabilityEventEntity
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType

/**
 * A just-dismissed alarm stays on the widget for a brief "done" moment: the check pops in and a
 * sparkle bursts, then the card leaves on a refresh timed to the end of the window.
 *
 * Every dismissal (phone, pop-up, notification, Watch, voice) records a DISMISSED history event,
 * so that history is the source. Done cards lead the list and are never stored in a session.
 */
internal object WidgetDoneMoments {
    /** Long enough for the pop-in and sparkle to play, short enough not to linger. */
    const val WINDOW_MILLIS = 6_000L
    private const val MAX_CARDS = 3

    fun select(
        recent: List<ReliabilityEventEntity>,
        nowMillis: Long,
        upcomingOccurrenceIds: Set<String> = emptySet(),
    ): List<WidgetAlarmCard> = recent
        .filter { it.type == ReliabilityEventType.DISMISSED.name }
        .filter { nowMillis - it.eventAtEpochMilli in 0 until WINDOW_MILLIS }
        .distinctBy { "${it.alarmId}@${it.scheduledAtEpochMilli}" }
        .takeLast(MAX_CARDS)
        .filterNot { it.occurrenceId in upcomingOccurrenceIds }
        .map(::card)

    /** Milliseconds until the earliest shown done card should disappear, or null if none. */
    fun millisUntilExpiry(recent: List<ReliabilityEventEntity>, nowMillis: Long): Long? = recent
        .filter { it.type == ReliabilityEventType.DISMISSED.name }
        .map { it.eventAtEpochMilli + WINDOW_MILLIS - nowMillis }
        .filter { it > 0 }
        .minOrNull()

    /** A ringing alarm has left the upcoming queue; keep it on the widget until it is handled. */
    fun ringing(occurrences: List<RingingOccurrence>, doneOccurrenceIds: Set<String>): List<WidgetAlarmCard> =
        occurrences.filterNot { it.occurrenceId in doneOccurrenceIds }.map {
            WidgetAlarmCard(
                alarmId = it.alarmId,
                revision = -1L,
                occurrenceId = it.occurrenceId,
                scheduledAt = it.scheduledAt,
                effectiveAt = it.effectiveAt,
                label = it.label,
                status = WidgetCardStatus.RINGING,
            )
        }

    internal data class RingingOccurrence(
        val occurrenceId: String,
        val alarmId: String,
        val scheduledAt: Long,
        val effectiveAt: Long,
        val label: String,
    )

    private fun card(event: ReliabilityEventEntity) = WidgetAlarmCard(
        alarmId = event.alarmId,
        revision = -1L,
        occurrenceId = event.occurrenceId,
        scheduledAt = event.scheduledAtEpochMilli,
        effectiveAt = event.effectiveAtEpochMilli,
        label = event.alarmLabel,
        status = WidgetCardStatus.DONE,
    )
}
