package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventEntity
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import java.time.Duration
import java.time.Instant

class ReliabilityHistoryRecorder(
    private val database: AlarmDatabase,
) {
    suspend fun record(
        occurrence: AlarmOccurrence,
        type: ReliabilityEventType,
        eventAt: Instant,
        source: ReliabilityEventSource,
        detail: String? = null,
        eventKey: String = type.name,
        alarmLabel: String? = null,
    ): Boolean {
        val baseLabel = alarmLabel
            ?: database.alarmDao().getById(occurrence.alarmId)
                ?.let(AlarmEntityMapper::toDomain)
                ?.label
            ?: "Deleted alarm"
        val resolvedLabel = occurrence.rotationStep?.title
            ?.takeUnless { it.equals(baseLabel, ignoreCase = true) }
            ?.let { "$baseLabel · $it" }
            ?: baseLabel
        val inserted = database.reliabilityEventDao().insert(
            ReliabilityEventEntity(
                id = stableEventId(occurrence.id, type, eventKey),
                occurrenceId = occurrence.id,
                alarmId = occurrence.alarmId,
                alarmLabel = resolvedLabel,
                type = type.name,
                scheduledAtEpochMilli = occurrence.scheduledAt.toEpochMilli(),
                effectiveAtEpochMilli = occurrence.effectiveAt.toEpochMilli(),
                eventAtEpochMilli = eventAt.toEpochMilli(),
                detail = detail,
                source = source.name,
            ),
        ) != -1L
        if (inserted) prune(eventAt)
        return inserted
    }

    private suspend fun prune(now: Instant) {
        val dao = database.reliabilityEventDao()
        dao.deleteBefore(now.minus(RETENTION).toEpochMilli())
        if (dao.count() > MAX_EVENTS) dao.keepNewest(MAX_EVENTS)
    }

    companion object {
        const val MAX_VISIBLE_EVENTS = 500
        const val MAX_EVENTS = 2_000
        val RETENTION: Duration = Duration.ofDays(180)

        internal fun stableEventId(
            occurrenceId: String,
            type: ReliabilityEventType,
            eventKey: String,
        ): String = "$occurrenceId:${type.name}:$eventKey"
    }
}
