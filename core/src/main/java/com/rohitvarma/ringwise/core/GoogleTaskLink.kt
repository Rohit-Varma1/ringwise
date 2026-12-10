package com.rohitvarma.ringwise.core

/** Durable identity of the first upcoming Google Task managed for an alarm. */
data class GoogleTaskLink(
    val taskListId: String = DEFAULT_TASK_LIST_ID,
    val taskId: String? = null,
) {
    init {
        require(taskListId.isNotBlank()) { "Google Tasks list ID cannot be blank" }
        require(taskId == null || taskId.isNotBlank()) { "Google Task ID cannot be blank" }
    }

    companion object {
        const val DEFAULT_TASK_LIST_ID = "@default"
    }
}
