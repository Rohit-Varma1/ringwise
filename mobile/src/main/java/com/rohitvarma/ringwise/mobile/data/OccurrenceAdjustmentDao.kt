package com.rohitvarma.ringwise.mobile.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface OccurrenceAdjustmentDao {
    @Upsert
    suspend fun upsert(adjustment: OccurrenceAdjustmentEntity)

    @Query("SELECT * FROM occurrence_adjustments ORDER BY scheduledAtEpochMilli")
    suspend fun getAll(): List<OccurrenceAdjustmentEntity>

    @Query("SELECT * FROM occurrence_adjustments ORDER BY scheduledAtEpochMilli")
    fun observeAll(): Flow<List<OccurrenceAdjustmentEntity>>

    @Query(
        "SELECT * FROM occurrence_adjustments " +
            "WHERE alarmId = :alarmId AND scheduledAtEpochMilli = :scheduledAtEpochMilli LIMIT 1",
    )
    suspend fun get(alarmId: String, scheduledAtEpochMilli: Long): OccurrenceAdjustmentEntity?

    @Query(
        "DELETE FROM occurrence_adjustments " +
            "WHERE alarmId = :alarmId AND scheduledAtEpochMilli = :scheduledAtEpochMilli",
    )
    suspend fun delete(alarmId: String, scheduledAtEpochMilli: Long): Int

    @Query("DELETE FROM occurrence_adjustments WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("DELETE FROM occurrence_adjustments WHERE adjustedAtEpochMilli < :beforeEpochMilli")
    suspend fun deleteExpired(beforeEpochMilli: Long): Int
}
