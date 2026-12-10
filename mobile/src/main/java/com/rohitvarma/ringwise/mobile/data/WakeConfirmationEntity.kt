package com.rohitvarma.ringwise.mobile.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "wake_confirmations",
    indices = [Index("dueAtEpochMilli")],
)
data class WakeConfirmationEntity(
    @PrimaryKey val occurrenceId: String,
    val alarmId: String,
    val expectedOccurrenceUpdatedAtEpochMilli: Long,
    val dueAtEpochMilli: Long,
    val attemptsRemaining: Int,
    val createdAtEpochMilli: Long,
    val updatedAtEpochMilli: Long,
)
