package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmOccurrence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class OccurrenceRepository(
    private val dao: OccurrenceDao,
    adjustmentDao: OccurrenceAdjustmentDao,
) {
    val activeOccurrence: Flow<AlarmOccurrence?> = dao.observeActive().map { entity ->
        entity?.let(OccurrenceEntityMapper::toDomain)
    }

    val ringingOccurrence: Flow<AlarmOccurrence?> = dao.observeRinging().map { entity ->
        entity?.let(OccurrenceEntityMapper::toDomain)
    }

    val activeOccurrences: Flow<List<AlarmOccurrence>> = dao.observeAllActive().map { entities ->
        entities.map(OccurrenceEntityMapper::toDomain)
    }

    val occurrenceAdjustments: Flow<List<OccurrenceAdjustmentEntity>> = adjustmentDao.observeAll()

    val skippedOccurrences: Flow<List<AlarmOccurrence>> = dao.observeSkipped().map { entities ->
        entities.map(OccurrenceEntityMapper::toDomain)
    }

    val missedOccurrences: Flow<List<AlarmOccurrence>> = dao.observeMissed().map { entities ->
        entities.map(OccurrenceEntityMapper::toDomain)
    }

    suspend fun activeOccurrenceForAlarm(alarmId: String): AlarmOccurrence? =
        dao.getAllActive()
            .asSequence()
            .map(OccurrenceEntityMapper::toDomain)
            .firstOrNull { it.alarmId == alarmId }
}
