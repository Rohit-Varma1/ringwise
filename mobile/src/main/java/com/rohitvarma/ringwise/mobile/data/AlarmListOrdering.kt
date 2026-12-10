package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import java.time.Instant
import java.util.Locale

/** Orders alarms by the next time they can actually ring. */
internal object AlarmListOrdering {
    fun sort(
        alarms: List<AlarmDefinition>,
        after: Instant,
        skippedOccurrences: List<AlarmOccurrence> = emptyList(),
        activeOccurrences: List<AlarmOccurrence> = emptyList(),
        adjustments: List<OccurrenceAdjustmentEntity> = emptyList(),
    ): List<AlarmDefinition> = alarms
        .map { alarm ->
            OrderedAlarm(
                alarm = alarm,
                nextOccurrence = if (alarm.enabled) {
                    nextOccurrenceForAlarm(
                        alarm = alarm,
                        after = after,
                        skippedOccurrences = skippedOccurrences,
                        activeOccurrences = activeOccurrences,
                        adjustments = adjustments,
                    )?.effectiveAt
                } else {
                    val skippedIds = skippedOccurrences.asSequence()
                        .filter { it.alarmId == alarm.id && it.alarmRevision == alarm.revision }
                        .mapTo(mutableSetOf(), AlarmOccurrence::id)
                    OccurrencePlanner.nextExcluding(
                        alarm = alarm.copy(enabled = true),
                        after = after,
                        excludedOccurrenceIds = skippedIds,
                    )?.effectiveAt
                },
            )
        }
        .sortedWith(
            compareBy<OrderedAlarm> { it.group }
                .thenBy(nullsLast()) { it.nextOccurrence }
                .thenBy { it.alarm.label.lowercase(Locale.ROOT) }
                .thenBy { it.alarm.id },
        )
        .map(OrderedAlarm::alarm)

    private data class OrderedAlarm(
        val alarm: AlarmDefinition,
        val nextOccurrence: Instant?,
    ) {
        val group: Int = when {
            alarm.enabled && nextOccurrence != null -> 0
            !alarm.enabled && nextOccurrence != null -> 1
            alarm.enabled -> 2
            else -> 3
        }
    }
}

internal fun nextOccurrenceForAlarm(
    alarm: AlarmDefinition,
    after: Instant,
    skippedOccurrences: List<AlarmOccurrence> = emptyList(),
    activeOccurrences: List<AlarmOccurrence> = emptyList(),
    adjustments: List<OccurrenceAdjustmentEntity> = emptyList(),
    includeActive: Boolean = true,
): AlarmOccurrence? {
    if (!alarm.enabled) return null
    val skippedIds = skippedOccurrences.asSequence()
        .filter { it.alarmId == alarm.id && it.alarmRevision == alarm.revision }
        .mapTo(mutableSetOf(), AlarmOccurrence::id)
    val active = activeOccurrences.filter { occurrence ->
        occurrence.alarmId == alarm.id &&
            occurrence.alarmRevision == alarm.revision &&
            occurrence.state in ACTIVE_OCCURRENCE_STATES
    }
    val latestActiveScheduledAt = active.maxOfOrNull(AlarmOccurrence::scheduledAt)
    val planningCursor = latestActiveScheduledAt?.let { maxOf(after, it) } ?: after
    val validAdjustments = adjustments.filter { adjustment ->
        adjustment.alarmId == alarm.id &&
            adjustment.alarmRevision == alarm.revision &&
            adjustment.scheduleFingerprint == alarm.schedule.toString()
    }
    val candidates = linkedMapOf<String, AlarmOccurrence>()
    OccurrencePlanner.nextExcluding(
        alarm = alarm,
        after = planningCursor,
        excludedOccurrenceIds = skippedIds,
        createdAt = after,
    )?.let { planned ->
        val moved = validAdjustments.firstOrNull {
            it.scheduledAtEpochMilli == planned.scheduledAt.toEpochMilli()
        }
        candidates[planned.id] = moved?.toOccurrence(alarm) ?: planned
    }
    validAdjustments.forEach { adjustment ->
        val moved = adjustment.toOccurrence(alarm)
        if (
            moved.id !in skippedIds &&
            moved.effectiveAt > after &&
            (latestActiveScheduledAt == null || moved.scheduledAt > latestActiveScheduledAt)
        ) {
            candidates[moved.id] = moved
        }
    }
    if (includeActive) {
        active.forEach { occurrence ->
            if (occurrence.state == OccurrenceState.RINGING || occurrence.effectiveAt > after) {
                candidates[occurrence.id] = occurrence
            }
        }
    }
    return candidates.values.minWithOrNull(
        compareBy<AlarmOccurrence>({ it.effectiveAt }, { it.scheduledAt }, { it.id }),
    )
}

internal fun OccurrenceAdjustmentEntity.toOccurrence(alarm: AlarmDefinition): AlarmOccurrence {
    val scheduledAt = Instant.ofEpochMilli(scheduledAtEpochMilli)
    val changedAt = Instant.ofEpochMilli(updatedAtEpochMilli)
    val rotationStep = alarm.rotationPlan?.stepAt(alarm.rotationPosition)
    return AlarmOccurrence(
        id = OccurrencePlanner.stableId(alarm.id, alarm.revision, scheduledAt),
        alarmId = alarm.id,
        alarmRevision = alarm.revision,
        scheduledAt = scheduledAt,
        adjustedAt = Instant.ofEpochMilli(adjustedAtEpochMilli),
        rotationPosition = rotationStep?.let { alarm.rotationPosition },
        rotationStep = rotationStep,
        createdAt = changedAt,
        updatedAt = changedAt,
    )
}

private val ACTIVE_OCCURRENCE_STATES = setOf(
    OccurrenceState.SCHEDULED,
    OccurrenceState.QUEUED,
    OccurrenceState.SNOOZED,
    OccurrenceState.RINGING,
)
