package com.rohitvarma.ringwise.mobile.tasks

import java.time.LocalDate

data class GoogleTaskDraft(
    val title: String,
    val notes: String,
    val dueDate: LocalDate,
)

data class GoogleTaskRemote(
    val id: String,
    val notes: String?,
)

interface GoogleTasksGateway {
    suspend fun findManagedTasks(
        accessToken: String,
        taskListId: String,
        alarmId: String,
    ): List<GoogleTaskRemote>

    suspend fun insert(
        accessToken: String,
        taskListId: String,
        draft: GoogleTaskDraft,
    ): GoogleTaskRemote

    suspend fun update(
        accessToken: String,
        taskListId: String,
        taskId: String,
        draft: GoogleTaskDraft,
    ): GoogleTaskRemote

    suspend fun delete(
        accessToken: String,
        taskListId: String,
        taskId: String,
    )
}

class GoogleTasksApiException(
    val statusCode: Int,
    message: String,
) : IllegalStateException(message)
