package com.rohitvarma.ringwise.mobile.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A device-local, one-occurrence time override for an alarm that is not active yet. */
@Entity(
    tableName = "occurrence_adjustments",
    indices = [Index("alarmId"), Index("scheduledAtEpochMilli")],
)
data class OccurrenceAdjustmentEntity(
    @PrimaryKey val id: String,
    val alarmId: String,
    val alarmRevision: Long,
    val scheduleFingerprint: String,
    val scheduledAtEpochMilli: Long,
    val adjustedAtEpochMilli: Long,
    val updatedAtEpochMilli: Long,
)
