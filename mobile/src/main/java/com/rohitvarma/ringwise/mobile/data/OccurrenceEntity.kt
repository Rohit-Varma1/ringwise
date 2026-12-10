package com.rohitvarma.ringwise.mobile.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "occurrences",
    indices = [Index("alarmId"), Index("state"), Index("scheduledAtEpochMilli")],
)
data class OccurrenceEntity(
    @PrimaryKey val id: String,
    val alarmId: String,
    val alarmRevision: Long,
    val scheduledAtEpochMilli: Long,
    val adjustedAtEpochMilli: Long?,
    val state: String,
    val rotationPosition: Long?,
    val rotationStepId: String?,
    val rotationStepTitle: String?,
    val rotationStepDetails: String?,
    val rotationStepRepeatCount: Int?,
    val createdAtEpochMilli: Long,
    val updatedAtEpochMilli: Long,
    val snoozeCount: Int = 0,
)
