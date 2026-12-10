package com.rohitvarma.ringwise.mobile.widget

import java.util.concurrent.ConcurrentHashMap
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmController
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentConfiguration

enum class WidgetAdjustMode { LATER, EARLIER, DELETE_CONFIRM }

/**
 * Mirrors [UpcomingAlarmController.adjust]: a move must stay clear of now and must not reach the
 * alarm's next scheduled ring, so the widget can disable a choice instead of refusing it later.
 */
internal fun widgetAdjustmentAllowed(
    effectiveAt: Long,
    deltaMinutes: Int,
    nowMillis: Long,
    nextScheduledAt: Long? = null,
): Boolean {
    val target = effectiveAt + deltaMinutes * 60_000L
    return target > nowMillis + UpcomingAlarmController.MINIMUM_LEAD_SECONDS * 1000L &&
        (nextScheduledAt == null || target < nextScheduledAt)
}

internal fun widgetAdjustmentLabel(minutes: Int): String {
    val amount = kotlin.math.abs(minutes)
    val duration = when {
        amount % 60 == 0 -> "${amount / 60}h"
        amount == 90 -> "1.5h"
        else -> "${amount}m"
    }
    return (if (minutes < 0) "−" else "+") + duration
}

/**
 * The transient "this card's delay grid is open" state, and the delays the grid offers.
 *
 * Deliberately mirrors [WidgetInlineConfirmState]: the open grid lives in memory keyed by widget and
 * alarm, expires on its own, and is re-read by [RingwiseWidgetStackService] on every render. A card
 * can therefore never get stuck in picker mode — any refresh from another source (an alarm firing, a
 * reconcile, the launcher rebinding the collection) re-renders it collapsed.
 */
object WidgetAdjustPickerState {

    fun options(
        mode: WidgetAdjustMode,
        configuration: WidgetAdjustmentConfiguration = WidgetAdjustmentConfiguration.DEFAULT,
    ): List<Int> = when (mode) {
        WidgetAdjustMode.EARLIER -> configuration.earlierMinutes.map { -it }
        WidgetAdjustMode.LATER -> configuration.laterMinutes
        WidgetAdjustMode.DELETE_CONFIRM -> emptyList()
    }

    /** How long the grid stays open without a tap before the card closes itself. */
    const val PICKER_TIMEOUT_SECONDS = 6
    const val DELETE_CONFIRM_TIMEOUT_SECONDS = 24
    const val DELETE_PENDING_TIMEOUT_MILLIS = 65_000L

    /**
     * When the auto-close job actually fires, which must stay comfortably below
     * [PICKER_TIMEOUT_SECONDS] so that [isOpen] still reports the grid as open when the job wakes.
     * If the two were equal the job would find the entry already expired, skip the refresh, and leave
     * a stale grid on screen until something unrelated happened to re-render the card.
     */
    const val AUTO_CLOSE_MILLIS = 5000L
    const val DELETE_CONFIRM_AUTO_CLOSE_MILLIS = 20_000L

    private val openPickers = ConcurrentHashMap<Int, Entry>()

    private data class Entry(val alarmId: String, val scheduledAtEpochMilli: Long,
        val expiresAtMillis: Long, val mode: WidgetAdjustMode = WidgetAdjustMode.LATER,
        val openedAtMillis: Long = 0L)

    fun open(appWidgetId: Int, alarmId: String, timeoutSeconds: Int = PICKER_TIMEOUT_SECONDS, scheduledAtEpochMilli: Long = -1L,
        nowMillis: Long = System.currentTimeMillis()) {
        openPickers[appWidgetId] = Entry(
            alarmId = alarmId,
            scheduledAtEpochMilli = scheduledAtEpochMilli,
            expiresAtMillis = nowMillis + timeoutSeconds * 1000L,
            openedAtMillis = nowMillis,
        )
    }

    /**
     * Closes the grid for a full redraw that was asked for at [requestedAtMillis], unless the grid
     * was opened after that: a redraw left over from an earlier action must not shut a grid the
     * user has opened since. Returns true when no grid is left open.
     */
    fun closeForRedraw(appWidgetId: Int, requestedAtMillis: Long): Boolean {
        val entry = openPickers[appWidgetId] ?: return true
        if (entry.openedAtMillis >= requestedAtMillis) return false
        openPickers.remove(appWidgetId, entry)
        return true
    }

    /**
     * True only while [appWidgetId] has the grid open *for this alarm*, so a card that scrolled to
     * another alarm renders collapsed instead of borrowing the previous card's picker.
     */
    fun isOpen(appWidgetId: Int, alarmId: String, scheduledAtEpochMilli: Long? = null): Boolean {
        val entry = openPickers[appWidgetId] ?: return false
        if (System.currentTimeMillis() > entry.expiresAtMillis) {
            openPickers.remove(appWidgetId)
            return false
        }
        return entry.alarmId == alarmId &&
            (scheduledAtEpochMilli == null || entry.scheduledAtEpochMilli == scheduledAtEpochMilli)
    }

    fun close(appWidgetId: Int) {
        openPickers.remove(appWidgetId)
    }

    fun mode(appWidgetId: Int, alarmId: String, scheduledAtEpochMilli: Long): WidgetAdjustMode =
        if (isOpen(appWidgetId, alarmId, scheduledAtEpochMilli))
            openPickers[appWidgetId]?.mode ?: WidgetAdjustMode.LATER else WidgetAdjustMode.LATER

    /** A stale tab must not reopen a closed picker or take over another occurrence's picker. */
    fun switchMode(appWidgetId: Int, alarmId: String, scheduledAtEpochMilli: Long,
        mode: WidgetAdjustMode): Boolean {
        if (!isOpen(appWidgetId, alarmId, scheduledAtEpochMilli)) return false
        val current = openPickers[appWidgetId] ?: return false
        if (current.alarmId != alarmId || current.scheduledAtEpochMilli != scheduledAtEpochMilli) return false
        val timeoutSeconds = if (mode == WidgetAdjustMode.DELETE_CONFIRM)
            DELETE_CONFIRM_TIMEOUT_SECONDS else PICKER_TIMEOUT_SECONDS
        return openPickers.replace(appWidgetId, current, current.copy(mode = mode,
            expiresAtMillis = System.currentTimeMillis() + timeoutSeconds * 1000L))
    }

    /** Keep the exact confirmation open until its longer-running delete action recovers or finishes. */
    fun extendForPendingAction(appWidgetId: Int, alarmId: String, scheduledAtEpochMilli: Long,
        timeoutMillis: Long = DELETE_PENDING_TIMEOUT_MILLIS): Boolean {
        if (!isOpen(appWidgetId, alarmId, scheduledAtEpochMilli)) return false
        val current = openPickers[appWidgetId] ?: return false
        if (current.alarmId != alarmId || current.scheduledAtEpochMilli != scheduledAtEpochMilli ||
            current.mode != WidgetAdjustMode.DELETE_CONFIRM
        ) return false
        return openPickers.replace(appWidgetId, current,
            current.copy(expiresAtMillis = System.currentTimeMillis() + timeoutMillis))
    }
}

/**
 * Freeform widget hosts can expose several alarm rows at once, so their Later picker belongs inside
 * the exact row that was tapped. Ordinary launchers retain the root overlay because their
 * collection refresh is noticeably delayed and only one alarm card is visible at a time.
 */
internal fun shouldShowInlineAdjustPicker(
    freeformHost: Boolean,
    appWidgetId: Int,
    alarmId: String,
    scheduledAtEpochMilli: Long? = null,
    scrolling: Boolean = false,
    multipleRows: Boolean = false,
): Boolean = (freeformHost || scrolling || multipleRows) && WidgetAdjustPickerState.isOpen(appWidgetId, alarmId, scheduledAtEpochMilli)
