package com.rohitvarma.ringwise.mobile.widget

import java.util.UUID

internal enum class WidgetPendingAction { SKIP, UNDO, QUICK_ADJUST, PICKER_ADJUST, DELETE }

internal data class WidgetPendingOperation(
    val token: String,
    val widgetId: Int,
    val alarmId: String,
    val scheduledAt: Long,
    val action: WidgetPendingAction,
    val deltaMinutes: Int,
    val expiresAt: Long,
)

/** An occurrence owns its operation; another card or widget cannot accidentally finish it. */
internal class WidgetActionFeedbackState {
    private val pending = mutableMapOf<Pair<String, Long>, WidgetPendingOperation>()

    @Synchronized
    fun begin(widgetId: Int, alarmId: String, scheduledAt: Long, action: WidgetPendingAction,
        deltaMinutes: Int = 0, now: Long,
        recoveryMillis: Long = RECOVERY_MILLIS): WidgetPendingOperation? {
        val key = alarmId to scheduledAt
        if (key in pending) return null
        return WidgetPendingOperation(UUID.randomUUID().toString(), widgetId, alarmId, scheduledAt,
            action, deltaMinutes, now + recoveryMillis).also { pending[key] = it }
    }

    @Synchronized
    fun current(widgetId: Int, alarmId: String, scheduledAt: Long, now: Long): WidgetPendingOperation? =
        pending[alarmId to scheduledAt]?.takeIf { it.widgetId == widgetId && now < it.expiresAt }

    @Synchronized
    fun isRunning(alarmId: String, scheduledAt: Long): Boolean = alarmId to scheduledAt in pending

    @Synchronized
    fun finish(operation: WidgetPendingOperation): Boolean =
        pending.remove(operation.alarmId to operation.scheduledAt, operation)

    companion object {
        const val RECOVERY_MILLIS = 15_000L
        const val DELETE_RECOVERY_MILLIS = 60_000L
    }
}

internal object WidgetActionFeedback {
    val state = WidgetActionFeedbackState()
}
