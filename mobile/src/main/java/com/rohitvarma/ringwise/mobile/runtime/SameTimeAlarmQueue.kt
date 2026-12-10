package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper

data class SameTimeAlarmQueue(
    val total: Int = 1,
    val otherTitles: List<String> = emptyList(),
)

suspend fun loadSameTimeAlarmQueue(
    database: AlarmDatabase,
    current: AlarmOccurrence,
): SameTimeAlarmQueue {
    val cohort = database.occurrenceDao().getAllActive()
        .asSequence()
        .map(OccurrenceEntityMapper::toDomain)
        .filter { it.effectiveAt == current.effectiveAt }
        .distinctBy(AlarmOccurrence::id)
        .sortedWith(
            compareBy<AlarmOccurrence>(
                { if (it.id == current.id) 0 else 1 },
                { it.alarmId },
                { it.id },
            ),
        )
        .toList()
    if (cohort.size <= 1) return SameTimeAlarmQueue()
    val otherTitles = buildList {
        cohort.filterNot { it.id == current.id }.forEach { occurrence ->
            add(
            occurrence.rotationStep?.title
                ?: database.alarmDao().getById(occurrence.alarmId)
                    ?.let(AlarmEntityMapper::toDomain)
                    ?.label
                ?: "Alarm",
            )
        }
    }
    return SameTimeAlarmQueue(total = cohort.size, otherTitles = otherTitles)
}
