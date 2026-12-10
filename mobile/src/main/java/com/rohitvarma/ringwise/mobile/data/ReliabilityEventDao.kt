package com.rohitvarma.ringwise.mobile.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ReliabilityEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(event: ReliabilityEventEntity): Long

    @Query(
        "SELECT * FROM reliability_events " +
            "ORDER BY eventAtEpochMilli DESC, id DESC LIMIT :limit",
    )
    fun observeRecent(limit: Int): Flow<List<ReliabilityEventEntity>>

    @Query(
        "SELECT * FROM reliability_events WHERE type = :type AND eventAtEpochMilli >= :sinceEpochMilli " +
            "ORDER BY eventAtEpochMilli ASC, id ASC LIMIT :limit",
    )
    suspend fun recentOfType(type: String, sinceEpochMilli: Long, limit: Int): List<ReliabilityEventEntity>

    @Query("SELECT COUNT(*) FROM reliability_events WHERE occurrenceId = :occurrenceId AND type = :type")
    suspend fun countForOccurrence(occurrenceId: String, type: String): Int

    @Query("SELECT COUNT(*) FROM reliability_events")
    suspend fun count(): Int

    @Query("DELETE FROM reliability_events WHERE eventAtEpochMilli < :beforeEpochMilli")
    suspend fun deleteBefore(beforeEpochMilli: Long): Int

    @Query(
        "DELETE FROM reliability_events WHERE id NOT IN (" +
            "SELECT id FROM reliability_events ORDER BY eventAtEpochMilli DESC, id DESC LIMIT :limit" +
            ")",
    )
    suspend fun keepNewest(limit: Int): Int
}
