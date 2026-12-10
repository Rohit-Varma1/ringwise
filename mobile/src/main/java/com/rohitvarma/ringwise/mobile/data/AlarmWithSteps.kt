package com.rohitvarma.ringwise.mobile.data

import androidx.room.Embedded
import androidx.room.Relation

data class AlarmWithSteps(
    @Embedded val alarm: AlarmEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "alarmId",
    )
    val rotationSteps: List<RotationStepEntity>,
)

