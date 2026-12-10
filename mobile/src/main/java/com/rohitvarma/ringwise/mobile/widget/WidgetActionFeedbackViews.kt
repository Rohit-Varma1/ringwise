package com.rohitvarma.ringwise.mobile.widget

import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.rohitvarma.ringwise.mobile.R

internal object WidgetActionFeedbackViews {
    fun bind(views: RemoteViews, widgetId: Int, alarmId: String, scheduledAt: Long,
        canSkip: Boolean, canAdjust: Boolean, skipped: Boolean, accent: Int, buttonSp: Float,
        moved: Boolean = false,
        /** The Undo cue draws its own arrow, so the chip's usual icon stays hidden under it. */
        undoCue: Boolean = false,
        /** Adjust's chip is the tick that ends the Undo wait, so it works on a skipped card too. */
        finishUndo: Boolean = false,
        quickLaterMinutes: Int, quickLaterAllowed: Boolean = true) {
        val operation = WidgetActionFeedback.state.current(widgetId, alarmId, scheduledAt,
            SystemClock.elapsedRealtime())
        val skipPending = operation?.action in setOf(WidgetPendingAction.SKIP, WidgetPendingAction.UNDO)
        val quickPending = operation?.action == WidgetPendingAction.QUICK_ADJUST
        val pickerPending = operation?.action == WidgetPendingAction.PICKER_ADJUST
        // Every property is reset because both host types recycle collection rows.
        views.setViewVisibility(R.id.widget_skip_progress, if (skipPending) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_btn_skip_icon, if (skipPending || undoCue) View.INVISIBLE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_quick_adjust_progress, if (quickPending) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_btn_add_30_text, if (quickPending) View.INVISIBLE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_adjust_pending, if (pickerPending) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_btn_adjust_icon, if (pickerPending) View.INVISIBLE else View.VISIBLE)
        views.setBoolean(R.id.widget_btn_skip, "setEnabled", canSkip && operation == null)
        views.setBoolean(R.id.widget_btn_add_30, "setEnabled", canAdjust && quickLaterAllowed && operation == null)
        views.setFloat(R.id.widget_btn_add_30, "setAlpha", if (quickLaterAllowed || quickPending) 1f else 0.35f)
        views.setBoolean(R.id.widget_btn_adjust, "setEnabled", (canAdjust || finishUndo) && operation == null)
        views.setTextColor(R.id.widget_adjust_pending_text, accent)
        // A spinner replaces the Adjust icon; the amount view stays hidden in the compact chip so the
        // neighbouring actions never shift, and the description below still announces it.
        views.setTextViewTextSize(R.id.widget_adjust_pending_text, TypedValue.COMPLEX_UNIT_SP, buttonSp * 0.9f)
        val skipDescription = if (skipPending) {
            if (operation?.action == WidgetPendingAction.UNDO) "Undoing…" else "Skipping…"
        } else if (skipped) "Undo skip" else if (moved) "Undo move" else "Skip next"
        if (skipPending) {
            views.setTextViewText(R.id.widget_btn_skip_text, skipDescription)
            // The invisible normal label reserves the pill's original bounds. Fit the longer
            // progress wording inside those bounds rather than nudging the adjacent actions.
            views.setTextViewTextSize(R.id.widget_btn_skip_text, TypedValue.COMPLEX_UNIT_SP, buttonSp * 0.9f)
        }
        views.setContentDescription(R.id.widget_btn_skip, skipDescription)
        views.setContentDescription(R.id.widget_btn_add_30, if (quickPending) {
            "Moving ${requireNotNull(operation).deltaMinutes} minutes later…"
        } else "$quickLaterMinutes minutes later" +
            if (quickLaterAllowed) "" else ", unavailable: it would pass this alarm's next ring")
        views.setContentDescription(R.id.widget_btn_adjust, if (pickerPending) {
            val delta = requireNotNull(operation).deltaMinutes
            views.setTextViewText(R.id.widget_adjust_pending_text, widgetAdjustmentLabel(delta))
            "Moving ${kotlin.math.abs(delta)} minutes ${if (delta < 0) "earlier" else "later"}…"
        } else if (finishUndo) "Keep it and move on" else "Adjust alarm time")
    }
}
