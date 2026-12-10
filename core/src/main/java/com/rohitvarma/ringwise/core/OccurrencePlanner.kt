package com.rohitvarma.ringwise.core

import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID

/** Expands the earliest enabled alarm into a durable, deterministic occurrence. */
object OccurrencePlanner {
    fun next(
        alarms: Collection<AlarmDefinition>,
        after: Instant,
        createdAt: Instant = after,
    ): AlarmOccurrence? {
        val candidate = alarms.asSequence()
            .filter(AlarmDefinition::enabled)
            .mapNotNull { alarm ->
                NextOccurrenceCalculator.nextAfter(alarm.schedule, after)?.let { trigger ->
                    alarm to trigger
                }
            }
            .minWithOrNull(compareBy<Pair<AlarmDefinition, Instant>>({ it.second }, { it.first.id }))
            ?: return null

        val (alarm, trigger) = candidate
        val rotationStep = alarm.rotationPlan?.stepAt(alarm.rotationPosition)
        val occurrenceId = stableId(alarm.id, alarm.revision, trigger)
        return AlarmOccurrence(
            id = occurrenceId,
            alarmId = alarm.id,
            alarmRevision = alarm.revision,
            scheduledAt = trigger,
            rotationPosition = rotationStep?.let { alarm.rotationPosition },
            rotationStep = rotationStep,
            createdAt = createdAt,
            updatedAt = createdAt,
        )
    }

    /** Returns the next occurrence whose durable ID has not been skipped. */
    fun nextExcluding(
        alarm: AlarmDefinition,
        after: Instant,
        excludedOccurrenceIds: Set<String>,
        createdAt: Instant = after,
    ): AlarmOccurrence? {
        var cursor = after
        repeat(excludedOccurrenceIds.size + 1) {
            val candidate = next(listOf(alarm), cursor, createdAt) ?: return null
            if (candidate.id !in excludedOccurrenceIds) return candidate
            cursor = candidate.scheduledAt
        }
        return null
    }

    /** Returns the earliest future skip that can still be restored for this alarm revision. */
    fun nextRestorableSkip(
        alarm: AlarmDefinition,
        occurrences: Collection<AlarmOccurrence>,
        after: Instant,
    ): AlarmOccurrence? {
        if (!alarm.enabled) return null
        return occurrences.asSequence()
            .filter { occurrence ->
                occurrence.state == OccurrenceState.SKIPPED &&
                    occurrence.alarmId == alarm.id &&
                    occurrence.alarmRevision == alarm.revision &&
                    occurrence.effectiveAt > after
            }
            .minWithOrNull(compareBy<AlarmOccurrence>({ it.effectiveAt }, { it.id }))
    }

    /** Rebuilds the deterministic ID when durable alarm state advances its revision. */
    fun stableId(alarmId: String, alarmRevision: Long, trigger: Instant): String {
        require(alarmId.isNotBlank())
        require(alarmRevision > 0)
        val source = "$alarmId|$alarmRevision|${trigger.toEpochMilli()}"
        return UUID.nameUUIDFromBytes(source.toByteArray(StandardCharsets.UTF_8)).toString()
    }
}
