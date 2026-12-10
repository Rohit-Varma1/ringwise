package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.annotation.RequiresApi
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentConfiguration
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentPreferences
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

class RingwiseWidgetStackService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        return RingwiseWidgetStackFactory(applicationContext, appWidgetId)
    }
}

/**
 * Builds the collection in-process for hosts that need an immediate row-local update.
 *
 * Android 12+ uses the same direct adapter for normal updates and picker updates. Switching
 * between a service adapter and a direct adapter on each tap would reset scroll/selection state.
 * Older Android versions retain the service-backed path.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal fun buildRingwiseWidgetCollectionItems(
    context: Context,
    appWidgetId: Int,
    presentedCards: List<WidgetAlarmCard>? = null,
    /** Settings not yet saved, for the settings screen's preview; null reads the widget's saved ones. */
    configOverride: WidgetConfiguration? = null,
): RemoteViews.RemoteCollectionItems =
    buildRingwiseWidgetCollectionPages(context, appWidgetId, presentedCards, configOverride).items()

/**
 * Every page of a widget's collection, drawn from [presentedCards] (or the widget's cards).
 *
 * With [around] (the page on screen of a tap-to-flip widget) and [reuse] (its pages as last sent), only the pages
 * that go whole ([WidgetCollectionPages.window]) are drawn when nothing but the clock has changed since [reuse]:
 * the rest keep their old drawing, marked stale, and go as stand-ins. Every minute's countdown redraw drew all 20
 * pages (0.3–2.4 s on Rohit's Pixel), and Android stopped Ringwise for using too much processor time in the
 * background (2026-11-01, 20:05 and 21:10).
 */
@RequiresApi(Build.VERSION_CODES.S)
internal fun buildRingwiseWidgetCollectionPages(
    context: Context,
    appWidgetId: Int,
    presentedCards: List<WidgetAlarmCard>? = null,
    configOverride: WidgetConfiguration? = null,
    reuse: WidgetCollectionPages? = null,
    around: Int? = null,
): WidgetCollectionPages {
    val factory = RingwiseWidgetStackFactory(context.applicationContext, appWidgetId, presentedCards, configOverride)
    factory.onDataSetChanged()
    return try {
        val count = factory.count
        val drawOnly = if (reuse != null && around != null && reuse.byPosition && count > WidgetCollectionPages.WINDOW_MIN_PAGES &&
            reuse.views.size == count && reuse.viewTypeCount == factory.viewTypeCount.coerceAtLeast(1) &&
            reuse.drawKey == factory.drawKey && reuse.cards == factory.drawnCards &&
            (0 until count).all { factory.getItemId(it) == reuse.ids[it] }) {
            WidgetCollectionPages.window(around, count)
        } else null
        val ids = mutableListOf<Long>()
        val views = mutableListOf<RemoteViews>()
        val stale = HashSet<Int>()
        var complete = true
        repeat(count) { position ->
            val rowViews = if (drawOnly != null && position !in drawOnly) {
                stale += position
                reuse!!.views[position]
            } else factory.getViewAt(position)
            if (rowViews == null) complete = false else {
                ids += factory.getItemId(position)
                views += rowViews
            }
        }
        WidgetCollectionPages(factory.drawnCards, ids.toLongArray(), views,
            factory.viewTypeCount.coerceAtLeast(1), byPosition = complete, drawKey = factory.drawKey,
            stale = if (complete) stale else emptySet())
    } finally {
        factory.onDestroy()
    }
}

/**
 * [sent] with its stale pages among [positions] drawn again from the same cards (a flip about to show them).
 * Null when the pages no longer line up with what was sent.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal fun redrawStaleRingwiseWidgetCollectionPages(
    context: Context,
    appWidgetId: Int,
    sent: WidgetCollectionPages,
    positions: Set<Int>,
): WidgetCollectionPages? {
    val redraw = positions.filter { it in sent.stale && it in sent.views.indices }
    if (redraw.isEmpty()) return sent
    if (!sent.byPosition) return null
    val factory = RingwiseWidgetStackFactory(context.applicationContext, appWidgetId, sent.cards)
    factory.onDataSetChanged()
    return try {
        if (factory.count != sent.views.size || factory.viewTypeCount.coerceAtLeast(1) != sent.viewTypeCount ||
            factory.drawKey != sent.drawKey) return null
        val views = sent.views.toMutableList()
        for (position in redraw) {
            if (factory.getItemId(position) != sent.ids[position]) return null
            views[position] = factory.getViewAt(position) ?: return null
        }
        WidgetCollectionPages(sent.cards, sent.ids, views, sent.viewTypeCount, byPosition = true,
            drawKey = sent.drawKey, stale = sent.stale - redraw.toSet())
    } finally {
        factory.onDestroy()
    }
}

/**
 * [sent] with the page showing the card for [alarmId] at [scheduledAt] drawn again from the same
 * cards, the other pages as they were. Null when that card is not in [sent] or the page no longer
 * lines up with what was sent (other settings, another page count).
 */
@RequiresApi(Build.VERSION_CODES.S)
internal fun redrawRingwiseWidgetCollectionPage(
    context: Context,
    appWidgetId: Int,
    sent: WidgetCollectionPages,
    alarmId: String,
    scheduledAt: Long,
): WidgetCollectionPages? {
    val index = sent.cards.indexOfFirst { it.alarmId == alarmId && it.scheduledAt == scheduledAt }
    if (!sent.byPosition || index < 0) return null
    val factory = RingwiseWidgetStackFactory(context.applicationContext, appWidgetId, sent.cards)
    factory.onDataSetChanged()
    return try {
        val position = factory.pageOf(index)
        if (position !in sent.views.indices || factory.count != sent.views.size ||
            factory.viewTypeCount.coerceAtLeast(1) != sent.viewTypeCount ||
            factory.getItemId(position) != sent.ids[position]) return null
        val page = factory.getViewAt(position) ?: return null
        WidgetCollectionPages(sent.cards, sent.ids, sent.views.toMutableList().also { it[position] = page },
            sent.viewTypeCount, byPosition = true, drawKey = sent.drawKey, stale = sent.stale - position)
    } finally {
        factory.onDestroy()
    }
}

/**
 * A widget's collection: each page's id and views, in page order, and the cards they were drawn
 * from. Kept after it is sent, so a tap's spinner can draw its own page again and send the rest
 * as they already are on screen, instead of drawing every page (see [RingwiseWidgetUpdater]).
 */
@RequiresApi(Build.VERSION_CODES.S)
internal class WidgetCollectionPages(
    val cards: List<WidgetAlarmCard>,
    val ids: LongArray,
    val views: List<RemoteViews>,
    val viewTypeCount: Int,
    /** True when every page was drawn, so a page's position is its index here. */
    val byPosition: Boolean,
    /** What the pages were drawn from besides the cards (see [RingwiseWidgetStackFactory.drawKey]). */
    val drawKey: List<Any?>? = null,
    /** Pages kept from an earlier draw; never sent whole until drawn again. */
    val stale: Set<Int> = emptySet(),
) {
    /**
     * The pages sent with their content when [around] is the page on screen: the first page (where a peek
     * returns) and the pages around [around], less any stale one. Every update carried all 20 pages (~220 KB),
     * a tap sent two or three within a second, and the home screen's inbox (~512 KB, shared) overflowed:
     * Android then stops updating the widget until the home screen is reopened (Rohit's frozen card on 2026-11-01).
     */
    fun fullAround(around: Int): Set<Int> = window(around, views.size) - stale

    /** The collection to send; with [around], pages away from it are empty stand-ins of a few hundred bytes. */
    fun items(around: Int? = null): RemoteViews.RemoteCollectionItems {
        val full = around?.takeIf { byPosition && views.size > WINDOW_MIN_PAGES }?.let(::fullAround)
            ?: (views.indices.toSet() - stale).takeIf { stale.isNotEmpty() }
        val builder = RemoteViews.RemoteCollectionItems.Builder()
            .setHasStableIds(true)
            .setViewTypeCount(viewTypeCount)
        ids.indices.forEach { i ->
            // A stand-in keeps the page's layout, so its view type and id stay as they were.
            builder.addItem(ids[i], if (full == null || i in full) views[i] else RemoteViews(views[i].`package`, views[i].layoutId))
        }
        return builder.build()
    }

    companion object {
        /** Pages kept whole before and after the one on screen; flips forward are the common case. */
        const val WINDOW_BEHIND = 1
        const val WINDOW_AHEAD = 3
        /** Up to this many pages are always sent whole. */
        const val WINDOW_MIN_PAGES = 6

        /** The first page and the pages around [around], of [count]. */
        fun window(around: Int, count: Int): Set<Int> = buildSet {
            if (count > 0) add(0)
            for (i in around - WINDOW_BEHIND..around + WINDOW_AHEAD) if (i in 0 until count) add(i)
        }
    }
}

internal class RingwiseWidgetStackFactory(
    private val context: Context,
    private val appWidgetId: Int,
    private val presentedCards: List<WidgetAlarmCard>? = null,
    /** Settings to draw with instead of the saved ones (the settings screen's preview). */
    private val configOverride: WidgetConfiguration? = null,
) : RemoteViewsService.RemoteViewsFactory {

    private var items: List<WidgetAlarmCard> = emptyList()
    private var config: WidgetConfiguration = WidgetConfiguration.DEFAULT
    private var theme: AppThemeConfiguration = AppThemeConfiguration.DEFAULT
    private var adjustments: WidgetAdjustmentConfiguration = WidgetAdjustmentConfiguration.DEFAULT

    /**
     * Whether the open delay grid fits in this widget's cards. When its third row would not, every
     * card stays closed and the whole-widget panel shows the grid (see [WidgetAdjustPickerViews.inlineFits]).
     */
    private val inlinePickerRoom: Boolean get() = WidgetAdjustPickerViews.inlineFits(
        adjustments.laterMinutes.size, config.upNextDesign,
        designPages = upNextPages && config.navigationMode == WidgetNavigationMode.TAP_FLIP,
        viewportHeightDp = viewportHeightDp, cardHeightDp = cardHeightDp,
        fontScale = context.resources.configuration.fontScale)

    /** The room the open delay grid's third row takes on this alarm's card, or 0 when it has none. */
    private fun pickerThirdRowDp(alarmId: String, scheduledAt: Long): Float =
        if (WidgetAdjustPickerViews.thirdRowShown(appWidgetId, alarmId, scheduledAt, adjustments))
            WidgetAdjustPickerViews.THIRD_ROW_DP else 0f
    private var cardHeightDp: Float = 140f
    private var cardWidthDp: Float = 200f
    private var freeformHost: Boolean = false
    private var launcherRows: Int = 1
    private var multipleRows: Boolean = false

    /** Up Next widgets use their own card and chips, and offer each alarm's habitual delay. */
    private val upNext: Boolean by lazy { RingwiseWidgetKinds.isUpNext(context, appWidgetId) }
    private var agendaRows: Int = 0
    private var upNextPages: Boolean = false
    private var agendaRowDp: Float = 0f
    private var viewportHeightDp: Float = 0f
    private var quickDelays: Map<String, Int> = emptyMap()

    /** Today's alarms that are already over, for the Today design. */
    private var todaySettled: List<WidgetToday.Entry> = emptyList()

    /** The last rendered card's side padding, so Up Next's rows line up under its card. */
    private var lastCardPaddingDp: Float = 12f
    private val pages: WidgetAlarmPages
        get() = WidgetAlarmPages(items.size, if (config.navigationMode == WidgetNavigationMode.TAP_FLIP) launcherRows else 1)

    override fun onCreate() {}

    override fun onDataSetChanged() {
        val identity = Binder.clearCallingIdentity()
        try {
            items = presentedCards ?: WidgetCardSessions.load(context, appWidgetId)

            config = configOverride ?: WidgetPreferences(context).load(appWidgetId)
            theme = AppThemePreferences(context).load()
            adjustments = WidgetAdjustmentPreferences(context).load()
            quickDelays = if (upNext) WidgetQuickDelays.load(context) else emptyMap()
            todaySettled = if (upNext && config.upNextDesign == UpNextDesign.TODAY) loadTodaySettled() else emptyList()

            refreshCardHeight()
            swipeGlass = null
            perforation = null
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    /**
     * The card's glass is drawn once by [RingwiseWidgetUpdater] behind the whole collection, so the
     * factory only needs the height to size each item. Rendering a second bitmap here was dead work
     * on every data refresh.
     */
    private fun refreshCardHeight() {
        val layout = WidgetCollectionLayout.read(context, appWidgetId, config)
        cardWidthDp = layout.widthDp
        cardHeightDp = layout.cardHeightDp
        freeformHost = layout.freeformHost
        launcherRows = layout.launcherRows
        multipleRows = layout.multipleRows
        agendaRows = layout.agendaRows
        upNextPages = layout.upNextPages
        agendaRowDp = layout.agendaRowDp
        viewportHeightDp = layout.viewportHeightDp
    }

    override fun onDestroy() {
        items = emptyList()
    }

    override fun getCount(): Int = pages.count

    /** The cards drawn, once [onDataSetChanged] has read them. */
    internal val drawnCards: List<WidgetAlarmCard> get() = items

    /** Everything besides the cards and the clock that a page is drawn from; equal keys draw pages alike. */
    internal val drawKey: List<Any?> get() = listOf(config, theme, adjustments, quickDelays, todaySettled,
        cardWidthDp, cardHeightDp, freeformHost, launcherRows, multipleRows, agendaRows, upNextPages, agendaRowDp,
        viewportHeightDp)

    /** Which page shows the card at [index] in [presentedCards]. */
    internal fun pageOf(index: Int): Int = index / pages.rowsPerPage

    override fun getViewAt(position: Int): RemoteViews? {
        val positions = pages.rows(position)
        if (positions.isEmpty()) return null
        if (upNextPages && config.navigationMode == WidgetNavigationMode.TAP_FLIP) {
            val position = positions.first
            when (config.upNextDesign) {
                UpNextDesign.FOCUS -> if (agendaRows > 0) return renderFocusPage(position)
                // Too short for its strip or rail above a whole card, a design keeps the original
                // one, or a plain card when even its rows don't fit.
                UpNextDesign.NEXT_12_HOURS ->
                    if (viewportHeightDp - NEXT12_TOP_DP - NEXT12_BOTTOM_DP >= NEXT12_MIN_CARD_DP) {
                        return renderNext12Page(position)
                    }
                UpNextDesign.TIMELINE ->
                    if (viewportHeightDp - TIMELINE_TOP_DP - TIMELINE_BOTTOM_DP >= TIMELINE_MIN_CARD_DP) {
                        return renderTimelinePage(position)
                    }
                UpNextDesign.TODAY ->
                    if (viewportHeightDp - TODAY_TOP_DP - TODAY_BOTTOM_DP >= TODAY_MIN_CARD_DP) {
                        return renderTodayPage(position)
                    }
                UpNextDesign.SWIPE_DECK ->
                    if (viewportHeightDp * WidgetDeck.SWIPE_CARD_SHARE >= WidgetDeck.CARD_FIXED_DP +
                        WidgetDeck.MIN_CLOCK_SP * WidgetDeck.CLOCK_LINE_EM * context.resources.configuration.fontScale) {
                        return renderSwipePage(position)
                    }
                UpNextDesign.DECK ->
                    if (WidgetDeck.fits(viewportHeightDp, context.resources.configuration.fontScale)) {
                        return renderDeckPage(position)
                    }
                UpNextDesign.AURORA, UpNextDesign.TIDE, UpNextDesign.TICKET, UpNextDesign.POSTER, UpNextDesign.NEON,
                UpNextDesign.SPLIT_FLAP, UpNextDesign.CASCADE, UpNextDesign.FUSE, UpNextDesign.BOKEH,
                UpNextDesign.METRO, UpNextDesign.PILLARS, UpNextDesign.BLOCK, UpNextDesign.STAINED_GLASS,
                UpNextDesign.CAPSULE, UpNextDesign.CHROME, UpNextDesign.RIM_LIGHT, UpNextDesign.HALO_GLASS,
                UpNextDesign.COLOR_TIDE, UpNextDesign.SIGNAL_TILES, UpNextDesign.ECLIPSE,
                UpNextDesign.SILK_CURRENT, UpNextDesign.COLOUR_TILES, UpNextDesign.FILL_COLUMN,
                UpNextDesign.BATTERY, UpNextDesign.HOURGLASS, UpNextDesign.CANDLE, UpNextDesign.LAVA_LAMP,
                UpNextDesign.SOLID_TIME, UpNextDesign.COMET, UpNextDesign.LANTERN, UpNextDesign.WATERFALL,
                UpNextDesign.DROPLET, UpNextDesign.STORM, UpNextDesign.WISP, UpNextDesign.FOGGED_GLASS,
                UpNextDesign.CAPSULE_NOIR, UpNextDesign.CAPSULE_CHAMPAGNE, UpNextDesign.CAPSULE_FROST,
                UpNextDesign.BRIM ->
                    if (WidgetArt.fits(cardWidthDp, viewportHeightDp, context.resources.configuration.fontScale)) {
                        // Up Next only pages on Android 12 and later; the check keeps lint sure of it.
                        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            config.upNextDesign in WidgetColourDesigns.drafted) renderColourPage(position)
                            else renderArtPage(position)
                    }
                UpNextDesign.AGENDA -> Unit
            }
            if (agendaRows > 0) return renderUpNextPage(position)
        }
        if (pages.rowsPerPage == 1) {
            // A scrolling collection shows several cards at once, so they share one size too.
            val shared = if (config.navigationMode != WidgetNavigationMode.TAP_FLIP && (freeformHost || launcherRows > 1)) {
                sharedClockText(items.indices)
            } else null
            return renderCard(positions.first, shared)
        }
        val shared = sharedClockText(positions)
        return RemoteViews(context.packageName, R.layout.widget_alarm_page).apply {
            removeAllViews(R.id.widget_page_rows)
            positions.forEach { addView(R.id.widget_page_rows, renderCard(it, shared)) }
        }
    }

    /**
     * Cards shown together are sized for the widest time among them, so their clocks, paddings and
     * chips line up instead of each card shrinking only as far as its own time needs.
     */
    private fun sharedClockText(positions: IntRange): String? {
        val is24Hour = DateFormat.is24HourFormat(context)
        return positions.map { clockText(items[it], is24Hour) }.maxByOrNull(::clockEm)
    }

    private fun clockText(row: WidgetAlarmCard, is24Hour: Boolean): String =
        WidgetClockText.format(Instant.ofEpochMilli(row.effectiveAt).atZone(ZoneId.systemDefault()), is24Hour)

    /**
     * Up Next's page for the alarm at [position]: its full card, then the alarms after it as
     * single-line rows. Every alarm is a page, so tapping a row flips straight to that alarm and
     * tapping the card moves on by one, just as Glance's flip does.
     */
    private fun renderUpNextPage(position: Int): RemoteViews {
        val page = RemoteViews(context.packageName, R.layout.widget_upnext_page)
        page.removeAllViews(R.id.widget_upnext_card_slot)
        page.addView(R.id.widget_upnext_card_slot, renderCard(position))
        page.removeAllViews(R.id.widget_upnext_rows)
        val is24Hour = DateFormat.is24HourFormat(context)
        // A row shows AM/PM only when it differs from the line above, like a calendar's agenda, so
        // its name gets that width back.
        var meridiemAbove = meridiem(items[position])
        for (index in position + 1..minOf(position + agendaRows, items.size - 1)) {
            val meridiem = meridiem(items[index])
            page.addView(R.id.widget_upnext_rows,
                renderUpNextRow(index, lastCardPaddingDp, is24Hour, showAmPm = meridiem != meridiemAbove))
            meridiemAbove = meridiem
        }
        val dotsShown = WidgetPageDots.shown(items.size, position, agendaRows)
        page.setViewVisibility(R.id.widget_upnext_dots, if (dotsShown) View.VISIBLE else View.GONE)
        if (dotsShown) {
            page.setImageViewBitmap(R.id.widget_upnext_dots, WidgetPageDots.render(
                WidgetPageDots.states(items.size, position, agendaRows), context.resources.displayMetrics.density))
        }
        return page
    }

    /** Brings the alarm at [target] up as the page, like a flip; the peek return applies. */
    private fun flipIntent(target: Int) = Intent().apply {
        action = WidgetActionReceiver.ACTION_FLIP_NEXT
        putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
        putExtra(WidgetActionReceiver.EXTRA_TARGET_POSITION, target)
    }

    /**
     * The colour a design gives the alarm on show: its category colour, or Time-aware's urgency
     * colour once it is within the hour, as the card's countdown pill does.
     */
    private fun heroAccentArgb(row: WidgetAlarmCard): Int {
        val category = WidgetAlarmIcons(context).load(row.alarmId, row.label).tintArgb
        if (!config.timeAware || row.status != WidgetCardStatus.ACTIVE) return category
        val proximity = row.proximity(true, theme.primaryArgb, palette = config.urgencyPalette)
        val accent = proximity.accentArgb ?: return category
        return if (proximity.remaining.toMinutes() <= CATEGORY_PILL_MINUTES) widgetAccentOnGlass(accent) else category
    }

    /** A small time for "then" chips and lines: AM/PM only when it differs from the alarm on show. */
    private fun shortTime(row: WidgetAlarmCard, shownRow: WidgetAlarmCard, is24Hour: Boolean): String =
        clockText(row, is24Hour) + if (!is24Hour && meridiem(row) != meridiem(shownRow)) " " + meridiem(row) else ""

    /** "1h 32m" with the units smaller and quieter, for Focus's hero. */
    private fun focusCountdown(duration: Duration): CharSequence {
        val text = formatCountdown(duration).removePrefix("In ")
        return android.text.SpannableString(text).apply {
            Regex("[a-z]+").findAll(text).forEach { unit ->
                val end = unit.range.last + 1
                setSpan(android.text.style.RelativeSizeSpan(0.42f), unit.range.first, end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.ForegroundColorSpan(0x99FFFFFF.toInt()), unit.range.first, end,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    /**
     * Up Next's Focus design for the alarm at [position]. It is the card itself in another layout
     * (so Skip/Undo, the quick delay, the delay grid, colours and taps all behave as on the card),
     * restyled so the time left is the hero, with a progress bar and the next alarms as chips.
     */
    private fun renderFocusPage(position: Int): RemoteViews {
        val height = viewportHeightDp
        val views = renderCard(position, heightDp = height, layoutOverride = R.layout.widget_upnext_focus,
            actionsOverride = R.layout.widget_upnext_actions_wide)
        val row = items[position]
        val density = context.resources.displayMetrics.density
        val fontScale = (context.resources.displayMetrics.scaledDensity / density).coerceIn(0.85f, 2.2f)
        fun px(dp: Float) = (dp * density).roundToInt()
        val active = row.status == WidgetCardStatus.ACTIVE
        val pickerOpen = active && config.showQuickToggle && shouldShowInlineAdjustPicker(
            freeformHost = freeformHost && inlinePickerRoom, appWidgetId = appWidgetId, alarmId = row.alarmId,
            scheduledAtEpochMilli = row.scheduledAt, scrolling = false, multipleRows = multipleRows && inlinePickerRoom)
        val is24Hour = DateFormat.is24HourFormat(context)

        // The card's metrics sized its clock and padding for the card; Focus sets its own.
        views.setViewPadding(R.id.widget_card_body, px(FOCUS_SIDE_DP), px(12f), px(FOCUS_SIDE_DP), px(10f))
        views.setTextViewTextSize(R.id.widget_alarm_label, TypedValue.COMPLEX_UNIT_SP, 12f)
        views.setTextViewTextSize(R.id.widget_alarm_time, TypedValue.COMPLEX_UNIT_SP, 13f)
        views.setTextViewTextSize(R.id.widget_alarm_time_highlight, TypedValue.COMPLEX_UNIT_SP, 13f)
        views.setTextViewTextSize(R.id.widget_alarm_am_pm, TypedValue.COMPLEX_UNIT_SP, 10f)

        // The countdown pill becomes the hero, sized to what the rest leaves.
        val contentWidth = cardWidthDp - FOCUS_SIDE_DP * 2
        val nextIndices = (position + 1 until items.size).toList()
        val thenShown = !pickerOpen && nextIndices.isNotEmpty()
        // Sized as if the "then" row shows, so the hero keeps its size while the delay grid is open.
        val fixedDp = FOCUS_FIXED_DP + (if (nextIndices.isNotEmpty()) FOCUS_THEN_DP else 0f) +
            if (pickerOpen) pickerThirdRowDp(row.alarmId, row.scheduledAt) else 0f
        val heroSp = minOf((height - fixedDp) / (LINE_HEIGHT_EM * fontScale), contentWidth / (FOCUS_HERO_EM * fontScale))
            .coerceIn(FOCUS_MIN_HERO_SP, FOCUS_MAX_HERO_SP)
        for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) {
            views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, heroSp)
            views.setViewPadding(id, 0, 0, 0, 0)
            views.setInt(id, "setBackgroundResource", 0)
        }
        views.setViewVisibility(R.id.widget_countdown_color, View.GONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColorStateList(R.id.widget_countdown_pill, "setBackgroundTintList", null)
        }
        val remaining = Duration.between(Instant.now(), Instant.ofEpochMilli(row.effectiveAt))
        when (row.status) {
            WidgetCardStatus.ACTIVE -> {
                views.setTextViewText(R.id.widget_countdown_pill, focusCountdown(remaining))
                views.setTextColor(R.id.widget_countdown_pill, 0xFFFFFFFF.toInt())
                views.setTextColor(R.id.widget_countdown_live, 0xFFFFFFFF.toInt())
                // The card hides its countdown while the delay grid is open; Focus keeps the time
                // left in view while you choose how much later.
                if (pickerOpen && config.showCountdown) views.setViewVisibility(R.id.widget_countdown_pill, View.VISIBLE)
            }
            WidgetCardStatus.SKIPPED -> {
                views.setTextViewText(R.id.widget_countdown_pill, context.getString(R.string.widget_upnext_row_skipped))
                views.setTextColor(R.id.widget_countdown_pill, 0xD9FFFFFF.toInt())
            }
            // The card picked dark text for its coloured pill; Focus has no pill, so the word sits
            // on the glass in the alarm's colour.
            WidgetCardStatus.DONE -> views.setTextColor(R.id.widget_countdown_pill, widgetAccentOnGlass(
                heroAccentArgb(row).toLong() and 0xFFFFFFFFL))
            WidgetCardStatus.RINGING -> views.setTextColor(R.id.widget_countdown_pill, config.urgencyPalette.imminent.toInt())
            else -> Unit
        }
        // "Skipped", "Done" and "Ringing" are wider than a countdown, so the word gets its own size.
        // It keeps the countdown's height, centred in it, so Undo stays where Skip was tapped.
        if (!active) {
            val wordSp = minOf(heroSp, contentWidth / (FOCUS_WORD_EM * fontScale))
            val spare = px((heroSp - wordSp) * LINE_HEIGHT_EM * fontScale)
            views.setTextViewTextSize(R.id.widget_countdown_pill, TypedValue.COMPLEX_UNIT_SP, wordSp)
            views.setViewPadding(R.id.widget_countdown_pill, 0, spare / 2, 0, spare - spare / 2)
        }

        // A skipped or finished alarm drops its caption and bar but keeps their space, so Undo
        // appears exactly where Skip was tapped.
        val restingVisibility = when {
            pickerOpen -> View.GONE
            active -> View.VISIBLE
            else -> View.INVISIBLE
        }
        views.setViewVisibility(R.id.widget_focus_caption, restingVisibility)

        val barShown = active && !pickerOpen
        views.setViewVisibility(R.id.widget_focus_bar, restingVisibility)
        if (barShown) {
            views.setImageViewBitmap(R.id.widget_focus_bar, WidgetFocusBar.render(px(contentWidth), px(4f),
                WidgetProximityStyle.progress(remaining.toMinutes()), heroAccentArgb(row)))
        }

        // As many next-alarm chips as fit beside "then", measured by their own text.
        val chipIds = intArrayOf(R.id.widget_focus_then_1, R.id.widget_focus_then_2, R.id.widget_focus_then_3)
        val shown = mutableListOf<Int>()
        var usedDp = FOCUS_THEN_LABEL_DP
        for (index in nextIndices.take(chipIds.size)) {
            val chipDp = FOCUS_THEN_CHIP_PADDING_DP +
                (shortTime(items[index], row, is24Hour).length + 2) * FOCUS_THEN_CHAR_DP * fontScale
            if (usedDp + chipDp > contentWidth) break
            usedDp += chipDp
            shown += index
        }
        views.setViewVisibility(R.id.widget_focus_then, if (thenShown && shown.isNotEmpty()) View.VISIBLE else View.GONE)
        chipIds.forEachIndexed { slot, id ->
            val index = shown.getOrNull(slot)
            if (index == null) {
                views.setViewVisibility(id, View.GONE)
                return@forEachIndexed
            }
            val item = items[index]
            val time = shortTime(item, row, is24Hour)
            views.setViewVisibility(id, View.VISIBLE)
            views.setTextViewText(id, android.text.SpannableString("● $time").apply {
                setSpan(android.text.style.ForegroundColorSpan(WidgetAlarmIcons(context).load(item.alarmId, item.label).tintArgb),
                    0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.RelativeSizeSpan(0.8f), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            })
            views.setOnClickFillInIntent(id, flipIntent(index))
            views.setContentDescription(id, "Show ${item.label.ifBlank { "Alarm" }} at $time")
        }
        return views
    }

    private val clockFace: android.graphics.Typeface? by lazy {
        runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, R.font.space_grotesk) }.getOrNull()
    }

    /** Ticket's perforation is the same on every page, so one bitmap serves them all. */
    private var perforation: android.graphics.Bitmap? = null

    /**
     * The colour an art design draws the alarm in: what its style asks for (how close the alarm
     * is, the alarm's own colour, or one picked colour) while the alarm is waiting, and the
     * alarm's state once it is skipped, done or ringing.
     */
    private fun artAccent(row: WidgetAlarmCard, style: WidgetArtStyle, minutesUntil: Long): Int {
        val category = WidgetAlarmIcons(context).load(row.alarmId, row.label).tintArgb
        return when (row.status) {
            WidgetCardStatus.SKIPPED -> WidgetArt.SKIPPED_ARGB
            WidgetCardStatus.DONE -> category
            WidgetCardStatus.RINGING -> config.urgencyPalette.imminent.toInt()
            else -> artSourceAccent(category, style, minutesUntil)
        } or (0xFF shl 24)
    }

    /** The design's colour for an alarm still to come, whatever the card's state. */
    private fun artSourceAccent(category: Int, style: WidgetArtStyle, minutesUntil: Long): Int = when (style.source) {
        ArtColorSource.URGENCY -> WidgetProximityStyle.accentArgb(minutesUntil, theme.primaryArgb,
            java.time.LocalTime.now().hour, config.urgencyPalette).toInt()
        ArtColorSource.ALARM -> category
        ArtColorSource.CUSTOM -> style.color.toInt()
    }

    /** Another alarm's own colour on a scene: a light, a stop, a column or a bulb. */
    private fun artAlarmColor(index: Int): Int =
        WidgetAlarmIcons(context).load(items[index].alarmId, items[index].label).tintArgb

    /** An alarm with no colour of its own (a white icon) borrows the widget's blue for Undo. */
    private fun undoCueFill(argb: Int): Int =
        if (argb or (0xFF shl 24) == 0xFFFFFFFF.toInt()) DEFAULT_ACTION_COLOR else argb

    private fun monoText(text: String): CharSequence = android.text.SpannableString(text).apply {
        setSpan(android.text.style.TypefaceSpan("monospace"), 0, text.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** A time the page places on an art design's picture; a tap brings alarm [index] up. */
    private class ArtSpot(val x: Float, val y: Float, val text: String, val color: Int, val index: Int?)

    /**
     * Bokeh's lights for the alarms after the one on the page: beside the front light, each
     * smaller than the one before, kept inside the glass.
     */
    private fun bokehBack(nextIndices: List<Int>, centreDp: Float, radiusDp: Float): List<WidgetScenes.Light> {
        val places = listOf(
            Triple(cardWidthDp - 36f, centreDp - radiusDp * 0.55f, 25f),
            Triple(cardWidthDp - 30f, centreDp + radiusDp * 0.78f, 19f),
            Triple(30f, centreDp + radiusDp * 0.62f, 16f),
        )
        return nextIndices.take(places.size).mapIndexed { slot, index ->
            val (x, y, radius) = places[slot]
            WidgetScenes.Light(x, y.coerceIn(radius + 4f, viewportHeightDp - ART_BOTTOM_DP - ART_BOTTOM_ROW_DP - radius),
                radius, artAlarmColor(index))
        }
    }

    /**
     * Up Next's art designs for the alarm at [position]: Aurora, Tide, Ticket, Poster, Neon,
     * Split-flap, Cascade and Fuse. Each is the card itself in the art layout (so Skip/Undo, the
     * quick delay, the delay grid and taps all behave as on the card), restyled to the design, with
     * [WidgetArt] drawing its glow, water, tubes, flaps or cord in the colours of its style.
     *
     * Aurora, Tide, Fuse and Cascade show the card's own clock. Poster, Neon, Split-flap and Ticket
     * draw the time as ink and keep the clock invisible in the same box, so a tap on the time still
     * opens the alarm.
     */
    private fun renderArtPage(position: Int): RemoteViews {
        val design = config.upNextDesign
        val style = config.artStyle()
        val atmosphere = WidgetAtmosphere.supports(design)
        val signal = design == UpNextDesign.SIGNAL_TILES
        val framed = design == UpNextDesign.ECLIPSE || design == UpNextDesign.HALO_GLASS
        val ticket = design == UpNextDesign.TICKET
        // Ticket keeps its buttons in a stub down the right.
        val stub = ticket
        // The open grid's width, between the page's side paddings set below (Colour tiles' column,
        // Ticket's stub, Fill column's rail), so its values are sized to their real chips.
        val pickerSideDp = when {
            stub -> WidgetArt.STUB_DP + 8f
            design == UpNextDesign.COLOUR_TILES -> ART_TILE_COLUMN_DP + 12f
            else -> ART_SIDE_DP
        } + if (design == UpNextDesign.FILL_COLUMN) ART_SIDE_DP + ART_RAIL_DP else ART_SIDE_DP
        val views = renderCard(position, heightDp = viewportHeightDp, layoutOverride = R.layout.widget_upnext_art,
            actionsOverride = if (stub) R.layout.widget_upnext_actions_stub else R.layout.widget_upnext_actions,
            actionSlotOverride = if (stub) R.id.widget_art_stub else R.id.widget_action_slot,
            pickerWidthDp = cardWidthDp - pickerSideDp)
        // The page's pictures, sized together to its share of the update at the end (see [placeArtPictures]):
        // the time's ink, kept sharp if it can be, and the rest.
        val inkPictures = ArrayList<Pair<Int, android.graphics.Bitmap>>()
        val pictures = ArrayList<Pair<Int, android.graphics.Bitmap>>()
        // A colour page may have used this inflated page last.
        views.setViewVisibility(R.id.widget_colour_layer, View.GONE)
        views.setViewVisibility(R.id.widget_motion_under, View.GONE)
        views.setViewVisibility(R.id.widget_motion_over, View.GONE)
        views.setViewVisibility(R.id.widget_art_hero, View.VISIBLE)
        views.setViewVisibility(R.id.widget_caption_row, View.VISIBLE)
        val row = items[position]
        val density = context.resources.displayMetrics.density
        val fontScale = (context.resources.displayMetrics.scaledDensity / density).coerceIn(0.85f, 2.2f)
        fun px(dp: Float) = (dp * density).roundToInt()
        fun opaque(argb: Long) = argb.toInt() or (0xFF shl 24)
        val active = row.status == WidgetCardStatus.ACTIVE
        val pickerOpen = active && config.showQuickToggle && shouldShowInlineAdjustPicker(
            freeformHost = freeformHost && inlinePickerRoom, appWidgetId = appWidgetId, alarmId = row.alarmId,
            scheduledAtEpochMilli = row.scheduledAt, scrolling = false, multipleRows = multipleRows && inlinePickerRoom)
        val is24Hour = DateFormat.is24HourFormat(context)
        val time = clockText(row, is24Hour)
        val amPm = if (is24Hour) null else meridiem(row)
        val minutes = Duration.between(Instant.now(), Instant.ofEpochMilli(row.effectiveAt)).toMinutes()
        val accent = artAccent(row, style, minutes)
        val block = design == UpNextDesign.BLOCK
        val bokeh = design == UpNextDesign.BOKEH
        val stained = design == UpNextDesign.STAINED_GLASS
        val capsule = design == UpNextDesign.CAPSULE
        // Capsule's finishes (Noir, Champagne, Frost) are Capsule in another material.
        val finish = CapsuleFinish.of(design)
        val capsuleLike = capsule || finish != null
        val tiles = design == UpNextDesign.COLOUR_TILES
        val column = design == UpNextDesign.FILL_COLUMN
        val battery = design == UpNextDesign.BATTERY
        // Bokeh has no header: the time is centred in a light and the name goes below.
        val centred = bokeh
        val drawn = design == UpNextDesign.POSTER || design == UpNextDesign.NEON ||
            design == UpNextDesign.SPLIT_FLAP || design == UpNextDesign.TICKET || block || capsuleLike ||
            design == UpNextDesign.CHROME || design == UpNextDesign.RIM_LIGHT
        // Chrome and Rim light paint the time in full colour, not as two masks.
        val picture = design == UpNextDesign.CHROME || design == UpNextDesign.RIM_LIGHT
        val mono = ticket || design == UpNextDesign.SPLIT_FLAP
        val cascade = design == UpNextDesign.CASCADE
        val nextIndices = (position + 1 until items.size).toList()
        val rowIndices = if ((cascade || design == UpNextDesign.SPLIT_FLAP) && !pickerOpen) nextIndices.take(2)
            else emptyList()
        val stripShown = design == UpNextDesign.FUSE && !pickerOpen
        // Metro and Pillars draw the later alarms under the time.
        val sceneBelow = (design == UpNextDesign.METRO || design == UpNextDesign.PILLARS) && !pickerOpen
        // How far along the design's hours the alarm is: Block's fill, Metro's train.
        val closeness = when (row.status) {
            WidgetCardStatus.ACTIVE -> WidgetArt.progress(minutes, style.hours)
            WidgetCardStatus.RINGING -> 1f
            else -> 0f
        }
        // Block's colour starts at half the glass, so the name and the countdown always sit on it.
        val blockEdgeDp = cardWidthDp * (0.5f + 0.5f * closeness)
        // Stained glass: a pane down the side for each of the next three alarms, when there are any.
        val stainedLater = if (stained && !pickerOpen) nextIndices.take(ART_STAINED_PANES) else emptyList()
        val stainedSplitDp = cardWidthDp - if (stainedLater.isEmpty()) 0f else ART_STAINED_COLUMN_DP

        // Colour tiles keeps a column of small tiles down the right; Fill column stands its column
        // down the left.
        val rightDp = when {
            stub -> WidgetArt.STUB_DP + 8f
            tiles -> ART_TILE_COLUMN_DP + 12f
            else -> ART_SIDE_DP
        }
        val leftDp = if (column) ART_SIDE_DP + ART_RAIL_DP else ART_SIDE_DP
        views.setViewPadding(R.id.widget_card_body, px(leftDp), px(ART_TOP_DP), px(rightDp), px(ART_BOTTOM_DP))
        val contentWidth = cardWidthDp - leftDp - rightDp

        // Framed art gives the clock clearance below its header without moving the name.
        val atmosphereGapDp = if (framed && !pickerOpen) 24f else 0f
        // What the time's box may have: the widget's height less everything else on the page.
        val countdownDp = if (config.showCountdown && !pickerOpen)
            2f + ART_CAPTION_SP * ART_TEXT_LINE_EM * fontScale + (if (signal) 12f else 0f) else 0f
        val bottomDp = if (pickerOpen) ART_PICKER_DP + pickerThirdRowDp(row.alarmId, row.scheduledAt) else ART_BOTTOM_ROW_DP
        // Bokeh has no header and finds the gap its light needs once the time is sized.
        var topGapDp = 0f
        val headerDp = if (centred) 0f else ART_HEADER_DP
        val available = viewportHeightDp - ART_TOP_DP - ART_BOTTOM_DP - topGapDp - atmosphereGapDp - headerDp - 2f -
            countdownDp - (if (stripShown) ART_STRIP_DP + 2f else 0f) - bottomDp - 2f
        val amPmWidthDp = if (amPm != null) ART_AM_PM_SP * fontScale * AM_PM_EM + AM_PM_MARGIN_DP else 0f
        val nowText = WidgetClockText.format(java.time.ZonedDateTime.now(), is24Hour)
        fun ink(width: Int, height: Int, scale: Float) = when (design) {
            UpNextDesign.POSTER -> WidgetArt.poster(width, height, scale, time, amPm, style.flag, clockFace)
            UpNextDesign.NEON -> WidgetArt.neon(width, height, scale, time, amPm, style.strength, clockFace)
            UpNextDesign.SPLIT_FLAP -> WidgetArt.flap(width, height, scale, time, amPm)
            UpNextDesign.TICKET -> WidgetArt.ticket(width, height, scale, time, amPm, nowText, time)
            UpNextDesign.BLOCK -> WidgetArt.block(width, height, scale, time, amPm, (blockEdgeDp - ART_SIDE_DP) * scale,
                clockFace)
            UpNextDesign.CAPSULE, UpNextDesign.CAPSULE_NOIR, UpNextDesign.CAPSULE_CHAMPAGNE, UpNextDesign.CAPSULE_FROST ->
                WidgetArt.capsule(width, height, scale, time, amPm, closeness, clockFace)
            UpNextDesign.CHROME -> WidgetArt.chrome(width, height, scale, time, amPm, accent, closeness, clockFace)
            UpNextDesign.RIM_LIGHT -> WidgetArt.rimLight(width, height, scale, time, amPm, accent, opaque(style.second),
                closeness, style.strength, clockFace)
            else -> null
        }
        val clockSp: Float
        val heroDp: Float
        var rowSps = emptyList<Float>()
        // Metro's line needs less height than Pillars' columns.
        val maxSceneDp = if (design == UpNextDesign.METRO) ART_METRO_SCENE_DP else ART_MAX_SCENE_DP
        when {
            cascade -> {
                val ratios = ART_CASCADE_RATIOS.take(rowIndices.size)
                val byHeight = (available - rowIndices.size * ART_ROW_GAP_DP) /
                    (TIMELINE_CLOCK_LINE_EM * fontScale * (1f + ratios.sum()))
                val byWidth = (contentWidth - amPmWidthDp) / (clockEm(time) * fontScale)
                clockSp = minOf(byHeight, byWidth).coerceIn(ART_MIN_CLOCK_SP, ART_MAX_CLOCK_SP)
                heroDp = clockSp * TIMELINE_CLOCK_LINE_EM * fontScale
                rowSps = ratios.map { clockSp * it }
            }
            drawn -> {
                val rowsDp = rowIndices.size * (ART_CAPTION_SP * ART_TEXT_LINE_EM * fontScale + 2f + ART_ROW_GAP_DP)
                val tallest = (available - rowsDp).coerceIn(ART_MIN_HERO_DP, when (design) {
                    UpNextDesign.CHROME -> 128f
                    UpNextDesign.RIM_LIGHT -> 140f
                    UpNextDesign.POSTER, UpNextDesign.BLOCK -> 112f
                    UpNextDesign.CAPSULE, UpNextDesign.CAPSULE_NOIR, UpNextDesign.CAPSULE_CHAMPAGNE,
                    UpNextDesign.CAPSULE_FROST -> ART_CAPSULE_HERO_DP
                    UpNextDesign.NEON -> 84f
                    UpNextDesign.SPLIT_FLAP -> 62f
                    else -> 76f
                })
                // A wide time stops at the box's sides before it reaches its top, so measure it
                // at one pixel a dp and give the box only the height the drawing takes.
                val used = ink(contentWidth.roundToInt(), tallest.roundToInt(), 1f)?.used ?: tallest
                heroDp = used.coerceIn(ART_MIN_HERO_DP, tallest)
                // The clock is what a tap on the time opens, so it is as tall as the drawing.
                clockSp = (heroDp / (TIMELINE_CLOCK_LINE_EM * fontScale)).coerceAtMost(ART_MAX_CLOCK_SP)
            }
            else -> {
                // A scene under the time takes about half the room. Bokeh's time sits inside its
                // light, so it stays small enough to leave glass round it.
                val room = when {
                    sceneBelow -> available - (available * 0.5f).coerceIn(ART_MIN_SCENE_DP, maxSceneDp) - 2f
                    bokeh -> available - ART_BOKEH_MARGIN_DP
                    // The battery sits between the countdown and the buttons.
                    battery && !pickerOpen -> available - ART_BATTERY_DP
                    else -> available
                }
                val byHeight = room / (TIMELINE_CLOCK_LINE_EM * fontScale)
                // Stained glass's time keeps to its own pane.
                val byWidth = (when {
                    bokeh -> contentWidth * 0.52f
                    stained -> stainedSplitDp - ART_SIDE_DP - 8f
                    framed && !pickerOpen -> contentWidth * 0.65f
                    else -> contentWidth
                } - amPmWidthDp) / (clockEm(time) * fontScale)
                clockSp = minOf(byHeight, byWidth).coerceIn(ART_MIN_CLOCK_SP, ART_MAX_CLOCK_SP)
                heroDp = clockSp * TIMELINE_CLOCK_LINE_EM * fontScale
            }
        }
        val sceneDp = if (sceneBelow) (available - heroDp - 2f).coerceAtMost(maxSceneDp) else 0f
        val sceneShown = sceneDp >= ART_MIN_SCENE_DP
        // Bokeh: the front light holds the time and the countdown, centred on the glass.
        val clockWidthDp = clockEm(time) * clockSp * fontScale + amPmWidthDp
        val bokehBlockDp = heroDp + countdownDp
        val bokehRadiusDp = maxOf(clockWidthDp / 2f + 12f, bokehBlockDp / 2f + 9f)
        if (bokeh) {
            topGapDp = (bokehRadiusDp + 5f - ART_TOP_DP - 2f - bokehBlockDp / 2f)
                .coerceIn(0f, (available - heroDp).coerceAtLeast(0f))
        }
        val bokehCentreDp = ART_TOP_DP + topGapDp + 2f + bokehBlockDp / 2f
        // Where the time's box starts on the glass. The delay grid's tabs open above it.
        val heroTopDp = ART_TOP_DP + topGapDp + atmosphereGapDp + headerDp + 2f + if (pickerOpen) ART_TABS_DP else 0f
        // Up Next only pages on Android 12 and later, where a view's height can be set.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setViewLayoutHeight(R.id.widget_art_hero, heroDp + atmosphereGapDp, TypedValue.COMPLEX_UNIT_DIP)
            views.setViewLayoutHeight(R.id.widget_art_top_gap, topGapDp, TypedValue.COMPLEX_UNIT_DIP)
            views.setViewLayoutHeight(R.id.widget_art_scene, sceneDp.coerceAtLeast(0f), TypedValue.COMPLEX_UNIT_DIP)
        }
        // The delay grid and its tabs are drawn for dark glass: their text is the alarm's colour or
        // white. Over Block's fill, Aurora's glow or Tide's water that is the colour on itself, so
        // the colour steps back while the grid is open and returns when it closes.
        val pickerDim = if (pickerOpen && (block || stained || design == UpNextDesign.AURORA ||
                design == UpNextDesign.TIDE || atmosphere || tiles)) {
            ART_PICKER_DIM
        } else 1f
        // Stained glass is lit from behind: dimmer far off, full when the alarm is due.
        val stainedLight = if (stained) 0.62f + 0.38f * closeness else 1f
        // A see-through design draws its colour at this opacity; the colour itself is unchanged.
        val fillAlpha = (if (design.artSpec?.seeThrough == true) style.fillAlpha else 1f) * pickerDim * stainedLight
        // Text on Bokeh's light and on Block's colour is dark or white, whichever shows on what
        // the colour looks like there: a see-through amber is a dark brown on the glass.
        val onAccent = widgetColorText(WidgetArt.overGlass(accent, fillAlpha).toLong() and 0xFFFFFFFFL)
        views.setViewVisibility(R.id.widget_art_header, if (centred) View.GONE else View.VISIBLE)
        // A design with no name on it (Bokeh) keeps its time as the way into the alarm, whatever the time
        // does elsewhere: the card must never be left without one.
        if (centred && config.navigationMode == WidgetNavigationMode.TAP_FLIP && config.timeTap == WidgetTimeTap.NEXT_ALARM) {
            val open = Intent().apply {
                action = WidgetActionReceiver.ACTION_OPEN_APP
                putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
                putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
                putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
            }
            views.setOnClickFillInIntent(R.id.widget_alarm_time, open)
            views.setOnClickFillInIntent(R.id.widget_alarm_am_pm, open)
        }
        views.setViewPadding(R.id.widget_art_hero,
            if (centred) px(((contentWidth - clockWidthDp) / 2f).coerceAtLeast(0f)) else 0, 0, 0, 0)
        views.setInt(R.id.widget_caption_row, "setGravity", android.view.Gravity.CENTER_VERTICAL or
            if (centred) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START)
        views.setTextColor(R.id.widget_alarm_am_pm, if (bokeh || stained || tiles) onAccent else 0xB3FFFFFF.toInt())

        // The clock: itself, or invisible under the ink. Recycled pages keep colours, so set all.
        views.setTextViewTextSize(R.id.widget_alarm_time, TypedValue.COMPLEX_UNIT_SP, clockSp)
        views.setTextViewTextSize(R.id.widget_alarm_time_highlight, TypedValue.COMPLEX_UNIT_SP, clockSp)
        views.setTextViewTextSize(R.id.widget_alarm_am_pm, TypedValue.COMPLEX_UNIT_SP, ART_AM_PM_SP)
        views.setTextColor(R.id.widget_alarm_time, when {
            drawn -> 0
            cascade -> accent
            bokeh || stained || tiles -> onAccent
            else -> 0xFFFFFFFF.toInt()
        })
        if (drawn) {
            views.setViewVisibility(R.id.widget_time_highlight_flipper, View.GONE)
            views.setViewVisibility(R.id.widget_alarm_am_pm, View.GONE)
        }

        // Header: the name, with the icon where the design has one.
        val name = row.label.ifBlank { "Alarm" }
        views.setViewVisibility(R.id.widget_art_badge, if (design == UpNextDesign.AURORA ||
            design == UpNextDesign.TIDE || design == UpNextDesign.FUSE) View.VISIBLE else View.GONE)
        views.setTextViewText(R.id.widget_alarm_label, when {
            mono -> monoText(name.uppercase())
            design == UpNextDesign.POSTER -> name.uppercase()
            else -> name
        })
        // On Stained glass's band and Block's colour the name is the page's title: larger and solid.
        views.setTextViewTextSize(R.id.widget_alarm_label, TypedValue.COMPLEX_UNIT_SP,
            if (stained || block) ART_TITLE_SP else ART_LABEL_SP)
        views.setFloat(R.id.widget_alarm_label, "setLetterSpacing",
            if (mono || design == UpNextDesign.POSTER) 0.1f else 0f)
        views.setTextColor(R.id.widget_alarm_label, when {
            design == UpNextDesign.NEON -> opaque(style.second)
            stained -> 0xFFFFFFFF.toInt()
            // The name sits on the big tile.
            tiles -> onAccent
            finish != null -> finish.words.name
            else -> 0xE6FFFFFF.toInt()
        })
        // The ↻ badge: the finish's tint, or the layout's own grey (recycled pages keep a colour).
        views.setTextColor(R.id.widget_repeat_badge, finish?.words?.badge ?: 0x99FFFFFF.toInt())
        views.setInt(R.id.widget_alarm_label, "setGravity", android.view.Gravity.START)
        if (block) {
            // The name goes on whichever side has room for it: dark on the colour, or in the
            // colour on the glass past it. With room on neither, it is cut to fit the colour.
            val paint = android.graphics.Paint().apply {
                typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                textSize = ART_TITLE_SP * fontScale
            }
            val nameDp = paint.measureText(name)
            val onColourDp = blockEdgeDp - ART_SIDE_DP - 6f
            val pastColourDp = cardWidthDp - blockEdgeDp - ART_SIDE_DP - 6f
            when {
                nameDp <= onColourDp -> views.setTextColor(R.id.widget_alarm_label, onAccent)
                nameDp <= pastColourDp -> {
                    views.setInt(R.id.widget_alarm_label, "setGravity", android.view.Gravity.END)
                    views.setTextColor(R.id.widget_alarm_label, widgetAccentOnGlass(accent.toLong() and 0xFFFFFFFFL))
                }
                else -> {
                    val kept = paint.breakText(name, true, (onColourDp - paint.measureText("…")).coerceAtLeast(0f), null)
                    views.setTextViewText(R.id.widget_alarm_label, name.take(kept).trimEnd() + "…")
                    views.setTextColor(R.id.widget_alarm_label, onAccent)
                }
            }
        }

        // The countdown is plain text under the time, as on Focus.
        for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) {
            views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, ART_CAPTION_SP)
            views.setViewPadding(id, 0, 0, 0, 0)
            views.setInt(id, "setBackgroundResource", 0)
            views.setTextColor(id, 0xF2FFFFFF.toInt())
        }
        views.setViewVisibility(R.id.widget_countdown_color, View.GONE)
        views.setViewVisibility(R.id.widget_proximity_caption, View.GONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColorStateList(R.id.widget_countdown_pill, "setBackgroundTintList", null)
        }
        when (row.status) {
            WidgetCardStatus.SKIPPED -> {
                views.setTextViewText(R.id.widget_countdown_pill, context.getString(R.string.widget_upnext_row_skipped))
                views.setTextColor(R.id.widget_countdown_pill, 0xD9FFFFFF.toInt())
            }
            WidgetCardStatus.DONE, WidgetCardStatus.RINGING ->
                views.setTextColor(R.id.widget_countdown_pill, widgetAccentOnGlass(accent.toLong() and 0xFFFFFFFFL))
            else -> Unit
        }
        if (bokeh || block || stained || tiles) {
            for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) views.setTextColor(id, onAccent)
        }
        if (finish != null && row.status == WidgetCardStatus.ACTIVE) {
            for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) views.setTextColor(id, finish.words.countdown)
        }
        // Beside a column or a battery the countdown is in the colour they show.
        if ((column || battery) && row.status == WidgetCardStatus.ACTIVE) {
            for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) {
                views.setTextColor(id, widgetAccentOnGlass(accent.toLong() and 0xFFFFFFFFL))
            }
        }

        // New urgency designs share the same native clock, live countdown and action targets.
        // Explicitly reset geometry when a launcher reuses a page from Signal Tiles.
        val tile = signal && !pickerOpen && config.showCountdown
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val wrap = android.view.ViewGroup.LayoutParams.WRAP_CONTENT.toFloat()
            val match = android.view.ViewGroup.LayoutParams.MATCH_PARENT.toFloat()
            views.setViewLayoutWidth(R.id.widget_art_clock_row, if (atmosphere) match else wrap,
                TypedValue.COMPLEX_UNIT_PX)
            views.setViewLayoutWidth(R.id.widget_art_countdown_box, if (tile) match else wrap,
                TypedValue.COMPLEX_UNIT_PX)
            for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) {
                views.setViewLayoutWidth(id, if (tile) match else wrap, TypedValue.COMPLEX_UNIT_PX)
            }
        }
        views.setInt(R.id.widget_art_clock_row, "setGravity", android.view.Gravity.BOTTOM or
            if (framed) android.view.Gravity.CENTER_HORIZONTAL else android.view.Gravity.START)
        if (framed) views.setInt(R.id.widget_caption_row, "setGravity", android.view.Gravity.CENTER)
        for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) {
            views.setInt(id, "setGravity", if (tile) android.view.Gravity.CENTER else android.view.Gravity.START)
            if (atmosphere) {
                views.setTextColor(id, if (tile) widgetColorText(accent.toLong() and 0xFFFFFFFFL)
                    else if (design == UpNextDesign.SILK_CURRENT) 0xFFFFFFFF.toInt()
                    else widgetAccentOnGlass(accent.toLong() and 0xFFFFFFFFL))
                views.setViewPadding(id, if (tile) px(8f) else 0, if (tile) px(6f) else 0,
                    if (tile) px(8f) else 0, if (tile) px(6f) else 0)
            }
        }
        if (tile) {
            pictures += R.id.widget_countdown_color to WidgetAtmosphere.signalTile(
                (contentWidth * density * WidgetAtmosphere.SCALE).roundToInt(),
                (countdownDp * density * WidgetAtmosphere.SCALE).roundToInt(), accent)
            views.setInt(R.id.widget_countdown_color, "setColorFilter", 0)
            views.setInt(R.id.widget_countdown_color, "setImageAlpha", 255)
            views.setViewVisibility(R.id.widget_countdown_color, View.VISIBLE)
        }

        // Under the time: the alarm after this one, or the next two as lines.
        views.setViewVisibility(R.id.widget_art_bottom, if (pickerOpen) View.GONE else View.VISIBLE)
        val then = nextIndices.firstOrNull()?.takeIf { rowIndices.isEmpty() && !pickerOpen }
            ?.let { shortTime(items[it], row, is24Hour) }
        views.setTextViewText(R.id.widget_art_then, when {
            then == null -> ""
            mono -> monoText("AFTER $then")
            else -> "then $then"
        })
        // Bokeh has no header, so the name goes where "then" would; its later alarms are lights.
        if (centred && !pickerOpen) views.setTextViewText(R.id.widget_art_then, name)
        // The small tiles already show the alarms after this one; beside a column the buttons
        // leave no room for it.
        if (tiles || column) views.setTextViewText(R.id.widget_art_then, "")
        views.setViewVisibility(R.id.widget_art_rows, if (rowIndices.isEmpty()) View.GONE else View.VISIBLE)
        ART_ROWS.forEachIndexed { slot, ids ->
            val index = rowIndices.getOrNull(slot)
            views.setViewVisibility(ids[0], if (index == null) View.GONE else View.VISIBLE)
            if (index == null) return@forEachIndexed
            val item = items[index]
            val itemTime = shortTime(item, row, is24Hour)
            val label = item.label.ifBlank { "Alarm" }
            if (cascade) {
                views.setTextViewText(ids[1], itemTime)
                views.setTextViewTextSize(ids[1], TypedValue.COMPLEX_UNIT_SP, rowSps[slot])
                views.setTextViewText(ids[2], label)
                views.setInt(ids[2], "setGravity", android.view.Gravity.END)
                views.setTextColor(ids[2], 0xFFFFFFFF.toInt())
                views.setInt(ids[0], "setBackgroundResource", 0)
                views.setViewPadding(ids[0], 0, 0, 0, 0)
                views.setFloat(ids[0], "setAlpha", WidgetArt.cascadeAlpha(slot, style.strength))
            } else {
                // Typewriter letters keep the two lines' times in one column.
                views.setTextViewText(ids[1], monoText(itemTime.padStart(5)))
                views.setTextViewTextSize(ids[1], TypedValue.COMPLEX_UNIT_SP, ART_CAPTION_SP)
                views.setTextViewText(ids[2], monoText(label.uppercase()))
                views.setInt(ids[2], "setGravity", android.view.Gravity.START)
                views.setTextColor(ids[2], opaque(style.second))
                views.setInt(ids[0], "setBackgroundResource", R.drawable.bg_widget_art_line)
                views.setViewPadding(ids[0], px(6f), px(1f), px(6f), px(1f))
                views.setFloat(ids[0], "setAlpha", 1f)
            }
            views.setTextColor(ids[1], accent)
            views.setOnClickFillInIntent(ids[0], flipIntent(index))
            views.setContentDescription(ids[0], "Show $label at $itemTime")
        }

        // Capsule: a small capsule for each of the next alarms, beside the countdown where they fit.
        val capsulePills = if (capsuleLike && countdownDp > 0f) {
            val count = ((contentWidth - ART_COUNTDOWN_ROOM_DP * fontScale) / ART_PILL_PITCH_DP).toInt()
                .coerceIn(0, minOf(nextIndices.size, ART_SPOTS.size - 1))
            // A little under the countdown's middle, clear of the capsule above.
            val y = heroTopDp + heroDp + 4f + countdownDp / 2f
            List(count) { slot ->
                val index = nextIndices[slot]
                WidgetScenes.Pill(cardWidthDp - ART_SIDE_DP - WidgetScenes.PILL_WIDTH_DP / 2f -
                    (count - 1 - slot) * ART_PILL_PITCH_DP, y, artAlarmColor(index),
                    WidgetArt.progress(Duration.between(Instant.now(), Instant.ofEpochMilli(items[index].effectiveAt))
                        .toMinutes(), style.hours))
            }
        } else emptyList()
        // A finish's glass is as sharp as this page's share of the update allows: full on the first
        // page (the next alarm), less on later ones (see [CapsuleFinish.glassUnit]).
        val finishInkBytes = 2f * (contentWidth * density).roundToInt() * (ART_CAPSULE_HERO_DP * density).roundToInt()
        val finishGlassPerDensity = cardWidthDp * viewportHeightDp * 4f
        val finishGlassUnit = if (finish == null) 0f else CapsuleFinish.glassUnit(position, pages.count,
            WidgetBitmapBudget.pageBytes(context, appWidgetId, 1), finishInkBytes, finishGlassPerDensity, density)
        val colourUnit = density * ART_BLOCK_SCALE
        val colourWidth = (cardWidthDp * colourUnit).roundToInt()
        val colourHeight = (viewportHeightDp * colourUnit).roundToInt()
        val colourRadius = config.cornerRadiusDp * colourUnit
        // Colour tiles: up to three small tiles down the right, each an alarm after this one in its colour.
        fun minutesUntil(index: Int) = Duration.between(Instant.now(), Instant.ofEpochMilli(items[index].effectiveAt)).toMinutes()
        val tileLater = if (tiles && !pickerOpen) nextIndices.take(ART_TILES) else emptyList()
        val tileHeightDp = (viewportHeightDp - 14f - ART_TILE_GAP_DP * (ART_TILES - 1)) / ART_TILES
        val tileSpots = tileLater.mapIndexed { slot, index ->
            val top = 7f + slot * (tileHeightDp + ART_TILE_GAP_DP)
            android.graphics.RectF(cardWidthDp - ART_TILE_COLUMN_DP - 7f, top, cardWidthDp - 7f, top + tileHeightDp) to
                (artSourceAccent(artAlarmColor(index), style, minutesUntil(index)) or (0xFF shl 24))
        }
        val window = style.hours.coerceIn(1, 12) * 60f
        val stainedTopDp = ART_TOP_DP + ART_HEADER_DP + 1f
        val stainedBottomDp = viewportHeightDp - ART_BOTTOM_DP - ART_BOTTOM_ROW_DP + 1f

        // Backdrop over the glass, at a fraction of its size: it is all soft light.
        val backdropWidth = (cardWidthDp * density * WidgetArt.BACKDROP_SCALE).roundToInt()
        val backdropHeight = (viewportHeightDp * density * WidgetArt.BACKDROP_SCALE).roundToInt()
        val backdropRadius = config.cornerRadiusDp * density * WidgetArt.BACKDROP_SCALE
        val backdrop = if (atmosphere) {
            WidgetAtmosphere.render(context.resources, design, cardWidthDp, viewportHeightDp, density * WidgetAtmosphere.SCALE,
                config.cornerRadiusDp, accent, closeness, style.strength, heroTopDp, heroDp, countdownDp)
        } else when (design) {
            UpNextDesign.AURORA -> WidgetArt.aurora(backdropWidth, backdropHeight, backdropRadius, accent, style.strength,
                if (active) WidgetProximityStyle.progress(minutes) else 0.2f)
            UpNextDesign.TIDE -> WidgetArt.tide(backdropWidth, backdropHeight, backdropRadius, accent, style.strength,
                if (active) WidgetArt.progress(minutes, style.hours) else 0f)
            UpNextDesign.TICKET -> if (style.strength > 0.01f) WidgetArt.wash(backdropWidth, backdropHeight,
                backdropRadius, opaque(style.second), style.strength * 0.3f) else null
            // Block's edge has to be crisp, so its mask is drawn larger than the soft backdrops.
            UpNextDesign.BLOCK -> WidgetArt.blockSlab((cardWidthDp * density * ART_BLOCK_SCALE).roundToInt(),
                (viewportHeightDp * density * ART_BLOCK_SCALE).roundToInt(),
                config.cornerRadiusDp * density * ART_BLOCK_SCALE, density * ART_BLOCK_SCALE, blockEdgeDp / cardWidthDp, accent)
            UpNextDesign.BOKEH -> WidgetScenes.bokeh(cardWidthDp, viewportHeightDp, density * WidgetArt.BACKDROP_SCALE,
                config.cornerRadiusDp, WidgetScenes.Light(cardWidthDp / 2f, bokehCentreDp, bokehRadiusDp, accent),
                bokehBack(nextIndices, bokehCentreDp, bokehRadiusDp), style.strength)
            // The glass, its bevels and its lead are one picture, so it is sharper than a glow. The
            // lead stays solid: the picture carries the panes' opacity itself.
            UpNextDesign.STAINED_GLASS -> WidgetScenes.stainedGlass(cardWidthDp, viewportHeightDp,
                density * ART_BLOCK_SCALE, config.cornerRadiusDp, stainedTopDp, stainedBottomDp, stainedSplitDp,
                accent, stainedLater.map(::artAlarmColor), fillAlpha, leaded = !pickerOpen)
            // Capsule's finishes draw their own glass, as sharp as the page's share allows.
            UpNextDesign.CAPSULE_NOIR, UpNextDesign.CAPSULE_CHAMPAGNE, UpNextDesign.CAPSULE_FROST -> {
                val drawnFinish = finish!!
                // The time's soft shadow goes in the glass, under the digits laid over it.
                val shadow = drawnFinish.shadow(CapsuleRamp(accent))?.let { soft ->
                    { canvas: android.graphics.Canvas ->
                        WidgetArt.capsuleShadow(canvas, android.graphics.RectF(ART_SIDE_DP, heroTopDp, ART_SIDE_DP + contentWidth,
                            heroTopDp + heroDp), density, time, amPm, clockFace, soft.color, soft.sigma, soft.dy)
                    }
                }
                WidgetScenes.capsuleFinish(cardWidthDp, viewportHeightDp, finishGlassUnit, config.cornerRadiusDp,
                    android.graphics.RectF(ART_SIDE_DP - WidgetArt.CAPSULE_OVERHANG_DP, heroTopDp,
                        cardWidthDp - ART_SIDE_DP + WidgetArt.CAPSULE_OVERHANG_DP, heroTopDp + heroDp),
                    closeness, accent, style.strength, if (pickerOpen) emptyList() else capsulePills, drawnFinish, shadow)
            }
            // The capsule's edge and its liquid's surface want more detail than a glow.
            UpNextDesign.CAPSULE -> WidgetScenes.capsule(cardWidthDp, viewportHeightDp, density * ART_GLASS_SCALE,
                config.cornerRadiusDp, android.graphics.RectF(ART_SIDE_DP - WidgetArt.CAPSULE_OVERHANG_DP, heroTopDp,
                    cardWidthDp - ART_SIDE_DP + WidgetArt.CAPSULE_OVERHANG_DP, heroTopDp + heroDp),
                closeness, accent, style.strength, if (pickerOpen) emptyList() else capsulePills)
            // Chrome glows along its floor; Rim light has a light at each side.
            UpNextDesign.CHROME -> WidgetArt.halo(backdropWidth, backdropHeight, backdropRadius, accent, 0.5f,
                (heroTopDp + heroDp * 0.74f) / viewportHeightDp, 0.6f, 0.09f, style.strength * (0.32f + 0.3f * closeness))
            UpNextDesign.RIM_LIGHT -> WidgetArt.sideLights(backdropWidth, backdropHeight, backdropRadius, accent,
                opaque(style.second), (heroTopDp + heroDp * 0.45f) / viewportHeightDp,
                style.strength * (1.1f - 0.4f * closeness), style.strength * (0.7f + 0.5f * closeness))
            UpNextDesign.COLOUR_TILES -> WidgetArt.colourTiles(colourWidth, colourHeight, colourRadius, colourUnit,
                android.graphics.RectF(7f * colourUnit, 7f * colourUnit, (cardWidthDp - rightDp + 7f) * colourUnit,
                    (viewportHeightDp - ART_BOTTOM_DP - ART_BOTTOM_ROW_DP - 1f) * colourUnit), accent,
                tileSpots.map { (rect, tint) ->
                    android.graphics.RectF(rect.left * colourUnit, rect.top * colourUnit, rect.right * colourUnit,
                        rect.bottom * colourUnit) to tint
                }, style.strength * (0.2f + 0.4f * closeness), 1f)
            // The column fills over the design's hours, with a tick where each colour starts.
            UpNextDesign.FILL_COLUMN -> WidgetArt.fillColumn(colourWidth, colourHeight, colourRadius, colourUnit,
                android.graphics.RectF(ART_SIDE_DP * colourUnit, 12f * colourUnit, (ART_SIDE_DP + 32f) * colourUnit,
                    (viewportHeightDp - 10f) * colourUnit), accent, 0.06f + 0.94f * closeness,
                listOf(240f, 60f, 15f).filter { it < window }.map { it / window }, style.strength)
            // A cell for each twelfth of the design's hours still to go.
            UpNextDesign.BATTERY -> if (pickerOpen) null else {
                val top = heroTopDp + heroDp + countdownDp + 6f
                WidgetArt.battery(colourWidth, colourHeight, colourRadius, colourUnit,
                    android.graphics.RectF(ART_SIDE_DP * colourUnit, top * colourUnit, (cardWidthDp - ART_SIDE_DP - 8f) * colourUnit,
                        (top + ART_BATTERY_DP - 10f) * colourUnit), accent, ART_BATTERY_CELLS,
                    if (row.status == WidgetCardStatus.ACTIVE) kotlin.math.ceil(minutes / (window / ART_BATTERY_CELLS)).toInt()
                        .coerceIn(0, ART_BATTERY_CELLS) else 0, style.strength)
            }
            else -> null
        }
        views.setViewVisibility(R.id.widget_art_backdrop, if (backdrop != null) View.VISIBLE else View.GONE)
        if (backdrop != null) pictures += R.id.widget_art_backdrop to backdrop
        // Recycled pages keep a filter, so always clear it.
        views.setInt(R.id.widget_art_backdrop, "setColorFilter", 0)
        // See-through: Block's fill and Bokeh's lights are the backdrop, Metro's line and Pillars'
        // columns the scene. The times drawn over
        // them are separate text and stay solid. Recycled pages keep an alpha, so always set it.
        val seeThroughAlpha = (fillAlpha * 255).roundToInt()
        views.setInt(R.id.widget_art_backdrop, "setImageAlpha",
            if (stained) 255 else if (block || bokeh || capsule || atmosphere || tiles || pickerDim < 1f) seeThroughAlpha
            else 255)
        views.setInt(R.id.widget_art_scene, "setImageAlpha", seeThroughAlpha)

        // Scene designs: the picture, then the times of the other alarms on it. Each time is a
        // label the page places, and a tap on it brings that alarm up. The labels are bare times,
        // without AM or PM, to fit a light, a stop or a column.
        val spots = ArrayList<ArtSpot>()
        val sceneTopDp = viewportHeightDp - ART_BOTTOM_DP - ART_BOTTOM_ROW_DP - sceneDp
        fun colorOf(index: Int) = artAlarmColor(index)
        fun minutesTo(index: Int) = Duration.between(Instant.now(), Instant.ofEpochMilli(items[index].effectiveAt)).toMinutes()
        val scene = when {
            !sceneShown -> null
            design == UpNextDesign.PILLARS -> {
                val later = nextIndices.take(WidgetScenes.PILLAR_SLOTS - 1)
                WidgetScenes.pillars(contentWidth, sceneDp, density * WidgetScenes.SCALE, listOf(accent) + later.map(::colorOf),
                    listOf(if (active) WidgetScenes.pillarLevel(minutes) else 1f) + later.map { WidgetScenes.pillarLevel(minutesTo(it)) },
                    style.strength).also { drawn ->
                    drawn.spots.forEachIndexed { slot, spot ->
                        val index = later.getOrNull(slot - 1)
                        spots += ArtSpot(ART_SIDE_DP + spot.x, sceneTopDp + spot.y,
                            if (index == null) time else clockText(items[index], is24Hour),
                            if (index == null) widgetAccentOnGlass(accent.toLong() and 0xFFFFFFFFL) else 0xFFFFFFFF.toInt(), index)
                    }
                }
            }
            else -> {
                val later = nextIndices.take(WidgetScenes.METRO_LATER)
                WidgetScenes.metro(contentWidth, sceneDp, density * WidgetScenes.SCALE, accent, later.map(::colorOf),
                    closeness, moving = active).also { drawn ->
                    drawn.spots.forEachIndexed { slot, spot ->
                        spots += ArtSpot(ART_SIDE_DP + spot.x, sceneTopDp + spot.y,
                            clockText(items[later[slot]], is24Hour), 0xFFFFFFFF.toInt(), later[slot])
                    }
                }
            }
        }
        views.setViewVisibility(R.id.widget_art_scene, if (scene != null) View.VISIBLE else View.GONE)
        if (scene != null) pictures += R.id.widget_art_scene to scene.bitmap

        if (stained && !pickerOpen) {
            WidgetScenes.stainedSpots(cardWidthDp, stainedTopDp, stainedBottomDp, stainedSplitDp, stainedLater.size)
                .forEachIndexed { slot, spot ->
                val index = stainedLater[slot]
                spots += ArtSpot(spot.x, spot.y, clockText(items[index], is24Hour),
                    widgetColorText(WidgetArt.overGlass(artAlarmColor(index), fillAlpha).toLong() and 0xFFFFFFFFL), index)
            }
        }
        tileSpots.forEachIndexed { slot, (rect, tint) ->
            val index = tileLater[slot]
            spots += ArtSpot(rect.centerX(), rect.centerY(), clockText(items[index], is24Hour),
                widgetColorText(WidgetArt.overGlass(tint, fillAlpha).toLong() and 0xFFFFFFFFL), index)
        }
        capsulePills.forEachIndexed { slot, pill ->
            spots += ArtSpot(pill.x, pill.y, clockText(items[nextIndices[slot]], is24Hour), finish?.words?.pill ?: 0xFFFFFFFF.toInt(),
                nextIndices[slot])
        }
        if (bokeh) {
            bokehBack(nextIndices, bokehCentreDp, bokehRadiusDp).forEachIndexed { slot, light ->
                spots += ArtSpot(light.x, light.y, clockText(items[nextIndices[slot]], is24Hour),
                    widgetColorText(light.color.toLong() and 0xFFFFFFFFL), nextIndices[slot])
            }
        }
        ART_SPOTS.forEachIndexed { slot, ids ->
            val spot = spots.getOrNull(slot)?.takeIf { !pickerOpen }
            views.setViewVisibility(ids[1], if (spot == null) View.GONE else View.VISIBLE)
            if (spot == null) return@forEachIndexed
            views.setViewPadding(ids[0], px(spot.x - ART_SPOT_WIDTH_DP / 2f).coerceAtLeast(0),
                px(spot.y - ART_SPOT_HEIGHT_DP / 2f).coerceAtLeast(0), 0, 0)
            views.setTextViewText(ids[1], spot.text)
            views.setTextColor(ids[1], spot.color)
            if (spot.index != null) {
                views.setOnClickFillInIntent(ids[1], flipIntent(spot.index))
                views.setContentDescription(ids[1], "Show ${items[spot.index].label.ifBlank { "Alarm" }} at ${spot.text}")
            } else {
                views.setOnClickFillInIntent(ids[1], Intent())
                views.setContentDescription(ids[1], null)
            }
        }

        views.setViewVisibility(R.id.widget_art_strip, if (stripShown) View.VISIBLE else View.GONE)
        if (stripShown) {
            // The fuse is lit only once the alarm is inside its hours; before that it is a whole cord.
            val burnt = if (active) WidgetArt.progress(minutes, style.hours) else 0f
            pictures += R.id.widget_art_strip to WidgetArt.fuse(px(contentWidth), px(ART_STRIP_DP), density,
                accent, burnt, spark = burnt > 0f)
        }

        // Ink over the time's box: the upper mask, the one under it, and a colour for each.
        val inkScale = if (picture) density * ART_INK_SCALE else density
        val ink = ink((contentWidth * inkScale).roundToInt(), (heroDp * inkScale).roundToInt(), inkScale)
        for (id in intArrayOf(R.id.widget_art_ink, R.id.widget_art_ink_under)) {
            views.setViewVisibility(id, if (ink != null) View.VISIBLE else View.GONE)
        }
        if (ink != null) {
            val (upper, under, underAlpha) = when (design) {
                UpNextDesign.POSTER -> Triple(opaque(style.second), accent, 255)
                UpNextDesign.NEON -> Triple(WidgetArt.shade(accent, 0.82f), accent, 255)
                UpNextDesign.SPLIT_FLAP -> Triple(opaque(style.second), opaque(style.third), 240)
                // The part over the colour, then the part past it in the colour.
                UpNextDesign.BLOCK -> Triple(onAccent, widgetAccentOnGlass(accent.toLong() and 0xFFFFFFFFL), 255)
                // The part under the liquid, then the part above it on the clear glass.
                UpNextDesign.CAPSULE -> Triple(onAccent, 0xFFFFFFFF.toInt(), 255)
                // A finish's own colours under and above the liquid.
                UpNextDesign.CAPSULE_NOIR, UpNextDesign.CAPSULE_CHAMPAGNE, UpNextDesign.CAPSULE_FROST ->
                    finish!!.digits(CapsuleRamp(accent)).let { Triple(it.under, it.above, it.aboveAlpha) }
                // A picture in its own colours: no tint.
                UpNextDesign.CHROME, UpNextDesign.RIM_LIGHT -> Triple(0, 0, 255)
                else -> Triple(accent, 0xFFFFFFFF.toInt(), 190)
            }
            inkPictures += R.id.widget_art_ink to ink.first
            views.setInt(R.id.widget_art_ink, "setColorFilter", upper)
            val upperAlpha = finish?.digits(CapsuleRamp(accent))?.underAlpha ?: 255
            views.setInt(R.id.widget_art_ink, "setImageAlpha",
                (if (row.status == WidgetCardStatus.SKIPPED) 150 else 255) * upperAlpha / 255)
            inkPictures += R.id.widget_art_ink_under to ink.second
            views.setInt(R.id.widget_art_ink_under, "setColorFilter", under)
            views.setInt(R.id.widget_art_ink_under, "setImageAlpha", underAlpha)
        }

        // Colour behind the buttons hides the pale ghost chips, so those designs get dark ones and
        // full-white text.
        val onColour = design == UpNextDesign.AURORA || design == UpNextDesign.TIDE || block || bokeh
        // A colour design may have used this page last: give the quick delay its own width back.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setViewLayoutWidth(R.id.widget_btn_add_30_chip, android.view.ViewGroup.LayoutParams.WRAP_CONTENT.toFloat(),
                TypedValue.COMPLEX_UNIT_PX)
        }
        // ...and the ↩ chip its layout's own ghost background, as it always had on these designs; a
        // finish's buttons, the ↩ chip too, are in its own material: smoked, gold-ringed or frosted.
        val finishChip = when (finish) {
            CapsuleFinish.NOIR -> R.drawable.bg_widget_action_smoked
            CapsuleFinish.CHAMPAGNE -> R.drawable.bg_widget_action_gold
            CapsuleFinish.FROST -> R.drawable.bg_widget_action_frost
            null -> null
        }
        views.setInt(R.id.widget_btn_first_chip, "setBackgroundResource", finishChip ?: R.drawable.bg_widget_action_ghost)
        for (id in intArrayOf(R.id.widget_btn_skip_chip, R.id.widget_btn_add_30_chip, R.id.widget_btn_adjust_chip)) {
            // Bokeh's buttons sit on its dark glass, where the dark chip would vanish.
            views.setInt(id, "setBackgroundResource", when {
                finishChip != null -> finishChip
                atmosphere -> R.drawable.bg_widget_action_glass
                onColour && !bokeh -> R.drawable.bg_widget_action_scrim
                else -> R.drawable.bg_widget_action_ghost
            })
        }
        // Undo's chip takes the design's colour, not a skipped card's grey; on a coloured backdrop
        // only white stands out.
        WidgetUndoCue.tint(views, if (onColour) 0xFFFFFFFF.toInt() else undoCueFill(
            artSourceAccent(WidgetAlarmIcons(context).load(row.alarmId, row.label).tintArgb, style, minutes)),
            config.undoStyle)
        views.setTextColor(R.id.widget_art_then, when {
            block -> onAccent
            onColour -> 0xFFFFFFFF.toInt()
            finish != null -> finish.words.then
            else -> 0xD9FFFFFF.toInt()
        })
        if (onColour || atmosphere) {
            views.setInt(R.id.widget_btn_skip_icon, "setColorFilter", 0xFFFFFFFF.toInt())
            views.setTextColor(R.id.widget_btn_add_30_text, 0xFFFFFFFF.toInt())
            views.setInt(R.id.widget_btn_adjust_icon, "setColorFilter", 0xFFFFFFFF.toInt())
        }
        if (finish != null) {
            views.setInt(R.id.widget_btn_skip_icon, "setColorFilter", finish.glyph)
            views.setTextColor(R.id.widget_btn_add_30_text, finish.glyph)
            views.setInt(R.id.widget_btn_adjust_icon, "setColorFilter", finish.glyph)
            views.setInt(R.id.widget_btn_first_icon, "setColorFilter", finish.glyph)
        }

        // Ticket's stub holds the buttons, past the perforation.
        views.setViewVisibility(R.id.widget_art_stub, if (stub) View.VISIBLE else View.GONE)
        val perforated = ticket && style.flag
        views.setViewVisibility(R.id.widget_art_perforation, if (perforated) View.VISIBLE else View.GONE)
        if (perforated) {
            views.setImageViewBitmap(R.id.widget_art_perforation, perforation
                ?: WidgetArt.perforation(px(viewportHeightDp), density).also { perforation = it })
        }
        placeArtPictures(views, inkPictures, pictures,
            if (finish != null) finishInkBytes + finishGlassUnit * finishGlassUnit * finishGlassPerDensity * 1.02f else null)
        return views
    }

    /**
     * Sets an art page's pictures, smaller when the page would pass its share of the update (see
     * [WidgetBitmapBudget]); a page within its share is sent exactly as drawn. The time's [ink] is
     * paid for first and kept sharp unless it alone takes most of the share (Chrome and Rim light's
     * full-colour times on a dense screen); the backdrops, scenes and strips ([pictures])
     * get what it leaves, and at least a fifth. Every one is stretched to its view, so drawing it
     * smaller only softens it. A page that sized its own pictures passes its [pageBytes].
     */
    private fun placeArtPictures(views: RemoteViews, ink: List<Pair<Int, android.graphics.Bitmap>>,
        pictures: List<Pair<Int, android.graphics.Bitmap>>, pageBytes: Float? = null) {
        fun bytes(list: List<Pair<Int, android.graphics.Bitmap>>) =
            list.distinctBy { System.identityHashCode(it.second) }.sumOf { it.second.allocationByteCount.toLong() }
        val share = pageBytes ?: WidgetBitmapBudget.pageBytes(context, appWidgetId, pages.count)
        val inkBytes = bytes(ink)
        val pictureBytes = bytes(pictures)
        val over = inkBytes + pictureBytes > share
        val inkFit = if (over && inkBytes > share * 0.8f) kotlin.math.sqrt(share * 0.8f / inkBytes) else 1f
        val inkKept = inkBytes * inkFit * inkFit
        val pictureFit = if (over && pictureBytes > 0L) {
            kotlin.math.sqrt(maxOf(share - inkKept, share * 0.2f) / pictureBytes).coerceAtMost(1f)
        } else 1f
        for ((list, fit) in listOf(ink to inkFit, pictures to pictureFit)) for ((id, bitmap) in list) {
            val shown = if (fit >= 1f) bitmap else android.graphics.Bitmap.createScaledBitmap(bitmap,
                (bitmap.width * fit).roundToInt().coerceAtLeast(1), (bitmap.height * fit).roundToInt().coerceAtLeast(1), true)
            views.setImageViewBitmap(id, shown)
        }
    }

    /** The colour designs' typefaces, one per text view of the colour layer, as the drafts set them. */
    private val colourFaces: Map<Int, android.graphics.Typeface?> by lazy {
        fun face(font: Int, weight: Int) = runCatching {
            val family = androidx.core.content.res.ResourcesCompat.getFont(context, font)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) android.graphics.Typeface.create(family, weight, false) else family
        }.getOrNull()
        val tall = face(R.font.big_shoulders, 900)
        val round = face(R.font.bricolage, 800)
        val roundText = face(R.font.bricolage_text, 800)
        val wide = face(R.font.unbounded, 800)
        val body700 = face(R.font.manrope, 700)
        val body800 = face(R.font.manrope, 800)
        mapOf(
            R.id.widget_colour_time_tall to tall, R.id.widget_colour_time_round to round,
            R.id.widget_colour_time_wide to wide, R.id.widget_colour_ampm to body800,
            R.id.widget_colour_label to body700, R.id.widget_colour_countdown to body800,
            R.id.widget_colour_note_1 to body800, R.id.widget_colour_note_2 to body800,
            R.id.widget_colour_note_3 to body800, R.id.widget_colour_note_4 to body800,
            R.id.widget_colour_tile_1_time to roundText, R.id.widget_colour_tile_2_time to roundText,
            R.id.widget_colour_tile_3_time to roundText, R.id.widget_colour_tile_1_name to body700,
            R.id.widget_colour_tile_2_name to body700, R.id.widget_colour_tile_3_name to body700,
            R.id.widget_colour_chip_label to body800,
        )
    }

    /** The glow drafts' faces by name. */
    private val colourFaceByName: Map<WidgetColourDesigns.Face, android.graphics.Typeface?> by lazy {
        fun face(font: Int, weight: Int) = runCatching {
            val family = androidx.core.content.res.ResourcesCompat.getFont(context, font)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) android.graphics.Typeface.create(family, weight, false) else family
        }.getOrNull()
        mapOf(
            WidgetColourDesigns.Face.TALL_900 to face(R.font.big_shoulders, 900),
            WidgetColourDesigns.Face.TIME to face(R.font.big_shoulders, 900),
            // The static Medium and Bold cuts (the variable family above only defines 800 and 900).
            WidgetColourDesigns.Face.TALL_500 to runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, R.font.time_big_shoulders_medium) }.getOrNull(),
            WidgetColourDesigns.Face.TALL_700 to runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, R.font.time_big_shoulders_bold) }.getOrNull(),
            WidgetColourDesigns.Face.ROUND_800 to face(R.font.bricolage, 800),
            WidgetColourDesigns.Face.ROUND_TEXT_800 to face(R.font.bricolage_text, 800),
            WidgetColourDesigns.Face.WIDE_800 to face(R.font.unbounded, 800),
            WidgetColourDesigns.Face.BODY_600 to face(R.font.manrope, 600),
            WidgetColourDesigns.Face.BODY_700 to face(R.font.manrope, 700),
            WidgetColourDesigns.Face.BODY_800 to face(R.font.manrope, 800),
        )
    }

    /** The widget's Time font, loaded and measured once per font. */
    private val timeFaces = HashMap<WidgetTimeFont, TimeFace?>()
    private fun timeFaceFor(font: WidgetTimeFont): TimeFace? = timeFaces.getOrPut(font) {
        TimeFace.of(context, font, colourFaceByName[WidgetColourDesigns.Face.TALL_900])
    }

    /** The word views that become tap targets: the time opens the alarm, a tile brings its alarm up. */
    private val colourTapViews = intArrayOf(R.id.widget_colour_label, R.id.widget_colour_time_tall, R.id.widget_colour_time_round,
        R.id.widget_colour_time_wide, R.id.widget_colour_tile_1_time, R.id.widget_colour_tile_2_time,
        R.id.widget_colour_tile_3_time)

    /**
     * A colour design drawn from its draft (see [WidgetColourDesigns]): the card's views still hold
     * the buttons, Undo and the taps, but its own words are hidden; the draft's shapes are the
     * backdrop and every word the draft shows is set in the colour layer at the draft's position.
     * While the delay grid is open the page falls back to the art layout, which has room for it.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun renderColourPage(position: Int): RemoteViews {
        val row = items[position]
        val design = config.upNextDesign
        val style = config.artStyle()
        val active = row.status == WidgetCardStatus.ACTIVE
        if (active && config.showQuickToggle && shouldShowInlineAdjustPicker(freeformHost = freeformHost && inlinePickerRoom,
                appWidgetId = appWidgetId, alarmId = row.alarmId, scheduledAtEpochMilli = row.scheduledAt,
                scrolling = false, multipleRows = multipleRows && inlinePickerRoom)) {
            return renderArtPage(position)
        }
        // Waterfall keeps its buttons in a rail down the right edge: Ticket's stub, from the top.
        val rail = design == UpNextDesign.WATERFALL
        // Brim's page has a layer under the art page for the drawing the launcher plays.
        val brim = design == UpNextDesign.BRIM
        if (brim && WidgetColourDesigns.brimDir == null) WidgetColourDesigns.brimDir = java.io.File(context.cacheDir, "brim_drawings")
        // Brim's page is the card as the launcher shows it, not as it reports it; the settings screen's preview
        // shows the whole reported card.
        val pageHeightDp = if (brim && configOverride == null) viewportHeightDp - WidgetColourDesigns.BRIM_HOST_SPARE_DP
            else viewportHeightDp
        val views = renderCard(position, heightDp = pageHeightDp,
            layoutOverride = if (brim) R.layout.widget_upnext_art_live else R.layout.widget_upnext_art,
            actionsOverride = if (rail) R.layout.widget_upnext_actions_rail else R.layout.widget_upnext_actions,
            actionSlotOverride = if (rail) R.id.widget_art_stub else R.id.widget_action_slot)
        val density = context.resources.displayMetrics.density
        val is24Hour = DateFormat.is24HourFormat(context)
        val now = Instant.now()
        fun minutesTo(index: Int) = Duration.between(now, Instant.ofEpochMilli(items[index].effectiveAt)).toMinutes()
        val minutes = minutesTo(position)
        // A dark colour is lifted to full brightness so it glows, as the drafts showed alarm colours. Not a colour
        // Rohit picked himself for Brim: his dark green (#454B1B) came out lime (2026-11-29). There the liquid is
        // the colour as picked, and only the countdown is lightened to stay readable.
        val source = artAccent(row, style, minutes)
        val picked = brim && style.source == ArtColorSource.CUSTOM && source == (style.color.toInt() or (0xFF shl 24))
        val accent = if (picked) source else WidgetColourDesigns.lifted(source)
        val later = (position + 1 until items.size).take(3).map { index ->
            WidgetColourDesigns.Later(clockText(items[index], is24Hour), items[index].label.ifBlank { "Alarm" },
                WidgetColourDesigns.lifted(artSourceAccent(artAlarmColor(index), style, minutesTo(index))), index)
        }
        val quickLaterMinutes = quickDelays[row.alarmId] ?: adjustments.quickLaterMinutes
        // A later page has the chip back to the first alarm at the right, which moves the others left.
        val laterPage = position / pages.rowsPerPage != 0
        val timeFace = timeFaceFor(config.timeFont)
        val page = WidgetColourDesigns.Page(cardWidthDp, pageHeightDp, row.label.ifBlank { "Alarm" },
            clockText(row, is24Hour), if (is24Hour) null else meridiem(row), minutes, active, accent, later, style.strength,
            widgetAdjustmentLabel(quickLaterMinutes), if (laterPage) ART_ACTION_CHIP_DP + 4f else 0f,
            config.cornerRadiusDp,
            when (row.status) {
                WidgetCardStatus.ACTIVE -> WidgetArt.progress(minutes, style.hours)
                WidgetCardStatus.RINGING -> 1f
                else -> 0f
            },
            quickShown = active && config.showQuickToggle,
            adjustShown = active && config.showQuickToggle || row.status == WidgetCardStatus.SKIPPED ||
                WidgetMoveUndo.pendingFor(appWidgetId, row.alarmId, row.scheduledAt, row.effectiveAt) != null,
            measure = { face, size, text, spacing ->
                // Designs that fit the time to their room measure it in the Time font, as it will be drawn.
                val tf = timeFace.takeIf { face == WidgetColourDesigns.Face.TIME }
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    typeface = tf?.typeface ?: colourFaceByName[face]; textSize = size * (tf?.scale ?: 1f) * density
                    letterSpacing = spacing
                }.measureText(text) / density
            },
            repeat = widgetRepeatBadge(row.nextScheduledAt, now.toEpochMilli()),
            seeThrough = if (design.artSpec?.seeThrough == true) style.seeThrough.coerceIn(0f, 1f) else 0f,
            place = { text ->
                // Exactly as the words will be drawn below (face, Time font, ellipsis), in dp.
                colourWords(listOf(text), density, false, true, true, timeFace).firstOrNull()?.let { word ->
                    WidgetColourDesigns.Placed(android.graphics.Paint(word.paint).apply { textSize /= density },
                        word.shown, word.leftPx / density, word.baselinePx / density)
                }
            },
            // Brim's glass on the first alarm's page is a drawing the launcher shows (Android 17 and later, see
            // [WidgetBrim.PLAYER_SDK]), at the screen's own sharpness, as its draft is; never in the settings
            // screen's preview, which is one drawn picture. It moves only on an active card with no Undo showing:
            // a skipped, done, ringing or just-moved card changes with a tap, and a still is drawn at once where a
            // loop takes longer.
            liveUnit = if (brim && position == 0 && configOverride == null &&
                Build.VERSION.SDK_INT >= WidgetBrim.PLAYER_SDK) density else 0f,
            liveMoves = active &&
                WidgetMoveUndo.pendingFor(appWidgetId, row.alarmId, row.scheduledAt, row.effectiveAt) == null,
            ink = if (picked) widgetAccentOnGlass(style.color) else null,
        )
        // Every page's pictures travel to the launcher in one update, which Android caps (about 1.5
        // screens of ARGB; going over crashes the app). So each page gets a share of a budget kept
        // well under the cap. The words come first and always at the screen's full density, as
        // one-byte masks; the shapes get what is left of the share, at full density (the glow
        // drafts' fine dots and bevels) when it fits and less with many alarms. Words drawn into a
        // low-density picture were visibly soft on the Pixel with 20 alarms (2026-10-17).
        val pending = WidgetActionFeedback.state.current(appWidgetId, row.alarmId, row.scheduledAt,
            android.os.SystemClock.elapsedRealtime()) != null
        val quickAllowed = widgetAdjustmentAllowed(row.effectiveAt, quickLaterMinutes, System.currentTimeMillis(),
            row.nextScheduledAt)
        val perPage = WidgetBitmapBudget.pageBytes(context, appWidgetId, pages.count)
        // The words do not depend on the picture's density, so a tiny draw lists them.
        val words = colourWords(WidgetColourDesigns.draw(design, page, COLOUR_WORDS_UNIT).texts, density,
            pending, active && config.showQuickToggle, quickAllowed, timeFace)
        val masks = colourInk(words, (cardWidthDp * density).roundToInt(), (pageHeightDp * density).roundToInt(),
            maxBytes = perPage * COLOUR_INK_SHARE)
        val inkBytes = masks.sumOf { it.bitmap.allocationByteCount.toLong() }
        val fullPage = cardWidthDp * pageHeightDp * density * density * 4f
        val fit = kotlin.math.sqrt((perPage - inkBytes) / fullPage).coerceAtMost(1f)
        val scale = minOf(fit, COLOUR_SCALE)
        val drawn = WidgetColourDesigns.draw(design, page, density * scale)

        views.setViewVisibility(R.id.widget_art_backdrop, View.VISIBLE)
        views.setImageViewBitmap(R.id.widget_art_backdrop, drawn.shapes)
        views.setInt(R.id.widget_art_backdrop, "setColorFilter", 0)
        views.setInt(R.id.widget_art_backdrop, "setImageAlpha", 255)
        if (brim) {
            // The drawing goes under the page, as tall as the page; a page without one clears the last.
            views.setViewLayoutHeight(R.id.widget_art_live, pageHeightDp, TypedValue.COMPLEX_UNIT_DIP)
            views.removeAllViews(R.id.widget_art_live)
            val drawing = drawn.live
            if (drawing != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
                Build.VERSION.SDK_INT >= WidgetBrim.PLAYER_SDK) {
                views.addView(R.id.widget_art_live, RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(drawing)).build()))
            }
        }
        // The card's own words give way to the draft's; its buttons stay where the draft has them.
        for (id in intArrayOf(R.id.widget_art_header, R.id.widget_art_hero, R.id.widget_caption_row,
                R.id.widget_art_strip, R.id.widget_art_scene, R.id.widget_art_rows, R.id.widget_art_perforation)) {
            views.setViewVisibility(id, View.GONE)
        }
        views.setViewVisibility(R.id.widget_art_stub, if (rail) View.VISIBLE else View.GONE)
        for (slot in ART_SPOTS) views.setViewVisibility(slot[1], View.GONE)
        views.setViewVisibility(R.id.widget_art_bottom, View.VISIBLE)
        views.setTextViewText(R.id.widget_art_then, "")
        fun px(dp: Float) = (dp * density).roundToInt()
        views.setViewPadding(R.id.widget_card_body, px(ART_SIDE_DP), px(ART_TOP_DP), px(drawn.chipsRightDp),
            px((drawn.chipsFromBottomDp - ART_ACTION_ROW_DP / 2f).coerceAtLeast(0f)))
        // The chips as the drafts draw them. While Undo, a tick or a spinner shows, the card's own
        // icons stay; otherwise ✓ and ⋯ are drawn to the draft's measurements, in white.
        for (id in intArrayOf(R.id.widget_btn_skip_chip, R.id.widget_btn_add_30_chip, R.id.widget_btn_adjust_chip,
                R.id.widget_btn_first_chip)) {
            views.setInt(id, "setBackgroundResource", when {
                design == UpNextDesign.STORM -> R.drawable.bg_widget_action_storm   // on the lit cloud: smoked glass
                design == UpNextDesign.FOGGED_GLASS -> R.drawable.bg_widget_action_wiped   // wiped clear in the fog
                design in WidgetColourDesigns.alive -> R.drawable.bg_widget_action_alive
                drawn.darkChips -> R.drawable.bg_widget_action_draft_dark
                else -> R.drawable.bg_widget_action_draft
            })
        }
        views.setViewLayoutWidth(R.id.widget_btn_add_30_chip, drawn.quickChipDp, TypedValue.COMPLEX_UNIT_DIP)
        views.setInt(R.id.widget_btn_first_icon, "setColorFilter", android.graphics.Color.WHITE)
        views.setTextColor(R.id.widget_btn_add_30_text, 0)
        val undoOffered = row.status == WidgetCardStatus.SKIPPED ||
            WidgetMoveUndo.pendingFor(appWidgetId, row.alarmId, row.scheduledAt, row.effectiveAt) != null
        if (!undoOffered && !pending) {
            views.setImageViewBitmap(R.id.widget_btn_skip_icon, draftIcon(14f, density, "check") { u ->
                drawPath(android.graphics.Path().apply {
                    moveTo(2f * u, 7f * u); lineTo(5.5f * u, 10.5f * u); lineTo(12f * u, 3.5f * u)
                }, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = android.graphics.Paint.Style.STROKE; strokeWidth = 2.2f * u; this.color = android.graphics.Color.WHITE
                    strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
                })
            })
            views.setImageViewBitmap(R.id.widget_btn_adjust_icon, draftIcon(16f, density, "more") { u ->
                val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
                for (x in floatArrayOf(3f, 8f, 13f)) drawCircle(x * u, 8f * u, 1.6f * u, dot)
            })
            for (id in intArrayOf(R.id.widget_btn_skip_icon, R.id.widget_btn_adjust_icon)) {
                views.setInt(id, "setColorFilter", 0)
                views.setInt(id, "setImageAlpha", 255)
            }
        }
        WidgetUndoCue.tint(views, undoCueFill(artSourceAccent(WidgetAlarmIcons(context).load(row.alarmId, row.label).tintArgb,
            style, minutes)), config.undoStyle)

        // The words travel as a few masks (see [colourInk]), not one picture per word:
        // each small picture travels inside the widget update, and with many alarms one per word grew
        // the update past what Android delivers (refused updates left the widget stale and its
        // buttons pointing at old actions). The word views stay only as tap targets, empty.
        views.setViewVisibility(R.id.widget_colour_layer, View.VISIBLE)
        // Only these word views ever show (as tap targets); each hide is one more instruction in an
        // update that holds 20 pages, so the others are left as the layout has them, gone.
        for (id in colourTapViews) views.setViewVisibility(id, View.GONE)
        colourInkViews.forEachIndexed { index, id ->
            val mask = masks.getOrNull(index)
            if (mask == null) {
                views.setViewVisibility(id, View.GONE)
                return@forEachIndexed
            }
            views.setViewVisibility(id, View.VISIBLE)
            // The view wraps the mask, which carries the screen's density: shown pixel for pixel.
            views.setImageViewBitmap(id, mask.bitmap)
            views.setViewLayoutMargin(id, RemoteViews.MARGIN_LEFT, mask.left.toFloat(), TypedValue.COMPLEX_UNIT_PX)
            views.setViewLayoutMargin(id, RemoteViews.MARGIN_TOP, mask.top.toFloat(), TypedValue.COMPLEX_UNIT_PX)
            views.setInt(id, "setColorFilter", mask.rgb or 0xFF000000.toInt())
        }
        val inked = masks.flatMapTo(HashSet()) { it.words }
        val openAlarm = Intent().apply {
            action = WidgetActionReceiver.ACTION_OPEN_APP
            putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
            putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
            putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
        }
        // Where the time flips with the rest of the card, the name opens the alarm: one target over all its
        // lines, grown to a thumb's size (the name is small type), never past the card.
        val nameOpens = config.timeTap == WidgetTimeTap.NEXT_ALARM
        if (nameOpens) {
            // The buttons' row, with 2 dp to spare: the name's target lies over the buttons, so it stops short of them.
            val chipsMiddle = (pageHeightDp - drawn.chipsFromBottomDp) * density
            val chipsHalf = (ART_ACTION_ROW_DP / 2f + 2f) * density
            colourNameBox(words, density, cardWidthDp * density, pageHeightDp * density,
                chipsMiddle - chipsHalf, chipsMiddle + chipsHalf)?.let { box ->
                val id = R.id.widget_colour_label
                views.setViewVisibility(id, View.VISIBLE)
                views.setImageViewResource(id, android.R.color.transparent)
                views.setViewLayoutWidth(id, box.width(), TypedValue.COMPLEX_UNIT_PX)
                views.setViewLayoutHeight(id, box.height(), TypedValue.COMPLEX_UNIT_PX)
                views.setViewLayoutMargin(id, RemoteViews.MARGIN_LEFT, box.left, TypedValue.COMPLEX_UNIT_PX)
                views.setViewLayoutMargin(id, RemoteViews.MARGIN_TOP, box.top, TypedValue.COMPLEX_UNIT_PX)
                views.setContentDescription(id, "Open ${row.label.ifBlank { "Alarm" }}")
                views.setOnClickFillInIntent(id, openAlarm)
            }
        }
        // The picture's pixels per screen pixel.
        val k = drawn.shapes.width / (cardWidthDp * density)
        val pageCanvas = android.graphics.Canvas(drawn.shapes)
        for (word in words) {
            val text = word.text
            // Into the picture, at its scale: the CSS text-shadows (the first listed on top), and the
            // word itself only if it found no mask.
            val paint = android.graphics.Paint(word.paint).apply { textSize = text.sizeDp * density * k }
            for (shadow in text.shadows.reversed()) {
                val sPaint = android.graphics.Paint(paint).apply {
                    color = shadow.color
                    if (shadow.blur > 0f) maskFilter = android.graphics.BlurMaskFilter(
                        ((shadow.blur / 2f * density * k - 0.5f) / 0.57735f).coerceAtLeast(0.1f),
                        android.graphics.BlurMaskFilter.Blur.NORMAL)
                }
                pageCanvas.drawText(word.shown, (word.leftPx + shadow.dx * density) * k,
                    (word.baselinePx + shadow.dy * density) * k, sPaint)
            }
            if (word !in inked) {
                paint.color = word.color
                pageCanvas.drawText(word.shown, word.leftPx * k, word.baselinePx * k, paint)
            }
            // A tap target the size of the word, for the time (opens the alarm, where the widget is set so) and
            // the tiles (bring theirs up). A time that flips needs no target: the card under it flips.
            if ((word.isTime && !nameOpens) || text.flipTo != null) {
                val metrics = word.paint.fontMetrics
                val box = text.hit?.let { android.graphics.RectF(it.left * density, it.top * density, it.right * density, it.bottom * density) }
                    ?: android.graphics.RectF(word.leftPx - 2f, word.baselinePx + metrics.ascent - 2f,
                        word.leftPx + word.widthPx + 2f, word.baselinePx + metrics.descent + 2f)
                views.setViewVisibility(text.view, View.VISIBLE)
                views.setImageViewResource(text.view, android.R.color.transparent)
                views.setViewLayoutWidth(text.view, box.width(), TypedValue.COMPLEX_UNIT_PX)
                views.setViewLayoutHeight(text.view, box.height(), TypedValue.COMPLEX_UNIT_PX)
                views.setViewLayoutMargin(text.view, RemoteViews.MARGIN_LEFT, box.left, TypedValue.COMPLEX_UNIT_PX)
                views.setViewLayoutMargin(text.view, RemoteViews.MARGIN_TOP, box.top, TypedValue.COMPLEX_UNIT_PX)
                views.setContentDescription(text.view, text.text)
                views.setOnClickFillInIntent(text.view, text.flipTo?.let { flipIntent(it) } ?: openAlarm)
            }
        }
        // The alive designs' moving parts: each is placed, sized and tinted where the design put it; the
        // layers stay off for every other design (a page may be inflated again for another design).
        val alive = design in WidgetColourDesigns.alive
        views.setViewVisibility(R.id.widget_motion_under, if (alive) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_motion_over, if (alive) View.VISIBLE else View.GONE)
        if (alive) {
            val placed = drawn.motion.map { it.view }.toSet()
            // Each design's parts are a group under a switcher: one instruction picks the group, and only the
            // group in use sets its parts (a page can be redrawn into a view that showed another page).
            // Hiding every design's parts one by one cost 29 instructions a page on all 20 pages, and pushed
            // Fogged glass's update past what Android delivers (the widget froze after a tick, 2026-11-01).
            fun pick(switcher: Int, groups: List<IntArray>) {
                val index = groups.indexOfFirst { group -> group.any { it in placed } }.coerceAtLeast(0)
                views.setInt(switcher, "setDisplayedChild", index)
                for (id in groups[index]) if (id !in motionAlwaysShown) views.setViewVisibility(id, if (id in placed) View.VISIBLE else View.GONE)
            }
            pick(R.id.widget_motion_under_pick, motionUnderGroups)
            pick(R.id.widget_motion_over_pick, motionOverGroups)
            val water = motionWaterGroup.any { it in placed }
            views.setViewVisibility(R.id.widget_motion_g_water, if (water) View.VISIBLE else View.GONE)
            if (water) for (id in motionWaterGroup) if (id !in motionAlwaysShown) views.setViewVisibility(id, if (id in placed) View.VISIBLE else View.GONE)
            for (part in drawn.motion) {
                // Fogged glass's fog layers fill the card in the layout itself.
                if (part.view !in motionFullCard) {
                    views.setViewLayoutMargin(part.view, RemoteViews.MARGIN_LEFT, part.left, TypedValue.COMPLEX_UNIT_DIP)
                    views.setViewLayoutMargin(part.view, RemoteViews.MARGIN_TOP, part.top, TypedValue.COMPLEX_UNIT_DIP)
                    views.setViewLayoutWidth(part.view, part.width, TypedValue.COMPLEX_UNIT_DIP)
                    views.setViewLayoutHeight(part.view, part.height, TypedValue.COMPLEX_UNIT_DIP)
                }
                part.tint?.let {
                    views.setColorStateList(part.tintView ?: part.view, "setIndeterminateTintList",
                        android.content.res.ColorStateList.valueOf(it))
                }
                // Only the parts a design ever dims carry an alpha; the rest keep the layout's 1 (each instruction
                // repeats on all 20 pages of the update, which Android caps).
                if (part.alpha != 1f || part.view in dimmedMotionViews) views.setFloat(part.view, "setAlpha", part.alpha)
            }
        }
        return views
    }

    /**
     * A [sizeDp] square icon drawn in dp units ([u] pixels each). Pages share one bitmap per icon,
     * so a widget update carries it once rather than once a page.
     */
    private fun draftIcon(sizeDp: Float, density: Float, key: String = "", draw: android.graphics.Canvas.(Float) -> Unit): android.graphics.Bitmap =
        draftIcons.getOrPut("$key/$sizeDp/$density") {
            val px = (sizeDp * density).roundToInt().coerceAtLeast(1)
            android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888).also {
                android.graphics.Canvas(it).draw(px / sizeDp)
            }
        }

    private val draftIcons = HashMap<String, android.graphics.Bitmap>()

    /**
     * The tap target of a colour design's name, in pixels: every line of it, with [NAME_TAP_PAD_DP] around and
     * at least [NAME_TAP_MIN_DP] each way, kept inside the card. Null when the design shows no name.
     */
    private fun colourNameBox(words: List<ColourWord>, density: Float, cardWidthPx: Float, cardHeightPx: Float,
        chipsTopPx: Float, chipsBottomPx: Float): android.graphics.RectF? {
        val lines = words.filter { it.text.view == R.id.widget_colour_label && it.shown.isNotBlank() }
        if (lines.isEmpty()) return null
        val box = android.graphics.RectF()
        for (word in lines) {
            val metrics = word.paint.fontMetrics
            box.union(android.graphics.RectF(word.leftPx, word.baselinePx + metrics.ascent,
                word.leftPx + word.widthPx, word.baselinePx + metrics.descent))
        }
        val middle = box.centerY()
        box.inset(-NAME_TAP_PAD_DP * density, -NAME_TAP_PAD_DP * density)
        val min = NAME_TAP_MIN_DP * density
        if (box.width() < min) box.inset(-(min - box.width()) / 2f, 0f)
        if (box.height() < min) box.inset(0f, -(min - box.height()) / 2f)
        // Pushed back inside the card rather than cut, so a name by an edge keeps its full size.
        box.offset(maxOf(0f, -box.left), maxOf(0f, -box.top))
        box.offset(minOf(0f, cardWidthPx - box.right), minOf(0f, cardHeightPx - box.bottom))
        box.intersect(0f, 0f, cardWidthPx, cardHeightPx)
        // Never over the buttons' row: the name's own letters are above it or below it, and so is its target.
        if (middle <= chipsTopPx) box.bottom = minOf(box.bottom, chipsTopPx)
        else if (middle >= chipsBottomPx) box.top = maxOf(box.top, chipsBottomPx)
        return box.takeIf { it.width() > 0f && it.height() > 0f }
    }

    /** A colour design's word placed on the page: [paint] is at the screen's full density, positions in pixels. */
    private class ColourWord(
        val text: WidgetColourDesigns.Text,
        val shown: String,
        val paint: android.graphics.Paint,
        val leftPx: Float,
        val baselinePx: Float,
        val widthPx: Float,
        /** The colour it shows in, after any dimming. */
        val color: Int,
        val isTime: Boolean,
    )

    /**
     * Places [texts] as the drafts set them: ellipsized to their widest, aligned, AM/PM three dp
     * after the time. The quick delay's label goes with its chip: none with a spinner or with no chip.
     */
    private fun colourWords(texts: List<WidgetColourDesigns.Text>, density: Float, pending: Boolean,
        quickShown: Boolean, quickAllowed: Boolean, timeFace: TimeFace? = null): List<ColourWord> {
        var timeEnd = 0f
        return texts.mapNotNull { text ->
            if (text.view == R.id.widget_colour_chip_label && (pending || !quickShown)) return@mapNotNull null
            val isTimeView = text.view == R.id.widget_colour_time_tall || text.view == R.id.widget_colour_time_round ||
                text.view == R.id.widget_colour_time_wide
            // The widget's Time font, when one is chosen: its digits as tall as the design's own. A design that
            // laid the time out in it (Face.TIME) gets it as measured; any other time keeps to its own room.
            val tf = timeFace.takeIf { isTimeView }
            val laidOut = text.face == WidgetColourDesigns.Face.TIME
            val own = text.face?.let { colourFaceByName[it] } ?: colourFaces[text.view]
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                typeface = tf?.typeface ?: own
                textSize = when {
                    tf == null -> text.sizeDp * density
                    laidOut -> text.sizeDp * tf.scale * density
                    else -> tf.sizeFor(text.text, text.sizeDp * density, own)
                }
                letterSpacing = text.letterSpacingEm
            }
            val shown = text.maxWidth?.let { max ->
                android.text.TextUtils.ellipsize(text.text, android.text.TextPaint(paint), max * density,
                    android.text.TextUtils.TruncateAt.END).toString()
            } ?: text.text
            val widthPx = paint.measureText(shown)
            var leftPx = when (text.align) {
                WidgetColourDesigns.Align.LEFT -> text.x * density
                WidgetColourDesigns.Align.CENTER -> text.x * density - widthPx / 2f
                WidgetColourDesigns.Align.RIGHT -> text.x * density - widthPx
            }
            // Android spaces letters half before and half after each; CSS puts it all after.
            leftPx -= paint.letterSpacing * paint.textSize / 2f
            // AM/PM follows the time three dp after it, as the concept drafts' timeWithAp places it.
            if (text.view == R.id.widget_colour_ampm && text.face == null) leftPx = timeEnd + 3f * density
            val isTime = text.view == R.id.widget_colour_time_tall || text.view == R.id.widget_colour_time_round ||
                text.view == R.id.widget_colour_time_wide
            if (isTime) timeEnd = leftPx + widthPx
            val dimmed = text.view == R.id.widget_colour_chip_label && !quickAllowed
            var color = if (dimmed) (text.color and 0xFFFFFF) or ((text.color ushr 24) * 89 / 255 shl 24) else text.color
            if (tf != null) color = (color and 0xFFFFFF) or (((color ushr 24) * tf.whiteAlpha).roundToInt() shl 24)
            // A font whose digits hang below the line (old-style 9) is lifted by as much.
            val lift = tf?.let { it.drop * paint.textSize } ?: 0f
            ColourWord(text, shown, paint, leftPx, text.baseline * density - lift, widthPx, color, isTime)
        }
    }

    /** Words of one colour as a one-byte mask at full density, placed at ([left], [top]) and tinted [rgb]. */
    private class ColourInk(val bitmap: android.graphics.Bitmap, val left: Int, val top: Int, val rgb: Int,
        val words: List<ColourWord>)

    /**
     * The words' masks, for at most [colourInkViews] masks and [maxBytes] in all; words left over are
     * drawn into the page's picture as before. Words of one colour share a mask when they sit close
     * enough that the mask wastes little (each word's own transparency is in the mask), so a page
     * sends a few masks, not one per word. Each mask is grown past [BLOB_INPLACE_BYTES]: Android
     * copies a smaller picture into the update itself and sends a larger one beside it, and many
     * small pictures inside the update are what made Android refuse it.
     */
    private fun colourInk(words: List<ColourWord>, widthPx: Int, heightPx: Int, maxBytes: Float): List<ColourInk> {
        /** [inked] is the area of its words' own boxes, so [box] minus it is the mask's empty space. */
        class Cluster(val rgb: Int, val box: android.graphics.Rect, val words: MutableList<ColourWord>, var inked: Long)
        fun area(r: android.graphics.Rect) = r.width().toLong() * r.height()
        val clusters = ArrayList<Cluster>()
        for (word in words) {
            // A word that is only a tap target (Brim's time, which is its picture) has no ink.
            if (word.color ushr 24 == 0) continue
            // The ink's own bounds, two pixels clear for antialiasing: a font's ascent is mostly empty.
            val glyphs = android.graphics.Rect().also { word.paint.getTextBounds(word.shown, 0, word.shown.length, it) }
            val box = android.graphics.Rect(
                kotlin.math.floor(word.leftPx + glyphs.left - 2f).toInt().coerceIn(0, widthPx - 1),
                kotlin.math.floor(word.baselinePx + glyphs.top - 2f).toInt().coerceIn(0, heightPx - 1),
                0, 0)
            box.right = kotlin.math.ceil(word.leftPx + glyphs.right + 2f).toInt().coerceIn(box.left + 1, widthPx)
            box.bottom = kotlin.math.ceil(word.baselinePx + glyphs.bottom + 2f).toInt().coerceIn(box.top + 1, heightPx)
            clusters += Cluster(word.color and 0xFFFFFF, box, mutableListOf(word), area(box))
        }
        // Merge the cheapest pair of one colour while the merged mask stays mostly words.
        while (true) {
            var best: Pair<Int, Int>? = null
            var bestWaste = Long.MAX_VALUE
            for (i in clusters.indices) for (j in i + 1 until clusters.size) {
                val a = clusters[i]
                val b = clusters[j]
                if (a.rgb != b.rgb) continue
                val union = android.graphics.Rect(a.box).apply { union(b.box) }
                val waste = area(union) - a.inked - b.inked
                if (waste <= COLOUR_INK_MERGE_BYTES && waste < bestWaste) { bestWaste = waste; best = i to j }
            }
            val (i, j) = best ?: break
            clusters[i].box.union(clusters[j].box)
            clusters[i].words += clusters[j].words
            clusters[i].inked += clusters[j].inked
            clusters.removeAt(j)
        }
        var bytes = 0L
        val masks = ArrayList<ColourInk>()
        // The biggest words first: they are the ones a soft picture shows most.
        for (cluster in clusters.sortedByDescending { area(it.box) }) {
            if (masks.size == colourInkViews.size) break
            val box = cluster.box
            // Grow a small mask past the inline limit: down, then up, then across the page.
            val minRows = BLOB_INPLACE_BYTES / box.width() + 1
            if (box.height() < minRows) box.bottom = minOf(heightPx, box.top + minRows)
            if (box.height() < minRows) box.top = maxOf(0, box.bottom - minRows)
            if (area(box) <= BLOB_INPLACE_BYTES) { box.left = 0; box.right = widthPx }
            if (bytes + area(box) > maxBytes) continue
            bytes += area(box)
            val bitmap = android.graphics.Bitmap.createBitmap(box.width(), box.height(), android.graphics.Bitmap.Config.ALPHA_8)
            bitmap.density = context.resources.displayMetrics.densityDpi
            val canvas = android.graphics.Canvas(bitmap)
            for (word in cluster.words) {
                val paint = android.graphics.Paint(word.paint).apply { color = word.color }
                canvas.drawText(word.shown, word.leftPx - box.left, word.baselinePx - box.top, paint)
            }
            masks += ColourInk(bitmap, box.left, box.top, cluster.rgb, cluster.words)
        }
        return masks
    }

    private val colourInkViews = intArrayOf(R.id.widget_colour_ink_1, R.id.widget_colour_ink_2,
        R.id.widget_colour_ink_3, R.id.widget_colour_ink_4, R.id.widget_colour_ink_5, R.id.widget_colour_ink_6)

    /** The moving parts some design draws see-through ([WidgetColourDesigns.Motion.alpha] under 1). */
    private val dimmedMotionViews = setOf(R.id.widget_motion_lamp, R.id.widget_motion_storm_rain,
        // Fogged glass's fog follows its Frost setting.
        R.id.widget_motion_fog_breath, R.id.widget_motion_fog_light) + WidgetColourDesigns.wispFrontViews.toSet()

    /**
     * The alive designs' moving parts by group, in the order of the switchers' children in widget_motion_layers and
     * widget_motion_layers_over (child 0 is empty). Clear water's and Fogged glass's drop is a group of its own.
     */
    private val motionUnderGroups = listOf(intArrayOf(),
        intArrayOf(R.id.widget_motion_comet, R.id.widget_motion_moon),
        intArrayOf(R.id.widget_motion_fall_clip),
        intArrayOf(R.id.widget_motion_storm_calm, R.id.widget_motion_storm_brisk, R.id.widget_motion_storm_urgent,
            R.id.widget_motion_storm_rain, R.id.widget_motion_storm_cores_calm, R.id.widget_motion_storm_cores_brisk,
            R.id.widget_motion_storm_cores_urgent),
        intArrayOf(R.id.widget_motion_wisp_calm, R.id.widget_motion_wisp_brisk, R.id.widget_motion_wisp_urgent),
        intArrayOf(R.id.widget_motion_fog_breath, R.id.widget_motion_fog_light))
    private val motionOverGroups = listOf(intArrayOf(),
        intArrayOf(R.id.widget_motion_lamp),
        intArrayOf(R.id.widget_motion_fog_beads_short, R.id.widget_motion_fog_beads_long, R.id.widget_motion_fog_runner_left,
            R.id.widget_motion_fog_runner_middle, R.id.widget_motion_fog_runner_right),
        intArrayOf(R.id.widget_motion_wisp_front_calm, R.id.widget_motion_wisp_front_brisk, R.id.widget_motion_wisp_front_urgent))
    /** Parts their design always shows: visible in the layout, so their group alone shows or hides them. */
    private val motionAlwaysShown = setOf(R.id.widget_motion_fog_breath, R.id.widget_motion_fog_light,
        R.id.widget_motion_water_shade, R.id.widget_motion_water_tint)

    /** Parts that fill the card in the layout, so nothing places them. */
    private val motionFullCard = setOf(R.id.widget_motion_fog_breath, R.id.widget_motion_fog_light)

    private val motionWaterGroup = intArrayOf(R.id.widget_motion_water_ripple, R.id.widget_motion_water_bead_short,
        R.id.widget_motion_water_bead_long, R.id.widget_motion_water_shade, R.id.widget_motion_water_tint)

    /**
     * Up Next's "Next 12 hours" design for the alarm at [position]: a strip of the next twelve
     * hours with every alarm as a tick, the alarm's full card under it, and the alarm after it.
     */
    private fun renderNext12Page(position: Int): RemoteViews {
        val page = RemoteViews(context.packageName, R.layout.widget_upnext_next12_page)
        val row = items[position]
        val now = System.currentTimeMillis()
        val density = context.resources.displayMetrics.density
        fun px(dp: Float) = (dp * density).roundToInt()
        val is24Hour = DateFormat.is24HourFormat(context)

        val thenShown = position + 1 < items.size &&
            viewportHeightDp - NEXT12_TOP_DP - NEXT12_THEN_DP >= NEXT12_MIN_CARD_DP
        val cardHeight = viewportHeightDp - NEXT12_TOP_DP - if (thenShown) NEXT12_THEN_DP else NEXT12_BOTTOM_DP
        val card = renderCard(position, heightDp = cardHeight)
        // A hairline parts the strip from the card, as between Up Next's rows.
        card.setViewVisibility(R.id.widget_card_divider, View.VISIBLE)
        page.removeAllViews(R.id.widget_next12_card_slot)
        page.addView(R.id.widget_next12_card_slot, card)

        val marks = items.mapIndexedNotNull { index, item ->
            item.effectiveAt.takeIf { it >= now && it <= now + WidgetNextHours.WINDOW_MILLIS }?.let {
                WidgetNextHours.Mark(index, it, WidgetAlarmIcons(context).load(item.alarmId, item.label).tintArgb)
            }
        }
        page.setTextViewText(R.id.widget_next12_count, if (marks.size == 1) "1 alarm" else "${marks.size} alarms")
        page.setOnClickFillInIntent(R.id.widget_next12_header, Intent().apply {
            action = WidgetActionReceiver.ACTION_OPEN_APP
        })

        val stripWidth = cardWidthDp - NEXT12_SIDE_DP * 2
        page.setImageViewBitmap(R.id.widget_next12_strip, WidgetNextHours.render(px(stripWidth), px(NEXT12_STRIP_DP),
            density, context.resources.displayMetrics.scaledDensity, now, marks, position, heroAccentArgb(row),
            ZoneId.systemDefault(), is24Hour))
        val targets = WidgetNextHours.zoneTargets(marks, position, now)
        NEXT12_ZONE_IDS.forEachIndexed { zone, id ->
            val target = targets[zone]
            if (target < 0) return@forEachIndexed
            val item = items[target]
            page.setOnClickFillInIntent(id, flipIntent(target))
            page.setContentDescription(id, "Show ${item.label.ifBlank { "Alarm" }} at ${shortTime(item, row, is24Hour)}")
        }

        page.setViewVisibility(R.id.widget_next12_then, if (thenShown) View.VISIBLE else View.GONE)
        if (thenShown) {
            val next = items[position + 1]
            val time = shortTime(next, row, is24Hour)
            val label = next.label.ifBlank { "Alarm" }
            val text = "then  $time  $label"
            val timeStart = text.indexOf(time)
            page.setTextViewText(R.id.widget_next12_then_text, android.text.SpannableString(text).apply {
                setSpan(android.text.style.ForegroundColorSpan(0xF2FFFFFF.toInt()), timeStart, timeStart + time.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.ForegroundColorSpan(0xD9FFFFFF.toInt()), timeStart + time.length, text.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            })
            val paddingPx = px(lastCardPaddingDp)
            page.setViewPadding(R.id.widget_next12_then, paddingPx, 0, paddingPx, 0)
            page.setOnClickFillInIntent(R.id.widget_next12_then, flipIntent(position + 1))
            page.setContentDescription(R.id.widget_next12_then, "Then $label at $time")
        }
        return page
    }

    /**
     * Up Next's Timeline design for the alarm at [position]: a rail from now, through the alarm's
     * icon, down past a dot for each alarm after it. The alarm is the card in another layout (so
     * Skip/Undo, the quick delay, the delay grid, colours and taps behave as on the card), and the
     * alarms after it are rows under a line saying how long after it the next one rings.
     */
    private fun renderTimelinePage(position: Int): RemoteViews {
        val page = RemoteViews(context.packageName, R.layout.widget_upnext_timeline_page)
        val row = items[position]
        val density = context.resources.displayMetrics.density
        val fontScale = (context.resources.displayMetrics.scaledDensity / density).coerceIn(0.85f, 2.2f)
        fun px(dp: Float) = (dp * density).roundToInt()
        val is24Hour = DateFormat.is24HourFormat(context)
        val active = row.status == WidgetCardStatus.ACTIVE
        val pickerOpen = active && config.showQuickToggle && shouldShowInlineAdjustPicker(
            freeformHost = freeformHost && inlinePickerRoom, appWidgetId = appWidgetId, alarmId = row.alarmId,
            scheduledAtEpochMilli = row.scheduledAt, scrolling = false, multipleRows = multipleRows && inlinePickerRoom)
        val remaining = Duration.between(Instant.now(), Instant.ofEpochMilli(row.effectiveAt))
        val countdown = formatCountdown(remaining).replaceFirstChar { it.lowercase() }

        // The clock is sized for the widest time in the list, so it, and the icon on the rail beside
        // it, stay put as you flip between alarms. The time left on its right only costs it width
        // when that is longer than usual. Height goes to the rows first (see [WidgetTimeline.plan]).
        val contentWidth = cardWidthDp - TIMELINE_RAIL_DP - TIMELINE_SIDE_DP
        val countdownDp = if (!config.showCountdown) 0f
            else maxOf(countdown.length, TIMELINE_COUNTDOWN_CHARS) * TIMELINE_COUNTDOWN_SP * TIMELINE_CHAR_EM * fontScale +
                TIMELINE_COUNTDOWN_GAP_DP
        val amPmDp = if (is24Hour) 0f else TIMELINE_AM_PM_SP * fontScale * AM_PM_EM + AM_PM_MARGIN_DP
        val widestClock = items.map { clockText(it, is24Hour) }.maxByOrNull(::clockEm) ?: clockText(row, is24Hour)
        val widthClockSp = ((contentWidth - countdownDp - amPmDp) / (fontScale * clockEm(widestClock)))
            .coerceIn(TIMELINE_MIN_CLOCK_SP, TIMELINE_MAX_CLOCK_SP)
        val cardBaseDp = TIMELINE_CARD_FIXED_DP + TIMELINE_LABEL_SP * TIMELINE_LABEL_LINE_EM * fontScale +
            if (pickerOpen) pickerThirdRowDp(row.alarmId, row.scheduledAt) else 0f
        val plan = WidgetTimeline.plan(
            spaceDp = viewportHeightDp - TIMELINE_TOP_DP - TIMELINE_BOTTOM_DP,
            cardBaseDp = cardBaseDp,
            clockDpPerSp = TIMELINE_CLOCK_LINE_EM * fontScale,
            clockRange = TIMELINE_MIN_CLOCK_SP..widthClockSp,
            comfortClockSp = TIMELINE_COMFORT_CLOCK_SP,
            gapDp = TIMELINE_GAP_DP, later = items.size - position - 1, pickerOpen = pickerOpen)
        val clockSp = plan.clockSp
        val clockLineDp = clockSp * TIMELINE_CLOCK_LINE_EM * fontScale

        // The last alarm in a list shorter than the widget's limit really is the last one scheduled,
        // so say so under it rather than leave the rail ending in empty glass.
        val lastScheduled = !pickerOpen && position == items.size - 1 && items.size < WidgetCardSessions.CARD_LIMIT
        val cardDp = if (lastScheduled) {
            minOf(plan.cardDp - TIMELINE_GAP_DP, TIMELINE_CARD_FIXED_DP +
                TIMELINE_LABEL_SP * TIMELINE_LABEL_LINE_EM * fontScale + clockLineDp)
        } else plan.cardDp

        // The card's base holds the Later/Earlier tabs in the chips' place; the grid's rows come on
        // top, and its last row gets what the clock and the first row leave, which on a short card is
        // less than a chip (measured 2026-12-03: 11.4dp at 213×165), so the values are sized to it.
        val pickerChipDp = if (pickerOpen) {
            (cardDp - cardBaseDp - clockLineDp - TIMELINE_PICKER_CHIP_DP - TIMELINE_PICKER_ROW_GAP_DP - 2f)
                .coerceIn(0f, TIMELINE_PICKER_CHIP_DP)
        } else null
        val views = renderCard(position, heightDp = cardDp, layoutOverride = R.layout.widget_upnext_timeline_card,
            pickerWidthDp = cardWidthDp - TIMELINE_RAIL_DP - TIMELINE_SIDE_DP, pickerChipDp = pickerChipDp)
        // The card's metrics padded and sized it as a card; the rail column and these sizes replace that.
        views.setViewPadding(R.id.widget_card_body, 0, 0, 0, 0)
        views.setTextViewTextSize(R.id.widget_alarm_time, TypedValue.COMPLEX_UNIT_SP, clockSp)
        views.setTextViewTextSize(R.id.widget_alarm_time_highlight, TypedValue.COMPLEX_UNIT_SP, clockSp)
        views.setTextViewTextSize(R.id.widget_alarm_am_pm, TypedValue.COMPLEX_UNIT_SP, TIMELINE_AM_PM_SP)
        views.setTextViewTextSize(R.id.widget_alarm_label, TypedValue.COMPLEX_UNIT_SP, TIMELINE_LABEL_SP)
        // The icon sits on the rail level with the clock.
        val badgeTopDp = TIMELINE_CARD_TOP_PAD_DP + clockLineDp / 2f - CARD_BADGE_DP / 2f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setViewLayoutMargin(R.id.widget_timeline_node, RemoteViews.MARGIN_TOP, badgeTopDp,
                TypedValue.COMPLEX_UNIT_DIP)
        }

        // The time left is plain text in the alarm's colour, the line on the rail above it in words.
        val accent = heroAccentArgb(row)
        for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) {
            views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, TIMELINE_COUNTDOWN_SP)
            views.setViewPadding(id, 0, 0, 0, 0)
            views.setInt(id, "setBackgroundResource", 0)
        }
        views.setViewVisibility(R.id.widget_countdown_color, View.GONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setColorStateList(R.id.widget_countdown_pill, "setBackgroundTintList", null)
        }
        when (row.status) {
            WidgetCardStatus.ACTIVE -> {
                views.setTextViewText(R.id.widget_countdown_pill, countdown)
                views.setTextColor(R.id.widget_countdown_pill, accent)
                views.setTextColor(R.id.widget_countdown_live, accent)
            }
            WidgetCardStatus.SKIPPED -> {
                views.setTextViewText(R.id.widget_countdown_pill, context.getString(R.string.widget_upnext_row_skipped))
                views.setTextColor(R.id.widget_countdown_pill, 0x99FFFFFF.toInt())
            }
            WidgetCardStatus.RINGING -> views.setTextColor(R.id.widget_countdown_pill, config.urgencyPalette.imminent.toInt())
            WidgetCardStatus.DONE -> views.setTextColor(R.id.widget_countdown_pill, accent)
            else -> Unit
        }
        page.removeAllViews(R.id.widget_timeline_card_slot)
        page.addView(R.id.widget_timeline_card_slot, views)
        page.setOnClickFillInIntent(R.id.widget_timeline_now, Intent().apply {
            action = WidgetActionReceiver.ACTION_OPEN_APP
        })

        page.removeAllViews(R.id.widget_timeline_rows)
        page.setViewVisibility(R.id.widget_timeline_gap, if (plan.rows > 0 || lastScheduled) View.VISIBLE else View.GONE)
        if (lastScheduled) page.setTextViewText(R.id.widget_timeline_gap, context.getString(R.string.widget_timeline_last))
        val dots = mutableListOf<WidgetTimeline.Dot>()
        if (plan.rows > 0) {
            page.setTextViewText(R.id.widget_timeline_gap,
                WidgetTimeline.gapLabel(items[position + 1].effectiveAt - row.effectiveAt))
            val rowsTop = TIMELINE_TOP_DP + cardDp + TIMELINE_GAP_DP
            var meridiemAbove = meridiem(row)
            for (slot in 0 until plan.rows) {
                val index = position + 1 + slot
                val item = items[index]
                val meridiem = meridiem(item)
                page.addView(R.id.widget_timeline_rows,
                    renderTimelineRow(index, plan.rowDp, is24Hour, showAmPm = meridiem != meridiemAbove))
                meridiemAbove = meridiem
                dots += WidgetTimeline.Dot(
                    centerY = (rowsTop + plan.rowDp * (slot + 0.5f)) * density,
                    colorArgb = WidgetAlarmIcons(context).load(item.alarmId, item.label).tintArgb,
                    settled = item.status == WidgetCardStatus.SKIPPED || item.status == WidgetCardStatus.DONE ||
                        item.status == WidgetCardStatus.UNAVAILABLE)
            }
        }

        page.setImageViewBitmap(R.id.widget_timeline_rail, WidgetTimeline.render(
            widthPx = px(TIMELINE_RAIL_IMAGE_DP), heightPx = px(viewportHeightDp), density = density,
            nowY = TIMELINE_NOW_Y_DP * density,
            badgeY = (TIMELINE_TOP_DP + badgeTopDp + CARD_BADGE_DP / 2f) * density,
            badgeRadius = CARD_BADGE_DP / 2f * density,
            accentArgb = accent, accentStrong = active, dots = dots))
        return page
    }

    /** One later alarm on Timeline: time then name beside its dot; a past one says so and steps back. */
    private fun renderTimelineRow(index: Int, heightDp: Float, is24Hour: Boolean, showAmPm: Boolean): RemoteViews {
        val row = items[index]
        val views = RemoteViews(context.packageName, R.layout.widget_upnext_timeline_row)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setViewLayoutHeight(R.id.widget_timeline_row, heightDp, TypedValue.COMPLEX_UNIT_DIP)
        }
        val label = row.label.ifBlank { "Alarm" }
        // On a timeline the time is the anchor, so a past alarm keeps it and names its state instead.
        val state = when (row.status) {
            WidgetCardStatus.SKIPPED -> context.getString(R.string.widget_upnext_row_skipped)
            WidgetCardStatus.DONE -> context.getString(R.string.widget_done)
            WidgetCardStatus.RINGING -> context.getString(R.string.widget_ringing)
            else -> null
        }
        views.setTextViewText(R.id.widget_timeline_row_label, if (state == null) label else {
            val text = "$state · $label"
            android.text.SpannableString(text).apply {
                setSpan(android.text.style.ForegroundColorSpan(0x99FFFFFF.toInt()), 0, state.length + 2,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        })

        val clock = clockText(row, is24Hour)
        views.setTextViewText(R.id.widget_timeline_row_time, clock)
        views.setTextColor(R.id.widget_timeline_row_time,
            if (row.status == WidgetCardStatus.RINGING) config.urgencyPalette.imminent.toInt() else ROW_TIME_ARGB)
        val spokenTime = if (is24Hour) {
            views.setViewVisibility(R.id.widget_timeline_row_am_pm, View.GONE)
            clock
        } else {
            val amPm = meridiem(row)
            views.setViewVisibility(R.id.widget_timeline_row_am_pm, if (showAmPm) View.VISIBLE else View.GONE)
            views.setTextViewText(R.id.widget_timeline_row_am_pm, amPm)
            "$clock $amPm"
        }
        val settled = row.status == WidgetCardStatus.SKIPPED || row.status == WidgetCardStatus.DONE ||
            row.status == WidgetCardStatus.UNAVAILABLE
        views.setFloat(R.id.widget_timeline_row_content, "setAlpha", if (settled) 0.5f else 1f)

        // As on Up Next's rows: the time opens the alarm, the rest of the row brings it up.
        views.setOnClickFillInIntent(R.id.widget_timeline_row_content, flipIntent(index))
        views.setContentDescription(R.id.widget_timeline_row_content,
            listOfNotNull(state, label, spokenTime).joinToString(", "))
        views.setOnClickFillInIntent(R.id.widget_timeline_row_time_area, Intent().apply {
            action = WidgetActionReceiver.ACTION_OPEN_APP
            putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
            putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
            putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
        })
        views.setContentDescription(R.id.widget_timeline_row_time_area, "Open $label")
        return views
    }

    /**
     * Deck's front card for the alarm at [position], [cardWidth] by [cardHeight]: the card in
     * Deck's layout, with the clock sized to the width beside the pill and to the height.
     */
    private fun renderDeckFront(position: Int, cardWidth: Float, cardHeight: Float): RemoteViews {
        val row = items[position]
        val density = context.resources.displayMetrics.density
        val fontScale = (context.resources.displayMetrics.scaledDensity / density).coerceIn(0.85f, 2.2f)
        fun px(dp: Float) = (dp * density).roundToInt()
        val is24Hour = DateFormat.is24HourFormat(context)
        val active = row.status == WidgetCardStatus.ACTIVE
        val pickerOpen = active && config.showQuickToggle && shouldShowInlineAdjustPicker(
            freeformHost = freeformHost && inlinePickerRoom, appWidgetId = appWidgetId, alarmId = row.alarmId,
            scheduledAtEpochMilli = row.scheduledAt, scrolling = false, multipleRows = multipleRows && inlinePickerRoom)

        val views = renderCard(position, heightDp = cardHeight, layoutOverride = R.layout.widget_upnext_deck,
            actionsOverride = R.layout.widget_upnext_actions_wide)
        // The card's metrics padded and sized it as a card; the deck's front card sets its own.
        views.setViewPadding(R.id.widget_card_body, px(DECK_SIDE_DP), px(12f), px(DECK_SIDE_DP), px(12f))
        views.setTextViewTextSize(R.id.widget_alarm_label, TypedValue.COMPLEX_UNIT_SP, DECK_LABEL_SP)
        // The time left is a quiet glass pill with its text in the alarm's colour (or Time-aware's
        // inside the hour), as Timeline's is. The card's tinted capsule doesn't size itself in
        // this row.
        val accent = heroAccentArgb(row)
        for (id in intArrayOf(R.id.widget_countdown_pill, R.id.widget_countdown_live)) {
            views.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_SP, DECK_PILL_SP)
            views.setInt(id, "setBackgroundResource", R.drawable.bg_countdown_pill)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) views.setColorStateList(id, "setBackgroundTintList", null)
        }
        views.setViewVisibility(R.id.widget_countdown_color, View.GONE)
        when (row.status) {
            WidgetCardStatus.ACTIVE -> {
                views.setTextColor(R.id.widget_countdown_pill, accent)
                views.setTextColor(R.id.widget_countdown_live, accent)
            }
            WidgetCardStatus.SKIPPED -> {
                views.setTextViewText(R.id.widget_countdown_pill, context.getString(R.string.widget_upnext_row_skipped))
                views.setTextColor(R.id.widget_countdown_pill, 0x99FFFFFF.toInt())
            }
            WidgetCardStatus.RINGING -> views.setTextColor(R.id.widget_countdown_pill, config.urgencyPalette.imminent.toInt())
            WidgetCardStatus.DONE -> views.setTextColor(R.id.widget_countdown_pill, accent)
            else -> Unit
        }
        // The pill and the colours say how close it is, so Time-aware's caption stays off the
        // clock's row, where it would cost the clock its size.
        views.setViewVisibility(R.id.widget_proximity_caption, View.GONE)

        // The clock as large as the height and the width beside the time left allow.
        val remaining = Duration.between(Instant.now(), Instant.ofEpochMilli(row.effectiveAt))
        val pillDp = if (pickerOpen || !config.showCountdown) 0f
            else formatCountdown(remaining).length * DECK_PILL_SP * TIMELINE_CHAR_EM * fontScale + DECK_PILL_EXTRA_DP
        val amPmDp = if (is24Hour) 0f else DECK_AM_PM_SP * fontScale * AM_PM_EM + AM_PM_MARGIN_DP
        val widthSp = (cardWidth - DECK_SIDE_DP * 2 - pillDp - amPmDp) / (fontScale * clockEm(clockText(row, is24Hour)))
        val heightSp = (cardHeight - WidgetDeck.CARD_FIXED_DP -
            if (pickerOpen) WidgetDeck.PICKER_DP + pickerThirdRowDp(row.alarmId, row.scheduledAt) else 0f) /
            (WidgetDeck.CLOCK_LINE_EM * fontScale)
        val clockSp = minOf(widthSp, heightSp).coerceIn(WidgetDeck.MIN_CLOCK_SP, WidgetDeck.MAX_CLOCK_SP)
        views.setTextViewTextSize(R.id.widget_alarm_time, TypedValue.COMPLEX_UNIT_SP, clockSp)
        views.setTextViewTextSize(R.id.widget_alarm_time_highlight, TypedValue.COMPLEX_UNIT_SP, clockSp)
        views.setTextViewTextSize(R.id.widget_alarm_am_pm, TypedValue.COMPLEX_UNIT_SP,
            (clockSp * DECK_AM_PM_RATIO).coerceIn(10f, DECK_AM_PM_SP))
        // Buttons at the bottom while closed; the delay grid right under its tabs while open.
        views.setViewVisibility(R.id.widget_deck_spacer_top, if (pickerOpen) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_deck_spacer, if (pickerOpen) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_deck_spacer_open, if (pickerOpen) View.VISIBLE else View.GONE)
        return views
    }

    /** One glass for every card of the Swipe deck, so the update carries it once. */
    private var swipeGlass: android.graphics.Bitmap? = null

    private fun swipeGlass(widthDp: Float, heightDp: Float): android.graphics.Bitmap = swipeGlass ?: run {
        val density = context.resources.displayMetrics.density
        val scale = (320f / maxOf(widthDp, heightDp)).coerceAtMost(density).coerceAtLeast(1f)
        val next = items.firstOrNull { it.status != WidgetCardStatus.DONE && it.status != WidgetCardStatus.RINGING }
        val fullTimeAware = config.timeAware && config.timeAwareScope == WidgetTimeAwareScope.FULL
        val proximity = next?.proximity(config.timeAware, theme.primaryArgb, palette = config.urgencyPalette)
        // The stack lays its cards over each other, so each card is solid: through glass the text of
        // the cards behind would show through the front one's.
        WidgetDeck.solidCard(WidgetGlassRenderer.renderGlassBitmap(
            widthPx = (widthDp * scale).roundToInt().coerceAtLeast(100),
            heightPx = (heightDp * scale).roundToInt().coerceAtLeast(50),
            config = config, theme = theme, density = scale,
            wallpaperHarmony = WidgetWallpaperHarmony.fromSystem(context),
            proximityAccentArgb = proximity?.accentArgb?.takeIf { fullTimeAware }
                ?: RingwiseWidgetUpdater.calmRimAccent(context, config, next?.alarmId, next?.label),
        ), config, theme, scale).also { swipeGlass = it }
    }

    /**
     * Up Next's Swipe deck for the alarm at [position]: Deck's front card on its own glass, one card
     * of Android's card stack. The stack draws the cards behind and moves them under the thumb, and
     * makes each card 90% of its size so they can show; the same taps work as on Deck.
     */
    private fun renderSwipePage(position: Int): RemoteViews {
        val width = cardWidthDp * WidgetDeck.SWIPE_CARD_SHARE
        val height = viewportHeightDp * WidgetDeck.SWIPE_CARD_SHARE
        val page = RemoteViews(context.packageName, R.layout.widget_upnext_swipe_page)
        page.setImageViewBitmap(R.id.widget_swipe_glass, swipeGlass(width, height))
        page.removeAllViews(R.id.widget_swipe_card_slot)
        page.addView(R.id.widget_swipe_card_slot, renderDeckFront(position, width, height))
        return page
    }

    /**
     * Up Next's Deck design for the alarm at [position]: its card in front, with the next two
     * alarms' cards tucked behind it above. The cards' glass is the widget's (see [WidgetDeck]);
     * this lays the alarms on it. The front card is the card in another layout, so Skip/Undo, the
     * quick delay, the delay grid, colours and taps behave as on the card. Tapping it deals the next
     * alarm, and tapping a card behind brings that one forward.
     */
    private fun renderDeckPage(position: Int): RemoteViews {
        val page = RemoteViews(context.packageName, R.layout.widget_upnext_deck_page)
        val row = items[position]
        val is24Hour = DateFormat.is24HourFormat(context)
        val views = renderDeckFront(position, cardWidthDp, viewportHeightDp - WidgetDeck.TOP_DP)
        page.removeAllViews(R.id.widget_deck_card_slot)
        page.addView(R.id.widget_deck_card_slot, views)

        // The cards behind: the next two alarms, wrapping round as flipping does.
        val backs = WidgetDeck.backPositions(position, items.size)
        intArrayOf(R.id.widget_deck_back_1, R.id.widget_deck_back_2).forEachIndexed { slot, id ->
            val index = backs.getOrNull(slot)
            if (index == null) {
                page.setViewVisibility(id, View.GONE)
                return@forEachIndexed
            }
            val item = items[index]
            val time = shortTime(item, row, is24Hour)
            val label = item.label.ifBlank { "Alarm" }
            val text = "●  $time  $label"
            page.setViewVisibility(id, View.VISIBLE)
            page.setTextViewText(id, android.text.SpannableString(text).apply {
                setSpan(android.text.style.ForegroundColorSpan(WidgetAlarmIcons(context).load(item.alarmId, item.label).tintArgb),
                    0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.RelativeSizeSpan(0.8f), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            })
            val settled = item.status == WidgetCardStatus.SKIPPED || item.status == WidgetCardStatus.DONE ||
                item.status == WidgetCardStatus.UNAVAILABLE
            page.setFloat(id, "setAlpha", if (settled) 0.5f else 1f)
            page.setOnClickFillInIntent(id, flipIntent(index))
            page.setContentDescription(id, "Show $label at $time")
        }
        return page
    }

    /** Today's local midnight and the next one. */
    private fun todayBounds(): Pair<Long, Long> {
        val zone = ZoneId.systemDefault()
        val today = java.time.LocalDate.now(zone)
        return today.atStartOfDay(zone).toInstant().toEpochMilli() to
            today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun loadTodaySettled(): List<WidgetToday.Entry> {
        val (start, end) = todayBounds()
        return runCatching {
            kotlinx.coroutines.runBlocking {
                com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime.database(context).occurrenceDao()
                    .getSettledBetween(start, end)
            }
        }.getOrDefault(emptyList()).mapNotNull { row ->
            WidgetToday.kindOf(row.state)?.let { kind ->
                WidgetToday.Entry(row.id, row.alarmId, row.label, row.adjustedAtEpochMilli ?: row.scheduledAtEpochMilli, kind)
            }
        }
    }

    private fun meridiemAt(millis: Long): String = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("a", Locale.getDefault())).uppercase()

    /**
     * Up Next's Today design for the alarm at [position]: today's progress on top (done of total,
     * a bar with a segment per alarm, the latest finished alarms as chips), the alarm's full card
     * under it, and the alarm after it.
     */
    private fun renderTodayPage(position: Int): RemoteViews {
        val page = RemoteViews(context.packageName, R.layout.widget_upnext_today_page)
        val row = items[position]
        val density = context.resources.displayMetrics.density
        val fontScale = (context.resources.displayMetrics.scaledDensity / density).coerceIn(0.85f, 2.2f)
        fun px(dp: Float) = (dp * density).roundToInt()
        val is24Hour = DateFormat.is24HourFormat(context)
        val zone = ZoneId.systemDefault()
        val (_, dayEnd) = todayBounds()
        val active = row.status == WidgetCardStatus.ACTIVE
        val pickerOpen = active && config.showQuickToggle && shouldShowInlineAdjustPicker(
            freeformHost = freeformHost && inlinePickerRoom, appWidgetId = appWidgetId, alarmId = row.alarmId,
            scheduledAtEpochMilli = row.scheduledAt, scrolling = false, multipleRows = multipleRows && inlinePickerRoom)

        val upcomingToday = items.filter {
            (it.status == WidgetCardStatus.ACTIVE || it.status == WidgetCardStatus.RINGING) && it.effectiveAt < dayEnd
        }.map { WidgetToday.Entry(it.occurrenceId, it.alarmId, it.label, it.effectiveAt, WidgetToday.Kind.UPCOMING) }
        val summary = WidgetToday.summarize(todaySettled, upcomingToday)
        fun categoryArgb(entry: WidgetToday.Entry) = WidgetAlarmIcons(context).load(entry.alarmId, entry.label).tintArgb

        // Header and bar.
        page.setTextViewText(R.id.widget_today_count, android.text.SpannableString(WidgetToday.countLabel(summary)).apply {
            val number = Regex("\\d+").find(toString())
            if (number != null && summary.total > 0) {
                setSpan(android.text.style.ForegroundColorSpan(0xFFFFFFFF.toInt()), number.range.first, number.range.last + 1,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        })
        page.setOnClickFillInIntent(R.id.widget_today_header, Intent().apply { action = WidgetActionReceiver.ACTION_OPEN_APP })
        page.setContentDescription(R.id.widget_today_header, "Today, ${WidgetToday.countLabel(summary)}")
        val barWidth = cardWidthDp - TODAY_SIDE_DP * 2
        page.setImageViewBitmap(R.id.widget_today_bar, WidgetToday.renderBar(px(barWidth), px(4f), density,
            summary.entries.map { entry ->
                when (entry.kind) {
                    WidgetToday.Kind.COMPLETED -> categoryArgb(entry) or (0xFF shl 24)
                    WidgetToday.Kind.SKIPPED -> (categoryArgb(entry) and 0x00FFFFFF) or (0x99 shl 24)
                    WidgetToday.Kind.MISSED -> TODAY_MISSED_ARGB
                    WidgetToday.Kind.UPCOMING -> 0x24FFFFFF
                }
            }))

        // The latest finished alarms as chips. AM/PM shows only where it changes during the day.
        val settled = summary.settled
        fun chipText(index: Int): String {
            val entry = settled[index]
            val time = WidgetClockText.format(Instant.ofEpochMilli(entry.atMillis).atZone(zone), is24Hour)
            val meridiem = meridiemAt(entry.atMillis)
            val showMeridiem = !is24Hour && index > 0 && meridiemAt(settled[index - 1].atMillis) != meridiem
            val mark = if (entry.kind == WidgetToday.Kind.MISSED) "!" else "✓"
            return "$mark $time" + if (showMeridiem) " $meridiem" else ""
        }
        val (shown, hidden) = WidgetToday.chipsThatFit(settled, barWidth, TODAY_CHIP_GAP_DP,
            TODAY_MORE_CHIP_DP * fontScale) { entry ->
            TODAY_CHIP_PADDING_DP + chipText(settled.indexOf(entry)).length * TODAY_CHIP_CHAR_DP * fontScale
        }
        page.setViewVisibility(R.id.widget_today_none, if (settled.isEmpty()) View.VISIBLE else View.GONE)
        page.setViewVisibility(R.id.widget_today_more, if (hidden > 0) View.VISIBLE else View.GONE)
        page.setTextViewText(R.id.widget_today_more, "+$hidden")
        page.setContentDescription(R.id.widget_today_more, "$hidden earlier today")
        TODAY_CHIP_IDS.forEachIndexed { slot, id ->
            val entry = shown.getOrNull(slot)
            if (entry == null) {
                page.setViewVisibility(id, View.GONE)
                return@forEachIndexed
            }
            val text = chipText(settled.indexOf(entry))
            val markArgb = when (entry.kind) {
                WidgetToday.Kind.COMPLETED -> categoryArgb(entry)
                WidgetToday.Kind.MISSED -> TODAY_MISSED_ARGB
                else -> 0xB3FFFFFF.toInt()
            }
            page.setViewVisibility(id, View.VISIBLE)
            page.setTextViewText(id, android.text.SpannableString(text).apply {
                setSpan(android.text.style.ForegroundColorSpan(markArgb), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            })
            page.setOnClickFillInIntent(id, Intent().apply {
                action = WidgetActionReceiver.ACTION_OPEN_APP
                putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, entry.alarmId)
            })
            val how = when (entry.kind) {
                WidgetToday.Kind.COMPLETED -> "Done"
                WidgetToday.Kind.SKIPPED -> "Skipped"
                else -> "Missed"
            }
            page.setContentDescription(id, "$how: ${entry.label.ifBlank { "Alarm" }} at ${text.drop(2)}. Open it")
        }

        // The alarm's card, then the one after it. With the delay grid open the card takes the
        // line's height too.
        val nextIndex = (position + 1).takeIf { it < items.size }
        val thenShown = nextIndex != null && !pickerOpen
        val cardHeight = viewportHeightDp - TODAY_TOP_DP - if (thenShown) TODAY_THEN_DP else TODAY_BOTTOM_DP
        val card = renderCard(position, heightDp = cardHeight)
        card.setViewVisibility(R.id.widget_card_divider, View.VISIBLE)
        page.removeAllViews(R.id.widget_today_card_slot)
        page.addView(R.id.widget_today_card_slot, card)

        page.setViewVisibility(R.id.widget_today_then, if (thenShown) View.VISIBLE else View.GONE)
        if (thenShown && nextIndex != null) {
            val next = items[nextIndex]
            val time = shortTime(next, row, is24Hour)
            val label = next.label.ifBlank { "Alarm" }
            val tomorrow = next.effectiveAt >= dayEnd
            val laterToday = upcomingToday.count { it.atMillis > next.effectiveAt ||
                (it.atMillis == next.effectiveAt && it.occurrenceId != next.occurrenceId &&
                    it.occurrenceId != row.occurrenceId) }
            val lead = if (tomorrow) "then tomorrow  " else "then  "
            val text = "$lead$time  $label"
            val timeStart = lead.length
            val more = if (!tomorrow && laterToday > 0) "+$laterToday today" else ""
            page.setViewVisibility(R.id.widget_today_then_more, if (more.isEmpty()) View.GONE else View.VISIBLE)
            page.setTextViewText(R.id.widget_today_then_more, more)
            page.setTextViewText(R.id.widget_today_then_text, android.text.SpannableString(text).apply {
                setSpan(android.text.style.ForegroundColorSpan(0xF2FFFFFF.toInt()), timeStart, timeStart + time.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.ForegroundColorSpan(0xD9FFFFFF.toInt()), timeStart + time.length,
                    timeStart + time.length + 2 + label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            })
            val paddingPx = px(lastCardPaddingDp)
            page.setViewPadding(R.id.widget_today_then, paddingPx, 0, paddingPx, 0)
            page.setOnClickFillInIntent(R.id.widget_today_then, flipIntent(nextIndex))
            page.setContentDescription(R.id.widget_today_then,
                "Then $label at $time" + if (more.isEmpty()) "" else ", $laterToday more today")
        }
        return page
    }

    private fun meridiem(row: WidgetAlarmCard): String = Instant.ofEpochMilli(row.effectiveAt)
        .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("a", Locale.getDefault())).uppercase()

    /** One later alarm as a row: colour dot, name and time, or its state once it is past. */
    private fun renderUpNextRow(index: Int, paddingDp: Float, is24Hour: Boolean, showAmPm: Boolean): RemoteViews {
        val row = items[index]
        val views = RemoteViews(context.packageName, R.layout.widget_upnext_row)
        val density = context.resources.displayMetrics.density
        val paddingPx = (paddingDp * density).roundToInt()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setViewLayoutHeight(R.id.widget_upnext_row, agendaRowDp, TypedValue.COMPLEX_UNIT_DIP)
            views.setViewLayoutMargin(R.id.widget_upnext_row_divider, RemoteViews.MARGIN_LEFT,
                paddingDp, TypedValue.COMPLEX_UNIT_DIP)
            views.setViewLayoutMargin(R.id.widget_upnext_row_divider, RemoteViews.MARGIN_RIGHT,
                paddingDp, TypedValue.COMPLEX_UNIT_DIP)
        }
        views.setViewPadding(R.id.widget_upnext_row_content, paddingPx, 0, paddingPx, 0)

        val category = WidgetAlarmIcons(context).load(row.alarmId, row.label)
        views.setInt(R.id.widget_upnext_row_dot, "setColorFilter", category.tintArgb)
        val label = row.label.ifBlank { "Alarm" }
        views.setTextViewText(R.id.widget_upnext_row_label, label)

        val state = when (row.status) {
            WidgetCardStatus.SKIPPED -> context.getString(R.string.widget_upnext_row_skipped)
            WidgetCardStatus.DONE -> context.getString(R.string.widget_done)
            WidgetCardStatus.RINGING -> context.getString(R.string.widget_ringing)
            else -> null
        }
        val time = Instant.ofEpochMilli(row.effectiveAt).atZone(ZoneId.systemDefault())
        val spokenTime: String
        if (state != null) {
            views.setTextViewText(R.id.widget_upnext_row_time, state)
            views.setTextViewTextSize(R.id.widget_upnext_row_time, TypedValue.COMPLEX_UNIT_SP, ROW_STATE_SP)
            views.setTextColor(R.id.widget_upnext_row_time, when (row.status) {
                WidgetCardStatus.RINGING -> config.urgencyPalette.imminent.toInt()
                WidgetCardStatus.DONE -> category.tintArgb
                else -> ROW_TIME_ARGB
            })
            views.setViewVisibility(R.id.widget_upnext_row_am_pm, View.GONE)
            spokenTime = state
        } else {
            val clock = WidgetClockText.format(time, is24Hour)
            views.setTextViewText(R.id.widget_upnext_row_time, clock)
            views.setTextViewTextSize(R.id.widget_upnext_row_time, TypedValue.COMPLEX_UNIT_SP, ROW_TIME_SP)
            views.setTextColor(R.id.widget_upnext_row_time, ROW_TIME_ARGB)
            if (is24Hour) {
                views.setViewVisibility(R.id.widget_upnext_row_am_pm, View.GONE)
                spokenTime = clock
            } else {
                val amPm = meridiem(row)
                views.setViewVisibility(R.id.widget_upnext_row_am_pm, if (showAmPm) View.VISIBLE else View.GONE)
                views.setTextViewText(R.id.widget_upnext_row_am_pm, amPm)
                spokenTime = "$clock $amPm"
            }
        }
        // A skipped or finished alarm steps back, like the card's faded icon.
        val settled = row.status == WidgetCardStatus.SKIPPED || row.status == WidgetCardStatus.DONE ||
            row.status == WidgetCardStatus.UNAVAILABLE
        views.setFloat(R.id.widget_upnext_row_content, "setAlpha", if (settled) 0.5f else 1f)

        // A fill-in on the row's own root only tags it for list-item clicks, which a flipper never
        // delivers, so the tap lives on the content that fills the row.
        views.setOnClickFillInIntent(R.id.widget_upnext_row_content, flipIntent(index))
        views.setContentDescription(R.id.widget_upnext_row_content, "$label, $spokenTime")
        // As on the card, the time opens the alarm itself.
        views.setOnClickFillInIntent(R.id.widget_upnext_row_time_area, Intent().apply {
            action = WidgetActionReceiver.ACTION_OPEN_APP
            putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
            putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
            putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
        })
        views.setContentDescription(R.id.widget_upnext_row_time_area, "Open $label")
        return views
    }

    private fun renderCard(
        position: Int,
        sharedClockText: String? = null,
        heightDp: Float = cardHeightDp,
        layoutOverride: Int? = null,
        actionsOverride: Int? = null,
        actionSlotOverride: Int? = null,
        /** The open grid's width when the page knows it; else the card less its widest padding. */
        pickerWidthDp: Float? = null,
        /** The open grid's shortest chip when the page knows it (a squeezed row); else a full chip. */
        pickerChipDp: Float? = null,
    ): RemoteViews {
        val row = items[position]
        // Ringing and just-dismissed alarms are in the past; they must not read as overdue or count down.
        val done = row.status == WidgetCardStatus.DONE
        val ringing = row.status == WidgetCardStatus.RINGING
        val moment = done || ringing
        val ringingArgb = config.urgencyPalette.imminent.toInt()
        val proximity = row.proximity(config.timeAware && !moment, theme.primaryArgb, palette = config.urgencyPalette)
        // A skip or dismissal rebuilds the card several times, some while an Ringwise screen still
        // covers the launcher. Play the pop-in once, on a render the user can actually see.
        val occurrenceKey = "${row.status}:${row.alarmId}@${row.scheduledAt}"
        val popVisible = WidgetCardSessions.isHostVisible(context, appWidgetId) &&
            context.getSystemService(android.os.PowerManager::class.java).isInteractive
        val pop = when {
            row.status != WidgetCardStatus.SKIPPED && !done -> {
                WidgetSkipPop.reset("${WidgetCardStatus.SKIPPED}:${row.alarmId}@${row.scheduledAt}")
                false
            }
            popVisible -> WidgetSkipPop.firstShow(occurrenceKey)
            else -> false
        }
        val categoryArgb = WidgetAlarmIcons(context).load(row.alarmId, row.label).tintArgb
        val proximityAccentArgb = proximity.accentArgb
        // A reduced Time-aware scope colours one spot, and only once this alarm is near.
        val urgency = config.timeAwareScope.targets(proximity.remaining.toMinutes())
        val countdownAccentArgb = proximityAccentArgb?.takeIf { urgency.countdown }?.let {
            if (config.timeAwareScope == WidgetTimeAwareScope.COUNTDOWN_ONLY) widgetMutedAccent(it) else it
        }
        val actionAccentArgb = proximityAccentArgb?.takeIf { urgency.actions }
        val circleAccentArgb = proximityAccentArgb?.takeIf { urgency.circle }
        val actionLevel = proximity.level?.takeIf { urgency.actions }
        val proximityCaption = proximity.caption?.takeIf { urgency.glass }

        val tapToFlip = config.navigationMode == WidgetNavigationMode.TAP_FLIP
        // A later page of a tap-to-flip widget offers a chip straight back to the first alarm, so a
        // look ahead need not wait out its return. Every card on that page keeps the chip's room, so
        // their rows line up, but only the top one shows it.
        val laterPage = tapToFlip && position / pages.rowsPerPage != 0

        // ListView and AdapterViewFlipper honour fill-in intents on different views, so the flip
        // layout adds a full-card tap target while the scrolling layout keeps its clickable root.
        val layoutId = if (layoutOverride != null) {
            layoutOverride
        } else if (upNext && tapToFlip) {
            R.layout.widget_upnext_card
        } else if (tapToFlip) {
            R.layout.widget_stack_card_item_flip
        } else {
            R.layout.widget_stack_card_item
        }
        val cardViews = RemoteViews(context.packageName, layoutId)

        // Alarms shown together sit directly on the widget's glass, parted by a hairline like
        // Glassy's rows. Per-card tiles drew a second edge just inside the glass rim.
        val firstOnScreen = if (tapToFlip) position % pages.rowsPerPage == 0 else position == 0
        cardViews.setViewVisibility(R.id.widget_card_divider, if (firstOnScreen) View.GONE else View.VISIBLE)

        // Each complete row gets its own height inside the shared glass surface.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            cardViews.setViewLayoutHeight(
                R.id.widget_card_content,
                heightDp,
                android.util.TypedValue.COMPLEX_UNIT_DIP,
            )
        }

        // RemoteViews cannot reflow on its own, and the card is measured at exactly [cardHeightDp].
        // Scale the text and padding down so the bottom action row is never clipped, no matter how
        // small the launcher or an explicit card height makes the card.
        val cardBodyId = if (tapToFlip) R.id.widget_card_body else R.id.widget_card_content

        // Ordinary launchers use the root-level overlay so Pixel Launcher cannot delay it behind a
        // collection refresh. A tall freeform host can show several alarms simultaneously, so its
        // picker must instead replace the action row of the exact card the user tapped.
        val adjustAvailable = config.showQuickToggle && (row.status == WidgetCardStatus.ACTIVE)
        val adjustPickerOpen = adjustAvailable && shouldShowInlineAdjustPicker(
            freeformHost = freeformHost && inlinePickerRoom,
            appWidgetId = appWidgetId,
            alarmId = row.alarmId,
            scheduledAtEpochMilli = row.scheduledAt,
            scrolling = !tapToFlip && inlinePickerRoom,
            multipleRows = multipleRows && inlinePickerRoom,
        )

        val is24Hour = DateFormat.is24HourFormat(context)
        val occurrenceTime = Instant.ofEpochMilli(row.effectiveAt).atZone(ZoneId.systemDefault())
        val formattedTime = WidgetClockText.format(occurrenceTime, is24Hour)
        val labelNow = System.currentTimeMillis()
        // Up Next offers this alarm's habitual delay; Glance and alarms without a habit use the setting.
        val quickLaterMinutes = quickDelays[row.alarmId] ?: adjustments.quickLaterMinutes
        val metrics = cardMetrics(heightDp, cardWidthDp, adjustPickerOpen, proximityCaption != null,
            clockText = sharedClockText ?: formattedTime,
            quickLabel = widgetAdjustmentLabel(quickLaterMinutes),
            hasRepeatBadge = row.nextScheduledAt != null, firstChip = laterPage,
            pickerThirdRowDp = if (adjustPickerOpen) pickerThirdRowDp(row.alarmId, row.scheduledAt) else 0f)
        lastCardPaddingDp = metrics.horizontalPaddingDp
        // The compact chips share the clock's row. They keep the old action IDs, so Skip, Undo
        // and the pending feedback bind exactly as before.
        cardViews.removeAllViews(R.id.widget_action_slot)
        cardViews.removeAllViews(R.id.widget_action_slot_below)
        // A design that places the chips itself names their slot.
        actionSlotOverride?.let { cardViews.removeAllViews(it) }
        val actionsInSlot = metrics.actionsInline || actionSlotOverride != null
        cardViews.addView(actionSlotOverride
            ?: if (metrics.actionsInline) R.id.widget_action_slot else R.id.widget_action_slot_below,
            RemoteViews(context.packageName, actionsOverride
                ?: if (upNext) R.layout.widget_upnext_actions else R.layout.widget_action_row_icons))
        cardViews.setViewVisibility(R.id.widget_action_slot_below,
            if (actionsInSlot || adjustPickerOpen) View.GONE else View.VISIBLE)
        applyCardMetrics(cardViews, metrics, cardBodyId)

        // Each row owns its urgency. Always reset both countdown views and action colors because
        // RemoteViews can reuse a previously urgent row, including after Time-aware is disabled.
        // Until an alarm is within the hour its pill wears the alarm's own colour as tinted glass.
        // Inside the hour Time-aware's urgency colour takes over as a solid pill, so closeness
        // still reads; without Time-aware the alarm's colour simply stays.
        val categoryPill = row.status == WidgetCardStatus.ACTIVE &&
            (countdownAccentArgb == null || proximity.remaining.toMinutes() > CATEGORY_PILL_MINUTES)
        val pillAccentArgb = countdownAccentArgb?.takeIf { !categoryPill }
        val countdownBackground = if (categoryPill || pillAccentArgb != null) 0 else R.drawable.bg_countdown_pill
        // Reduced scopes are for calm wallpapers, so their resting text is soft white, not the blue accent.
        val restingColor = if (config.timeAware && config.timeAwareScope != WidgetTimeAwareScope.FULL) {
            CALM_RESTING_COLOR
        } else {
            DEFAULT_ACTION_COLOR
        }
        val countdownText = when {
            categoryPill -> widgetPillTextOnTint(categoryArgb)
            pillAccentArgb != null -> widgetColorText(pillAccentArgb)
            else -> restingColor
        }
        val actionColor = actionAccentArgb?.let(::widgetAccentOnGlass) ?: restingColor
        cardViews.setInt(R.id.widget_countdown_pill, "setBackgroundResource", countdownBackground)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            // Recycled views keep a tint, so always set or clear it.
            cardViews.setColorStateList(R.id.widget_countdown_pill, "setBackgroundTintList",
                when {
                    done -> android.content.res.ColorStateList.valueOf(categoryArgb)
                    ringing -> android.content.res.ColorStateList.valueOf(ringingArgb)
                    else -> null
                })
        }
        cardViews.setTextColor(R.id.widget_countdown_pill, countdownText)
        cardViews.setInt(R.id.widget_countdown_live, "setBackgroundResource", countdownBackground)
        cardViews.setTextColor(R.id.widget_countdown_live, countdownText)
        cardViews.setViewVisibility(R.id.widget_countdown_color,
            if ((categoryPill || pillAccentArgb != null) && !adjustPickerOpen && config.showCountdown) View.VISIBLE
            else View.GONE)
        cardViews.setInt(R.id.widget_countdown_color, "setColorFilter",
            if (categoryPill) categoryArgb else pillAccentArgb?.toInt() ?: actionColor)
        // Recycled rows keep their alpha, so always set it.
        cardViews.setInt(R.id.widget_countdown_color, "setImageAlpha", if (categoryPill) CATEGORY_PILL_ALPHA else 255)
        cardViews.setInt(R.id.widget_btn_skip_icon, "setColorFilter", actionColor)
        cardViews.setTextColor(R.id.widget_btn_add_30_text, actionColor)
        cardViews.setInt(R.id.widget_btn_adjust_icon, "setColorFilter", actionColor)
        for (viewId in WidgetAdjustPickerViews.rowOptions) {
            cardViews.setTextColor(viewId, WidgetAdjustPickerViews.CHIP_TEXT)
        }

        WidgetAlarmIcons(context).bind(
            cardViews,
            row.alarmId,
            row.label,
            // A ringing alarm shows a full, pulsing ring in the imminent colour.
            minutesUntil = if (ringing) 0L else proximity.remaining.toMinutes().takeIf { row.status == WidgetCardStatus.ACTIVE },
            urgencyArgb = if (ringing) config.urgencyPalette.imminent else circleAccentArgb,
            mutedRing = !ringing && config.timeAware && config.timeAwareScope == WidgetTimeAwareScope.COUNTDOWN_ONLY,
            skipped = row.status == WidgetCardStatus.SKIPPED || done,
            pop = pop,
            celebrate = done,
            badgeSizeDp = CARD_BADGE_DP,
        )
        // The badge alone is too small to notice, so a done moment celebrates across the whole card.
        cardViews.removeAllViews(R.id.widget_card_overlay_slot)
        if (done && pop) {
            cardViews.addView(R.id.widget_card_overlay_slot,
                RemoteViews(context.packageName, R.layout.widget_card_confetti).apply {
                    setInt(R.id.widget_confetti_flash_image, "setColorFilter", categoryArgb)
                    setDisplayedChild(R.id.widget_confetti_flash, 0)
                    setDisplayedChild(R.id.widget_confetti_a, 0)
                    setDisplayedChild(R.id.widget_confetti_b, 0)
                })
        }

        // Label: the name gets the header's full width; the ↻ badge sits on the caption line instead.
        cardViews.setTextViewText(R.id.widget_alarm_label, row.label.ifBlank { "Alarm" })
        val repeatBadge = widgetRepeatBadge(row.nextScheduledAt, labelNow)
        cardViews.setViewVisibility(R.id.widget_repeat_badge,
            if (repeatBadge != null && !adjustPickerOpen) View.VISIBLE else View.GONE)
        cardViews.setTextViewText(R.id.widget_repeat_badge, repeatBadge.orEmpty())
        cardViews.setContentDescription(R.id.widget_alarm_label,
            widgetAlarmLabelDescription(row.label, row.nextScheduledAt, labelNow))

        // Time-aware status caption, on the caption line beside the countdown. [cardMetrics] drops it
        // when the clock column is too narrow for the whole line.
        val caption = when {
            done -> context.getString(R.string.widget_done_caption)
            ringing -> context.getString(R.string.widget_ringing_caption)
            else -> proximityCaption
        }
        if (!adjustPickerOpen && caption != null && (metrics.captionVisible || moment)) {
            cardViews.setViewVisibility(R.id.widget_proximity_caption, View.VISIBLE)
            cardViews.setTextViewText(R.id.widget_proximity_caption, caption)
            cardViews.setTextColor(R.id.widget_proximity_caption, when {
                done -> categoryArgb
                ringing -> ringingArgb
                else -> actionColor
            })
        } else {
            cardViews.setViewVisibility(R.id.widget_proximity_caption, View.GONE)
        }

        // Time & AM/PM formatting
        // The overlay has the same text metrics as the permanent clock and fades itself to zero
        // inside the host. A killed provider cannot leave a tinted time or translucent film behind.
        val highlightArgb = if (done) categoryArgb else actionColor
        cardViews.setTextViewText(R.id.widget_alarm_time_highlight, formattedTime)
        cardViews.setTextColor(R.id.widget_alarm_time_highlight, highlightArgb)
        val highlightTime = !adjustPickerOpen && android.animation.ValueAnimator.areAnimatorsEnabled() && (
            (done && pop) || (row.status == WidgetCardStatus.ACTIVE &&
                WidgetTimeChangeFeedback.matches(appWidgetId, row.alarmId, row.scheduledAt, row.effectiveAt)))
        cardViews.setViewVisibility(R.id.widget_time_highlight_flipper, if (highlightTime) View.VISIBLE else View.GONE)
        if (highlightTime) cardViews.setInt(R.id.widget_time_highlight_flipper, "setDisplayedChild", 0)

        cardViews.setTextViewText(R.id.widget_alarm_time, formattedTime)
        if (is24Hour) {
            cardViews.setViewVisibility(R.id.widget_alarm_am_pm, View.GONE)
        } else {
            cardViews.setViewVisibility(R.id.widget_alarm_am_pm, View.VISIBLE)
            cardViews.setTextViewText(
                R.id.widget_alarm_am_pm,
                occurrenceTime.format(DateTimeFormatter.ofPattern("a", Locale.getDefault())).uppercase(),
            )
        }

        // Countdown badge, which becomes a live ticking countdown in the final minutes
        val duration = proximity.remaining
        val momentArgb = if (ringing) ringingArgb else categoryArgb
        if (moment) {
            cardViews.setViewVisibility(R.id.widget_countdown_live, View.GONE)
            cardViews.setChronometer(R.id.widget_countdown_live, android.os.SystemClock.elapsedRealtime(), null, false)
            cardViews.setViewVisibility(R.id.widget_countdown_pill, if (config.showCountdown) View.VISIBLE else View.GONE)
            cardViews.setTextViewText(R.id.widget_countdown_pill,
                context.getString(if (ringing) R.string.widget_ringing else R.string.widget_done))
            cardViews.setTextColor(R.id.widget_countdown_pill, widgetColorText(momentArgb.toLong() and 0xFFFFFFFFL))
        } else if (!adjustPickerOpen && config.showCountdown && proximity.countLive &&
            row.status == WidgetCardStatus.ACTIVE) {
            // Only an active alarm ticks: a skipped one shows its word in the pill instead.
            cardViews.setViewVisibility(R.id.widget_countdown_pill, View.GONE)
            cardViews.setViewVisibility(R.id.widget_countdown_live, View.VISIBLE)
            // Chronometer counts off elapsedRealtime, so convert the wall-clock remainder.
            val base = android.os.SystemClock.elapsedRealtime() + duration.toMillis().coerceAtLeast(0L)
            cardViews.setChronometer(R.id.widget_countdown_live, base, null, true)
            cardViews.setChronometerCountDown(R.id.widget_countdown_live, true)
        } else {
            cardViews.setViewVisibility(R.id.widget_countdown_live, View.GONE)
            // Stop it explicitly: a hidden Chronometer keeps ticking once it has been started.
            cardViews.setChronometer(
                R.id.widget_countdown_live,
                android.os.SystemClock.elapsedRealtime(),
                null,
                false,
            )
            if (!adjustPickerOpen && config.showCountdown) {
                cardViews.setViewVisibility(R.id.widget_countdown_pill, View.VISIBLE)
                cardViews.setTextViewText(R.id.widget_countdown_pill, formatCountdown(duration))
            } else {
                cardViews.setViewVisibility(R.id.widget_countdown_pill, View.GONE)
            }
        }

        // FillInIntents
        // 1. Card Tap -> drill into the next alarm while flipping, otherwise open the app.
        if (tapToFlip) {
            val nextPosition = pages.nextPageForRow(position)
            val fillInFlip = Intent().apply {
                action = WidgetActionReceiver.ACTION_FLIP_NEXT
                putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(WidgetActionReceiver.EXTRA_TARGET_POSITION, nextPosition)
            }
            cardViews.setOnClickFillInIntent(R.id.widget_card_tap_target, fillInFlip)

            // One small part keeps an obvious way into the alarm, so the rest of the card is free to page:
            // the name, or the clock where the widget is set so (see [WidgetTimeTap]).
            val fillInClock = Intent().apply {
                action = WidgetActionReceiver.ACTION_OPEN_APP
                putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
                putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
                putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
            }
            if (config.timeTap == WidgetTimeTap.NEXT_ALARM) {
                cardViews.setOnClickFillInIntent(R.id.widget_alarm_label, fillInClock)
            } else {
                cardViews.setOnClickFillInIntent(R.id.widget_alarm_time, fillInClock)
                cardViews.setOnClickFillInIntent(R.id.widget_alarm_am_pm, fillInClock)
            }
        } else {
            val fillInApp = Intent().apply {
                action = WidgetActionReceiver.ACTION_OPEN_APP
                putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
                putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
                putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
            }
            cardViews.setOnClickFillInIntent(R.id.widget_card_content, fillInApp)
        }

        // 2. Widget settings live in the launcher's long-press Customize (widgetFeatures=reconfigurable).

        // Explicitly reset recycled views; keep action geometry unchanged as Skip becomes Undo.
        cardViews.setTextViewText(R.id.widget_btn_skip_text, context.getString(R.string.widget_skip_next))
        cardViews.setTextColor(R.id.widget_btn_skip_text, if (actionAccentArgb != null) actionColor else 0xE6FFFFFF.toInt())
        cardViews.setTextViewText(R.id.widget_skip_label_space, context.getString(R.string.widget_skip_next))
        val skipIcon = if (upNext) R.drawable.ic_widget_check else R.drawable.ic_widget_skip
        cardViews.setImageViewResource(R.id.widget_btn_skip_icon, skipIcon)
        cardViews.setBoolean(R.id.widget_btn_skip, "setEnabled", row.status != WidgetCardStatus.UNAVAILABLE)
        cardViews.setFloat(R.id.widget_btn_skip, "setAlpha", 1f)
        cardViews.setOnClickFillInIntent(R.id.widget_btn_skip, Intent())
        // A card the widget just moved offers Undo in Skip's place, as a skip does, until its window
        // passes (see [WidgetMoveUndo]).
        val moveUndo = if (row.status == WidgetCardStatus.ACTIVE) {
            WidgetMoveUndo.pendingFor(appWidgetId, row.alarmId, row.scheduledAt, row.effectiveAt)
        } else null
        val undoOffered = row.status == WidgetCardStatus.SKIPPED || moveUndo != null
        val undoCue = undoOffered && !WidgetActionFeedback.state.isRunning(row.alarmId, row.scheduledAt)
        // Per widget: another widget showing the same alarm has no Undo and must not reset this one.
        val undoCueKey = "undo:$appWidgetId:${row.alarmId}@${row.scheduledAt}"
        // The next Undo on this card pops again.
        if (!undoOffered) WidgetSkipPop.reset(undoCueKey)
        // Keep Undo on its own occurrence: the home session expires after its configured window;
        // embedded panels retain their slots until the host ends the visit.
        if (undoOffered) {
            cardViews.setViewVisibility(R.id.widget_btn_skip, View.VISIBLE)
            cardViews.setTextViewText(R.id.widget_btn_skip_text, "Undo")
            cardViews.setTextColor(R.id.widget_btn_skip_text, actionColor)
            val undoLevel = actionLevel
            if (undoLevel != null) {
                cardViews.setImageViewResource(R.id.widget_btn_skip_icon, R.drawable.ic_widget_undo_level)
                cardViews.setInt(R.id.widget_btn_skip_icon, "setImageLevel", undoLevel)
            } else {
                cardViews.setImageViewResource(R.id.widget_btn_skip_icon, R.drawable.ic_widget_undo)
            }
            // Undo is a passing offer, so its chip stands out until the window ends. A running
            // action keeps the plain chip under its spinner.
            if (undoCue) {
                WidgetUndoCue.attach(cardViews, context.packageName,
                    undoCueFill(actionAccentArgb?.toInt() ?: categoryArgb),
                    pop = popVisible && WidgetSkipPop.firstShow(undoCueKey), style = config.undoStyle,
                    wide = actionsOverride == R.layout.widget_upnext_actions_wide,
                    countdown = WidgetUndoCue.countdown(moveUndo, WidgetCardSessions.undoDeadline(context, appWidgetId),
                        WidgetUndoTiming.millis(config.undoSeconds), WidgetMoveUndo.windowMillis(config.undoSeconds)))
            }
            val fillInUndo = Intent().apply {
                action = if (moveUndo != null) WidgetActionReceiver.ACTION_UNDO_MOVE
                    else WidgetActionReceiver.ACTION_UNDO_OCCURRENCE
                putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
                putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
                putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
                putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            cardViews.setOnClickFillInIntent(R.id.widget_btn_skip, fillInUndo)
        } else if ((row.status == WidgetCardStatus.ACTIVE)) {
            cardViews.setViewVisibility(R.id.widget_btn_skip, View.VISIBLE)
            val skipLevel = actionLevel
            if (skipLevel != null) {
                cardViews.setImageViewResource(R.id.widget_btn_skip_icon,
                    if (upNext) skipIcon else R.drawable.ic_widget_skip_level)
                cardViews.setInt(R.id.widget_btn_skip_icon, "setImageLevel", skipLevel)
                cardViews.setTextColor(R.id.widget_btn_skip_text, actionColor)
            }
            val fillInSkip = Intent().apply {
                action = WidgetActionReceiver.ACTION_SKIP_OCCURRENCE
                putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
                putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
                putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
                putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            cardViews.setOnClickFillInIntent(R.id.widget_btn_skip, fillInSkip)
        } else if (moment) {
            // Nothing to act on from the widget: the ringing screen and notification handle it.
            cardViews.setViewVisibility(R.id.widget_btn_skip, View.VISIBLE)
            cardViews.setTextViewText(R.id.widget_btn_skip_text,
                context.getString(if (ringing) R.string.widget_ringing else R.string.widget_done))
            cardViews.setImageViewResource(R.id.widget_btn_skip_icon,
                if (ringing) R.drawable.ic_alarm_notification else R.drawable.ic_widget_done_check)
            cardViews.setInt(R.id.widget_btn_skip_icon, "setColorFilter", momentArgb)
            cardViews.setTextColor(R.id.widget_btn_skip_text, momentArgb)
            cardViews.setBoolean(R.id.widget_btn_skip, "setEnabled", false)
        } else {
            cardViews.setViewVisibility(R.id.widget_btn_skip, View.VISIBLE)
            cardViews.setFloat(R.id.widget_btn_skip, "setAlpha", 0.4f)
        }

        // 4. Quick Adjust: the configured shortcut stays one tap away, while Adjust expands into the
        //    delay grid. The grid takes the action row's place rather than stacking above it, and
        //    the receiver closes it on a choice, on the close chip, or on its own.
        cardViews.setViewVisibility(R.id.widget_btn_add_30, if (adjustAvailable) View.VISIBLE else View.INVISIBLE)
        cardViews.setViewVisibility(R.id.widget_btn_adjust, if (adjustAvailable) View.VISIBLE else View.INVISIBLE)
        cardViews.setViewVisibility(R.id.widget_bottom_bar, if (adjustPickerOpen) View.GONE else View.VISIBLE)
        cardViews.setViewVisibility(
            R.id.widget_adjust_picker,
            if (adjustPickerOpen) View.VISIBLE else View.GONE,
        )

        if (adjustAvailable) {
            cardViews.setTextViewText(R.id.widget_btn_add_30_text, widgetAdjustmentLabel(quickLaterMinutes))
            val fillIn30 = Intent().apply {
                action = WidgetActionReceiver.ACTION_ADJUST_ALARM
                putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
                putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
                putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
                putExtra(WidgetActionReceiver.EXTRA_DELTA_MINUTES, quickLaterMinutes)
            }
            cardViews.setOnClickFillInIntent(R.id.widget_btn_add_30, fillIn30)

            val fillInOpenPicker = Intent().apply {
                action = WidgetActionReceiver.ACTION_OPEN_ADJUST_PICKER
                putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, row.alarmId)
                putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, row.scheduledAt)
                putExtra(WidgetActionReceiver.EXTRA_ALARM_REVISION, row.actionRevision)
                putExtra(
                    WidgetActionReceiver.EXTRA_EFFECTIVE_AT_EPOCH_MILLI,
                    row.effectiveAt,
                )
                putExtra(WidgetActionReceiver.EXTRA_ALARM_LABEL, row.label)
                row.nextScheduledAt?.let { putExtra(WidgetActionReceiver.EXTRA_NEXT_SCHEDULED_AT_EPOCH_MILLI, it) }
                actionAccentArgb?.let {
                    putExtra(WidgetActionReceiver.EXTRA_ACCENT_ARGB, it.toInt())
                }
            }
            cardViews.setOnClickFillInIntent(R.id.widget_btn_adjust, fillInOpenPicker)
        }

        // While Undo is on offer on the home screen, Adjust's chip is a tick that ends the wait now
        // (see WidgetActionReceiver.finishUndo). A panel holds its cards until it closes, so it has no wait.
        val finishUndo = undoCue && (WidgetCardSessions.undoDeadline(context, appWidgetId) != null ||
            (moveUndo != null && !WidgetCardSessions.isEmbeddedHost(context, appWidgetId)))
        cardViews.setImageViewResource(R.id.widget_btn_adjust_icon,
            if (finishUndo) R.drawable.ic_widget_check else R.drawable.ic_widget_more)
        if (finishUndo) {
            cardViews.setViewVisibility(R.id.widget_btn_adjust, View.VISIBLE)
            cardViews.setOnClickFillInIntent(R.id.widget_btn_adjust, Intent().apply {
                action = WidgetActionReceiver.ACTION_FINISH_UNDO
                putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
            })
        }
        // The tick already goes back to the first alarm, so the first-page chip makes way for it
        // (keeping its room, so the chips don't shift as the Undo comes and goes).
        val firstChipShown = laterPage && firstOnScreen && !finishUndo
        cardViews.setViewVisibility(R.id.widget_btn_first, when {
            firstChipShown -> View.VISIBLE
            laterPage -> View.INVISIBLE
            else -> View.GONE
        })
        cardViews.setInt(R.id.widget_btn_first_icon, "setColorFilter", actionColor)
        // In the stretched row the three shares narrow to make room for it, so the quick delay's
        // label gets back some of its side padding (Swipe deck's card is narrow enough to clip it).
        if (actionsOverride == R.layout.widget_upnext_actions_wide) {
            val sidePx = ((if (laterPage) WIDE_QUICK_TIGHT_PADDING_DP else QUICK_CHIP_PADDING_DP) *
                context.resources.displayMetrics.density).roundToInt()
            cardViews.setViewPadding(R.id.widget_btn_add_30_chip, sidePx, 0, sidePx, 0)
        }
        if (firstChipShown) {
            cardViews.setContentDescription(R.id.widget_btn_first, "Back to the first alarm")
            cardViews.setOnClickFillInIntent(R.id.widget_btn_first, Intent().apply {
                action = WidgetActionReceiver.ACTION_RETURN_FIRST
                putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
            })
        }

        cardViews.setViewVisibility(R.id.widget_adjust_tabs, if (adjustPickerOpen) View.VISIBLE else View.GONE)
        if (adjustPickerOpen) {
            WidgetAdjustPickerViews.bind(cardViews, appWidgetId, row.alarmId, row.scheduledAt,
                row.effectiveAt, row.actionRevision, actionColor, row.label, adjustments,
                nextScheduledAt = row.nextScheduledAt,
                gridWidthDp = pickerWidthDp ?: (cardWidthDp - 2f * maxOf(metrics.horizontalPaddingDp, PICKER_SIDE_DP)),
                chipHeightDp = pickerChipDp ?: WidgetAdjustPickerViews.INLINE_CHIP_DP,
                fontScale = context.resources.configuration.fontScale) { viewId, intent ->
                cardViews.setOnClickFillInIntent(viewId, intent)
            }
        }

        WidgetActionFeedbackViews.bind(cardViews, appWidgetId, row.alarmId, row.scheduledAt,
            canSkip = row.status != WidgetCardStatus.UNAVAILABLE, canAdjust = adjustAvailable,
            skipped = row.status == WidgetCardStatus.SKIPPED, moved = moveUndo != null,
            undoCue = undoCue, finishUndo = finishUndo, accent = actionColor, buttonSp = metrics.buttonSp,
            quickLaterMinutes = quickLaterMinutes,
            quickLaterAllowed = widgetAdjustmentAllowed(row.effectiveAt, quickLaterMinutes,
                System.currentTimeMillis(), row.nextScheduledAt))

        return cardViews
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 2

    override fun getItemId(position: Int): Long = pages.rows(position).firstOrNull()?.let {
        // A capacity change also changes the page layout, even when its first alarm is unchanged.
        items[it].stableId xor pages.rowsPerPage.toLong()
    } ?: position.toLong()

    override fun hasStableIds(): Boolean = true

    private data class CardMetrics(
        val timeSp: Float,
        val amPmSp: Float,
        val labelSp: Float,
        val pillSp: Float,
        val buttonSp: Float,
        /** Text size for the delay grid's chips, which are narrower than the action pills. */
        val adjustChipSp: Float,
        val horizontalPaddingDp: Float,
        val verticalPaddingDp: Float,
        val bottomPaddingDp: Float,
        val headerVisible: Boolean,
        val captionVisible: Boolean,
        /** False on a narrow card, where the chips sit on their own row under the clock. */
        val actionsInline: Boolean,
    )

    /**
     * Derives text sizes and paddings that are guaranteed to fit inside [cardHeightDp] tall and
     * [cardWidthDp] wide.
     *
     * The card has three rows: the header (icon and name), the clock row, and nothing else. The
     * clock row holds the time with its caption line (countdown, urgency caption, ↻ badge)
     * underneath, and the compact action chips on its right. RemoteViews cannot reflow, so height
     * and width each cap the clock and the smaller cap wins:
     *
     *  - height: whatever is left after the header, the caption line and the paddings;
     *  - width: whatever the chips leave, measured with Space Grotesk's real advance widths for
     *    the exact time string ([clockText]), so 4:30 gets bigger type than 12:30. Cards shown
     *    together pass the widest time among them, so they share one size (see [sharedClockText]).
     *
     * The layout gives the chips their natural width first and the clock column the rest, so a
     * misestimate can only cost the clock, never push a button off the card.
     *
     * [adjustPickerOpen] swaps the chips for the Later/Earlier tabs, hides the caption line and the
     * header, and puts the two delay-grid rows below the clock.
     */
    private fun cardMetrics(
        cardHeightDp: Float,
        cardWidthDp: Float,
        adjustPickerOpen: Boolean,
        hasProximityCaption: Boolean,
        clockText: String,
        quickLabel: String,
        hasRepeatBadge: Boolean,
        /** The chip back to the first alarm joins the row (see renderCard's laterPage). */
        firstChip: Boolean = false,
        /** What the open grid's third row adds ([WidgetAdjustPickerViews.THIRD_ROW_DP]), or 0. */
        pickerThirdRowDp: Float = 0f,
    ): CardMetrics {
        val displayMetrics = context.resources.displayMetrics
        val fontScale = (displayMetrics.scaledDensity / displayMetrics.density).coerceIn(0.85f, 2.2f)
        val dense = cardHeightDp < 108f

        val verticalPaddingDp = if (dense && adjustPickerOpen) 6f else if (dense) 8f else 12f
        val horizontalPaddingDp = if (dense) 12f else 14f
        // The label row gives up its height to the delay grid while the grid is open.
        val headerVisible = cardHeightDp >= HEADER_MIN_CARD_DP && !adjustPickerOpen

        val labelSp = minOf(HEADER_TEXT_SP, HEADER_ROW_DP * 0.9f / (LINE_HEIGHT_EM * fontScale))
        val headerDp = if (headerVisible) maxOf(HEADER_ROW_DP, labelSp * LINE_HEIGHT_EM * fontScale) else 0f
        val buttonSp = ACTION_TEXT_SP
        val adjustChipSp = if (dense) ADJUST_CHIP_TEXT_SP - 0.5f else ADJUST_CHIP_TEXT_SP
        var pillSp = if (dense) PILL_TEXT_SP - 0.5f else PILL_TEXT_SP
        val captionRowDp = if (adjustPickerOpen) 0f
            else CAPTION_MARGIN_DP + pillSp * CAPTION_LINE_EM * fontScale + PILL_VERTICAL_PADDING_DP * 2f
        val pickerTabsWidthDp = maxOf(108f, 9f * fontScale * 6.8f + 24f)
        val quickChipDp = maxOf(ACTION_CHIP_DP,
            buttonSp * fontScale * quickLabel.length * MANROPE_CHAR_EM + QUICK_CHIP_PADDING_DP * 2f)
        val baseActionsWidthDp = ACTION_SLOT_MARGIN_DP + ACTION_CHIP_DP * 2f + ACTION_GAP_DP * 2f + quickChipDp
        val actionsWidthDp = baseActionsWidthDp + if (firstChip) ACTION_CHIP_DP + ACTION_GAP_DP else 0f
        // The chips share the clock's row only when that still leaves the clock a real column; a
        // narrow card (a 2-cell widget) gives them their own row under the clock instead. The
        // first-page chip doesn't change that choice: Skip, the quick delay and Adjust stay where
        // they were on the first page, and the clock gives up the room.
        val actionsInline = adjustPickerOpen ||
            cardWidthDp - MIN_HORIZONTAL_PADDING_DP * 2f - baseActionsWidthDp >= MIN_CLOCK_COLUMN_DP
        val bottomDp = when {
            adjustPickerOpen -> ADJUST_ROW_DP * 2f + ADJUST_ROW_GAP_DP + pickerThirdRowDp
            actionsInline -> 0f
            else -> ACTION_CHIP_DP + ACTION_ROW_BELOW_MARGIN_DP
        }

        val bottomPaddingDp = verticalPaddingDp
        val fixedDp = verticalPaddingDp * 2f + headerDp + CLOCK_MARGIN_DP + captionRowDp +
            bottomDp + SPACER_MIN_DP + SAFETY_DP
        val heightClockSp = ((cardHeightDp - fixedDp) / (LINE_HEIGHT_EM * fontScale))
            .coerceIn(MIN_CLOCK_SP, MAX_CLOCK_SP)

        val clockEm = clockEm(clockText)
        val hasAmPm = !DateFormat.is24HourFormat(context)
        fun amPmSpFor(timeSp: Float) = (timeSp * AM_PM_RATIO).coerceIn(9f, 12f)
        fun amPmWidth(timeSp: Float) =
            if (hasAmPm) amPmSpFor(timeSp) * fontScale * AM_PM_EM + AM_PM_MARGIN_DP else 0f

        val trailingWidth = when {
            adjustPickerOpen -> pickerTabsWidthDp
            actionsInline -> actionsWidthDp
            else -> 0f
        }

        var horizontalPadding = horizontalPaddingDp
        fun clockColumnWidth() = (cardWidthDp - horizontalPadding * 2f - trailingWidth).coerceAtLeast(20f)
        fun clockWidth(timeSp: Float) = timeSp * fontScale * clockEm + amPmWidth(timeSp)

        // 1. Collapse the horizontal padding toward its floor before giving up type size.
        while (clockWidth(heightClockSp) > clockColumnWidth() && horizontalPadding > MIN_HORIZONTAL_PADDING_DP) {
            horizontalPadding -= 1f
        }
        // 2. Then shrink the clock to the column it actually has.
        var timeSp = heightClockSp
        while (timeSp > MIN_CLOCK_SP && clockWidth(timeSp) > clockColumnWidth()) {
            timeSp -= 0.5f
        }
        timeSp = timeSp.coerceAtLeast(MIN_CLOCK_SP)

        // The caption line shares the clock column. The countdown always shows; the urgency caption
        // only joins when the whole line fits, and the ↻ badge ellipsizes on its own.
        val pillWidthDp = pillSp * fontScale * PILL_CHARS * MANROPE_CHAR_EM + PILL_HORIZONTAL_PADDING_DP * 2f
        val captionWidthDp = CAPTION_TEXT_SP * fontScale * 10f * CAPTION_CHAR_EM + CAPTION_GAP_DP
        val badgeWidthDp = if (hasRepeatBadge) pillSp * fontScale * 4f * MANROPE_CHAR_EM + CAPTION_GAP_DP else 0f
        val captionVisible = !adjustPickerOpen && hasProximityCaption &&
            pillWidthDp + captionWidthDp + badgeWidthDp <= clockColumnWidth()
        if (pillWidthDp > clockColumnWidth()) pillSp = MIN_PILL_SP

        return CardMetrics(
            timeSp = timeSp,
            amPmSp = amPmSpFor(timeSp),
            labelSp = labelSp,
            pillSp = pillSp,
            buttonSp = buttonSp,
            adjustChipSp = adjustChipSp,
            horizontalPaddingDp = horizontalPadding,
            verticalPaddingDp = verticalPaddingDp,
            bottomPaddingDp = bottomPaddingDp,
            headerVisible = headerVisible,
            captionVisible = captionVisible,
            actionsInline = actionsInline,
        )
    }

    /** Width of a time string in em; the clock uses Space Grotesk's tabular digits. */
    private fun clockEm(text: String): Float = text.sumOf { ch ->
        (if (ch.isDigit()) CLOCK_DIGIT_EM else CLOCK_COLON_EM).toDouble()
    }.toFloat()

    private fun applyCardMetrics(cardViews: RemoteViews, metrics: CardMetrics, cardBodyId: Int) {
        val density = context.resources.displayMetrics.density
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // The hairline spans exactly the content column.
            cardViews.setViewLayoutMargin(R.id.widget_card_divider, RemoteViews.MARGIN_LEFT,
                metrics.horizontalPaddingDp, TypedValue.COMPLEX_UNIT_DIP)
            cardViews.setViewLayoutMargin(R.id.widget_card_divider, RemoteViews.MARGIN_RIGHT,
                metrics.horizontalPaddingDp, TypedValue.COMPLEX_UNIT_DIP)
        }
        val horizontalPaddingPx = (metrics.horizontalPaddingDp * density).roundToInt()
        val verticalPaddingPx = (metrics.verticalPaddingDp * density).roundToInt()
        val bottomPaddingPx = (metrics.bottomPaddingDp * density).roundToInt()

        cardViews.setViewPadding(
            cardBodyId,
            horizontalPaddingPx,
            verticalPaddingPx,
            horizontalPaddingPx,
            bottomPaddingPx,
        )
        cardViews.setTextViewTextSize(R.id.widget_alarm_time, TypedValue.COMPLEX_UNIT_SP, metrics.timeSp)
        cardViews.setTextViewTextSize(R.id.widget_alarm_time_highlight, TypedValue.COMPLEX_UNIT_SP, metrics.timeSp)
        cardViews.setTextViewTextSize(R.id.widget_alarm_am_pm, TypedValue.COMPLEX_UNIT_SP, metrics.amPmSp)
        cardViews.setTextViewTextSize(R.id.widget_alarm_label, TypedValue.COMPLEX_UNIT_SP, metrics.labelSp)
        cardViews.setTextViewTextSize(R.id.widget_countdown_pill, TypedValue.COMPLEX_UNIT_SP, metrics.pillSp)
        cardViews.setTextViewTextSize(R.id.widget_countdown_live, TypedValue.COMPLEX_UNIT_SP, metrics.pillSp)
        cardViews.setTextViewTextSize(R.id.widget_btn_skip_text, TypedValue.COMPLEX_UNIT_SP, metrics.buttonSp)
        cardViews.setTextViewTextSize(R.id.widget_skip_label_space, TypedValue.COMPLEX_UNIT_SP, metrics.buttonSp)
        cardViews.setTextViewTextSize(R.id.widget_btn_add_30_text, TypedValue.COMPLEX_UNIT_SP, metrics.buttonSp)
        for (viewId in WidgetAdjustPickerViews.rowOptions) {
            cardViews.setTextViewTextSize(viewId, TypedValue.COMPLEX_UNIT_SP, metrics.adjustChipSp)
        }
        cardViews.setViewVisibility(
            R.id.widget_header_row,
            if (metrics.headerVisible) View.VISIBLE else View.GONE,
        )
        // Content centres only when it all shares the clock row; chips or the delay grid below the
        // clock keep the spare height between them and the clock instead.
        val centred = metrics.actionsInline && metrics.headerVisible
        cardViews.setViewVisibility(R.id.widget_card_top_space, if (centred) View.VISIBLE else View.GONE)
    }

    private fun formatCountdown(duration: Duration): String {
        if (duration.isNegative || duration.isZero) return "Now"
        val totalMinutes = duration.toMinutes()
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60

        return when {
            hours > 24 -> {
                val days = hours / 24
                val remHours = hours % 24
                "In ${days}d ${remHours}h"
            }
            hours > 0 -> "In ${hours}h ${minutes}m"
            minutes > 0 -> "In ${minutes}m"
            else -> "In < 1m"
        }
    }

    private companion object {
        /** Roboto ascent+descent as a multiple of the font size. */
        const val LINE_HEIGHT_EM = 1.17f
        const val HEADER_ROW_DP = 24f

        /** The card's icon badge frame (widget_stack_card_item). */
        const val CARD_BADGE_DP = 24f

        /** A pill keeps the alarm's own colour until Time-aware's urgency takes over inside the hour. */
        const val CATEGORY_PILL_MINUTES = 60L
        const val CATEGORY_PILL_ALPHA = 64
        const val HEADER_TEXT_SP = 12f
        const val CLOCK_MARGIN_DP = 2f

        /** Height of one delay-grid chip row, and the gap between the grid's two rows. */
        const val ADJUST_ROW_DP = 24f
        const val ADJUST_ROW_GAP_DP = 4f
        const val ADJUST_CHIP_TEXT_SP = 9f
        /** The widest card padding beside an open grid (art designs), for sizing its values. */
        const val PICKER_SIDE_DP = 18f
        /** The gap above the grid's second row (widget_upnext_timeline_card). */
        const val TIMELINE_PICKER_ROW_GAP_DP = 4f
        /** The grid's chips (widget_upnext_timeline_card). */
        const val TIMELINE_PICKER_CHIP_DP = 24f

        /** Shortest card that still shows the header label row. */
        const val HEADER_MIN_CARD_DP = 92f

        /** Compact action chips beside the clock (see widget_action_row_icons). */
        const val ACTION_TEXT_SP = 10f
        const val ACTION_CHIP_DP = 28f
        const val ACTION_GAP_DP = 4f
        const val ACTION_SLOT_MARGIN_DP = 6f
        const val ACTION_ROW_BELOW_MARGIN_DP = 4f

        /** Narrowest clock column worth keeping beside the chips ("12:30 PM" at a readable size). */
        const val MIN_CLOCK_COLUMN_DP = 84f
        const val QUICK_CHIP_PADDING_DP = 7f
        /** The quick delay's side padding in the stretched row when the first-page chip joins it. */
        const val WIDE_QUICK_TIGHT_PADDING_DP = 2f

        /** Space Grotesk tabular digit and colon advances, and Manrope's average glyph, in em. */
        const val CLOCK_DIGIT_EM = 0.66f
        const val CLOCK_COLON_EM = 0.27f
        const val MANROPE_CHAR_EM = 0.62f
        const val AM_PM_EM = 1.5f
        const val AM_PM_MARGIN_DP = 3f

        /** The caption line under the clock: countdown pill, urgency caption and ↻ badge. */
        const val CAPTION_MARGIN_DP = 3f
        const val CAPTION_LINE_EM = 1.37f
        const val CAPTION_TEXT_SP = 8f
        const val CAPTION_CHAR_EM = 0.78f
        const val CAPTION_GAP_DP = 5f
        const val PILL_VERTICAL_PADDING_DP = 2f
        const val PILL_HORIZONTAL_PADDING_DP = 7f
        /** "In 13h 59m", the longest ordinary countdown. */
        const val PILL_CHARS = 10f
        const val SPACER_MIN_DP = 2f

        val DEFAULT_ACTION_COLOR = 0xFF7CC6FF.toInt()
        val CALM_RESTING_COLOR = 0xE6FFFFFF.toInt()

        /** Slack for rounding and font metrics differences between devices. */
        const val SAFETY_DP = 4f
        const val MIN_CLOCK_SP = 15f
        const val MAX_CLOCK_SP = 34f
        const val AM_PM_RATIO = 12f / 28f
        const val PILL_TEXT_SP = 10f

        /** Focus: side padding, everything but the hero (top/bottom padding, header, caption, bar,
         *  buttons, margins), the "then" row, and the hero's size range. */
        const val FOCUS_SIDE_DP = 14f
        const val FOCUS_FIXED_DP = 12f + 10f + 24f + 2f + 14f + 12f + 44f + 4f
        const val FOCUS_THEN_DP = 26f
        const val FOCUS_MIN_HERO_SP = 28f
        const val FOCUS_MAX_HERO_SP = 58f
        /** Width of the widest ordinary countdown ("12h 59m") in em, units at 0.42. */
        const val FOCUS_HERO_EM = 3.2f
        /** Width of the widest status word ("Skipped") in em, with room to spare. */
        const val FOCUS_WORD_EM = 4.3f
        const val FOCUS_THEN_LABEL_DP = 30f
        /** A chip's side padding plus the gap before it, and Google Sans' average 11sp glyph. */
        const val FOCUS_THEN_CHIP_PADDING_DP = 23f
        const val FOCUS_THEN_CHAR_DP = 6.4f

        /** Next 12 hours: header and strip above the card, the "then" line below, their sides. */
        const val NEXT12_TOP_DP = 10f + 22f + 34f
        const val NEXT12_STRIP_DP = 34f
        const val NEXT12_THEN_DP = 30f
        const val NEXT12_BOTTOM_DP = 8f
        const val NEXT12_MIN_CARD_DP = 96f
        const val NEXT12_SIDE_DP = 14f
        val NEXT12_ZONE_IDS = intArrayOf(
            R.id.widget_next12_zone_0, R.id.widget_next12_zone_1, R.id.widget_next12_zone_2,
            R.id.widget_next12_zone_3, R.id.widget_next12_zone_4, R.id.widget_next12_zone_5,
            R.id.widget_next12_zone_6, R.id.widget_next12_zone_7, R.id.widget_next12_zone_8,
            R.id.widget_next12_zone_9, R.id.widget_next12_zone_10, R.id.widget_next12_zone_11,
        )

        /**
         * Timeline: the rail column and right padding; the "now" line above the card (its ring's
         * centre) and the padding below; the gap line above the rows; the card's top padding and
         * everything in it but the clock and name (label margin, chips and their margin, slack).
         */
        const val TIMELINE_RAIL_DP = 44f
        const val TIMELINE_RAIL_IMAGE_DP = 12f
        const val TIMELINE_SIDE_DP = 14f
        const val TIMELINE_TOP_DP = 8f + 16f + 2f
        const val TIMELINE_NOW_Y_DP = 8f + 8f
        const val TIMELINE_BOTTOM_DP = 8f
        const val TIMELINE_GAP_DP = 14f
        const val TIMELINE_CARD_TOP_PAD_DP = 2f
        const val TIMELINE_CARD_FIXED_DP = TIMELINE_CARD_TOP_PAD_DP + 1f + 5f + ACTION_CHIP_DP + 2f
        const val TIMELINE_LABEL_SP = 12f
        const val TIMELINE_LABEL_LINE_EM = 1.34f
        /** The clock's line height without font padding (a 30sp clock measured 35.3dp). */
        const val TIMELINE_CLOCK_LINE_EM = 1.18f
        const val TIMELINE_MIN_CLOCK_SP = 18f
        /** The clock size rows are planned under; spare height then grows it. */
        const val TIMELINE_COMFORT_CLOCK_SP = 24f
        const val TIMELINE_MAX_CLOCK_SP = 30f
        const val TIMELINE_MIN_CARD_DP = TIMELINE_CARD_FIXED_DP + TIMELINE_LABEL_SP * TIMELINE_LABEL_LINE_EM +
            TIMELINE_MIN_CLOCK_SP * TIMELINE_CLOCK_LINE_EM
        const val TIMELINE_AM_PM_SP = 10f
        /** The time left: its size, "in 1h 32m" as the usual length, Google Sans' average glyph. */
        const val TIMELINE_COUNTDOWN_SP = 11f
        const val TIMELINE_COUNTDOWN_CHARS = 9
        const val TIMELINE_CHAR_EM = 0.56f
        const val TIMELINE_COUNTDOWN_GAP_DP = 8f

        /**
         * Today: header, bar and chips above the card (top padding, header, bar with its margin,
         * chips with theirs, card margin), the "then" line below, the bottom padding without it,
         * the sides, and the chips' sizes (padding, Google Sans' average 10sp glyph, gap, "+N").
         */
        const val TODAY_TOP_DP = 12f + 16f + 6f + 4f + 7f + 22f + 3f
        const val TODAY_THEN_DP = 26f
        const val TODAY_BOTTOM_DP = 8f
        const val TODAY_MIN_CARD_DP = 96f
        const val TODAY_SIDE_DP = 14f
        const val TODAY_CHIP_PADDING_DP = 16f
        const val TODAY_CHIP_CHAR_DP = 5.6f
        const val TODAY_CHIP_GAP_DP = 5f
        const val TODAY_MORE_CHIP_DP = 30f
        val TODAY_MISSED_ARGB = 0xFFF2C26B.toInt()
        val TODAY_CHIP_IDS = intArrayOf(
            R.id.widget_today_chip_0, R.id.widget_today_chip_1, R.id.widget_today_chip_2,
            R.id.widget_today_chip_3, R.id.widget_today_chip_4,
        )

        /** Deck's front card: sides, name, the time-left pill (and its padding and gap), AM/PM. */
        const val DECK_SIDE_DP = 14f
        const val DECK_LABEL_SP = 12.5f
        const val DECK_PILL_SP = 10f
        const val DECK_PILL_EXTRA_DP = 16f + 10f
        const val DECK_AM_PM_SP = 14f
        const val DECK_AM_PM_RATIO = 0.32f

        /** Up Next rows: a later alarm's time, and the smaller word that replaces it once it is past. */
        const val ROW_TIME_SP = 15f
        const val ROW_STATE_SP = 11f
        const val ROW_TIME_ARGB = 0xF2FFFFFF.toInt()

        /**
         * Narrowest horizontal padding the middle row may collapse to while making room. Kept close
         * to the base padding: the card reads as cramped long before the row actually collides, so
         * the clock gives up size before the content is allowed to touch the glass.
         */
        const val MIN_HORIZONTAL_PADDING_DP = 9f

        /** Floor for the countdown pill and live chronometer so they stay legible. */
        const val MIN_PILL_SP = 8.5f

        // The art designs' page (widget_upnext_art): paddings, its header, the "then" row with the
        // chips, and what the delay grid takes while open (tabs and two chip rows).
        const val ART_SIDE_DP = 14f
        /** A colour design's name as a tap target: this much around its letters, and at least this size each way. */
        const val NAME_TAP_PAD_DP = 8f
        const val NAME_TAP_MIN_DP = 44f
        const val ART_TOP_DP = 12f
        const val ART_BOTTOM_DP = 10f
        const val ART_HEADER_DP = 20f
        const val ART_BOTTOM_ROW_DP = 28f + 4f
        const val ART_PICKER_DP = 24f + 52f + 4f
        const val ART_STRIP_DP = 24f

        /** A scene under the time (Metro, Pillars); shorter than the least, the page goes without. */
        const val ART_MIN_SCENE_DP = 40f
        const val ART_MAX_SCENE_DP = 84f
        const val ART_METRO_SCENE_DP = 62f

        /** Glass kept above and below Bokeh's time for its light. */
        const val ART_BOKEH_MARGIN_DP = 22f

        /** How much of a design's colour stays behind the open delay grid. */
        const val ART_PICKER_DIM = 0.22f

        /** Stained glass: its side panes, and the lead between them. */
        const val ART_STAINED_PANES = 3
        const val ART_STAINED_COLUMN_DP = 58f

        /** Capsule's glass is drawn at this share of the screen's density. */
        const val ART_GLASS_SCALE = 0.45f

        /** The tallest Capsule's time box (and so its capsule) grows, in dp. */
        const val ART_CAPSULE_HERO_DP = 92f

        /** Capsule: what the countdown keeps of its line, and how far apart the small capsules sit. */
        const val ART_COUNTDOWN_ROOM_DP = 80f
        const val ART_PILL_PITCH_DP = 49f

        /** The delay grid's tabs, which open above the time. */
        const val ART_TABS_DP = 24f

        /** Block's fill is a mask at this share of the screen's density. */
        const val ART_BLOCK_SCALE = 0.6f

        /** The colour designs' shapes are drawn at this share of the screen's density. */
        const val COLOUR_SCALE = 0.65f

        /** The most of a page's share its word masks may take; any words beyond it go into the picture. */
        const val COLOUR_INK_SHARE = 0.6f

        /** The density the colour designs are drawn at only to list their words (dp coordinates don't change). */
        const val COLOUR_WORDS_UNIT = 0.1f

        /**
         * Words of one colour share a mask while it holds at most this many bytes of empty space:
         * every mask costs about 220 bytes of instructions in the update, on each of 20 pages.
         */
        const val COLOUR_INK_MERGE_BYTES = 3 * 16 * 1024

        /** Android copies a picture up to this size into a widget update itself (Parcel's blob limit). */
        const val BLOB_INPLACE_BYTES = 16 * 1024

        /** The drafts end their buttons 12dp from the right edge. */
        const val COLOUR_RIGHT_DP = 12f

        /** The art page's bottom row is 28dp tall; its buttons sit in its middle. */
        const val ART_ACTION_ROW_DP = 28f
        const val ART_ACTION_CHIP_DP = 28f

        /** Colour tiles' column of small tiles, how many it holds and the gap between them. */
        const val ART_TILE_COLUMN_DP = 58f
        const val ART_TILES = 3
        const val ART_TILE_GAP_DP = 5f

        /** The room Fill column's column takes down the left. */
        const val ART_RAIL_DP = 48f

        /** Battery's band under the countdown, and its cells. */
        const val ART_BATTERY_DP = 38f
        const val ART_BATTERY_CELLS = 12
        const val ART_SPOT_WIDTH_DP = 48f
        const val ART_SPOT_HEIGHT_DP = 26f
        const val ART_LABEL_SP = 12f
        const val ART_TITLE_SP = 13.5f
        const val ART_CAPTION_SP = 12f
        const val ART_AM_PM_SP = 13f

        /** Google Sans's line height as a multiple of its size. */
        const val ART_TEXT_LINE_EM = 1.34f
        const val ART_MIN_CLOCK_SP = 24f
        const val ART_MAX_CLOCK_SP = 64f

        /** A design's full-colour picture of the time is drawn at this share of the screen's density. */
        const val ART_INK_SCALE = 0.8f
        const val ART_MIN_HERO_DP = 36f

        /** Cascade: each following time's size as a share of the first. */
        val ART_CASCADE_RATIOS = listOf(0.6f, 0.42f)
        const val ART_ROW_GAP_DP = 3f

        /** Each line of the next alarms: the line, its time and its name. */
        /** Each label on a scene: the frame whose padding places it, and its text. */
        val ART_SPOTS = listOf(
            intArrayOf(R.id.widget_art_spot_1, R.id.widget_art_spot_1_text),
            intArrayOf(R.id.widget_art_spot_2, R.id.widget_art_spot_2_text),
            intArrayOf(R.id.widget_art_spot_3, R.id.widget_art_spot_3_text),
            intArrayOf(R.id.widget_art_spot_4, R.id.widget_art_spot_4_text),
        )

        val ART_ROWS = listOf(
            intArrayOf(R.id.widget_art_row_1, R.id.widget_art_row_1_time, R.id.widget_art_row_1_name),
            intArrayOf(R.id.widget_art_row_2, R.id.widget_art_row_2_time, R.id.widget_art_row_2_name),
        )
    }
}
