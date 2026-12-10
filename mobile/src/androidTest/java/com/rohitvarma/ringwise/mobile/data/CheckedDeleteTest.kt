package com.rohitvarma.ringwise.mobile.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** The remote page's delete (`deleteIfCurrent`) on an in-memory database: never the phone's own alarms. */
@RunWith(AndroidJUnit4::class)
class CheckedDeleteTest {
    private val database = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AlarmDatabase::class.java,
    ).build()
    private val repository = AlarmRepository(
        dao = database.alarmDao(),
        occurrenceDao = database.occurrenceDao(),
        occurrenceAdjustmentDao = database.occurrenceAdjustmentDao(),
        syncDao = database.syncDao(),
        deviceId = "test-device",
    )

    @After
    fun close() = database.close()

    private suspend fun daily(id: String): Long {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        repository.save(AlarmDefinition(id, "Test $id", true,
            Schedule(zone, now.atZone(zone).toLocalDate(), RecurrenceRule.Daily(LocalTime.of(7, 0))),
            createdAt = now, updatedAt = now))
        return requireNotNull(database.alarmDao().getById(id)).let(AlarmEntityMapper::toDomain).revision
    }

    private suspend fun occurrence(alarmId: String, revision: Long, state: OccurrenceState) {
        val now = Instant.now()
        database.occurrenceDao().upsert(OccurrenceEntityMapper.toEntity(AlarmOccurrence(
            id = "$alarmId-occ", alarmId = alarmId, alarmRevision = revision,
            scheduledAt = now.plusSeconds(3600), state = state, createdAt = now, updatedAt = now,
        )))
    }

    @Test
    fun anotherRevisionIsNotDeleted() = runBlocking {
        val revision = daily("a")
        assertEquals(CheckedDelete.CHANGED, repository.deleteIfCurrent("a", revision + 1))
        assertNotNull(database.alarmDao().getById("a"))
    }

    @Test
    fun aRingingAlarmIsNotDeleted() = runBlocking {
        val revision = daily("b")
        occurrence("b", revision, OccurrenceState.RINGING)
        assertEquals(CheckedDelete.RINGING, repository.deleteIfCurrent("b", revision))
        assertNotNull(database.alarmDao().getById("b"))
    }

    @Test
    fun theShownRevisionIsDeletedOnceAndOthersStay() = runBlocking {
        val revision = daily("c")
        daily("other")
        occurrence("c", revision, OccurrenceState.SNOOZED)
        assertEquals(CheckedDelete.DELETED, repository.deleteIfCurrent("c", revision))
        assertNull(database.alarmDao().getById("c"))
        assertNotNull(database.alarmDao().getById("other"))
        assertEquals(CheckedDelete.GONE, repository.deleteIfCurrent("c", revision))
    }
}
