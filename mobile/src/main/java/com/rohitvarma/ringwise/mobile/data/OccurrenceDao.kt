package com.rohitvarma.ringwise.mobile.data

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface OccurrenceDao {
    @Upsert
    suspend fun upsert(occurrence: OccurrenceEntity)

    @Query("SELECT * FROM occurrences WHERE id = :occurrenceId")
    suspend fun getById(occurrenceId: String): OccurrenceEntity?

    /**
     * What is stored for one ring of an alarm, whichever version of the alarm it was made under
     * (the newest version first). The watch asks about a ring by its alarm and time.
     */
    @Query(
        "SELECT * FROM occurrences WHERE alarmId = :alarmId AND scheduledAtEpochMilli = :scheduledAtEpochMilli " +
            "ORDER BY alarmRevision DESC, updatedAtEpochMilli DESC LIMIT 1",
    )
    suspend fun getLatestForAlarmAt(alarmId: String, scheduledAtEpochMilli: Long): OccurrenceEntity?

    @Query("DELETE FROM occurrences WHERE id = :occurrenceId")
    suspend fun deleteById(occurrenceId: String): Int

    @Query(
        "SELECT * FROM occurrences WHERE state IN ('SCHEDULED', 'QUEUED', 'SNOOZED', 'RINGING') " +
            "ORDER BY COALESCE(adjustedAtEpochMilli, scheduledAtEpochMilli), " +
            "CASE state WHEN 'RINGING' THEN 0 WHEN 'QUEUED' THEN 2 ELSE 1 END, alarmId, id LIMIT 1",
    )
    suspend fun getActive(): OccurrenceEntity?

    @Query(
        "SELECT * FROM occurrences WHERE state IN ('SCHEDULED', 'QUEUED', 'SNOOZED', 'RINGING') " +
            "ORDER BY COALESCE(adjustedAtEpochMilli, scheduledAtEpochMilli), " +
            "CASE state WHEN 'RINGING' THEN 0 WHEN 'QUEUED' THEN 2 ELSE 1 END, alarmId, id",
    )
    suspend fun getAllActive(): List<OccurrenceEntity>

    @Query(
        "SELECT * FROM occurrences WHERE state IN ('SCHEDULED', 'QUEUED', 'SNOOZED', 'RINGING') " +
            "ORDER BY COALESCE(adjustedAtEpochMilli, scheduledAtEpochMilli), " +
            "CASE state WHEN 'RINGING' THEN 0 WHEN 'QUEUED' THEN 2 ELSE 1 END, alarmId, id",
    )
    fun observeAllActive(): Flow<List<OccurrenceEntity>>

    @Query(
        "SELECT * FROM occurrences WHERE state = 'CANCELLED' " +
            "AND adjustedAtEpochMilli IS NOT NULL AND adjustedAtEpochMilli > :afterEpochMilli " +
            "ORDER BY adjustedAtEpochMilli",
    )
    suspend fun getCancelledSnoozesAfter(afterEpochMilli: Long): List<OccurrenceEntity>

    @Query(
        "SELECT * FROM occurrences WHERE state IN ('SCHEDULED', 'QUEUED', 'SNOOZED', 'RINGING') " +
            "ORDER BY COALESCE(adjustedAtEpochMilli, scheduledAtEpochMilli), " +
            "CASE state WHEN 'RINGING' THEN 0 WHEN 'QUEUED' THEN 2 ELSE 1 END, alarmId, id LIMIT 1",
    )
    fun observeActive(): Flow<OccurrenceEntity?>

    @Query(
        "SELECT * FROM occurrences WHERE state = 'RINGING' " +
            "ORDER BY updatedAtEpochMilli DESC LIMIT 1",
    )
    fun observeRinging(): Flow<OccurrenceEntity?>

    @Query(
        "SELECT * FROM occurrences WHERE state = 'SKIPPED' " +
            "ORDER BY scheduledAtEpochMilli",
    )
    fun observeSkipped(): Flow<List<OccurrenceEntity>>

    @Query(
        "SELECT * FROM occurrences WHERE state = 'SKIPPED' " +
            "ORDER BY scheduledAtEpochMilli",
    )
    suspend fun getSkipped(): List<OccurrenceEntity>

    @Query(
        "SELECT * FROM occurrences WHERE state = 'MISSED_UNRESOLVED' " +
            "ORDER BY COALESCE(adjustedAtEpochMilli, scheduledAtEpochMilli) DESC",
    )
    fun observeMissed(): Flow<List<OccurrenceEntity>>

    @Query(
        "SELECT * FROM occurrences WHERE state = 'MISSED_UNRESOLVED' " +
            "ORDER BY COALESCE(adjustedAtEpochMilli, scheduledAtEpochMilli) DESC",
    )
    suspend fun getMissed(): List<OccurrenceEntity>

    /**
     * Occurrences scheduled in [startMillis, endMillis) that are over: done, skipped or missed,
     * with their alarm's name, in the order they were due. Up Next's Today design reads today's.
     */
    @Query(
        "SELECT o.id AS id, o.alarmId AS alarmId, a.label AS label, o.state AS state, " +
            "o.scheduledAtEpochMilli AS scheduledAtEpochMilli, o.adjustedAtEpochMilli AS adjustedAtEpochMilli " +
            "FROM occurrences o JOIN alarms a ON a.id = o.alarmId " +
            "WHERE o.state IN ('COMPLETED', 'SKIPPED', 'MISSED', 'MISSED_UNRESOLVED') " +
            "AND o.scheduledAtEpochMilli >= :startMillis AND o.scheduledAtEpochMilli < :endMillis " +
            "ORDER BY COALESCE(o.adjustedAtEpochMilli, o.scheduledAtEpochMilli), o.id",
    )
    suspend fun getSettledBetween(startMillis: Long, endMillis: Long): List<SettledOccurrenceRow>

    @Query(
        "UPDATE occurrences SET state = :state, adjustedAtEpochMilli = :adjustedAtEpochMilli, " +
            "updatedAtEpochMilli = :updatedAtEpochMilli WHERE id = :occurrenceId",
    )
    suspend fun updateStateAndAdjustment(
        occurrenceId: String,
        state: String,
        adjustedAtEpochMilli: Long?,
        updatedAtEpochMilli: Long,
    ): Int

    @Query(
        "UPDATE occurrences SET state = :state, adjustedAtEpochMilli = :adjustedAtEpochMilli, " +
            "updatedAtEpochMilli = :updatedAtEpochMilli " +
            "WHERE id = :occurrenceId AND updatedAtEpochMilli = :expectedUpdatedAtEpochMilli",
    )
    suspend fun updateStateAndAdjustmentIfCurrent(
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        state: String,
        adjustedAtEpochMilli: Long?,
        updatedAtEpochMilli: Long,
    ): Int

    @Query(
        "UPDATE occurrences SET state = 'SNOOZED', " +
            "adjustedAtEpochMilli = :adjustedAtEpochMilli, " +
            "snoozeCount = snoozeCount + 1, updatedAtEpochMilli = :updatedAtEpochMilli " +
            "WHERE id = :occurrenceId AND updatedAtEpochMilli = :expectedUpdatedAtEpochMilli " +
            "AND snoozeCount = :expectedSnoozeCount",
    )
    suspend fun snoozeIfCurrent(
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        expectedSnoozeCount: Int,
        adjustedAtEpochMilli: Long,
        updatedAtEpochMilli: Long,
    ): Int
}

/** An occurrence that is over, with its alarm's name (see [OccurrenceDao.getSettledBetween]). */
data class SettledOccurrenceRow(
    val id: String,
    val alarmId: String,
    val label: String,
    val state: String,
    val scheduledAtEpochMilli: Long,
    val adjustedAtEpochMilli: Long?,
)
