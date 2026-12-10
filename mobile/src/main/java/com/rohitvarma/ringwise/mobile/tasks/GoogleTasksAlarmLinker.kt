package com.rohitvarma.ringwise.mobile.tasks

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.GoogleTaskLink
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import java.net.HttpURLConnection
import java.time.Instant

class GoogleTasksAlarmLinker(
    private val gateway: GoogleTasksGateway,
) {
    suspend fun synchronize(
        alarm: AlarmDefinition,
        accessToken: String,
        after: Instant = Instant.now(),
    ): AlarmDefinition {
        val link = alarm.googleTaskLink ?: return alarm
        val upcoming = if (alarm.enabled) upcomingOccurrences(alarm, after) else emptyList()
        if (upcoming.isEmpty()) {
            unlink(alarm, accessToken)
            return if (link.taskId == null) alarm else alarm.copy(
                googleTaskLink = link.copy(taskId = null),
            )
        }

        val managed = gateway.findManagedTasks(
            accessToken = accessToken,
            taskListId = link.taskListId,
            alarmId = alarm.id,
        )
        val available = managed.toMutableList()
        val usedIds = linkedSetOf<String>()
        var firstRemote: GoogleTaskRemote? = null

        upcoming.forEachIndexed { index, occurrenceAt ->
            val alarmForOccurrence = if (
                alarm.rotationPlan?.advanceMode == RotationAdvanceMode.EACH_OCCURRENCE
            ) {
                alarm.copy(rotationPosition = alarm.rotationPosition + index)
            } else {
                alarm
            }
            val draft = GoogleTasksTaskFormatter.draft(alarmForOccurrence, occurrenceAt)
            val occurrenceMarker = GoogleTasksTaskFormatter.occurrenceMarker(
                alarm.id,
                occurrenceAt,
            )
            val exact = available.firstOrNull { remote ->
                remote.notes?.contains(occurrenceMarker) == true
            }
            val candidateId = exact?.id
                ?: link.taskId?.takeIf { index == 0 && it !in usedIds }
                ?: available.firstOrNull { it.id !in usedIds }?.id
            var remote = candidateId?.let { taskId ->
                try {
                    gateway.update(accessToken, link.taskListId, taskId, draft)
                } catch (error: GoogleTasksApiException) {
                    if (error.statusCode != HttpURLConnection.HTTP_NOT_FOUND) throw error
                    null
                }
            }
            if (remote == null) {
                val fallbackId = available.firstOrNull { candidate ->
                    candidate.id != candidateId && candidate.id !in usedIds
                }?.id
                remote = fallbackId?.let { taskId ->
                    try {
                        gateway.update(accessToken, link.taskListId, taskId, draft)
                    } catch (error: GoogleTasksApiException) {
                        if (error.statusCode != HttpURLConnection.HTTP_NOT_FOUND) throw error
                        null
                    }
                }
            }
            val synchronizedRemote = remote
                ?: gateway.insert(accessToken, link.taskListId, draft)

            usedIds += synchronizedRemote.id
            available.removeAll { it.id == candidateId || it.id == synchronizedRemote.id }
            if (index == 0) firstRemote = synchronizedRemote
        }

        managed.asSequence()
            .map(GoogleTaskRemote::id)
            .filterNot(usedIds::contains)
            .distinct()
            .forEach { staleId -> gateway.delete(accessToken, link.taskListId, staleId) }

        val firstTaskId = requireNotNull(firstRemote).id
        return if (firstTaskId == link.taskId) {
            alarm
        } else {
            alarm.copy(
                googleTaskLink = GoogleTaskLink(
                    taskListId = link.taskListId,
                    taskId = firstTaskId,
                ),
            )
        }
    }

    suspend fun unlink(
        alarm: AlarmDefinition,
        accessToken: String,
    ) {
        val link = alarm.googleTaskLink ?: return
        val managedIds = gateway.findManagedTasks(
            accessToken = accessToken,
            taskListId = link.taskListId,
            alarmId = alarm.id,
        ).mapTo(linkedSetOf(), GoogleTaskRemote::id)
        link.taskId?.let(managedIds::add)
        managedIds.forEach { taskId -> gateway.delete(accessToken, link.taskListId, taskId) }
    }

    private fun upcomingOccurrences(
        alarm: AlarmDefinition,
        after: Instant,
    ): List<Instant> = buildList {
        var cursor = after
        repeat(UPCOMING_TASK_COUNT) {
            val next = NextOccurrenceCalculator.nextAfter(alarm.schedule, cursor)
                ?: return@buildList
            add(next)
            cursor = next
        }
    }

    private companion object {
        const val UPCOMING_TASK_COUNT = 3
    }
}
