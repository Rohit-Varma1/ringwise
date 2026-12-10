package com.rohitvarma.ringwise.mobile.tasks

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.GoogleTaskLink
import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.RotationPlan
import com.rohitvarma.ringwise.core.RotationStep
import com.rohitvarma.ringwise.core.Schedule
import java.net.HttpURLConnection
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleTasksAlarmLinkerTest {
    @Test
    fun `new link inserts three upcoming all-day tasks with exact time in notes`() = runBlocking {
        val gateway = FakeGateway()
        val alarm = alarm(taskId = null)

        val linked = GoogleTasksAlarmLinker(gateway).synchronize(
            alarm = alarm,
            accessToken = "token",
            after = Instant.parse("2026-08-11T12:00:00Z"),
        )

        assertEquals("created-task-1", linked.googleTaskLink?.taskId)
        assertEquals(3, gateway.inserted.size)
        assertEquals(
            listOf(
                LocalDate.of(2026, 8, 11),
                LocalDate.of(2026, 8, 12),
                LocalDate.of(2026, 8, 13),
            ),
            gateway.inserted.map(GoogleTaskDraft::dueDate),
        )
        assertTrue(gateway.inserted.first().notes.contains("8:30"))
        assertTrue(gateway.inserted.first().notes.contains("[Ringwise alarm ID: alarm-1]"))
    }

    @Test
    fun `existing task is updated and rotating instruction becomes title`() = runBlocking {
        val gateway = FakeGateway()
        val alarm = alarm(taskId = "task-1").copy(
            rotationPlan = RotationPlan(
                steps = listOf(
                    RotationStep("a", "First instruction"),
                    RotationStep("b", "Second instruction"),
                ),
            ),
            rotationPosition = 1,
        )

        val linked = GoogleTasksAlarmLinker(gateway).synchronize(
            alarm = alarm,
            accessToken = "token",
            after = Instant.parse("2026-08-11T12:00:00Z"),
        )

        assertEquals("task-1", linked.googleTaskLink?.taskId)
        assertEquals("Second instruction", gateway.updated.single().second.title)
        assertEquals(listOf("First instruction", "Second instruction"), gateway.inserted.map { it.title })
    }

    @Test
    fun `deleted linked task is recovered by marker before inserting`() = runBlocking {
        val gateway = FakeGateway(
            updateMissingIds = mutableSetOf("gone"),
            found = listOf(GoogleTaskRemote("found-by-marker", null)),
        )
        val linked = GoogleTasksAlarmLinker(gateway).synchronize(
            alarm = alarm(taskId = "gone"),
            accessToken = "token",
            after = Instant.parse("2026-08-11T12:00:00Z"),
        )

        assertEquals("found-by-marker", linked.googleTaskLink?.taskId)
        assertEquals(2, gateway.inserted.size)
        assertEquals("found-by-marker", gateway.updated.first().first)
    }

    @Test
    fun `monthly alarm on first second and third creates all three tasks`() = runBlocking {
        val gateway = FakeGateway()
        val alarm = alarm(taskId = null).copy(
            schedule = Schedule(
                zoneId = ZoneId.of("America/New_York"),
                startDate = LocalDate.of(2026, 8, 1),
                rule = RecurrenceRule.Monthly(
                    time = LocalTime.of(9, 0),
                    pattern = MonthlyPattern.DaysOfMonth(setOf(1, 2, 3)),
                ),
            ),
        )

        GoogleTasksAlarmLinker(gateway).synchronize(
            alarm = alarm,
            accessToken = "token",
            after = Instant.parse("2026-08-31T12:00:00Z"),
        )

        assertEquals(
            listOf(
                LocalDate.of(2026, 9, 1),
                LocalDate.of(2026, 9, 2),
                LocalDate.of(2026, 9, 3),
            ),
            gateway.inserted.map(GoogleTaskDraft::dueDate),
        )
    }

    @Test
    fun `refresh reuses matching occurrence tasks and removes stale extras`() = runBlocking {
        val alarm = alarm(taskId = "old-first")
        val firstAt = Instant.parse("2026-08-11T12:30:00Z")
        val secondAt = Instant.parse("2026-08-12T12:30:00Z")
        val gateway = FakeGateway(
            found = listOf(
                GoogleTaskRemote("old-first", "stale ${GoogleTasksTaskFormatter.marker(alarm.id)}"),
                GoogleTaskRemote(
                    "matching-first",
                    GoogleTasksTaskFormatter.occurrenceMarker(alarm.id, firstAt),
                ),
                GoogleTaskRemote(
                    "matching-second",
                    GoogleTasksTaskFormatter.occurrenceMarker(alarm.id, secondAt),
                ),
                GoogleTaskRemote("extra", GoogleTasksTaskFormatter.marker(alarm.id)),
            ),
        )

        val linked = GoogleTasksAlarmLinker(gateway).synchronize(
            alarm = alarm,
            accessToken = "token",
            after = Instant.parse("2026-08-11T12:00:00Z"),
        )

        assertEquals("matching-first", linked.googleTaskLink?.taskId)
        assertEquals(
            listOf("matching-first", "matching-second", "old-first"),
            gateway.updated.map { it.first },
        )
        assertEquals(listOf("extra"), gateway.deleted)
    }

    private fun alarm(taskId: String?): AlarmDefinition = AlarmDefinition(
        id = "alarm-1",
        label = "Morning medicine",
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = LocalDate.of(2026, 8, 10),
            rule = RecurrenceRule.Daily(LocalTime.of(8, 30)),
        ),
        googleTaskLink = GoogleTaskLink(taskId = taskId),
        createdAt = Instant.parse("2026-08-10T12:00:00Z"),
        updatedAt = Instant.parse("2026-08-10T12:00:00Z"),
    )

    private class FakeGateway(
        private val updateMissingIds: MutableSet<String> = mutableSetOf(),
        private val found: List<GoogleTaskRemote> = emptyList(),
    ) : GoogleTasksGateway {
        val inserted = mutableListOf<GoogleTaskDraft>()
        val updated = mutableListOf<Pair<String, GoogleTaskDraft>>()
        val deleted = mutableListOf<String>()

        override suspend fun findManagedTasks(
            accessToken: String,
            taskListId: String,
            alarmId: String,
        ): List<GoogleTaskRemote> = found

        override suspend fun insert(
            accessToken: String,
            taskListId: String,
            draft: GoogleTaskDraft,
        ): GoogleTaskRemote {
            inserted += draft
            return GoogleTaskRemote("created-task-${inserted.size}", draft.notes)
        }

        override suspend fun update(
            accessToken: String,
            taskListId: String,
            taskId: String,
            draft: GoogleTaskDraft,
        ): GoogleTaskRemote {
            if (updateMissingIds.remove(taskId)) {
                throw GoogleTasksApiException(HttpURLConnection.HTTP_NOT_FOUND, "Missing")
            }
            updated += taskId to draft
            return GoogleTaskRemote(taskId, draft.notes)
        }

        override suspend fun delete(
            accessToken: String,
            taskListId: String,
            taskId: String,
        ) {
            deleted += taskId
        }
    }
}
