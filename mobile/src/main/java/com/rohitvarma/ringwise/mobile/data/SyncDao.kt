package com.rohitvarma.ringwise.mobile.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Dao
abstract class SyncDao {
    @Query("SELECT * FROM sync_outbox ORDER BY createdAtEpochMilli, recordType, recordId")
    abstract fun observeOutbox(): Flow<List<SyncOutboxEntity>>

    @Query("SELECT * FROM sync_outbox ORDER BY createdAtEpochMilli, recordType, recordId")
    abstract suspend fun getOutbox(): List<SyncOutboxEntity>

    @Query("SELECT COUNT(*) FROM sync_outbox")
    abstract suspend fun pendingCount(): Int

    @Query(
        "SELECT * FROM sync_conflicts WHERE status = 'PENDING' " +
            "ORDER BY detectedAtEpochMilli DESC, recordId",
    )
    abstract fun observePendingConflicts(): Flow<List<SyncConflictEntity>>

    @Query("SELECT COUNT(*) FROM sync_conflicts WHERE status = 'PENDING'")
    abstract suspend fun pendingConflictCount(): Int

    @Upsert
    abstract suspend fun upsertConflict(conflict: SyncConflictEntity)

    @Upsert
    protected abstract suspend fun upsertConflicts(conflicts: List<SyncConflictEntity>)

    @Query("DELETE FROM sync_conflicts WHERE recordType = :recordType AND recordId = :recordId")
    abstract suspend fun removeConflict(recordType: String, recordId: String): Int

    @Query("SELECT * FROM alarm_tombstones WHERE alarmId = :alarmId")
    abstract suspend fun tombstone(alarmId: String): AlarmTombstoneEntity?

    @Query("SELECT * FROM alarm_tombstones ORDER BY deletedAtEpochMilli DESC")
    abstract suspend fun tombstones(): List<AlarmTombstoneEntity>

    @Query(
        "SELECT * FROM sync_record_state WHERE recordType = :recordType AND recordId = :recordId",
    )
    abstract suspend fun recordState(
        recordType: String,
        recordId: String,
    ): SyncRecordStateEntity?

    @Query("SELECT * FROM sync_record_state ORDER BY recordType, recordId")
    abstract suspend fun recordStates(): List<SyncRecordStateEntity>

    @Upsert
    abstract suspend fun acknowledge(state: SyncRecordStateEntity)

    @Query(
        "DELETE FROM sync_outbox WHERE recordType = :recordType AND recordId = :recordId " +
            "AND commandId = :commandId",
    )
    abstract suspend fun removeAcknowledged(
        recordType: String,
        recordId: String,
        commandId: String,
    ): Int

    @Query("DELETE FROM sync_outbox WHERE recordType = :recordType AND recordId = :recordId")
    abstract suspend fun removeRecordFromOutbox(recordType: String, recordId: String): Int

    @Query("SELECT * FROM sync_local_metadata WHERE `key` = :key")
    protected abstract suspend fun metadata(key: String): SyncLocalMetadataEntity?

    @Query("SELECT value FROM sync_local_metadata WHERE `key` = :key")
    protected abstract fun observeMetadataValue(key: String): Flow<String?>

    @Upsert
    protected abstract suspend fun upsertMetadata(metadata: SyncLocalMetadataEntity)

    @Query("DELETE FROM sync_local_metadata WHERE `key` = :key")
    protected abstract suspend fun deleteMetadata(key: String): Int

    @Query("DELETE FROM sync_local_metadata WHERE `key` = :key AND value = :value")
    protected abstract suspend fun deleteMetadataIfValue(key: String, value: String): Int

    @Query("DELETE FROM sync_outbox")
    protected abstract suspend fun clearOutbox()

    @Query("DELETE FROM sync_record_state")
    protected abstract suspend fun clearRecordState()

    @Query("DELETE FROM sync_conflicts")
    protected abstract suspend fun clearConflicts()

    @androidx.room.Transaction
    open suspend fun replacePendingConflicts(conflicts: List<SyncConflictEntity>) {
        require(conflicts.all { it.status == SyncConflictStatus.PENDING.name })
        clearConflicts()
        if (conflicts.isNotEmpty()) upsertConflicts(conflicts)
    }

    @androidx.room.Transaction
    open suspend fun bindInstallation(deviceId: String): Boolean {
        require(deviceId.isNotBlank())
        val previousDeviceId = metadata(INSTALLATION_ID_KEY)?.value
        val restoredOntoDifferentInstall = previousDeviceId != null && previousDeviceId != deviceId
        if (restoredOntoDifferentInstall) {
            clearOutbox()
            clearRecordState()
            clearConflicts()
            deleteMetadata(AUTOMATIC_SYNC_ACCOUNT_ID_KEY)
            deleteMetadata(AUTOMATIC_SYNC_STATUS_KEY)
            deleteMetadata(AUTOMATIC_SYNC_LAST_CHANGE_STATUS_KEY)
            deleteMetadata(AUTOMATIC_SYNC_LAST_SUCCESS_AT_KEY)
            setRingEnabledOnThisDevice(false)
        }
        if (previousDeviceId != deviceId) {
            upsertMetadata(SyncLocalMetadataEntity(INSTALLATION_ID_KEY, deviceId))
        }
        return restoredOntoDifferentInstall
    }

    /**
     * The install this database was last bound to ([bindInstallation]), without binding it. Null
     * before the first sync. A different id from this install's: restored from another phone.
     */
    suspend fun boundInstallationId(): String? = metadata(INSTALLATION_ID_KEY)?.value

    suspend fun isRingEnabledOnThisDevice(): Boolean =
        metadata(RING_ENABLED_KEY)?.value?.toBooleanStrictOrNull() ?: true

    fun observeRingEnabledOnThisDevice(): Flow<Boolean> =
        observeMetadataValue(RING_ENABLED_KEY).map { stored ->
            stored?.toBooleanStrictOrNull() ?: true
        }

    suspend fun setRingEnabledOnThisDevice(enabled: Boolean) {
        upsertMetadata(SyncLocalMetadataEntity(RING_ENABLED_KEY, enabled.toString()))
    }

    /** The account this phone's shared skips and moves (ring_changes) belong to. */
    suspend fun ringChangesAccountId(): String? = metadata(RING_CHANGES_ACCOUNT_KEY)?.value

    suspend fun setRingChangesAccountId(accountId: String) {
        upsertMetadata(SyncLocalMetadataEntity(RING_CHANGES_ACCOUNT_KEY, accountId))
    }

    /**
     * Set (to a fresh token) in the same transaction that applies another phone's skip or move
     * here; cleared only once Android's alarm has been re-armed after it. Null: nothing waiting.
     */
    suspend fun ringChangesReconcileToken(): String? = metadata(RING_CHANGES_RECONCILE_KEY)?.value

    suspend fun setRingChangesReconcileToken(token: String) {
        upsertMetadata(SyncLocalMetadataEntity(RING_CHANGES_RECONCILE_KEY, token))
    }

    /** Clears the flag only if it still holds [token]: a change applied meanwhile keeps it set. */
    suspend fun clearRingChangesReconcileToken(token: String) {
        deleteMetadataIfValue(RING_CHANGES_RECONCILE_KEY, token)
    }

    fun observeAutomaticSyncAccountId(): Flow<String?> =
        observeMetadataValue(AUTOMATIC_SYNC_ACCOUNT_ID_KEY)

    suspend fun automaticSyncAccountId(): String? =
        metadata(AUTOMATIC_SYNC_ACCOUNT_ID_KEY)?.value?.takeIf(String::isNotBlank)

    suspend fun activateAutomaticSync(accountId: String) {
        require(accountId.isNotBlank())
        if (automaticSyncAccountId()?.let { it != accountId } == true) {
            deleteMetadata(AUTOMATIC_SYNC_STATUS_KEY)
            deleteMetadata(AUTOMATIC_SYNC_LAST_CHANGE_STATUS_KEY)
            deleteMetadata(AUTOMATIC_SYNC_LAST_SUCCESS_AT_KEY)
        }
        upsertMetadata(SyncLocalMetadataEntity(AUTOMATIC_SYNC_ACCOUNT_ID_KEY, accountId))
    }

    fun observeAutomaticSyncStatus(): Flow<String?> =
        observeMetadataValue(AUTOMATIC_SYNC_STATUS_KEY)

    suspend fun setAutomaticSyncStatus(status: String?) {
        if (status.isNullOrBlank()) {
            deleteMetadata(AUTOMATIC_SYNC_STATUS_KEY)
        } else {
            upsertMetadata(SyncLocalMetadataEntity(AUTOMATIC_SYNC_STATUS_KEY, status))
        }
    }

    fun observeAutomaticSyncLastChangeStatus(): Flow<String?> =
        observeMetadataValue(AUTOMATIC_SYNC_LAST_CHANGE_STATUS_KEY)

    suspend fun setAutomaticSyncLastChangeStatus(status: String?) {
        if (status.isNullOrBlank()) {
            deleteMetadata(AUTOMATIC_SYNC_LAST_CHANGE_STATUS_KEY)
        } else {
            upsertMetadata(SyncLocalMetadataEntity(AUTOMATIC_SYNC_LAST_CHANGE_STATUS_KEY, status))
        }
    }

    fun observeAutomaticSyncLastSuccessAtEpochMilli(): Flow<Long?> =
        observeMetadataValue(AUTOMATIC_SYNC_LAST_SUCCESS_AT_KEY).map { stored ->
            stored?.toLongOrNull()
        }

    suspend fun markAutomaticSyncSuccessful(atEpochMilli: Long) {
        require(atEpochMilli >= 0)
        upsertMetadata(
            SyncLocalMetadataEntity(
                AUTOMATIC_SYNC_LAST_SUCCESS_AT_KEY,
                atEpochMilli.toString(),
            ),
        )
    }

    private companion object {
        const val INSTALLATION_ID_KEY = "installation_id"
        const val RING_ENABLED_KEY = "ring_enabled_on_this_device"
        const val RING_CHANGES_ACCOUNT_KEY = "ring_changes_account"
        const val RING_CHANGES_RECONCILE_KEY = "ring_changes_reconcile_pending"
        const val AUTOMATIC_SYNC_ACCOUNT_ID_KEY = "automatic_sync_account_id"
        const val AUTOMATIC_SYNC_STATUS_KEY = "automatic_sync_status"
        const val AUTOMATIC_SYNC_LAST_CHANGE_STATUS_KEY =
            "automatic_sync_last_change_status"
        const val AUTOMATIC_SYNC_LAST_SUCCESS_AT_KEY =
            "automatic_sync_last_success_at_epoch_milli"
    }
}
