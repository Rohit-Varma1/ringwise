package com.rohitvarma.ringwise.mobile.widget

import java.util.concurrent.ConcurrentHashMap

/** Only identifies a recently changed occurrence; the finite animation lives in the host. */
internal object WidgetTimeChangeFeedback {
    private data class Change(val alarmId: String, val scheduledAt: Long, val effectiveAt: Long, val expiresAt: Long)
    private val changes = ConcurrentHashMap<Int, Change>()
    private fun nowMillis() = System.nanoTime() / 1_000_000L

    fun mark(widgetId: Int, alarmId: String, scheduledAt: Long, effectiveAt: Long, now: Long = nowMillis()) {
        changes.entries.removeAll { it.value.expiresAt <= now }
        changes[widgetId] = Change(alarmId, scheduledAt, effectiveAt, now + 2_000L)
    }

    fun matches(widgetId: Int, alarmId: String, scheduledAt: Long, effectiveAt: Long, now: Long = nowMillis()): Boolean {
        val change = changes[widgetId] ?: return false
        if (now >= change.expiresAt) {
            changes.remove(widgetId, change)
            return false
        }
        return change.alarmId == alarmId && change.scheduledAt == scheduledAt && change.effectiveAt == effectiveAt
    }
}
