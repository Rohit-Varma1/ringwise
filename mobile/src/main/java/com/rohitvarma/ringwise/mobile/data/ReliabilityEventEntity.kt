package com.rohitvarma.ringwise.mobile.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "reliability_events",
    indices = [
        Index("occurrenceId"),
        Index("alarmId"),
        Index("type"),
        Index("eventAtEpochMilli"),
    ],
)
data class ReliabilityEventEntity(
    @PrimaryKey val id: String,
    val occurrenceId: String,
    val alarmId: String,
    val alarmLabel: String,
    val type: String,
    val scheduledAtEpochMilli: Long,
    val effectiveAtEpochMilli: Long,
    val eventAtEpochMilli: Long,
    val detail: String?,
    val source: String,
)

enum class ReliabilityEventType {
    SCHEDULED,
    RANG,
    SNOOZED,
    DISMISSED,
    SKIPPED,
    MISSED,
    ADJUSTED,
    RESTORED,
    FOLLOW_UP_DONE,
    FOLLOW_UP_REMINDER,
    WAKE_CONFIRMED,
    WAKE_RERING,
}

enum class ReliabilityEventSource {
    ANDROID,
    PHONE,
    WATCH,
    NOTIFICATION,
    APP,
    /** The web remote control page (phone 0.2.75). */
    REMOTE,
}
