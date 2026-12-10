package com.rohitvarma.ringwise.mobile.widget

import java.util.concurrent.ConcurrentHashMap

object WidgetInlineConfirmState {
    private val pendingSkipConfirms = ConcurrentHashMap<Int, ConfirmEntry>()
    private val pendingToggleConfirms = ConcurrentHashMap<Int, ConfirmEntry>()

    data class ConfirmEntry(val alarmId: String, val expiresAtMillis: Long)

    // --- Skip Next Confirmation ---
    fun requestSkipConfirm(appWidgetId: Int, alarmId: String, timeoutSeconds: Int = 6) {
        pendingToggleConfirms.remove(appWidgetId)
        pendingSkipConfirms[appWidgetId] = ConfirmEntry(
            alarmId = alarmId,
            expiresAtMillis = System.currentTimeMillis() + timeoutSeconds * 1000L,
        )
    }

    fun isConfirmingSkip(appWidgetId: Int, alarmId: String): Boolean {
        val entry = pendingSkipConfirms[appWidgetId] ?: return false
        if (System.currentTimeMillis() > entry.expiresAtMillis) {
            pendingSkipConfirms.remove(appWidgetId)
            return false
        }
        return entry.alarmId == alarmId
    }

    fun clearSkip(appWidgetId: Int) {
        pendingSkipConfirms.remove(appWidgetId)
    }

    // --- Toggle Off Confirmation ---
    fun requestToggleOffConfirm(appWidgetId: Int, alarmId: String, timeoutSeconds: Int = 6) {
        pendingSkipConfirms.remove(appWidgetId)
        pendingToggleConfirms[appWidgetId] = ConfirmEntry(
            alarmId = alarmId,
            expiresAtMillis = System.currentTimeMillis() + timeoutSeconds * 1000L,
        )
    }

    fun isConfirmingToggleOff(appWidgetId: Int, alarmId: String): Boolean {
        val entry = pendingToggleConfirms[appWidgetId] ?: return false
        if (System.currentTimeMillis() > entry.expiresAtMillis) {
            pendingToggleConfirms.remove(appWidgetId)
            return false
        }
        return entry.alarmId == alarmId
    }

    fun clearToggle(appWidgetId: Int) {
        pendingToggleConfirms.remove(appWidgetId)
    }

    fun clearAll(appWidgetId: Int) {
        pendingSkipConfirms.remove(appWidgetId)
        pendingToggleConfirms.remove(appWidgetId)
    }

    // Backward-compatible aliases for skip confirmation
    fun requestConfirm(appWidgetId: Int, alarmId: String, timeoutSeconds: Int = 6) =
        requestSkipConfirm(appWidgetId, alarmId, timeoutSeconds)

    fun isConfirming(appWidgetId: Int, alarmId: String): Boolean =
        isConfirmingSkip(appWidgetId, alarmId)

    fun clear(appWidgetId: Int) = clearAll(appWidgetId)
}
