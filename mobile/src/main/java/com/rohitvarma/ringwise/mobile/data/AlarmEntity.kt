package com.rohitvarma.ringwise.mobile.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "alarms")
data class AlarmEntity(
    @PrimaryKey val id: String,
    val label: String,
    val enabled: Boolean,
    val zoneId: String,
    val startDateEpochDay: Long,
    val endDateEpochDay: Long?,
    val maxOccurrences: Int?,
    val excludedDatesEpochDays: String,
    val ruleType: String,
    val timeMinuteOfDay: Int?,
    val ruleDateEpochDay: Long?,
    val intervalCount: Int?,
    val daysOfWeekMask: Int?,
    val specificDatesEpochDays: String?,
    val hourlyEndMinuteOfDay: Int?,
    val onDays: Int?,
    val offDays: Int?,
    val calendarPatternType: String?,
    val calendarMonth: Int?,
    val calendarDayOfMonth: Int?,
    val calendarWeekOrdinal: Int?,
    val calendarDayOfWeek: Int?,
    val dateOverflowPolicy: String?,
    val rotationAdvanceMode: String?,
    val rotationPosition: Long,
    val googleTaskListId: String? = null,
    val googleTaskId: String? = null,
    val wakeConfirmationMode: String = "USE_APP_SETTING",
    val revision: Long,
    val createdAtEpochMilli: Long,
    val updatedAtEpochMilli: Long,
)
