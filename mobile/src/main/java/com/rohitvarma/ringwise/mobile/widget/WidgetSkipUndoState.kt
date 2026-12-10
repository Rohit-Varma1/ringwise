package com.rohitvarma.ringwise.mobile.widget

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers the occurrence a widget just skipped so the card can offer an Undo for a few seconds.
 *
 * The state is intentionally in-memory: it only needs to survive the handful of seconds between a
 * skip and the user tapping Undo, and losing it just means the pill falls back to "Skip next".
 */
object WidgetSkipUndoState {

    /** How long the Undo pill stays available after a skip. */
    const val UNDO_WINDOW_SECONDS = WidgetUndoTiming.DEFAULT_SECONDS

    private data class Entry(val alarmId: String, val expiresAtMillis: Long)

    private val pendingUndo = ConcurrentHashMap<Int, Entry>()

    fun mark(appWidgetId: Int, alarmId: String, timeoutSeconds: Int = UNDO_WINDOW_SECONDS) {
        pendingUndo[appWidgetId] = Entry(
            alarmId = alarmId,
            expiresAtMillis = System.currentTimeMillis() + timeoutSeconds * 1000L,
        )
    }

    /** The alarm whose occurrence can still be restored, or null once the window has passed. */
    fun pendingAlarmId(appWidgetId: Int): String? {
        val entry = pendingUndo[appWidgetId] ?: return null
        if (System.currentTimeMillis() > entry.expiresAtMillis) {
            pendingUndo.remove(appWidgetId)
            return null
        }
        return entry.alarmId
    }

    /** True only for the alarm row whose skipped occurrence can still be restored. */
    fun isPendingFor(appWidgetId: Int, alarmId: String): Boolean =
        pendingAlarmId(appWidgetId) == alarmId

    /** True while an Undo is still armed, regardless of whether its window has passed. */
    fun isArmed(appWidgetId: Int): Boolean = pendingUndo.containsKey(appWidgetId)

    fun clear(appWidgetId: Int) {
        pendingUndo.remove(appWidgetId)
    }
}
