package com.rohitvarma.ringwise.mobile.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
abstract class AlarmDao {
    @Transaction
    @Query("SELECT * FROM alarms ORDER BY enabled DESC, updatedAtEpochMilli DESC")
    abstract fun observeAll(): Flow<List<AlarmWithSteps>>

    @Transaction
    @Query("SELECT * FROM alarms WHERE enabled = 1")
    abstract suspend fun getEnabled(): List<AlarmWithSteps>

    @Transaction
    @Query("SELECT * FROM alarms ORDER BY updatedAtEpochMilli DESC")
    abstract suspend fun getAll(): List<AlarmWithSteps>

    @Transaction
    @Query("SELECT * FROM alarms WHERE id = :alarmId")
    abstract suspend fun getById(alarmId: String): AlarmWithSteps?

    @Query("SELECT * FROM alarms WHERE id = :alarmId")
    protected abstract suspend fun getAlarmEntity(alarmId: String): AlarmEntity?

    @Query("SELECT * FROM alarms WHERE id IN (:alarmIds)")
    protected abstract suspend fun getAlarmEntities(alarmIds: List<String>): List<AlarmEntity>

    @Upsert
    protected abstract suspend fun upsertAlarm(alarm: AlarmEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insertSteps(steps: List<RotationStepEntity>)

    @Query("DELETE FROM rotation_steps WHERE alarmId = :alarmId")
    protected abstract suspend fun deleteSteps(alarmId: String)

    @Query("DELETE FROM alarms WHERE id = :alarmId")
    protected abstract suspend fun deleteAlarm(alarmId: String)

    @Query(
        "UPDATE alarms SET enabled = :enabled, revision = revision + 1, " +
            "updatedAtEpochMilli = :updatedAtEpochMilli WHERE id = :alarmId",
    )
    protected abstract suspend fun updateEnabled(
        alarmId: String,
        enabled: Boolean,
        updatedAtEpochMilli: Long,
    ): Int

    @Query(
        "UPDATE alarms SET enabled = :enabled, revision = revision + 1, " +
            "updatedAtEpochMilli = :updatedAtEpochMilli " +
            "WHERE id IN (:alarmIds) AND enabled != :enabled",
    )
    protected abstract suspend fun updateEnabledBatch(
        alarmIds: List<String>,
        enabled: Boolean,
        updatedAtEpochMilli: Long,
    ): Int

    @Query(
        "UPDATE alarms SET rotationPosition = rotationPosition + 1, " +
            "revision = revision + 1, updatedAtEpochMilli = :updatedAtEpochMilli " +
            "WHERE id = :alarmId AND revision = :expectedRevision",
    )
    protected abstract suspend fun advanceRotationPosition(
        alarmId: String,
        expectedRevision: Long,
        updatedAtEpochMilli: Long,
    ): Int

    @Upsert
    protected abstract suspend fun upsertOutbox(change: SyncOutboxEntity)

    @Upsert
    protected abstract suspend fun upsertTombstone(tombstone: AlarmTombstoneEntity)

    @Query("DELETE FROM alarm_tombstones WHERE alarmId = :alarmId")
    protected abstract suspend fun deleteTombstone(alarmId: String)

    @Query(
        "SELECT * FROM sync_record_state WHERE recordType = :recordType AND recordId = :recordId",
    )
    protected abstract suspend fun syncState(
        recordType: String,
        recordId: String,
    ): SyncRecordStateEntity?

    @Transaction
    open suspend fun replace(alarm: AlarmEntity, steps: List<RotationStepEntity>) {
        upsertAlarm(alarm)
        deleteSteps(alarm.id)
        if (steps.isNotEmpty()) insertSteps(steps)
    }

    @Transaction
    open suspend fun replaceFromCloud(
        alarm: AlarmEntity,
        steps: List<RotationStepEntity>,
    ) {
        replace(alarm, steps)
        deleteTombstone(alarm.id)
    }

    @Transaction
    open suspend fun applyDeletionFromCloud(tombstone: AlarmTombstoneEntity) {
        deleteAlarm(tombstone.alarmId)
        upsertTombstone(tombstone)
    }

    @Transaction
    open suspend fun replaceLocal(
        alarm: AlarmEntity,
        steps: List<RotationStepEntity>,
        deviceId: String,
        commandId: String,
        changedAtEpochMilli: Long,
    ) {
        replace(alarm, steps)
        deleteTombstone(alarm.id)
        upsertOutbox(
            SyncChangeFactory.alarmUpsert(
                alarmId = alarm.id,
                localRevision = alarm.revision,
                baseCloudRevision = alarmCloudRevision(alarm.id),
                deviceId = deviceId,
                commandId = commandId,
                createdAtEpochMilli = changedAtEpochMilli,
            ),
        )
    }

    @Transaction
    open suspend fun replaceAllLocal(
        alarms: List<Pair<AlarmEntity, List<RotationStepEntity>>>,
        deviceId: String,
        commandId: () -> String,
        changedAtEpochMilli: Long,
    ) {
        alarms.forEach { (alarm, steps) ->
            replaceLocal(
                alarm = alarm,
                steps = steps,
                deviceId = deviceId,
                commandId = commandId(),
                changedAtEpochMilli = changedAtEpochMilli,
            )
        }
    }

    @Transaction
    open suspend fun setEnabledLocal(
        alarmId: String,
        enabled: Boolean,
        deviceId: String,
        commandId: String,
        changedAtEpochMilli: Long,
    ): Int {
        val current = getAlarmEntity(alarmId) ?: return 0
        if (current.enabled == enabled) return 0
        val changed = updateEnabled(alarmId, enabled, changedAtEpochMilli)
        if (changed > 0) {
            deleteTombstone(alarmId)
            upsertOutbox(
                SyncChangeFactory.alarmUpsert(
                    alarmId = alarmId,
                    localRevision = current.revision + 1,
                    baseCloudRevision = alarmCloudRevision(alarmId),
                    deviceId = deviceId,
                    commandId = commandId,
                    createdAtEpochMilli = changedAtEpochMilli,
                ),
            )
        }
        return changed
    }

    @Transaction
    open suspend fun setEnabledBatchLocal(
        alarmIds: List<String>,
        enabled: Boolean,
        deviceId: String,
        commandId: () -> String,
        changedAtEpochMilli: Long,
    ): Int {
        if (alarmIds.isEmpty()) return 0
        val changedAlarms = getAlarmEntities(alarmIds).filter { it.enabled != enabled }
        if (changedAlarms.isEmpty()) return 0
        val changed = updateEnabledBatch(alarmIds, enabled, changedAtEpochMilli)
        changedAlarms.forEach { alarm ->
            deleteTombstone(alarm.id)
            upsertOutbox(
                SyncChangeFactory.alarmUpsert(
                    alarmId = alarm.id,
                    localRevision = alarm.revision + 1,
                    baseCloudRevision = alarmCloudRevision(alarm.id),
                    deviceId = deviceId,
                    commandId = commandId(),
                    createdAtEpochMilli = changedAtEpochMilli,
                ),
            )
        }
        return changed
    }

    @Transaction
    open suspend fun deleteLocal(
        alarmId: String,
        deviceId: String,
        commandId: String,
        deletedAtEpochMilli: Long,
    ): Boolean {
        val current = getAlarmEntity(alarmId) ?: return false
        val deletionRevision = current.revision + 1
        val baseCloudRevision = alarmCloudRevision(alarmId)
        deleteAlarm(alarmId)
        upsertTombstone(
            AlarmTombstoneEntity(
                alarmId = alarmId,
                revision = deletionRevision,
                deletedAtEpochMilli = deletedAtEpochMilli,
                deletedByDeviceId = deviceId,
            ),
        )
        upsertOutbox(
            SyncChangeFactory.alarmDelete(
                alarmId = alarmId,
                localRevision = deletionRevision,
                baseCloudRevision = baseCloudRevision,
                deviceId = deviceId,
                commandId = commandId,
                createdAtEpochMilli = deletedAtEpochMilli,
            ),
        )
        return true
    }

    @Query("SELECT COUNT(*) FROM occurrences WHERE alarmId = :alarmId AND state = 'RINGING'")
    protected abstract suspend fun ringingCount(alarmId: String): Int

    /**
     * The remote page's delete: only the revision the page showed, and never while it rings, checked
     * in the same transaction as the delete so an edit or a ring starting in between can't slip by.
     */
    @Transaction
    open suspend fun deleteLocalIfCurrent(
        alarmId: String,
        expectedRevision: Long,
        deviceId: String,
        commandId: String,
        deletedAtEpochMilli: Long,
    ): CheckedDelete {
        val current = getAlarmEntity(alarmId) ?: return CheckedDelete.GONE
        if (current.revision != expectedRevision) return CheckedDelete.CHANGED
        if (ringingCount(alarmId) > 0) return CheckedDelete.RINGING
        return if (deleteLocal(alarmId, deviceId, commandId, deletedAtEpochMilli)) CheckedDelete.DELETED else CheckedDelete.GONE
    }

    /** Rotation progress is durable alarm state and must advance through the sync journal. */
    @Transaction
    open suspend fun advanceRotationPositionLocal(
        alarmId: String,
        expectedRevision: Long,
        deviceId: String,
        commandId: String,
        changedAtEpochMilli: Long,
    ): Boolean {
        require(expectedRevision < Long.MAX_VALUE) { "Alarm revision cannot advance safely" }
        val current = getAlarmEntity(alarmId) ?: return false
        if (current.revision != expectedRevision) return false
        val changed = advanceRotationPosition(
            alarmId = alarmId,
            expectedRevision = expectedRevision,
            updatedAtEpochMilli = changedAtEpochMilli,
        )
        if (changed == 0) return false
        deleteTombstone(alarmId)
        upsertOutbox(
            SyncChangeFactory.alarmUpsert(
                alarmId = alarmId,
                localRevision = expectedRevision + 1,
                baseCloudRevision = alarmCloudRevision(alarmId),
                deviceId = deviceId,
                commandId = commandId,
                createdAtEpochMilli = changedAtEpochMilli,
            ),
        )
        return true
    }

    private suspend fun alarmCloudRevision(alarmId: String): Long? = syncState(
        recordType = SyncRecordType.ALARM.name,
        recordId = alarmId,
    )?.cloudRevision
}

enum class CheckedDelete { DELETED, GONE, CHANGED, RINGING }
