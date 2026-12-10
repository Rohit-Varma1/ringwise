package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RotationStep
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class OccurrenceEntityMapperTest {
    @Test
    fun adjustedRotatingOccurrence_roundTrips() {
        val occurrence = AlarmOccurrence(
            id = "occurrence-1",
            alarmId = "alarm-1",
            alarmRevision = 4,
            scheduledAt = Instant.parse("2026-08-10T12:00:00Z"),
            adjustedAt = Instant.parse("2026-08-10T12:20:00Z"),
            state = OccurrenceState.SNOOZED,
            rotationPosition = 5,
            rotationStep = RotationStep("down", "Vacuum downstairs", "With breakfast"),
            createdAt = Instant.parse("2026-08-09T12:00:00Z"),
            updatedAt = Instant.parse("2026-08-09T12:05:00Z"),
            snoozeCount = 3,
        )

        val restored = OccurrenceEntityMapper.toDomain(
            OccurrenceEntityMapper.toEntity(occurrence),
        )

        assertEquals(occurrence, restored)
        assertEquals(occurrence.adjustedAt, restored.effectiveAt)
    }
}
