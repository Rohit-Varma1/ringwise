package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Build

/** One size decision shared by the glass, collection, and row-local Later picker. */
internal data class WidgetCollectionLayout(
    val widthDp: Float,
    val viewportHeightDp: Float,
    val cardHeightDp: Float,
    val surfaceHeightDp: Float,
    val launcherRows: Int,
    val freeformHost: Boolean,
    /** Up Next's single-line rows under its card; 0 for Glance and for an Up Next too short for rows. */
    val agendaRows: Int = 0,
    /** Height of each Up Next row. */
    val agendaRowDp: Float = 0f,
    /**
     * Up Next draws its chosen design over the whole widget. Next 12 hours, Timeline, Deck,
     * Today and Swipe deck fit themselves, so they get the whole widget even when the original design's rows don't fit
     * ([agendaRows] 0, as with large text).
     */
    val upNextPages: Boolean = false,
) {
    val multipleRows: Boolean get() = launcherRows > 1 || agendaRows > 0 || upNextPages

    companion object {
        fun read(context: Context, widgetId: Int, config: WidgetConfiguration): WidgetCollectionLayout {
            val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(widgetId)
            val portrait = WidgetHostOrientation.portrait(context)
            val width = options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH
                else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH).takeIf { it > 0 }?.toFloat() ?: 200f
            val height = options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT
                else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).takeIf { it > 0 }
                ?: options.getInt(if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                    else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 140
            val raw = height.toFloat()
            val freeform = options.getBoolean(WidgetHeightPolicy.FREEFORM_HOST_OPTION, false)
            val singleRow = if (freeform) 0f else
                WidgetPreferences(context).recordSingleRowHeightDp(widgetId, raw)
            return resolve(width, raw, singleRow, context.resources.configuration.fontScale,
                freeform, config, Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                upNext = RingwiseWidgetKinds.isUpNext(context, widgetId))
        }

        fun resolve(
            widthDp: Float,
            heightDp: Float,
            singleRowDp: Float,
            fontScale: Float,
            freeformHost: Boolean,
            config: WidgetConfiguration,
            supportsRowHeight: Boolean,
            upNext: Boolean = false,
        ): WidgetCollectionLayout {
            // Up Next: one card on top and the following alarms as rows, all on one glass surface.
            // Too short for a row, it falls back to Glance's single-card sizing below, unless its
            // design fits itself to the widget.
            if (upNext && !freeformHost && supportsRowHeight) {
                val rows = WidgetHeightPolicy.upNextRowCount(heightDp, widthDp, fontScale)
                val fitsItself = config.upNextDesign == UpNextDesign.NEXT_12_HOURS ||
                    config.upNextDesign == UpNextDesign.TIMELINE || config.upNextDesign == UpNextDesign.DECK ||
                    config.upNextDesign == UpNextDesign.TODAY || config.upNextDesign == UpNextDesign.SWIPE_DECK ||
                    config.upNextDesign.art
                if (rows > 0) {
                    val rowDp = WidgetHeightPolicy.UP_NEXT_ROW_DP * fontScale.coerceAtLeast(1f)
                    val card = heightDp - rows * rowDp - WidgetHeightPolicy.UP_NEXT_FOOTER_DP
                    return WidgetCollectionLayout(widthDp, heightDp, card, heightDp,
                        launcherRows = 1, freeformHost = false, agendaRows = rows, agendaRowDp = rowDp,
                        upNextPages = true)
                }
                if (fitsItself) {
                    return WidgetCollectionLayout(widthDp, heightDp, heightDp, heightDp,
                        launcherRows = 1, freeformHost = false, upNextPages = true)
                }
            }
            // Runtime RemoteViews row heights are available from Android 12. Older hosts retain
            // their existing single-card layout and service adapter.
            val rows = if (!freeformHost && supportsRowHeight) {
                WidgetHeightPolicy.launcherRowCount(heightDp, widthDp, fontScale, config.cardHeightDp)
            } else 1
            val card = when {
                freeformHost -> WidgetHeightPolicy.freeformCardHeightDp(heightDp, config.cardHeightDp)
                rows > 1 -> heightDp / rows
                else -> WidgetHeightPolicy.cardHeightDp(heightDp, singleRowDp,
                    config.cardHeightDp, config.resizeGrowth)
            }
            return WidgetCollectionLayout(widthDp, heightDp, card,
                if (freeformHost || rows > 1) heightDp else card, rows, freeformHost)
        }
    }
}

/** Pages own consecutive occurrences; an odd last page never duplicates an alarm. */
internal data class WidgetAlarmPages(val itemCount: Int, val rowsPerPage: Int) {
    init {
        require(itemCount >= 0 && rowsPerPage > 0)
    }

    val count: Int get() = (itemCount + rowsPerPage - 1) / rowsPerPage
    fun rows(page: Int): IntRange =
        if (page in 0 until count) (page * rowsPerPage) until minOf((page + 1) * rowsPerPage, itemCount)
        else IntRange.EMPTY
    fun nextPageForRow(row: Int): Int = if (count == 0) 0 else (row / rowsPerPage + 1) % count
    fun clampPage(page: Int): Int = page.coerceIn(0, (count - 1).coerceAtLeast(0))
}
