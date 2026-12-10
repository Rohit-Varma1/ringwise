package com.rohitvarma.ringwise.mobile.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/**
 * One ring's skip or move, shared with the account's other phones (Pixel, Oppo, iPhone) through
 * `users/{uid}/ringChanges/{alarmId}_{scheduledAt}`. Keyed by the ring's normal time, so it
 * outlives revisions the same way [com.rohitvarma.ringwise.mobile.runtime.OneOffCarryForward] keeps
 * a local skip or move: it applies while that ring is still in the alarm's schedule.
 *
 * - [kind] is SKIP, MOVE or NORMAL; [effectiveAtEpochMilli] is the moved time (MOVE, and a SKIP of
 *   a moved ring so Undo brings the moved time back).
 * - [serverVersion] is the cloud version this row last agreed with (0: never in the cloud).
 * - [pendingPush]: a change made on this phone that the cloud doesn't have yet.
 * - [applied]: false while a change from another phone still has to be applied here (for example
 *   its alarm hasn't arrived yet); it is tried again on every sync.
 */
@Entity(tableName = "ring_changes", indices = [Index("alarmId")])
data class RingChangeEntity(
    @PrimaryKey val key: String,
    val alarmId: String,
    val scheduledAtEpochMilli: Long,
    val kind: String,
    val effectiveAtEpochMilli: Long?,
    val alarmRevision: Long,
    val serverVersion: Long,
    val pendingPush: Boolean,
    val applied: Boolean,
    val changedAtEpochMilli: Long,
    val deviceId: String,
) {
    companion object {
        const val SKIP = "SKIP"
        const val MOVE = "MOVE"
        const val NORMAL = "NORMAL"

        fun keyOf(alarmId: String, scheduledAtEpochMilli: Long): String = "${alarmId}_$scheduledAtEpochMilli"
    }
}

@Dao
interface RingChangeDao {
    @Upsert
    suspend fun upsert(change: RingChangeEntity)

    @Query("SELECT * FROM ring_changes WHERE `key` = :key")
    suspend fun get(key: String): RingChangeEntity?

    @Query("SELECT * FROM ring_changes ORDER BY scheduledAtEpochMilli")
    suspend fun getAll(): List<RingChangeEntity>

    @Query("SELECT * FROM ring_changes WHERE alarmId = :alarmId")
    suspend fun forAlarm(alarmId: String): List<RingChangeEntity>

    @Query("DELETE FROM ring_changes WHERE `key` = :key")
    suspend fun delete(key: String): Int

    @Query("SELECT COUNT(*) FROM ring_changes")
    suspend fun count(): Int

    @Query("DELETE FROM ring_changes")
    suspend fun clear()
}
