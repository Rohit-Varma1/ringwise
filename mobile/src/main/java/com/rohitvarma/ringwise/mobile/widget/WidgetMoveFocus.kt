package com.rohitvarma.ringwise.mobile.widget

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers the occurrence a widget just moved, so the widget can follow it.
 *
 * A move can carry an alarm far down the time-sorted list, past the page on screen and even past
 * the widget's card limit. While a focus is set the widget keeps that occurrence in its list and
 * opens the page that holds it. The focus lasts until a render places the card in its settled
 * spot (the held home-screen slots have let go), or until [WINDOW_MILLIS] passes.
 */
internal object WidgetMoveFocus {
    data class Focus(val alarmId: String, val scheduledAt: Long, val expiresAt: Long)

    /** Covers the longest Undo hold plus a slow refresh; a forgotten focus never pins the widget. */
    const val WINDOW_MILLIS = (WidgetUndoTiming.MAX_SECONDS + 15) * 1_000L

    private val focuses = ConcurrentHashMap<Int, Focus>()
    fun nowMillis() = System.currentTimeMillis()

    fun mark(widgetId: Int, alarmId: String, scheduledAt: Long, now: Long = nowMillis()) {
        focuses.entries.removeAll { it.value.expiresAt <= now }
        focuses[widgetId] = Focus(alarmId, scheduledAt, now + WINDOW_MILLIS)
    }

    fun current(widgetId: Int, now: Long = nowMillis()): Focus? {
        val focus = focuses[widgetId] ?: return null
        if (now >= focus.expiresAt) {
            focuses.remove(widgetId, focus)
            return null
        }
        return focus
    }

    /** Position of the focused occurrence in [cards], or null when there is none. */
    fun indexIn(widgetId: Int, cards: List<WidgetAlarmCard>, now: Long = nowMillis()): Int? {
        val focus = current(widgetId, now) ?: return null
        return cards.indexOfFirst { it.matches(focus) }.takeIf { it >= 0 }
    }

    fun consume(widgetId: Int) {
        focuses.remove(widgetId)
    }

    fun WidgetAlarmCard.matches(focus: Focus): Boolean =
        alarmId == focus.alarmId && scheduledAt == focus.scheduledAt

    /**
     * The first [limit] cards, plus the focused one when it lies beyond them. [deeper] is only
     * consulted in that case, so the normal refresh never pays for the longer queue.
     */
    inline fun withFocus(
        widgetId: Int,
        cards: List<WidgetAlarmCard>,
        limit: Int,
        now: Long = nowMillis(),
        deeper: () -> List<WidgetAlarmCard>,
    ): List<WidgetAlarmCard> {
        val head = cards.take(limit)
        val focus = current(widgetId, now) ?: return head
        if (head.any { it.matches(focus) }) return head
        val focused = deeper().firstOrNull { it.matches(focus) } ?: return head
        return head + focused
    }
}
