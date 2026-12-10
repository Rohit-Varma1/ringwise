package com.rohitvarma.ringwise.mobile.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface WakeConfirmationDao {
    @Upsert
    suspend fun upsert(confirmation: WakeConfirmationEntity)

    @Query("SELECT * FROM wake_confirmations WHERE occurrenceId = :occurrenceId")
    suspend fun getByOccurrenceId(occurrenceId: String): WakeConfirmationEntity?

    @Query("SELECT * FROM wake_confirmations ORDER BY dueAtEpochMilli")
    suspend fun getAll(): List<WakeConfirmationEntity>

    @Query("DELETE FROM wake_confirmations WHERE occurrenceId = :occurrenceId")
    suspend fun delete(occurrenceId: String): Int

    /** Deletes the check only if it is still the one that was read: a newer one is left alone. */
    @Query(
        "DELETE FROM wake_confirmations WHERE occurrenceId = :occurrenceId " +
            "AND updatedAtEpochMilli = :updatedAtEpochMilli",
    )
    suspend fun deleteIfUnchanged(occurrenceId: String, updatedAtEpochMilli: Long): Int
}
