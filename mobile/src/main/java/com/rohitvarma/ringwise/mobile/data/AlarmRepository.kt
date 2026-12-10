package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.mobile.sync.AlarmSyncMutationGate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import java.time.Clock
import java.util.UUID

class AlarmRepository(
    private val dao: AlarmDao,
    occurrenceDao: OccurrenceDao,
    occurrenceAdjustmentDao: OccurrenceAdjustmentDao,
    private val syncDao: SyncDao,
    private val clock: Clock = Clock.systemUTC(),
    private val deviceId: String,
    private val commandId: () -> String = { UUID.randomUUID().toString() },
    private val onChanged: suspend () -> Unit = {},
) {
    private val orderingAnchor = MutableStateFlow(clock.instant())

    val alarms: Flow<List<AlarmDefinition>> = combine(
        dao.observeAll(),
        occurrenceDao.observeSkipped(),
        occurrenceDao.observeAllActive(),
        occurrenceAdjustmentDao.observeAll(),
        orderingAnchor,
    ) { alarms, skipped, active, adjustments, after ->
        AlarmListOrdering.sort(
            alarms = alarms.map(AlarmEntityMapper::toDomain),
            after = after,
            skippedOccurrences = skipped.map(OccurrenceEntityMapper::toDomain),
            activeOccurrences = active.map(OccurrenceEntityMapper::toDomain),
            adjustments = adjustments,
        )
    }

    /** Re-evaluates time-based list order when the app returns to the foreground. */
    fun refreshOrdering() {
        orderingAnchor.value = clock.instant()
    }

    suspend fun enabledAlarms(): List<AlarmDefinition> =
        dao.getEnabled().map(AlarmEntityMapper::toDomain)

    suspend fun snapshot(): List<AlarmDefinition> =
        dao.getAll().map(AlarmEntityMapper::toDomain)

    suspend fun alarm(id: String): AlarmDefinition? =
        dao.getById(id)?.let(AlarmEntityMapper::toDomain)

    suspend fun save(alarm: AlarmDefinition) {
        AlarmSyncMutationGate.withLock {
            prepareSyncJournal()
            val (entity, steps) = AlarmEntityMapper.toEntities(alarm)
            dao.replaceLocal(
                alarm = entity,
                steps = steps,
                deviceId = deviceId,
                commandId = commandId(),
                changedAtEpochMilli = clock.millis(),
            )
            onChanged()
        }
    }

    suspend fun saveAll(alarms: List<AlarmDefinition>) {
        AlarmSyncMutationGate.withLock {
            prepareSyncJournal()
            dao.replaceAllLocal(
                alarms = alarms.map(AlarmEntityMapper::toEntities),
                deviceId = deviceId,
                commandId = commandId,
                changedAtEpochMilli = clock.millis(),
            )
            onChanged()
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean): Boolean {
        return AlarmSyncMutationGate.withLock {
            prepareSyncJournal()
            val changed = dao.setEnabledLocal(
                alarmId = id,
                enabled = enabled,
                deviceId = deviceId,
                commandId = commandId(),
                changedAtEpochMilli = clock.millis(),
            ) > 0
            if (changed) onChanged()
            changed
        }
    }

    suspend fun setEnabled(alarmIds: Collection<String>, enabled: Boolean): Int {
        if (alarmIds.isEmpty()) return 0
        return AlarmSyncMutationGate.withLock {
            prepareSyncJournal()
            val changed = dao.setEnabledBatchLocal(
                alarmIds = alarmIds.toList(),
                enabled = enabled,
                deviceId = deviceId,
                commandId = commandId,
                changedAtEpochMilli = clock.millis(),
            )
            if (changed > 0) onChanged()
            changed
        }
    }

    suspend fun delete(id: String) {
        AlarmSyncMutationGate.withLock {
            prepareSyncJournal()
            if (
                dao.deleteLocal(
                    alarmId = id,
                    deviceId = deviceId,
                    commandId = commandId(),
                    deletedAtEpochMilli = clock.millis(),
                )
            ) {
                onChanged()
            }
        }
    }

    /** Deletes only while the alarm still has [expectedRevision] and is not ringing (one transaction). */
    suspend fun deleteIfCurrent(id: String, expectedRevision: Long): CheckedDelete =
        AlarmSyncMutationGate.withLock {
            prepareSyncJournal()
            dao.deleteLocalIfCurrent(
                alarmId = id,
                expectedRevision = expectedRevision,
                deviceId = deviceId,
                commandId = commandId(),
                deletedAtEpochMilli = clock.millis(),
            ).also { if (it == CheckedDelete.DELETED) onChanged() }
        }

    private suspend fun prepareSyncJournal() {
        syncDao.bindInstallation(deviceId)
    }
}
