package com.rohitvarma.ringwise.mobile.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "rotation_steps",
    primaryKeys = ["alarmId", "stepId"],
    foreignKeys = [
        ForeignKey(
            entity = AlarmEntity::class,
            parentColumns = ["id"],
            childColumns = ["alarmId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("alarmId"), Index(value = ["alarmId", "position"], unique = true)],
)
data class RotationStepEntity(
    val alarmId: String,
    val stepId: String,
    val position: Int,
    val title: String,
    val details: String?,
    val repeatCount: Int,
)

