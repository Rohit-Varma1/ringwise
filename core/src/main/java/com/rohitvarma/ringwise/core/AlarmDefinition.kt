package com.rohitvarma.ringwise.core

import java.time.Instant

/** The durable user intent from which concrete alarm occurrences are created. */
data class AlarmDefinition(
    val id: String,
    val label: String,
    val enabled: Boolean,
    val schedule: Schedule,
    val rotationPlan: RotationPlan? = null,
    val rotationPosition: Long = 0,
    val googleTaskLink: GoogleTaskLink? = null,
    val wakeConfirmationMode: WakeConfirmationMode = WakeConfirmationMode.USE_APP_SETTING,
    val revision: Long = 1,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init {
        require(id.isNotBlank()) { "Alarm ID cannot be blank" }
        require(label.isNotBlank()) { "Alarm label cannot be blank" }
        require(rotationPosition >= 0) { "Rotation position cannot be negative" }
        require(revision > 0) { "Alarm revision must be positive" }
        require(rotationPlan != null || rotationPosition == 0L) {
            "An alarm without a rotation plan cannot have a rotation position"
        }
        require(updatedAt >= createdAt) { "Alarm update time cannot precede creation" }
    }
}

enum class WakeConfirmationMode {
    USE_APP_SETTING,
    ALWAYS,
    NEVER,
}
