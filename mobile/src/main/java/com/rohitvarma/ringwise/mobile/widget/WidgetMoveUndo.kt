package com.rohitvarma.ringwise.mobile.widget

import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers the last move a widget made, so the moved card can offer an Undo like a skip does.
 *
 * Undo steps back only that move: an alarm moved +10m and later +6h returns to its +10m time, not
 * its normal time. A newer move replaces the older one, so an earlier move whose Undo has passed
 * is kept. The Undo lasts while the card holds its slot and, once the widget has followed the
 * alarm to its new place, for one more undo window there (see [restartWindow]).
 *
 * Like [WidgetSkipUndoState] this is in-memory: losing it only means the card shows Skip again.
 */
internal object WidgetMoveUndo {
    data class Move(
        val alarmId: String,
        val scheduledAt: Long,
        /** The time the alarm had just before this move. */
        val fromEffectiveAt: Long,
        /** The time this move gave it; Undo only applies while the alarm still has it. */
        val toEffectiveAt: Long,
        val expiresAt: Long,
        /** When the move was made, for a style that shows the time to undo running out. */
        val startedAt: Long = 0L,
        /**
         * True once the widget has followed the alarm to its page, when [expiresAt] is the Undo's
         * real end. Before that it is only the focus window's.
         */
        val settled: Boolean = false,
    ) {
        val deltaMinutes: Int get() = ((fromEffectiveAt - toEffectiveAt) / 60_000L).toInt()
    }

    /**
     * Shortest Undo on the moved alarm's new page. The configured undo time suits skips (Rohit uses
     * 2 s), but a move first has to jump pages and redraw, which alone takes about a second on the
     * Pixel, so that short a window left Undo visible yet already expired.
     */
    const val MIN_WINDOW_MILLIS = WidgetUndoTiming.DEFAULT_SECONDS * 1_000L

    /** A tap on an Undo still drawn just after its deadline (the redraw lags) is still honoured. */
    const val TAP_GRACE_MILLIS = 5_000L

    private val moves = ConcurrentHashMap<Int, Move>()

    fun windowMillis(undoSeconds: Int): Long = maxOf(WidgetUndoTiming.millis(undoSeconds), MIN_WINDOW_MILLIS)
    fun nowMillis() = System.currentTimeMillis()

    /** Lasts as long as the move focus at most; [restartWindow] shortens it once the card settles. */
    fun mark(widgetId: Int, alarmId: String, scheduledAt: Long, fromEffectiveAt: Long, toEffectiveAt: Long,
        now: Long = nowMillis()): Move {
        moves.entries.removeAll { it.value.expiresAt + TAP_GRACE_MILLIS <= now }
        return Move(alarmId, scheduledAt, fromEffectiveAt, toEffectiveAt, now + WidgetMoveFocus.WINDOW_MILLIS, now)
            .also { moves[widgetId] = it }
    }

    /**
     * Starts a fresh undo window once the widget has shown where the alarm went, so Undo is still
     * there on its new page. Returns the new deadline, or null when no Undo is pending.
     */
    fun restartWindow(widgetId: Int, windowMillis: Long, now: Long = nowMillis()): Long? {
        val move = current(widgetId, now) ?: return null
        return (now + windowMillis).also { moves.replace(widgetId, move, move.copy(expiresAt = it, settled = true)) }
    }

    /** The move whose Undo should be drawn. An expired one is kept for [take]'s grace, not drawn. */
    fun current(widgetId: Int, now: Long = nowMillis()): Move? =
        moves[widgetId]?.takeIf { now < it.expiresAt }

    /** The move this card can undo, or null when its time has changed since or the window passed. */
    fun pendingFor(widgetId: Int, alarmId: String, scheduledAt: Long, effectiveAt: Long,
        now: Long = nowMillis()): Move? = current(widgetId, now)?.takeIf {
        it.alarmId == alarmId && it.scheduledAt == scheduledAt && it.toEffectiveAt == effectiveAt
    }

    /**
     * Claims the pending move for this occurrence so a double tap cannot undo it twice. Accepts a tap
     * up to [TAP_GRACE_MILLIS] past the deadline, since the button may still be on screen; the undo
     * itself still only applies while the alarm keeps the moved time.
     */
    fun take(widgetId: Int, alarmId: String, scheduledAt: Long, now: Long = nowMillis()): Move? {
        val move = moves[widgetId]?.takeIf {
            it.alarmId == alarmId && it.scheduledAt == scheduledAt && now < it.expiresAt + TAP_GRACE_MILLIS
        } ?: return null
        return move.takeIf { moves.remove(widgetId, it) }
    }

    fun clear(widgetId: Int) {
        moves.remove(widgetId)
    }
}
