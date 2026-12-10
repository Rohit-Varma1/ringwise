package com.rohitvarma.ringwise.mobile.widget

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentConfiguration

/** Shared picker wiring for collection rows and the single-card root overlay. */
internal object WidgetAdjustPickerViews {
    val rowOptions = listOf(R.id.widget_adjust_opt_15, R.id.widget_adjust_opt_45,
        R.id.widget_adjust_opt_60, R.id.widget_adjust_opt_90, R.id.widget_adjust_opt_120,
        R.id.widget_adjust_opt_180, R.id.widget_adjust_opt_240,
        R.id.widget_adjust_opt_8, R.id.widget_adjust_opt_9, R.id.widget_adjust_opt_10, R.id.widget_adjust_opt_11)
    internal val overlayOptions = listOf(R.id.widget_overlay_adjust_opt_15, R.id.widget_overlay_adjust_opt_45,
        R.id.widget_overlay_adjust_opt_60, R.id.widget_overlay_adjust_opt_90, R.id.widget_overlay_adjust_opt_120,
        R.id.widget_overlay_adjust_opt_180, R.id.widget_overlay_adjust_opt_240,
        R.id.widget_overlay_adjust_opt_8, R.id.widget_overlay_adjust_opt_9, R.id.widget_overlay_adjust_opt_10,
        R.id.widget_overlay_adjust_opt_11)

    /** The first two rows hold seven choices beside the close chip; more open the third row. */
    private const val TWO_ROW_CHOICES = 7

    /** The third row and its gap, in the cards' grid (24dp chips, 4dp apart). */
    const val THIRD_ROW_DP = 28f

    /** How many chip rows the open grid shows for [later] choices in Later mode. */
    fun laterRows(later: Int): Int = if (later > TWO_ROW_CHOICES) 3 else if (later > 4) 2 else 1

    /** Whether the open grid for this card shows its third row, so a page can make room for it. */
    fun thirdRowShown(widgetId: Int, alarmId: String, scheduledAt: Long,
        adjustments: WidgetAdjustmentConfiguration): Boolean =
        WidgetAdjustPickerState.mode(widgetId, alarmId, scheduledAt) == WidgetAdjustMode.LATER &&
            adjustments.laterMinutes.size > TWO_ROW_CHOICES

    /**
     * Whether a widget has room for the open grid inside its card. With more than seven later
     * choices the grid has a third row, and a short card would cut it off, so the widget opens the
     * whole-widget panel instead. [designPages] is an Up Next widget drawing its design's pages
     * (tap to flip); the heights are the shortest such widgets, 218dp wide, measured to fit all
     * three rows by WidgetLaterGridRenderTest (2026-11-16). Any other card needs its padding, the
     * smallest clock and the three rows.
     */
    fun inlineFits(
        laterChoices: Int,
        design: UpNextDesign,
        designPages: Boolean,
        viewportHeightDp: Float,
        cardHeightDp: Float,
        fontScale: Float,
    ): Boolean {
        if (laterChoices <= TWO_ROW_CHOICES) return true
        val scale = fontScale.coerceAtLeast(1f)
        if (designPages) {
            val need = when (design) {
                UpNextDesign.AGENDA -> 246f
                UpNextDesign.FOCUS -> 192f
                UpNextDesign.TODAY -> 198f
                UpNextDesign.TIMELINE -> 204f
                UpNextDesign.SWIPE_DECK -> 210f
                UpNextDesign.NEXT_12_HOURS -> 216f
                UpNextDesign.DECK -> 228f
                else -> 180f
            }
            return viewportHeightDp >= need * scale
        }
        return cardHeightDp >= CARD_THREE_ROW_DP * scale
    }

    /**
     * Sizes the whole-widget panel to a [widthDp] × [heightDp] widget: the time beside the tabs as
     * large as the room left (up to its 24sp), or hidden when even 12sp would not fit, so it is never
     * cut; and the chips shorter than 22dp when the widget is too short for all their rows.
     */
    fun sizeOverlay(views: RemoteViews, widthDp: Float, heightDp: Float, time: String, amPm: String?,
        label: String, mode: WidgetAdjustMode, laterChoices: Int, fontScale: Float) {
        val scale = fontScale.coerceIn(0.85f, 2.2f)
        val tabsDp = OVERLAY_TABS_FIXED_DP + OVERLAY_TABS_TEXT_DP * scale
        val timeEm = time.sumOf { (if (it.isDigit()) 0.66 else 0.27) }.toFloat() +
            (if (amPm != null) OVERLAY_AM_PM_EM else 0f)
        val timeSp = (widthDp - OVERLAY_SIDE_PADDING_DP - tabsDp) / (timeEm * scale)
        val timeShown = timeSp >= 12f
        views.setViewVisibility(R.id.widget_overlay_alarm_time, if (timeShown) View.VISIBLE else View.INVISIBLE)
        // The alarm's name always says which alarm the panel moves; without room for the time above,
        // the time joins it ("Gym · 9:34 PM").
        val name = label.ifBlank { "Alarm" }
        val clock = listOfNotNull(time, amPm).joinToString("\u00A0")
        views.setTextViewText(R.id.widget_overlay_alarm_label, if (timeShown) name else "$clock · $name")
        views.setTextViewTextSize(R.id.widget_overlay_alarm_time, android.util.TypedValue.COMPLEX_UNIT_SP,
            timeSp.coerceIn(12f, 24f))
        // What the open view holds under the header: Later's chip rows (they may shrink to fit),
        // Earlier's row with its Close button, or Delete's question and buttons.
        val chipRows = if (mode == WidgetAdjustMode.LATER) laterRows(laterChoices) else 1
        val fixedDp = when (mode) {
            WidgetAdjustMode.LATER -> 0f
            WidgetAdjustMode.EARLIER -> OVERLAY_EARLIER_FOOTER_DP
            WidgetAdjustMode.DELETE_CONFIRM -> OVERLAY_DELETE_DP
        }
        fun chipRoom(withLabel: Boolean) = (heightDp - OVERLAY_VERTICAL_PADDING_DP - OVERLAY_HEADER_DP - fixedDp -
            (if (withLabel) OVERLAY_LABEL_DP else 0f) - (chipRows - 1) * OVERLAY_ROW_GAP_DP) / chipRows
        val minChipDp = if (mode == WidgetAdjustMode.DELETE_CONFIRM) 0f else OVERLAY_MIN_CHIP_DP
        // The name steps aside on a widget too short for it and the view, unless the time is hidden.
        val labelShown = !timeShown || chipRoom(true) >= minChipDp
        views.setViewVisibility(R.id.widget_overlay_alarm_label, if (labelShown) View.VISIBLE else View.GONE)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val chipDp = chipRoom(labelShown).coerceIn(OVERLAY_MIN_CHIP_DP, OVERLAY_CHIP_DP)
        (overlayOptions + R.id.widget_overlay_adjust_close).forEach {
            views.setViewLayoutHeight(it, chipDp, android.util.TypedValue.COMPLEX_UNIT_DIP)
        }
        overlayChipDp = chipDp
    }

    /** The whole-widget panel's chip height from the last [sizeOverlay] (22dp before Android 12). */
    var overlayChipDp: Float = OVERLAY_CHIP_DP
        private set

    /** The whole-widget panel's grid width for a widget [widthDp] wide. */
    fun overlayGridWidthDp(widthDp: Float): Float = widthDp - OVERLAY_SIDE_PADDING_DP

    /**
     * The move values' colours (the values in the alarm's own dull red were hard to read from
     * across a room). Usable values are ivory on a deep glass pill whatever the
     * alarm's colour; unavailable ones are slate on a flat pill, still legible but plainly off.
     */
    const val CHIP_TEXT = 0xFFFFF6EC.toInt()
    private const val CHIP_TEXT_OFF = 0xFF8D99AB.toInt()

    /** The values' largest size, and the size they had before, which they never go below. */
    private const val CHIP_MAX_SP = 13f
    private const val CHIP_FLOOR_SP = 9f
    private const val CHIP_MIN_SP = 7f
    /** A bold line's height per sp (font padding included), and the room kept clear inside a chip. */
    private const val CHIP_LINE_EM = 1.32f
    private const val CHIP_SIDE_ROOM_DP = 4f
    private const val CHIP_TOP_ROOM_DP = 2f
    /** Four columns 3dp apart. */
    private const val CHIP_COLUMNS = 4
    private const val CHIP_GAP_DP = 3f
    /** Manrope (the Glance cards' font) runs a little wider than the measuring font. */
    private const val CHIP_WIDTH_SAFETY = 1.06f

    private val measurePaint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create("google-sans", android.graphics.Typeface.BOLD)
            textSize = 100f
        }
    }

    /**
     * The values' size for a grid [gridWidthDp] wide with chips [chipHeightDp] tall: as large as
     * the widest label allows across a chip and its line allows down it, up to [CHIP_MAX_SP], and
     * never smaller than the 9sp they had before unless 9sp would not fit across either.
     * A line that fits the chip's height keeps the chip (and so the grid) its old height.
     */
    fun chipTextSp(labels: List<String>, gridWidthDp: Float, chipHeightDp: Float, fontScale: Float): Float {
        val scale = fontScale.coerceAtLeast(0.5f)
        val chipWidthDp = (gridWidthDp - CHIP_GAP_DP * (CHIP_COLUMNS - 1)) / CHIP_COLUMNS - CHIP_SIDE_ROOM_DP
        val widestEm = labels.maxOfOrNull { measurePaint.measureText(it) / 100f }?.times(CHIP_WIDTH_SAFETY) ?: 0f
        val byWidth = if (widestEm > 0f) chipWidthDp / (widestEm * scale) else CHIP_MAX_SP
        val byHeight = (chipHeightDp - CHIP_TOP_ROOM_DP) / (CHIP_LINE_EM * scale)
        // Below the old size only where even it would not fit across (a custom "+1439m" on a
        // narrow card, which used to wrap and push the bottom row off), and never under 7sp.
        val floor = minOf(CHIP_FLOOR_SP, byWidth).coerceAtLeast(CHIP_MIN_SP)
        return minOf(CHIP_MAX_SP, byWidth, byHeight).coerceAtLeast(floor)
    }

    /** The overlay's paddings, header and chips (widget_compact_alarm). */
    private const val OVERLAY_SIDE_PADDING_DP = 28f
    private const val OVERLAY_VERTICAL_PADDING_DP = 10f
    private const val OVERLAY_HEADER_DP = 28f
    private const val OVERLAY_LABEL_DP = 18f
    private const val OVERLAY_ROW_GAP_DP = 3f
    private const val OVERLAY_CHIP_DP = 22f
    private const val OVERLAY_MIN_CHIP_DP = 16f
    /** Earlier's Close button and its margin; Delete's title, message and buttons (widget_compact_alarm). */
    private const val OVERLAY_EARLIER_FOOTER_DP = 4f + 24f
    private const val OVERLAY_DELETE_DP = 15f + 13f + 2f + 22f
    /** The tabs pill: its margin, padding and the 28dp delete tab, plus the words Later and Earlier. */
    private const val OVERLAY_TABS_FIXED_DP = 4f + 4f + 28f + 12f
    private const val OVERLAY_TABS_TEXT_DP = 68f
    /** " PM" at 0.42 of the time's size. */
    private const val OVERLAY_AM_PM_EM = 0.42f * 1.8f

    /** The in-card grid's chips: 24dp, 22dp on the Glance cards. */
    const val INLINE_CHIP_DP = 22f

    /** A card's paddings, its smallest clock line and three rows of chips. */
    private const val CARD_THREE_ROW_DP = 12f * 2 + 2f + 24f * 3 + 4f * 2 + 2f + 4f + 15f * 1.17f + 2f

    fun bind(
        views: RemoteViews,
        widgetId: Int,
        alarmId: String,
        scheduledAt: Long,
        effectiveAt: Long,
        revision: Long,
        accent: Int,
        alarmLabel: String,
        adjustments: WidgetAdjustmentConfiguration,
        overlay: Boolean = false,
        nextScheduledAt: Long? = null,
        /** The grid's width, to size the values ([chipTextSp]); null keeps the layout's size. */
        gridWidthDp: Float? = null,
        chipHeightDp: Float = INLINE_CHIP_DP,
        fontScale: Float = 1f,
        bindClick: (Int, Intent?) -> Unit,
    ) {
        fun intent(action: String) = Intent().apply {
            this.action = action
            putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, alarmId)
            putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, scheduledAt)
            putExtra(WidgetActionReceiver.EXTRA_EFFECTIVE_AT_EPOCH_MILLI, effectiveAt)
            putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, revision)
            putExtra(WidgetActionReceiver.EXTRA_ACCENT_ARGB, accent)
            putExtra(WidgetActionReceiver.EXTRA_ALARM_LABEL, alarmLabel)
            nextScheduledAt?.let { putExtra(WidgetActionReceiver.EXTRA_NEXT_SCHEDULED_AT_EPOCH_MILLI, it) }
        }
        val mode = WidgetAdjustPickerState.mode(widgetId, alarmId, scheduledAt)
        val deletePending = WidgetActionFeedback.state.current(
            widgetId, alarmId, scheduledAt, SystemClock.elapsedRealtime(),
        )?.action == WidgetPendingAction.DELETE
        val earlier = mode == WidgetAdjustMode.EARLIER
        val options = WidgetAdjustPickerState.options(mode, adjustments)
        val optionIds = if (overlay) overlayOptions else rowOptions
        val laterTab = if (overlay) R.id.widget_overlay_adjust_tab_later else R.id.widget_adjust_tab_later
        val earlierTab = if (overlay) R.id.widget_overlay_adjust_tab_earlier else R.id.widget_adjust_tab_earlier
        val deleteTab = if (overlay) R.id.widget_overlay_adjust_tab_delete else R.id.widget_adjust_tab_delete
        views.setViewVisibility(if (overlay) R.id.widget_overlay_adjust_tabs else R.id.widget_adjust_tabs, View.VISIBLE)
        for ((tabMode, id) in listOf(
            WidgetAdjustMode.LATER to laterTab,
            WidgetAdjustMode.EARLIER to earlierTab,
            WidgetAdjustMode.DELETE_CONFIRM to deleteTab,
        )) {
            val selected = tabMode == mode
            views.setInt(id, "setBackgroundResource",
                when {
                    !selected -> android.R.color.transparent
                    tabMode == WidgetAdjustMode.DELETE_CONFIRM -> R.drawable.bg_widget_delete_selected
                    else -> R.drawable.bg_widget_adjust_tab_selected
                })
            val tabLabel = when (tabMode) {
                WidgetAdjustMode.LATER -> "Later"
                WidgetAdjustMode.EARLIER -> "Earlier"
                WidgetAdjustMode.DELETE_CONFIRM -> "Delete alarm"
            }
            views.setBoolean(id, "setEnabled", !deletePending)
            views.setFloat(id, "setAlpha", if (deletePending) 0.55f else 1f)
            if (id == deleteTab) {
                views.setInt(id, "setColorFilter", if (selected) 0xFFFFADB4.toInt() else 0xFFFF7885.toInt())
            } else {
                views.setTextColor(id, if (selected) 0xFFFFFFFF.toInt() else 0xB3FFFFFF.toInt())
            }
            views.setContentDescription(id, tabLabel + if (selected) ", selected" else "")
            bindClick(id, intent(WidgetActionReceiver.ACTION_SET_ADJUST_MODE).apply {
                putExtra(WidgetActionReceiver.EXTRA_ADJUST_MODE, tabMode.name)
            })
        }
        val now = System.currentTimeMillis()
        val chipSp = gridWidthDp?.let { chipTextSp(options.map(::widgetAdjustmentLabel), it, chipHeightDp, fontScale) }
        optionIds.forEachIndexed { index, id ->
            val delta = options.getOrNull(index)
            // A part-filled third row keeps its empty places, so its chips line up with the rows above.
            views.setViewVisibility(id, when {
                delta != null -> View.VISIBLE
                index >= TWO_ROW_CHOICES -> View.INVISIBLE
                else -> View.GONE
            })
            val enabled = delta != null && widgetAdjustmentAllowed(effectiveAt, delta, now, nextScheduledAt)
            views.setBoolean(id, "setEnabled", enabled)
            // Recycled views keep these, so always set them.
            views.setFloat(id, "setAlpha", 1f)
            views.setTextColor(id, if (enabled) CHIP_TEXT else CHIP_TEXT_OFF)
            views.setInt(id, "setBackgroundResource",
                if (enabled) R.drawable.bg_widget_adjust_chip else R.drawable.bg_widget_adjust_chip_off)
            chipSp?.let { views.setTextViewTextSize(id, android.util.TypedValue.COMPLEX_UNIT_SP, it) }
            if (delta != null) {
                views.setTextViewText(id, widgetAdjustmentLabel(delta))
                views.setContentDescription(id, "${kotlin.math.abs(delta)} minutes " +
                    (if (delta < 0) "earlier" else "later") +
                    when {
                        enabled -> ""
                        delta > 0 -> ", unavailable: it would pass this alarm's next ring"
                        else -> ", unavailable: too close to now"
                    })
            }
            bindClick(id, if (enabled) intent(WidgetActionReceiver.ACTION_ADJUST_ALARM).apply {
                putExtra(WidgetActionReceiver.EXTRA_DELTA_MINUTES, requireNotNull(delta))
                putExtra(WidgetActionReceiver.EXTRA_ADJUST_FROM_PICKER, true)
            } else null)
        }
        val deleting = mode == WidgetAdjustMode.DELETE_CONFIRM
        val firstRow = if (overlay) R.id.widget_overlay_adjust_first_row else R.id.widget_adjust_first_row
        val secondRow = if (overlay) R.id.widget_overlay_adjust_second_row else R.id.widget_adjust_second_row
        val thirdRow = if (overlay) R.id.widget_overlay_adjust_third_row else R.id.widget_adjust_third_row
        val earlierFooter = if (overlay) R.id.widget_overlay_adjust_earlier_footer else R.id.widget_adjust_earlier_footer
        val deleteConfirmation = if (overlay) {
            R.id.widget_overlay_adjust_delete_confirm
        } else {
            R.id.widget_adjust_delete_confirm
        }
        views.setViewVisibility(firstRow, if (deleting) View.GONE else View.VISIBLE)
        views.setViewVisibility(secondRow, if (deleting || earlier || options.size <= 4) View.GONE else View.VISIBLE)
        views.setViewVisibility(thirdRow,
            if (deleting || earlier || options.size <= TWO_ROW_CHOICES) View.GONE else View.VISIBLE)
        views.setViewVisibility(earlierFooter, if (!deleting && (earlier || options.size <= 4)) View.VISIBLE else View.GONE)
        views.setViewVisibility(deleteConfirmation, if (deleting) View.VISIBLE else View.GONE)

        val title = if (overlay) R.id.widget_overlay_adjust_delete_title else R.id.widget_adjust_delete_title
        val message = if (overlay) R.id.widget_overlay_adjust_delete_message else R.id.widget_adjust_delete_message
        val cancel = if (overlay) R.id.widget_overlay_adjust_delete_cancel else R.id.widget_adjust_delete_cancel
        val confirm = if (overlay) {
            R.id.widget_overlay_adjust_delete_confirm_button
        } else {
            R.id.widget_adjust_delete_confirm_button
        }
        val confirmLabel = if (overlay) {
            R.id.widget_overlay_adjust_delete_confirm_label
        } else {
            R.id.widget_adjust_delete_confirm_label
        }
        val confirmProgress = if (overlay) {
            R.id.widget_overlay_adjust_delete_confirm_progress
        } else {
            R.id.widget_adjust_delete_confirm_progress
        }
        views.setTextViewText(title, "Delete “${alarmLabel.ifBlank { "Alarm" }}”?")
        views.setTextViewText(message, if (deletePending) {
            "Removing this alarm and its repeats…"
        } else {
            "This and all future repeats will be removed."
        })
        views.setTextViewText(confirmLabel, if (deletePending) "Deleting…" else "Delete")
        views.setViewVisibility(confirmProgress, if (deletePending) View.VISIBLE else View.GONE)
        views.setBoolean(confirm, "setEnabled", !deletePending)
        views.setFloat(confirm, "setAlpha", if (deletePending) 0.82f else 1f)
        views.setBoolean(cancel, "setEnabled", !deletePending)
        views.setFloat(cancel, "setAlpha", if (deletePending) 0.55f else 1f)
        val close = intent(WidgetActionReceiver.ACTION_CLOSE_ADJUST_PICKER)
        val closeIds = if (overlay) {
            listOf(R.id.widget_overlay_adjust_close, R.id.widget_overlay_adjust_earlier_close)
        } else {
            listOf(R.id.widget_adjust_close, R.id.widget_adjust_earlier_close)
        }
        closeIds.forEach {
            views.setBoolean(it, "setEnabled", !deletePending)
            views.setFloat(it, "setAlpha", if (deletePending) 0.55f else 1f)
        }
        // The grid's ✕ sits among the values, so it wears their pill.
        val gridClose = if (overlay) R.id.widget_overlay_adjust_close else R.id.widget_adjust_close
        views.setInt(gridClose, "setBackgroundResource", R.drawable.bg_widget_adjust_chip)
        // Same size as the values too: the row lines its chips up by their text, so a smaller ✕
        // would sit lower than the values and be cut at the bottom.
        chipSp?.let { views.setTextViewTextSize(gridClose, android.util.TypedValue.COMPLEX_UNIT_SP, it) }
        views.setContentDescription(cancel, "Cancel alarm deletion")
        views.setContentDescription(confirm, if (deletePending) "Deleting alarm" else "Delete alarm permanently")
        bindClick(cancel, intent(WidgetActionReceiver.ACTION_CLOSE_ADJUST_PICKER))
        bindClick(confirm, intent(WidgetActionReceiver.ACTION_DELETE_ALARM))
        closeIds.forEach { bindClick(it, close) }
    }
}
