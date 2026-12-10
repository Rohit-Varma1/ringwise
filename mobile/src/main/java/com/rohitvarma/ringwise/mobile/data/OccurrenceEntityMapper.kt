package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RotationStep
import java.time.Instant

internal object OccurrenceEntityMapper {
    fun toEntity(occurrence: AlarmOccurrence): OccurrenceEntity = OccurrenceEntity(
        id = occurrence.id,
        alarmId = occurrence.alarmId,
        alarmRevision = occurrence.alarmRevision,
        scheduledAtEpochMilli = occurrence.scheduledAt.toEpochMilli(),
        adjustedAtEpochMilli = occurrence.adjustedAt?.toEpochMilli(),
        state = occurrence.state.name,
        rotationPosition = occurrence.rotationPosition,
        rotationStepId = occurrence.rotationStep?.id,
        rotationStepTitle = occurrence.rotationStep?.title,
        rotationStepDetails = occurrence.rotationStep?.details,
        rotationStepRepeatCount = occurrence.rotationStep?.repeatCount,
        createdAtEpochMilli = occurrence.createdAt.toEpochMilli(),
        updatedAtEpochMilli = occurrence.updatedAt.toEpochMilli(),
        snoozeCount = occurrence.snoozeCount,
    )

    fun toDomain(entity: OccurrenceEntity): AlarmOccurrence {
        val step = entity.rotationStepId?.let { stepId ->
            RotationStep(
                id = stepId,
                title = requireNotNull(entity.rotationStepTitle),
                details = entity.rotationStepDetails,
                repeatCount = requireNotNull(entity.rotationStepRepeatCount),
            )
        }
        return AlarmOccurrence(
            id = entity.id,
            alarmId = entity.alarmId,
            alarmRevision = entity.alarmRevision,
            scheduledAt = Instant.ofEpochMilli(entity.scheduledAtEpochMilli),
            adjustedAt = entity.adjustedAtEpochMilli?.let(Instant::ofEpochMilli),
            state = OccurrenceState.valueOf(entity.state),
            rotationPosition = entity.rotationPosition,
            rotationStep = step,
            createdAt = Instant.ofEpochMilli(entity.createdAtEpochMilli),
            updatedAt = Instant.ofEpochMilli(entity.updatedAtEpochMilli),
            snoozeCount = entity.snoozeCount,
        )
    }
}
