package com.rohitvarma.ringwise.core

import java.time.Instant

/** One concrete firing generated from an [AlarmDefinition]. */
data class AlarmOccurrence(
    val id: String,
    val alarmId: String,
    val alarmRevision: Long,
    val scheduledAt: Instant,
    val adjustedAt: Instant? = null,
    val state: OccurrenceState = OccurrenceState.SCHEDULED,
    val rotationPosition: Long? = null,
    val rotationStep: RotationStep? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
    val snoozeCount: Int = 0,
) {
    val effectiveAt: Instant
        get() = adjustedAt ?: scheduledAt

    init {
        require(id.isNotBlank()) { "Occurrence ID cannot be blank" }
        require(alarmId.isNotBlank()) { "Occurrence alarm ID cannot be blank" }
        require(alarmRevision > 0) { "Occurrence alarm revision must be positive" }
        require(rotationPosition == null || rotationPosition >= 0) {
            "Occurrence rotation position cannot be negative"
        }
        require((rotationPosition == null) == (rotationStep == null)) {
            "Occurrence rotation position and step must either both exist or both be absent"
        }
        require(updatedAt >= createdAt) { "Occurrence update time cannot precede creation" }
        require(snoozeCount >= 0) { "Occurrence snooze count cannot be negative" }
    }
}

enum class OccurrenceState {
    SCHEDULED,
    QUEUED,
    RINGING,
    SNOOZED,
    VERIFYING,
    COMPLETED,
    MISSED,
    MISSED_UNRESOLVED,
    SKIPPED,
    CANCELLED,
}
