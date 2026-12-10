package com.rohitvarma.ringwise.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.mobile.MainActivity
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentPreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmController
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmRow
import com.rohitvarma.ringwise.mobile.scheduleSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private const val WIDGET_LOG_TAG = "RingwiseWidget"

/** How long the press pulse stays visible. Short enough to feel like a tap, not a flash. */
private const val TAP_FLASH_MILLIS = 140L

object RingwiseWidgetUpdater {

    private val renderLock = Any()
    private val widgetScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** When the user last flipped each tap-to-flip widget to another page (wall clock). */
    private val flippedAt = java.util.concurrent.ConcurrentHashMap<Int, Long>()

    /**
     * The deadline of each widget's pending timed return (elapsed realtime), to tell it from an
     * older one; [RETURN_CANCELLED] once it was called off. No entry means nothing is known, as
     * after a restart.
     */
    private val returnDueAt = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private const val RETURN_CANCELLED = -1L

    /**
     * Flips a tap-to-flip widget to [target] and sets its timed return. Under the same lock as a
     * full redraw, so the redraw either finishes first or sees this flip as newer than itself;
     * it can never write its own page or return over this one halfway through.
     */
    fun flipTo(context: Context, appWidgetId: Int, target: Int, returnMillis: Long) = synchronized(renderLock) {
        flippedAt[appWidgetId] = System.currentTimeMillis()
        WidgetPreferences(context).setPageIndex(appWidgetId, target)
        // Set the return first: the update below draws its line, which starts again with every
        // flip, as the return does.
        scheduleFlipReturn(context, appWidgetId, returnMillis, line = target != 0)
        val views = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
        val window = withWindowFor(context, appWidgetId, target, views)
        views.setInt(R.id.widget_flipper, "setDisplayedChild", target)
        if (partiallyUpdate(context, appWidgetId, views) && window != null) rememberWindow(appWidgetId, window)
    }

    /**
     * The first-page chip: back to the first alarm now. Counts as a flip, so a redraw asked for
     * before the tap cannot put a later page (or a moved alarm's page) back over it.
     */
    fun flipToFirst(context: Context, appWidgetId: Int) = synchronized(renderLock) {
        flippedAt[appWidgetId] = System.currentTimeMillis()
        returnToFirstPage(context, appWidgetId)
    }
    private val delayedRefreshes = mutableMapOf<String, kotlinx.coroutines.Job>()

    /**
     * One pending refresh per [tag]; a later request with the same tag replaces the earlier one.
     * Timed refreshes (Undo expiry, the end of a done moment, an alarm's due moment) only change
     * which cards show, so they reload the card collection directly (tens of milliseconds)
     * rather than rebuilding every widget (seconds).
     */
    @Synchronized
    fun refreshAllAfter(context: Context, delayMillis: Long, tag: String) {
        val applicationContext = context.applicationContext
        delayedRefreshes.remove(tag)?.cancel()
        delayedRefreshes[tag] = widgetScope.launch {
            kotlinx.coroutines.delay(delayMillis + 150)
            refreshCardsNow(applicationContext)
        }
    }

    private suspend fun refreshCardsNow(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val prefs = WidgetPreferences(context)
        for (compact in listOf(true, false)) {
            val ids = if (compact) RingwiseWidgetKinds.collectionWidgetIds(context, manager)
                else manager.getAppWidgetIds(ComponentName(context, RingwiseHeroWidgetProvider::class.java))
            for (id in ids) {
                val layout = WidgetCollectionLayout.read(context, id, prefs.load(id))
                // A redraw held back during an Undo is owed in full; it stands in for this one.
                if (compact && layout.viewportHeightDp >= 60f && !heldRedrawOwed.contains(id)) {
                    refreshAlarmCollection(context, id, reloadCards = true, refreshGlass = true)
                } else {
                    updateWidget(context, manager, id, isCompact = compact).join()
                }
            }
        }
    }
    private val flipReturnJobs = java.util.concurrent.ConcurrentHashMap<Int, Job>()
    private val skipUndoJobs = java.util.concurrent.ConcurrentHashMap<Int, Job>()
    private val tapFlashJobs = java.util.concurrent.ConcurrentHashMap<Int, Job>()
    private val adjustPickerCloseJobs = java.util.concurrent.ConcurrentHashMap<Int, Job>()

    /** Repaint time on the current cards without closing Adjust, ending Undo or moving a page. */
    internal suspend fun refreshVisibleCountdowns(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val prefs = WidgetPreferences(context)
        for (compact in listOf(true, false)) {
            val ids = if (compact) RingwiseWidgetKinds.collectionWidgetIds(context, manager)
                else manager.getAppWidgetIds(ComponentName(context, RingwiseHeroWidgetProvider::class.java))
            for (id in ids) {
                val config = prefs.load(id)
                if ((!config.showCountdown && !config.timeAware) || !WidgetCardSessions.isHostVisible(context, id)) continue
                val layout = WidgetCollectionLayout.read(context, id, config)
                if (compact && layout.viewportHeightDp >= 60f) {
                    refreshAlarmCollection(context, id, refreshGlass = true)
                } else {
                    updateWidget(context, manager, id, isCompact = compact).join()
                }
            }
        }
    }

    /**
     * [afterReschedule]: asked for by the reconciler after alarms were rescheduled. A move's result
     * redraw reads the same committed alarms, so it may stand in for this one (see [moveRedrawCover]).
     */
    fun updateAllWidgets(context: Context, afterReschedule: Boolean = false) {
        val applicationContext = context.applicationContext
        val queuedAt = android.os.SystemClock.elapsedRealtime()
        val requestedAt = System.currentTimeMillis()
        widgetScope.launch {
            val appWidgetManager = AppWidgetManager.getInstance(applicationContext)
            val heroComponent = ComponentName(applicationContext, RingwiseHeroWidgetProvider::class.java)

            val heroIds = appWidgetManager.getAppWidgetIds(heroComponent)
            // Glance and Up Next share the collection pipeline.
            val compactIds = RingwiseWidgetKinds.collectionWidgetIds(applicationContext, appWidgetManager)
            val allIds = heroIds + compactIds
            if (allIds.isEmpty()) return@launch

            val database = AlarmRuntime.database(applicationContext)
            val upcomingQueue = runCatching {
                UpcomingAlarmController(applicationContext, database).load(limit = 5)
            }.getOrDefault(emptyList())

            val theme = AppThemePreferences(applicationContext).load()
            val prefs = WidgetPreferences(applicationContext)
            val wallpaperHarmony = WidgetWallpaperHarmony.fromSystem(applicationContext)

            heroIds.forEach { id ->
                updateSingleWidget(
                    context = applicationContext,
                    appWidgetManager = appWidgetManager,
                    appWidgetId = id,
                    isCompact = false,
                    upcomingQueue = upcomingQueue,
                    config = prefs.load(id),
                    theme = theme,
                    wallpaperHarmony = wallpaperHarmony,
                )
            }

            compactIds.forEach { id ->
                updateSingleWidget(
                    context = applicationContext,
                    appWidgetManager = appWidgetManager,
                    appWidgetId = id,
                    isCompact = true,
                    upcomingQueue = upcomingQueue,
                    config = prefs.load(id),
                    theme = theme,
                    wallpaperHarmony = wallpaperHarmony,
                    requestedAt = requestedAt,
                    coverable = afterReschedule,
                )
            }

            android.util.Log.d(
                WIDGET_LOG_TAG,
                "updateAllWidgets for ${allIds.size} widget(s) took " +
                    "${android.os.SystemClock.elapsedRealtime() - queuedAt}ms",
            )
        }
    }

    fun updateWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        isCompact: Boolean,
    ): Job {
        val applicationContext = context.applicationContext
        val requestedAt = System.currentTimeMillis()
        return widgetScope.launch {
            val startedAt = android.os.SystemClock.elapsedRealtime()
            val database = AlarmRuntime.database(applicationContext)
            val upcomingQueue = runCatching {
                UpcomingAlarmController(applicationContext, database).load(limit = 5)
            }.getOrDefault(emptyList())

            val theme = AppThemePreferences(applicationContext).load()
            val prefs = WidgetPreferences(applicationContext)
            val wallpaperHarmony = WidgetWallpaperHarmony.fromSystem(applicationContext)

            updateSingleWidget(
                context = applicationContext,
                appWidgetManager = appWidgetManager,
                appWidgetId = appWidgetId,
                isCompact = isCompact,
                upcomingQueue = upcomingQueue,
                config = prefs.load(appWidgetId),
                theme = theme,
                wallpaperHarmony = wallpaperHarmony,
                requestedAt = requestedAt,
            )
            android.util.Log.d(
                "RingwiseWidget",
                "full update widget=$appWidgetId in " +
                    "${android.os.SystemClock.elapsedRealtime() - startedAt}ms",
            )
        }
    }

    /**
     * Shows Later as a root-level overlay, bypassing the launcher's delayed collection refresh.
     *
     * Pixel Launcher batches `notifyAppWidgetViewDataChanged` for roughly 500 ms. Root partial
     * updates are delivered immediately, so the overlay duplicates only the transient time/grid UI
     * while the real alarm cards remain mounted underneath it.
     */
    fun showAdjustPicker(
        context: Context,
        appWidgetId: Int,
        alarmId: String,
        scheduledAtEpochMilli: Long,
        effectiveAtEpochMilli: Long,
        alarmRevision: Long,
        accentArgb: Int?,
        alarmLabel: String,
        nextScheduledAt: Long? = null,
    ) = synchronized(renderLock) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return@synchronized
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val applicationContext = context.applicationContext

        // Expanded launchers and freeform hosts may show several rows. The picker is rendered by
        // the tapped row itself; a root overlay would anchor the options to the bottom of the whole
        // tall widget and make a first-row tap appear inside the third row.
        if (usesInlineAdjustPicker(applicationContext, appWidgetId)) {
            refreshAlarmCollection(applicationContext, appWidgetId)
            android.util.Log.d(
                WIDGET_LOG_TAG,
                "inline adjust picker shown widget=$appWidgetId in " +
                    "${android.os.SystemClock.elapsedRealtime() - startedAt}ms",
            )
            return@synchronized
        }

        val panel = OverlayPanel(alarmId, scheduledAtEpochMilli, effectiveAtEpochMilli, alarmRevision,
            accentArgb, alarmLabel, nextScheduledAt)
        overlayPanels[appWidgetId] = panel
        val views = RemoteViews(applicationContext.packageName, R.layout.widget_compact_alarm)
        bindOverlayPanel(applicationContext, appWidgetId, views, panel)

        partiallyUpdate(applicationContext, appWidgetId, views)
        android.util.Log.d(
            WIDGET_LOG_TAG,
            "adjust overlay shown widget=$appWidgetId in " +
                "${android.os.SystemClock.elapsedRealtime() - startedAt}ms",
        )
    }

    /** The overlay's time with a smaller, dimmer AM/PM after it (the layout's 10sp beside 24sp). */
    internal fun overlayTimeText(time: String, amPm: String): CharSequence =
        android.text.SpannableString("$time\u00A0$amPm").apply {
            val start = time.length
            setSpan(android.text.style.RelativeSizeSpan(0.42f), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.ForegroundColorSpan(0xB3FFFFFF.toInt()), start, length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

    /** What the overlay Later panel was opened with, kept so a full redraw can draw it again. */
    private data class OverlayPanel(val alarmId: String, val scheduledAtEpochMilli: Long,
        val effectiveAtEpochMilli: Long, val alarmRevision: Long, val accentArgb: Int?,
        val alarmLabel: String, val nextScheduledAt: Long?)

    private val overlayPanels = java.util.concurrent.ConcurrentHashMap<Int, OverlayPanel>()

    /**
     * Puts the whole overlay Later panel into [views]: it hides the cards and shows the panel with
     * its time, its choices and their taps. Opening the panel and a full redraw that keeps it both
     * use this, because a full update must describe the widget completely: a launcher that builds
     * the widget afresh from it has nothing older to fall back on.
     */
    private fun bindOverlayPanel(applicationContext: Context, appWidgetId: Int, views: RemoteViews, panel: OverlayPanel) {
        views.setViewVisibility(R.id.widget_list_view, View.GONE)
        views.setViewVisibility(R.id.widget_flipper, View.GONE)
        views.setViewVisibility(R.id.widget_empty_container, View.GONE)
        views.setViewVisibility(R.id.widget_adjust_overlay, View.VISIBLE)
        views.setViewVisibility(R.id.widget_tap_flash, View.GONE)

        val effectiveAt = Instant.ofEpochMilli(panel.effectiveAtEpochMilli)
        val zonedTime = effectiveAt.atZone(ZoneId.systemDefault())
        if (DateFormat.is24HourFormat(applicationContext)) {
            views.setTextViewText(
                R.id.widget_overlay_alarm_time,
                WidgetClockText.format(zonedTime, is24Hour = true),
            )
            views.setViewVisibility(R.id.widget_overlay_alarm_am_pm, View.GONE)
        } else {
            // AM/PM rides in the time's own text, so it stays beside the digits as the time
            // shrinks to leave the tabs their room on a narrow widget.
            views.setTextViewText(R.id.widget_overlay_alarm_time, overlayTimeText(
                WidgetClockText.format(zonedTime, is24Hour = false),
                zonedTime.format(DateTimeFormatter.ofPattern("a", Locale.getDefault())).uppercase(),
            ))
            views.setViewVisibility(R.id.widget_overlay_alarm_am_pm, View.GONE)
        }
        views.setViewVisibility(R.id.widget_overlay_countdown, View.GONE)
        val adjustments = WidgetAdjustmentPreferences(applicationContext).load()
        val layout = WidgetCollectionLayout.read(applicationContext, appWidgetId,
            WidgetPreferences(applicationContext).load(appWidgetId))
        val is24Hour = DateFormat.is24HourFormat(applicationContext)
        val mode = WidgetAdjustPickerState.mode(appWidgetId, panel.alarmId, panel.scheduledAtEpochMilli)
        WidgetAdjustPickerViews.sizeOverlay(views, layout.widthDp, layout.surfaceHeightDp,
            WidgetClockText.format(zonedTime, is24Hour),
            if (is24Hour) null else zonedTime.format(DateTimeFormatter.ofPattern("a", Locale.getDefault())).uppercase(),
            label = panel.alarmLabel,
            mode = mode, laterChoices = adjustments.laterMinutes.size,
            fontScale = applicationContext.resources.configuration.fontScale)
        WidgetAdjustPickerViews.bind(views, appWidgetId, panel.alarmId, panel.scheduledAtEpochMilli,
            panel.effectiveAtEpochMilli, panel.alarmRevision, panel.accentArgb ?: 0xFF7CC6FF.toInt(),
            panel.alarmLabel, adjustments, overlay = true,
            nextScheduledAt = panel.nextScheduledAt,
            gridWidthDp = WidgetAdjustPickerViews.overlayGridWidthDp(layout.widthDp),
            chipHeightDp = WidgetAdjustPickerViews.overlayChipDp,
            fontScale = applicationContext.resources.configuration.fontScale) { viewId, action ->
            val pending = action?.let {
                it.setClass(applicationContext, WidgetActionReceiver::class.java)
                it.data = android.net.Uri.Builder().scheme("ringwise-widget").authority("adjust-picker")
                    .appendPath(appWidgetId.toString()).appendPath(panel.alarmId)
                    .appendPath(panel.alarmRevision.toString()).appendPath(panel.scheduledAtEpochMilli.toString())
                    .appendPath(it.action).appendPath(it.getStringExtra(WidgetActionReceiver.EXTRA_ADJUST_MODE) ?: "")
                    .appendPath(it.getIntExtra(WidgetActionReceiver.EXTRA_DELTA_MINUTES, 0).toString()).build()
                PendingIntent.getBroadcast(applicationContext, viewId, it,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            views.setOnClickPendingIntent(viewId, pending)
        }
    }

    /** Restores the normal alarm rows through the host's immediate presentation path. */
    fun hideAdjustPicker(context: Context, appWidgetId: Int) = synchronized(renderLock) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return@synchronized
        val applicationContext = context.applicationContext

        if (usesInlineAdjustPicker(applicationContext, appWidgetId)) {
            refreshAlarmCollection(applicationContext, appWidgetId)
            return@synchronized
        }

        overlayPanels.remove(appWidgetId)
        val tapToFlip = WidgetPreferences(applicationContext).load(appWidgetId).navigationMode ==
            WidgetNavigationMode.TAP_FLIP
        val views = RemoteViews(applicationContext.packageName, R.layout.widget_compact_alarm).apply {
            setViewVisibility(R.id.widget_adjust_overlay, View.GONE)
            setViewVisibility(R.id.widget_tap_flash, View.GONE)
            setViewVisibility(R.id.widget_list_view, if (tapToFlip) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_flipper, if (tapToFlip) View.VISIBLE else View.GONE)
        }
        partiallyUpdate(applicationContext, appWidgetId, views)
    }

    private fun usesInlineAdjustPicker(context: Context, appWidgetId: Int): Boolean {
        val config = WidgetPreferences(context).load(appWidgetId)
        val layout = WidgetCollectionLayout.read(context, appWidgetId, config)
        val tapToFlip = config.navigationMode == WidgetNavigationMode.TAP_FLIP
        return (!tapToFlip || layout.freeformHost || layout.multipleRows) && WidgetAdjustPickerViews.inlineFits(
            WidgetAdjustmentPreferences(context).load().laterMinutes.size, config.upNextDesign,
            designPages = layout.upNextPages && tapToFlip, viewportHeightDp = layout.viewportHeightDp,
            cardHeightDp = layout.cardHeightDp, fontScale = context.resources.configuration.fontScale)
    }

    /** A successful edit highlights only its current occurrence, never the next row in the queue. */
    fun highlightAdjustedTime(context: Context, appWidgetId: Int, alarmId: String,
        scheduledAt: Long, effectiveAt: Long) = synchronized(renderLock) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return@synchronized
        if (!RingwiseWidgetKinds.isCollection(AppWidgetManager.getInstance(context), appWidgetId) ||
            WidgetCollectionLayout.read(context, appWidgetId, WidgetPreferences(context).load(appWidgetId))
                .viewportHeightDp < 60f) return@synchronized
        // Use the time already committed by the controller. Re-planning the whole queue merely
        // for this effect added a visible delay after the new time had appeared.
        WidgetTimeChangeFeedback.mark(appWidgetId, alarmId, scheduledAt, effectiveAt)
        refreshAlarmCollection(context, appWidgetId)
    }

    /** Immediate acknowledgement uses cached cards; completion/recovery must read committed state. */
    internal fun refreshActionFeedback(context: Context, appWidgetId: Int, reloadCards: Boolean,
        refreshGlass: Boolean = false) = synchronized(renderLock) {
        val manager = AppWidgetManager.getInstance(context)
        if (!RingwiseWidgetKinds.isCollection(manager, appWidgetId)) return@synchronized
        if (WidgetCollectionLayout.read(context, appWidgetId, WidgetPreferences(context).load(appWidgetId))
                .viewportHeightDp < 60f) return@synchronized
        refreshAlarmCollection(context, appWidgetId, reloadCards, closeOverlay = true, refreshGlass = refreshGlass)
    }

    /**
     * A tap's spinner on the card for [alarmId] at [scheduledAt]. Only that card's page is drawn
     * again; the other pages go back exactly as they were last sent, so the spinner shows in tens
     * of milliseconds instead of after a draw of every page (0.3–0.5 s on the Pixel, 2026-10-30).
     * Falls back to drawing every page when nothing usable was sent yet.
     */
    internal fun showPendingFeedback(context: Context, appWidgetId: Int, alarmId: String,
        scheduledAt: Long) = synchronized(renderLock) {
        val manager = AppWidgetManager.getInstance(context)
        if (!RingwiseWidgetKinds.isCollection(manager, appWidgetId)) return@synchronized
        if (WidgetCollectionLayout.read(context, appWidgetId, WidgetPreferences(context).load(appWidgetId))
                .viewportHeightDp < 60f) return@synchronized
        refreshAlarmCollection(context, appWidgetId, reloadCards = false, closeOverlay = true,
            pendingCard = alarmId to scheduledAt)
    }

    /**
     * Each widget's collection as last delivered, which is what its host shows (a refused update
     * leaves the host on the previous one). Kept on Android 12 and later only.
     */
    private val sentPages = java.util.concurrent.ConcurrentHashMap<Int, Pair<Int, Any>>()

    /** The pages last delivered to [appWidgetId]'s [collectionId] (the flipper or the list). */
    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.S)
    private fun sentPagesOf(appWidgetId: Int, collectionId: Int): WidgetCollectionPages? =
        sentPages[appWidgetId]?.takeIf { it.first == collectionId }?.second as? WidgetCollectionPages

    @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.S)
    private fun rememberSentPages(appWidgetId: Int, collectionId: Int, pages: WidgetCollectionPages, around: Int? = null) {
        sentPages[appWidgetId] = collectionId to pages
        sentFull[appWidgetId] = around?.let(pages::fullAround) ?: (pages.views.indices.toSet() - pages.stale)
    }

    /** The pages last sent with their content (the rest were stand-ins); see [WidgetCollectionPages.items]. */
    private val sentFull = java.util.concurrent.ConcurrentHashMap<Int, Set<Int>>()

    /**
     * Before showing [target]: if it or the next two pages went as stand-ins, the kept pages go again with the
     * window around [target], in the same small update. Only kept pages that are stale (left out of the last
     * minute's redraw) are drawn again; if they no longer line up, every page is.
     * Returns what was sent whole and the pages now kept, for [rememberWindow].
     */
    private fun withWindowFor(context: Context, appWidgetId: Int, target: Int, views: RemoteViews): Pair<Set<Int>, Any>? {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return null
        val sent = sentPagesOf(appWidgetId, R.id.widget_flipper) ?: return null
        val full = sentFull[appWidgetId] ?: return null
        if ((target..target + 2).filter { it in sent.views.indices }.all { it in full }) return null
        val window = WidgetCollectionPages.window(target, sent.views.size)
        val pages = redrawStaleRingwiseWidgetCollectionPages(context, appWidgetId, sent, window)
            ?: buildRingwiseWidgetCollectionPages(context, appWidgetId, presentedCards = sent.cards)
        views.setRemoteAdapter(R.id.widget_flipper, pages.items(around = target))
        return pages.fullAround(target) to pages
    }

    /** After a flip's update was delivered: what [withWindowFor] sent is what the home screen now has. */
    private fun rememberWindow(appWidgetId: Int, window: Pair<Set<Int>, Any>) {
        sentPages[appWidgetId] = R.id.widget_flipper to window.second
        sentFull[appWidgetId] = window.first
    }

    /** A removed widget's pages are no longer needed. */
    internal fun forgetSentPages(appWidgetId: Int) {
        sentPages.remove(appWidgetId)
        sentFull.remove(appWidgetId)
    }

    /**
     * Each widget with a move being applied, and the requests its result redraw covers: from the
     * move's start until [showMoveResult] reads the committed state (open-ended until then).
     *
     * A tap-to-flip card is rebuilt from scratch whenever its collection is sent, and a tap that is
     * landing on it at that moment is lost. The move's own reschedule asks for a full redraw while
     * the move is still being applied, and that redraw used to draw the tick a moment before the
     * result redraw replaced the card again, so a quick tick tap often went nowhere. A redraw asked
     * for within this window after a reschedule is skipped: the result redraw reads the same
     * committed alarms, and the rim, that it would have read. Other redraws are never skipped.
     */
    private val moveRedrawCover = java.util.concurrent.ConcurrentHashMap<Int, LongRange>()

    /** Widgets that skipped a covered redraw, so one is owed if the result is not drawn. */
    private val moveSkippedRedraw = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    /** Starts covering [appWidgetId]'s redraws for a move; [showMoveResult] must follow. */
    internal fun beginMove(context: Context, appWidgetId: Int) = synchronized(renderLock) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return@synchronized
        moveSkippedRedraw.remove(appWidgetId)
        // Only a widget whose result is drawn as rows can be covered; the rest redraw as before.
        if (!RingwiseWidgetKinds.isCollection(AppWidgetManager.getInstance(context), appWidgetId) ||
            WidgetCollectionLayout.read(context, appWidgetId, WidgetPreferences(context).load(appWidgetId))
                .viewportHeightDp < 60f) {
            moveRedrawCover.remove(appWidgetId)
            return@synchronized
        }
        moveRedrawCover[appWidgetId] = System.currentTimeMillis()..Long.MAX_VALUE
    }

    private fun coveredByMove(appWidgetId: Int, requestedAt: Long): Boolean =
        moveRedrawCover[appWidgetId]?.contains(requestedAt) == true

    /**
     * Draws a move's result, the card with its new time and the tick, in one send. When the moved
     * alarm stays on the first page, which is where the +30m and the tick are tapped, this also
     * does what the follow-up full redraw used to do a second later (the highlight, settling the
     * move and restarting its Undo, the rim), so the card is not rebuilt again under a tap on the
     * tick. Returns true when the full redraw is still needed: the move could not be drawn in place
     * (another page, a scrolling widget, no cards, no rows to draw) or a skipped redraw is owed.
     */
    internal fun showMoveResult(context: Context, appWidgetId: Int, moved: Boolean): Boolean = synchronized(renderLock) {
        val manager = AppWidgetManager.getInstance(context)
        val config = WidgetPreferences(context).load(appWidgetId)
        if (moveRedrawCover[appWidgetId] == null || !RingwiseWidgetKinds.isCollection(manager, appWidgetId) ||
            WidgetCollectionLayout.read(context, appWidgetId, config).viewportHeightDp < 60f) {
            // Nothing drawn in place: the full redraw does it all, and stands in for any skipped one.
            val skipped = moveRedrawCover.remove(appWidgetId) != null && moveSkippedRedraw.remove(appWidgetId)
            refreshActionFeedback(context, appWidgetId, reloadCards = true)
            return@synchronized moved || skipped
        }
        // Everything asked for up to now is read by this redraw; later requests are not covered.
        val readFrom = System.currentTimeMillis()
        val prefs = WidgetPreferences(context)
        val cards = WidgetCardSessions.load(context, appWidgetId)
        val pages = WidgetAlarmPages(cards.size, WidgetCollectionLayout.read(context, appWidgetId, config).launcherRows)
        val focusIndex = if (moved) WidgetMoveFocus.indexIn(appWidgetId, cards) else null
        // Only a tap-to-flip widget on its first page, with cards to show, is drawn in place: the
        // full redraw also opens pages, scrolls lists and shows the empty state.
        val inPlace = cards.isNotEmpty() && (!moved || config.navigationMode == WidgetNavigationMode.TAP_FLIP) &&
            prefs.pageIndexForRows(appWidgetId, pages.rowsPerPage) == 0 &&
            (focusIndex == null || pages.clampPage(focusIndex / pages.rowsPerPage) == 0)
        if (inPlace && focusIndex != null) {
            // As updateSingleWidget does for a followed move, with no page to open or return from.
            val card = cards[focusIndex]
            WidgetTimeChangeFeedback.mark(appWidgetId, card.alarmId, card.scheduledAt, card.effectiveAt)
            if (WidgetCardSessions.isSettled(context, appWidgetId)) {
                WidgetMoveFocus.consume(appWidgetId)
                WidgetMoveUndo.restartWindow(appWidgetId, WidgetMoveUndo.windowMillis(config.undoSeconds))
                    ?.let { deadline -> scheduleMoveUndoExpiry(context, appWidgetId,
                        (deadline - System.currentTimeMillis()).coerceAtLeast(0L)) }
            }
        }
        // The rim follows the next alarm, which a move can change; the full redraw used to repaint it.
        // The cards read above are the committed state: the draw uses them rather than planning again.
        refreshAlarmCollection(context, appWidgetId, reloadCards = true, closeOverlay = true, refreshGlass = true,
            loadedCards = cards)
        // Drawn: close the cover only now, so a failure above leaves it open for [endMove] to repair.
        moveRedrawCover.computeIfPresent(appWidgetId) { _, range -> range.first..readFrom }
        val skipped = moveSkippedRedraw.remove(appWidgetId)
        // Drawn in place, this stands in for a skipped redraw; otherwise the full redraw does.
        !inPlace && (moved || skipped)
    }

    /**
     * Each widget whose skip is being rescheduled, and the reconciler redraws it may hold back: from
     * just after the skip's result was drawn until its reschedule returns (open-ended until then).
     * Unlike a move's, a skip's reschedule can add occurrences, so its redraw is owed, not dropped.
     */
    private val skipRedrawHold = java.util.concurrent.ConcurrentHashMap<Int, LongRange>()

    /** Widgets owed a full redraw that was held back while their Undo (and tick) was on screen. */
    private val heldRedrawOwed = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    /** Longest Undo a held redraw may wait for; a longer hold is not waited out. */
    private const val MAX_REDRAW_HOLD_MILLIS = 30_000L

    /**
     * Runs a skip's reschedule ([block]) while holding back its redraw of [appWidgetId], which
     * would otherwise rebuild the card about a second after the tick appears and lose a tap on it.
     * The redraw is done once the Undo is over: by the tick's own redraw, by the timed refresh at
     * the Undo's end, or at the latest just after the deadline.
     */
    internal suspend fun <T> holdingSkipRedraw(context: Context, appWidgetId: Int, block: suspend () -> T): T {
        val applicationContext = context.applicationContext
        val deadline = WidgetCardSessions.undoDeadline(applicationContext, appWidgetId)
        val wait = deadline?.let { it - System.currentTimeMillis() }
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID || wait == null ||
            wait !in 1..MAX_REDRAW_HOLD_MILLIS) return block()
        skipRedrawHold[appWidgetId] = System.currentTimeMillis()..Long.MAX_VALUE
        try {
            return block()
        } finally {
            skipRedrawHold.computeIfPresent(appWidgetId) { _, range -> range.first..System.currentTimeMillis() }
            // At the latest: if neither the tick nor the Undo's own refresh has done it by then.
            widgetScope.launch {
                kotlinx.coroutines.delay(wait + 1_000L)
                if (heldRedrawOwed.remove(appWidgetId)) {
                    updateWidget(applicationContext, AppWidgetManager.getInstance(applicationContext),
                        appWidgetId, isCompact = true)
                }
            }
        }
    }

    /** Under [renderLock]: whether a reconciler redraw of [appWidgetId] waits for its Undo to end. */
    private fun heldForSkip(context: Context, appWidgetId: Int, requestedAt: Long): Boolean {
        if (skipRedrawHold[appWidgetId]?.contains(requestedAt) != true) return false
        val deadline = WidgetCardSessions.undoDeadline(context, appWidgetId) ?: return false
        return deadline > System.currentTimeMillis()
    }

    /**
     * Ends the cover [beginMove] started. If [showMoveResult] never got to draw (it failed), any
     * redraw that was skipped meanwhile is done now.
     */
    internal fun endMove(context: Context, appWidgetId: Int) {
        val stillOpen = synchronized(renderLock) {
            val open = moveRedrawCover[appWidgetId]?.last == Long.MAX_VALUE
            if (open) moveRedrawCover.remove(appWidgetId)
            open && moveSkippedRedraw.remove(appWidgetId)
        }
        if (stillOpen) updateWidget(context, AppWidgetManager.getInstance(context), appWidgetId, isCompact = true)
    }

    /**
     * Runs a move's reschedule ([block]) after its result is already on screen. The reschedule's
     * redraw of [appWidgetId] is skipped as it was when the reschedule ran before the result: it
     * would rebuild the card under a tap on the tick, and the result already read the committed
     * move. The full redraw at the Undo's end (or the tick's) brings everything else up to date.
     */
    internal suspend fun <T> coveringMoveReschedule(context: Context, appWidgetId: Int,
        block: suspend () -> T): T {
        val covered = synchronized(renderLock) {
            appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
                RingwiseWidgetKinds.isCollection(AppWidgetManager.getInstance(context), appWidgetId) &&
                WidgetCollectionLayout.read(context, appWidgetId, WidgetPreferences(context).load(appWidgetId))
                    .viewportHeightDp >= 60f
        }
        // Moves take turns (see WidgetActionReceiver), so no other move's cover is open here.
        if (!covered) return block()
        moveRedrawCover[appWidgetId] = System.currentTimeMillis()..Long.MAX_VALUE
        try {
            return block()
        } finally {
            synchronized(renderLock) {
                val closeAt = System.currentTimeMillis()
                // Closed, not removed: the reschedule's redraw runs later and checks when it was asked for.
                moveRedrawCover.computeIfPresent(appWidgetId) { _, range -> range.first..closeAt }
                moveSkippedRedraw.remove(appWidgetId)
            }
        }
    }

    /**
     * After the tick there is no Undo left to expire on this widget: drop the timed refreshes that
     * would otherwise rebuild the card a few seconds later, perhaps under the next tap.
     */
    internal fun cancelUndoExpiryRefreshes(appWidgetId: Int) = synchronized(this) {
        listOf("move-undo-$appWidgetId", "undo-expiry-$appWidgetId").forEach { tag ->
            delayedRefreshes.remove(tag)?.cancel()
        }
    }

    private fun refreshAlarmCollection(context: Context, appWidgetId: Int,
        reloadCards: Boolean = false, closeOverlay: Boolean = false,
        refreshGlass: Boolean = false,
        /** Cards the caller has just loaded from committed state, so they are not planned twice. */
        loadedCards: List<WidgetAlarmCard>? = null,
        /** A tap's spinner: only this card's page is drawn again (see [showPendingFeedback]). */
        pendingCard: Pair<String, Long>? = null): Unit = synchronized(renderLock) {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val tapToFlip = WidgetPreferences(context).load(appWidgetId).navigationMode ==
            WidgetNavigationMode.TAP_FLIP
        val collectionId = if (tapToFlip) R.id.widget_flipper else R.id.widget_list_view
        val appWidgetManager = AppWidgetManager.getInstance(context)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            // The pages on screen with the tapped card's page drawn again, when they line up.
            val onePage = pendingCard?.let { (alarmId, scheduledAt) ->
                sentPagesOf(appWidgetId, collectionId)
                    ?.let { redrawRingwiseWidgetCollectionPage(context, appWidgetId, it, alarmId, scheduledAt) }
            }
            val cards = if (onePage != null) onePage.cards
                else if (loadedCards != null) loadedCards
                else if (reloadCards) WidgetCardSessions.load(context, appWidgetId)
                else WidgetCardSessions.loadForPresentation(context, appWidgetId)
            val loadedAt = android.os.SystemClock.elapsedRealtime()
            var rowsAt = 0L
            var aroundSent: Int? = null
            // Only the picker visibility changed. Re-planning the alarm queue here added
            // ~400 ms to both open and close with the user's saved alarms on Pixel.
            // A flipper shows one page: when only the clock has moved on, only the pages that go whole are drawn.
            val shownPage = if (tapToFlip) WidgetPreferences(context).getPageIndex(appWidgetId) else null
            val pages = onePage ?: buildRingwiseWidgetCollectionPages(context, appWidgetId, presentedCards = cards,
                reuse = shownPage?.let { sentPagesOf(appWidgetId, collectionId) }, around = shownPage)
            val views = RemoteViews(context.packageName, R.layout.widget_compact_alarm).apply {
                if (closeOverlay) {
                    setViewVisibility(R.id.widget_adjust_overlay, View.GONE)
                    setViewVisibility(R.id.widget_list_view, if (tapToFlip) View.GONE else View.VISIBLE)
                    setViewVisibility(R.id.widget_flipper, if (tapToFlip) View.VISIBLE else View.GONE)
                }
                // A flipper shows one page, and every page change comes through here, so it carries the pages
                // around the one on screen; a scrolling list shows several and is scrolled by the launcher.
                val around = shownPage
                aroundSent = around
                setRemoteAdapter(collectionId, pages.items(around = around))
                rowsAt = android.os.SystemClock.elapsedRealtime()
                if (refreshGlass) {
                    val config = WidgetPreferences(context).load(appWidgetId)
                    val layout = WidgetCollectionLayout.read(context, appWidgetId, config)
                    val theme = AppThemePreferences(context).load()
                    // Ringing and done cards are in the past; the rim follows the next alarm still to come.
                    val nextCard = cards.firstOrNull { it.status != WidgetCardStatus.DONE && it.status != WidgetCardStatus.RINGING }
                    val proximity = nextCard?.proximity(config.timeAware, theme.primaryArgb,
                        palette = config.urgencyPalette)
                    val fullTimeAware = config.timeAware && config.timeAwareScope == WidgetTimeAwareScope.FULL
                    val calmAccent = if (fullTimeAware) null else calmRimAccent(context, config, nextCard?.alarmId,
                        nextCard?.label)
                    val scale = (320f / maxOf(layout.widthDp, layout.surfaceHeightDp))
                        .coerceAtMost(context.resources.displayMetrics.density).coerceAtLeast(1f)
                    val widthPx = (layout.widthDp * scale).roundToInt().coerceAtLeast(100)
                    val heightPx = (layout.surfaceHeightDp * scale).roundToInt().coerceAtLeast(50)
                    val harmony = WidgetWallpaperHarmony.fromSystem(context)
                    // Full Time-aware drives the rim with urgency; otherwise it takes the calm
                    // colour of the next alarm (see [calmRimAccent]).
                    val accent = proximity?.accentArgb?.takeIf { fullTimeAware } ?: calmAccent
                    val progress = if (fullTimeAware) {
                        proximity?.remaining?.toMinutes()?.let(WidgetProximityStyle::progress)
                    } else null
                    setImageViewBitmap(R.id.widget_glass_bg,
                        if (WidgetDeck.shown(config, layout, context.resources.configuration.fontScale)) {
                            WidgetDeck.renderGlass(widthPx, heightPx, config, theme, scale, harmony, accent, progress,
                                backCards = WidgetDeck.backCards(cards.size))
                        } else {
                            WidgetGlassRenderer.renderGlassBitmap(widthPx = widthPx, heightPx = heightPx,
                                config = config, theme = theme, density = scale, wallpaperHarmony = harmony,
                                proximityAccentArgb = accent, progressFraction = progress).let { glass ->
                                if (WidgetArt.ticketNotched(config, layout, context.resources.configuration.fontScale)) {
                                    WidgetArt.notch(glass, scale)
                                } else glass
                            }
                        })
                }
            }
            val glassAt = android.os.SystemClock.elapsedRealtime()
            if (partiallyUpdate(context, appWidgetId, views)) rememberSentPages(appWidgetId, collectionId, pages, aroundSent)
            val sentAt = android.os.SystemClock.elapsedRealtime()
            android.util.Log.d(
                WIDGET_LOG_TAG,
                "direct collection refresh widget=$appWidgetId rows in ${sentAt - startedAt}ms " +
                    "(load=${loadedAt - startedAt} rows=${rowsAt - loadedAt} glass=${glassAt - rowsAt} " +
                    "send=${sentAt - glassAt} cards=${cards.size} drawn=${if (onePage != null) "1 page"
                    else if (pages.stale.isNotEmpty()) "${pages.views.size - pages.stale.size} of ${pages.views.size}" else "all"})",
            )
        } else {
            if (closeOverlay) hideAdjustPicker(context, appWidgetId)
            @Suppress("DEPRECATION")
            appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, collectionId)
        }
    }

    fun scheduleRevertInlineConfirm(
        context: Context,
        appWidgetId: Int,
        alarmId: String,
        isCompact: Boolean,
        delayMillis: Long = 5000L,
    ) {
        val applicationContext = context.applicationContext
        widgetScope.launch {
            kotlinx.coroutines.delay(delayMillis)
            if (WidgetInlineConfirmState.isConfirmingSkip(appWidgetId, alarmId)) {
                WidgetInlineConfirmState.clearSkip(appWidgetId)
                val appWidgetManager = AppWidgetManager.getInstance(applicationContext)
                updateWidget(applicationContext, appWidgetManager, appWidgetId, isCompact)
            }
        }
    }

    fun scheduleRevertToggleConfirm(
        context: Context,
        appWidgetId: Int,
        alarmId: String,
        isCompact: Boolean,
        delayMillis: Long = 5000L,
    ) {
        val applicationContext = context.applicationContext
        widgetScope.launch {
            kotlinx.coroutines.delay(delayMillis)
            if (WidgetInlineConfirmState.isConfirmingToggleOff(appWidgetId, alarmId)) {
                WidgetInlineConfirmState.clearToggle(appWidgetId)
                val appWidgetManager = AppWidgetManager.getInstance(applicationContext)
                updateWidget(applicationContext, appWidgetManager, appWidgetId, isCompact)
            }
        }
    }

    /**
     * Closes the delay grid after [delayMillis] so a card the user tapped and then walked away from
     * does not stay in picker mode. Mirrors [scheduleRevertInlineConfirm], including the re-check
     * before clearing: a grid reopened for another alarm in the meantime must survive.
     */
    fun scheduleAdjustPickerAutoClose(
        context: Context,
        appWidgetId: Int,
        alarmId: String,
        scheduledAtEpochMilli: Long,
        delayMillis: Long = WidgetAdjustPickerState.AUTO_CLOSE_MILLIS,
    ) {
        val applicationContext = context.applicationContext
        // A grid reopened on the same card restarts its own countdown rather than inheriting the
        // previous one's, so tapping the pill again always buys a full AUTO_CLOSE_MILLIS.
        adjustPickerCloseJobs.remove(appWidgetId)?.cancel()
        adjustPickerCloseJobs[appWidgetId] = widgetScope.launch {
            kotlinx.coroutines.delay(delayMillis)
            adjustPickerCloseJobs.remove(appWidgetId)
            if (WidgetActionFeedback.state.isRunning(alarmId, scheduledAtEpochMilli)) return@launch
            if (WidgetAdjustPickerState.isOpen(appWidgetId, alarmId, scheduledAtEpochMilli)) {
                WidgetAdjustPickerState.close(appWidgetId)
                hideAdjustPicker(applicationContext, appWidgetId)
            }
        }
    }

    fun cancelAdjustPickerAutoClose(appWidgetId: Int) {
        adjustPickerCloseJobs.remove(appWidgetId)?.cancel()
    }

    /**
     * Slides a peeked flip card back to the soonest alarm after [delayMillis]. A newer peek replaces
     * the pending return, so browsing stays responsive and the widget comes home on its own.
     *
     * Android freezes a cached app about ten seconds after it leaves the foreground, which stalls an
     * in-process timer: on 2026-10-06 a 15-second peek came back 35 seconds late, at the next minute
     * tick. An AlarmManager callback wakes the provider on time; the coroutine stays as the quick
     * path while the process is still awake.
     *
     * The return's times are kept as its [WidgetPeekLine.Window], which the next update draws.
     */
    @android.annotation.SuppressLint("ScheduleExactAlarm")
    fun scheduleFlipReturn(context: Context, appWidgetId: Int, delayMillis: Long, line: Boolean = true) {
        val applicationContext = context.applicationContext
        clearFlipReturn(applicationContext, appWidgetId)
        if (delayMillis <= 0L) return
        // The first page has nowhere to go back to, so a return set from it draws no line.
        if (line) {
            val now = System.currentTimeMillis()
            WidgetPreferences(applicationContext).setPeekLineWindow(appWidgetId,
                WidgetPeekLine.Window(now, now + delayMillis))
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + delayMillis
        returnDueAt[appWidgetId] = deadline
        val alarms = applicationContext.getSystemService(android.app.AlarmManager::class.java)
        val callback = requireNotNull(flipReturnCallback(applicationContext, appWidgetId,
            PendingIntent.FLAG_UPDATE_CURRENT, deadline))
        try {
            // A visual return should not wake a sleeping phone, so the non-wakeup clock is enough.
            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExact(android.app.AlarmManager.ELAPSED_REALTIME, deadline, callback)
            } else {
                alarms.set(android.app.AlarmManager.ELAPSED_REALTIME, deadline, callback)
            }
        } catch (_: SecurityException) {
            alarms.set(android.app.AlarmManager.ELAPSED_REALTIME, deadline, callback)
        }
        flipReturnJobs[appWidgetId] = widgetScope.launch {
            kotlinx.coroutines.delay(delayMillis)
            returnToFirstPage(applicationContext, appWidgetId, dueAt = deadline)
        }
    }

    /**
     * Shows the soonest alarm again; the peek return's coroutine and its alarm both land here,
     * with the [dueAt] they were set for. A return that a newer flip has replaced does nothing.
     * Without [dueAt] (the tick, or the first-page chip) it always returns.
     */
    internal fun returnToFirstPage(context: Context, appWidgetId: Int, dueAt: Long? = null) = synchronized(renderLock) {
        val current = returnDueAt[appWidgetId]
        // A return that was replaced or called off does nothing. After a restart nothing is known,
        // so the alarm's return goes ahead.
        if (dueAt != null && current != null && current != dueAt) return@synchronized
        clearFlipReturn(context, appWidgetId)
        val prefs = WidgetPreferences(context)
        // The user may have switched back to scrolling, or deleted the widget, while we waited.
        if (prefs.load(appWidgetId).navigationMode != WidgetNavigationMode.TAP_FLIP) return
        prefs.setPageIndex(appWidgetId, 0)
        val views = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
        val window = withWindowFor(context, appWidgetId, 0, views)
        views.setInt(R.id.widget_flipper, "setDisplayedChild", 0)
        if (partiallyUpdate(context, appWidgetId, views) && window != null) rememberWindow(appWidgetId, window)
    }

    /**
     * Sends a partial update that also carries the peek line as it stands now. The launcher
     * replays a widget's earlier updates along with each new one, and a replayed line would start
     * over from full, so every partial update goes through here.
     */
    internal fun partiallyUpdate(context: Context, appWidgetId: Int, views: RemoteViews): Boolean {
        WidgetPeekLine.bind(views, WidgetPreferences(context).peekLineWindow(appWidgetId))
        return WidgetBitmapBudget.deliver(appWidgetId,
            send = { AppWidgetManager.getInstance(context.applicationContext).partiallyUpdateAppWidget(appWidgetId, views) },
            redraw = { updateAllWidgets(context) })
    }

    private fun flipReturnCallback(context: Context, appWidgetId: Int, flags: Int, dueAt: Long = 0L): PendingIntent? =
        PendingIntent.getBroadcast(context, appWidgetId,
            Intent(context, WidgetActionReceiver::class.java)
                .setAction(WidgetActionReceiver.ACTION_FLIP_RETURN)
                .putExtra(WidgetActionReceiver.EXTRA_RETURN_DUE_AT, dueAt)
                .putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId),
            flags or PendingIntent.FLAG_IMMUTABLE)

    /** True when a return was still set. */
    private fun cancelFlipReturnAlarm(context: Context, appWidgetId: Int): Boolean {
        val callback = flipReturnCallback(context, appWidgetId, PendingIntent.FLAG_NO_CREATE) ?: return false
        context.getSystemService(android.app.AlarmManager::class.java).cancel(callback)
        callback.cancel()
        return true
    }

    /** Drops a pending return and says whether there was one, without touching the widget. */
    private fun clearFlipReturn(context: Context, appWidgetId: Int): Boolean {
        returnDueAt[appWidgetId] = RETURN_CANCELLED
        val job = flipReturnJobs.remove(appWidgetId)?.also { it.cancel() }
        WidgetPreferences(context).setPeekLineWindow(appWidgetId, null)
        return cancelFlipReturnAlarm(context.applicationContext, appWidgetId) || job != null
    }

    /**
     * Pulses the card so a tap visibly lands. Two partial updates only, so the glass is never
     * re-rendered for feedback.
     */
    fun flashTapFeedback(context: Context, appWidgetId: Int) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val applicationContext = context.applicationContext
        // A newer tap replaces the pulse rather than stacking one on top of it. The old job is left
        // in the map: cancelling a finished job is a no-op, so there is nothing to clean up.
        tapFlashJobs.remove(appWidgetId)?.cancel()
        tapFlashJobs[appWidgetId] = widgetScope.launch {
            partiallyUpdate(applicationContext, appWidgetId, tapFlashViews(applicationContext, View.VISIBLE))
            try {
                kotlinx.coroutines.delay(TAP_FLASH_MILLIS)
            } finally {
                // Cancelling this job used to skip the hide, leaving a translucent white film over the
                // whole widget that nothing repainted away — the card stayed permanently hazy. The
                // hide has to run even while unwinding from cancellation, so it opts out of it.
                withContext(NonCancellable) {
                    partiallyUpdate(applicationContext, appWidgetId, tapFlashViews(applicationContext, View.GONE))
                }
            }
        }
    }

    /** The pulse is one view's visibility, so this partial update never touches the glass. */
    private fun tapFlashViews(context: Context, visibility: Int): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_compact_alarm).apply {
            setViewVisibility(R.id.widget_tap_flash, visibility)
        }

    /**
     * Calls off a pending return, and takes its line away at once: an action or an open delay grid
     * keeps the page, so the line would otherwise go on counting to a return that is not coming.
     */
    fun cancelFlipReturn(context: Context, appWidgetId: Int) {
        if (!clearFlipReturn(context, appWidgetId)) return
        partiallyUpdate(context, appWidgetId, RemoteViews(context.packageName, R.layout.widget_compact_alarm))
    }

    /**
     * Drops the Undo pill and repaints the card once the undo window has passed. Does nothing if the
     * user already tapped Undo, because that path clears the state itself.
     */
    fun scheduleSkipUndoExpiry(context: Context, appWidgetId: Int, delayMillis: Long) {
        val applicationContext = context.applicationContext
        skipUndoJobs.remove(appWidgetId)?.cancel()
        if (delayMillis <= 0L) return
        skipUndoJobs[appWidgetId] = widgetScope.launch {
            kotlinx.coroutines.delay(delayMillis)
            skipUndoJobs.remove(appWidgetId)
            if (!WidgetSkipUndoState.isArmed(appWidgetId)) return@launch
            WidgetSkipUndoState.clear(appWidgetId)
            updateAllWidgets(applicationContext)
        }
    }

    /** Repaints the moved card once its Undo window passes, so Skip returns. */
    fun scheduleMoveUndoExpiry(context: Context, appWidgetId: Int, delayMillis: Long) {
        refreshAllAfter(context, delayMillis, tag = "move-undo-$appWidgetId")
    }

    /**
     * When Time-aware isn't driving the glass, an Auto rim glows in the next alarm's own icon colour
     * so the glass pairs with the card it leads with. It stays a steady colour, without the
     * closeness meter. Uncategorised alarms keep the wallpaper-harmony rim; Fixed and Off rims are
     * the user's choice and stay untouched.
     */
    internal fun calmRimAccent(context: Context, config: WidgetConfiguration, alarmId: String?, label: String?): Long? {
        if (config.rimMode != WidgetRimMode.AUTO || alarmId == null) return null
        return WidgetAlarmIcons(context).load(alarmId, label.orEmpty()).category.accentArgb
    }

    private fun updateSingleWidget(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        isCompact: Boolean,
        upcomingQueue: List<UpcomingAlarmRow>,
        config: WidgetConfiguration,
        theme: AppThemeConfiguration,
        wallpaperHarmony: WidgetWallpaperHarmony?,
        /**
         * When this redraw was asked for. It waits its turn and takes a while, and a delay grid or
         * a look ahead the user started in the meantime is newer than it and is left alone.
         */
        requestedAt: Long = System.currentTimeMillis(),
        /** A redraw after a reschedule, which a move's result redraw may stand in for (see [moveRedrawCover]). */
        coverable: Boolean = false,
    ) = synchronized(renderLock) {
        WidgetCountdownRefresh.ensureScheduled(context)
        if (coverable && isCompact && coveredByMove(appWidgetId, requestedAt)) {
            moveSkippedRedraw.add(appWidgetId)
            android.util.Log.d(WIDGET_LOG_TAG, "widget=$appWidgetId redraw left to its move's result")
            return@synchronized
        }
        if (coverable && isCompact && heldForSkip(context, appWidgetId, requestedAt)) {
            heldRedrawOwed.add(appWidgetId)
            android.util.Log.d(WIDGET_LOG_TAG, "widget=$appWidgetId redraw held until its Undo ends")
            return@synchronized
        }
        // This redraw reads everything a held one would have.
        if (isCompact) heldRedrawOwed.remove(appWidgetId)
        val options = appWidgetManager.getAppWidgetOptions(appWidgetId)
        val density = context.resources.displayMetrics.density
        val isPortrait = WidgetHostOrientation.portrait(context)

        val widthDp = (if (isPortrait) {
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        } else {
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        }).takeIf { it > 0 } ?: if (isCompact) 140 else 300

        val rawHeightDp = ((if (isPortrait) {
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 }
                ?: options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        } else {
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).takeIf { it > 0 }
                ?: options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        }).takeIf { it > 0 } ?: if (isCompact) 140 else 130).toFloat()

        val freeformHost = isCompact && options.getBoolean(
            WidgetHeightPolicy.FREEFORM_HOST_OPTION,
            false,
        )

        val collectionLayout = if (isCompact) WidgetCollectionLayout.read(context, appWidgetId, config) else null
        val cardHeightDp = collectionLayout?.cardHeightDp ?: rawHeightDp
        val glassHeightDp = collectionLayout?.surfaceHeightDp ?: rawHeightDp
        val bottomMarginDp = (rawHeightDp - glassHeightDp).coerceAtLeast(0f)

        // Time-aware glass: the accent and the closeness meter follow the next alarm's distance.
        val minutesUntil = upcomingQueue.firstOrNull()?.let { row ->
            Duration.between(Instant.now(), row.occurrence.effectiveAt).toMinutes()
        }
        val timeAware = config.timeAware && minutesUntil != null
        val timeAwareGlass = timeAware && config.timeAwareScope == WidgetTimeAwareScope.FULL
        val calmAccent = if (timeAwareGlass) null else upcomingQueue.firstOrNull()?.let { row ->
            calmRimAccent(context, config, row.alarm.id, row.alarm.label)
        }

        android.util.Log.d(
            WIDGET_LOG_TAG,
            "widget=$appWidgetId compact=$isCompact " +
                "minW=${options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)} " +
                "maxW=${options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)} " +
                "minH=${options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)} " +
                "maxH=${options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)} " +
                "portrait=$isPortrait raw=$rawHeightDp rows=${collectionLayout?.launcherRows ?: 1} card=$cardHeightDp " +
                "freeform=$freeformHost " +
                "growth=${config.resizeGrowth} requested=${config.cardHeightDp} nav=${config.navigationMode} " +
                "tint=${config.tintMode} timeAware=${config.timeAware}/${config.timeAwareScope} " +
                "wallpaper=${wallpaperHarmony?.accentArgb?.toString(16) ?: "none"}" +
                if (timeAware) {
                    " proximity=${WidgetProximityStyle.caption(minutesUntil)}/" +
                        "${minutesUntil}m/${WidgetProximityStyle.percent(minutesUntil)}%"
                } else {
                    ""
                },
        )

        val glassAccent = if (timeAwareGlass) {
            WidgetProximityStyle.accentArgb(minutesUntil, theme.primaryArgb, java.time.LocalTime.now().hour, config.urgencyPalette)
        } else {
            calmAccent
        }
        val glassProgress = if (timeAwareGlass) WidgetProximityStyle.progress(minutesUntil) else null
        val glassBitmap = renderWidgetGlass(context, config, theme, wallpaperHarmony, widthDp.toFloat(), glassHeightDp,
            collectionLayout, glassAccent, glassProgress, upcomingQueue.size)

        val layoutId = when {
            !isCompact -> R.layout.widget_hero_alarm
            rawHeightDp < 60 -> R.layout.widget_compact_single_row
            // Up Next's Swipe deck swaps the flipper for Android's card stack under the same ID, so
            // every later partial update drives it unchanged.
            WidgetDeck.swipeShown(config, collectionLayout) -> R.layout.widget_compact_alarm_stack
            else -> R.layout.widget_compact_alarm
        }
        val compactCollection = layoutId == R.layout.widget_compact_alarm ||
            layoutId == R.layout.widget_compact_alarm_stack
        val views = RemoteViews(context.packageName, layoutId)
        views.setImageViewBitmap(R.id.widget_glass_bg, glassBitmap)
        var keptOverlayPanel: OverlayPanel? = null
        if (compactCollection) {
            // A full data refresh supersedes any transient Later panel. RemoteViews may reapply to
            // the existing hierarchy, so the XML default alone is not enough to hide the overlay.
            // A panel opened after this refresh was asked for stays: an inline one is drawn by its
            // card from the kept state, an overlay one is drawn again at the end of this refresh.
            if (!WidgetAdjustPickerState.closeForRedraw(appWidgetId, requestedAt) &&
                !usesInlineAdjustPicker(context, appWidgetId)) {
                // No record yet means the panel was opened a moment ago and [showAdjustPicker] is
                // waiting for this refresh to finish: the cards are drawn, and it draws the panel
                // next. The panel's state is left open for it.
                keptOverlayPanel = overlayPanels[appWidgetId]?.takeIf {
                    WidgetAdjustPickerState.isOpen(appWidgetId, it.alarmId, it.scheduledAtEpochMilli)
                }
            }
            if (keptOverlayPanel == null) {
                overlayPanels.remove(appWidgetId)
                views.setViewVisibility(R.id.widget_adjust_overlay, View.GONE)
            }
            views.setViewVisibility(R.id.widget_tap_flash, View.GONE)
        }

        if (bottomMarginDp > 0) {
            views.setViewPadding(
                R.id.widget_root,
                0,
                0,
                0,
                (bottomMarginDp * density).roundToInt(),
            )
        } else {
            views.setViewPadding(R.id.widget_root, 0, 0, 0, 0)
        }

        // Configure click intent to open MainActivity (only for alarm display content, never for widget_root or bottom buttons)
        val mainIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val mainPending = PendingIntent.getActivity(
            context,
            appWidgetId * 10 + 5,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Explicitly set on alarm information views so tapping the card information opens the app,
        // but tapping widget buttons or around them NEVER accidentally triggers MainActivity!
        views.setOnClickPendingIntent(R.id.widget_alarm_time, mainPending)
        views.setOnClickPendingIntent(R.id.widget_alarm_am_pm, mainPending)
        views.setOnClickPendingIntent(R.id.widget_alarm_label, mainPending)
        views.setOnClickPendingIntent(R.id.widget_alarm_schedule, mainPending)
        views.setOnClickPendingIntent(R.id.widget_countdown_pill, mainPending)
        views.setOnClickPendingIntent(R.id.widget_btn_add, mainPending)
        views.setOnClickPendingIntent(R.id.widget_empty_btn_add, mainPending)
        views.setOnClickPendingIntent(R.id.widget_empty_container, mainPending)

        // Settings gear button
        val configIntent = Intent(context, WidgetConfigureActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val configPending = PendingIntent.getActivity(
            context,
            appWidgetId * 10 + 4,
            configIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_btn_settings, configPending)

        if (isCompact && rawHeightDp >= 60) {
            val tapToFlip = config.navigationMode == WidgetNavigationMode.TAP_FLIP
            val serviceIntent = Intent(context, RingwiseWidgetStackService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = android.net.Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }

            val templateIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            val templatePending = PendingIntent.getBroadcast(
                context,
                appWidgetId * 10 + 9,
                templateIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )

            val collectionId = if (tapToFlip) R.id.widget_flipper else R.id.widget_list_view
            views.setViewVisibility(R.id.widget_list_view, if (tapToFlip) View.GONE else View.VISIBLE)
            views.setViewVisibility(R.id.widget_flipper, if (tapToFlip) View.VISIBLE else View.GONE)

            // One read serves the collection, the page count and the moved-alarm focus.
            val cards = WidgetCardSessions.load(context, appWidgetId)
            val focusIndex = WidgetMoveFocus.indexIn(appWidgetId, cards)
            val settled = focusIndex != null && WidgetCardSessions.isSettled(context, appWidgetId)
            if (focusIndex != null) {
                // Mark before the rows are built so the moved card plays its highlight on arrival.
                val card = cards[focusIndex]
                WidgetTimeChangeFeedback.mark(appWidgetId, card.alarmId, card.scheduledAt, card.effectiveAt)
                // Once the held slots let go, the card is in its final place: follow it there once.
                if (settled) WidgetMoveFocus.consume(appWidgetId)
            }
            // Arriving on the moved alarm's page restarts its Undo, so it is still there to tap.
            val moveUndoMillis = if (settled) {
                WidgetMoveUndo.restartWindow(appWidgetId, WidgetMoveUndo.windowMillis(config.undoSeconds))
                    ?.let { deadline -> (deadline - System.currentTimeMillis()).coerceAtLeast(0L) }
                    ?.also { scheduleMoveUndoExpiry(context, appWidgetId, it) }
            } else null
            // Kept as Any so this file still loads on Android before 12, where it is never set.
            var sentCollection: Any? = null
            var sentAround: Int? = null
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                val pages = buildRingwiseWidgetCollectionPages(context, appWidgetId, presentedCards = cards)
                sentCollection = pages
                // A flipper's collection goes below, once the page it will show is known.
                if (!tapToFlip) views.setRemoteAdapter(collectionId, pages.items())
            } else {
                views.setRemoteAdapter(collectionId, serviceIntent)
            }
            views.setPendingIntentTemplate(collectionId, templatePending)

            if (tapToFlip) {
                // A flipper has no empty-view plumbing, so drive the empty state from the known queue.
                val pages = WidgetAlarmPages(cards.size, collectionLayout?.launcherRows ?: 1)
                val hasAlarms = pages.count > 0
                views.setViewVisibility(R.id.widget_flipper, if (hasAlarms) View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.widget_empty_container, if (hasAlarms) View.GONE else View.VISIBLE)
                // Keep the currently selected occurrence in place through action refreshes, or open
                // the page a just-moved alarm landed on.
                val prefs = WidgetPreferences(context)
                // A flip made after this refresh was asked for is newer than it: the page the user
                // chose stays, a moved alarm is not followed away from it, and its return is kept.
                val flippedSince = (flippedAt[appWidgetId] ?: 0L) >= requestedAt
                val followIndex = focusIndex.takeUnless { flippedSince }
                val page = pages.clampPage(followIndex?.let { it / pages.rowsPerPage }
                    ?: prefs.pageIndexForRows(appWidgetId, pages.rowsPerPage))
                prefs.setPageIndex(appWidgetId, page)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                    (sentCollection as? WidgetCollectionPages)?.let { views.setRemoteAdapter(collectionId, it.items(around = page)) }
                    sentAround = page
                }
                views.setInt(R.id.widget_flipper, "setDisplayedChild", page)
                // After showing where the alarm went, peek back to the first page as a flip would.
                // Stay at least until its Undo has gone.
                val returnMillis = if (settled && followIndex != null && page != 0 && config.peekReturnSeconds > 0) {
                    maxOf(config.peekReturnSeconds * 1_000L, moveUndoMillis ?: 0L)
                } else 0L
                if (!flippedSince) scheduleFlipReturn(context, appWidgetId, returnMillis)
                // Any other refresh keeps the page without a return, so its line goes too.
                WidgetPeekLine.bind(views, prefs.peekLineWindow(appWidgetId))
                WidgetPeekLine.inset(views, config.cornerRadiusDp, density)
            } else {
                views.setEmptyView(R.id.widget_list_view, R.id.widget_empty_container)
                focusIndex?.let { views.setScrollPosition(R.id.widget_list_view, it) }
                clearFlipReturn(context, appWidgetId)
                WidgetPeekLine.bind(views, null)
            }

            // Last, so that it wins over the cards' own visibility set above.
            keptOverlayPanel?.let { bindOverlayPanel(context, appWidgetId, views, it) }

            if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetId, collectionId)
            }
            val delivered = WidgetBitmapBudget.deliver(appWidgetId,
                send = { appWidgetManager.updateAppWidget(appWidgetId, views) },
                redraw = { updateWidget(context, appWidgetManager, appWidgetId, isCompact) })
            if (delivered && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                (sentCollection as? WidgetCollectionPages)?.let { rememberSentPages(appWidgetId, collectionId, it, sentAround) }
            }
            return@synchronized
        }

        val activeRow = upcomingQueue.firstOrNull()

        if (activeRow == null) {
            views.setViewVisibility(R.id.widget_active_container, View.GONE)
            views.setViewVisibility(R.id.widget_empty_container, View.VISIBLE)
        } else {
            views.setViewVisibility(R.id.widget_active_container, View.VISIBLE)
            views.setViewVisibility(R.id.widget_empty_container, View.GONE)

            val alarm = activeRow.alarm
            val occurrence = activeRow.occurrence
            val nextScheduledAt = NextOccurrenceCalculator.nextAfter(alarm.schedule, occurrence.scheduledAt)
                ?.toEpochMilli()

            // The alarm's own details open its editor; Add and the empty state keep opening the app.
            val openAlarmPending = PendingIntent.getActivity(
                context,
                appWidgetId * 10 + 7,
                MainActivity.openAlarmIntent(context, alarm.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_alarm_time, openAlarmPending)
            views.setOnClickPendingIntent(R.id.widget_alarm_am_pm, openAlarmPending)
            views.setOnClickPendingIntent(R.id.widget_alarm_label, openAlarmPending)
            views.setOnClickPendingIntent(R.id.widget_alarm_schedule, openAlarmPending)
            views.setOnClickPendingIntent(R.id.widget_countdown_pill, openAlarmPending)

            // Time & AM/PM formatting
            val is24Hour = DateFormat.is24HourFormat(context)
            val occurrenceTime = occurrence.effectiveAt.atZone(ZoneId.systemDefault())

            if (is24Hour) {
                views.setTextViewText(R.id.widget_alarm_time, WidgetClockText.format(occurrenceTime, is24Hour = true))
                views.setViewVisibility(R.id.widget_alarm_am_pm, View.GONE)
            } else {
                views.setTextViewText(R.id.widget_alarm_time, WidgetClockText.format(occurrenceTime, is24Hour = false))
                views.setViewVisibility(R.id.widget_alarm_am_pm, View.VISIBLE)
                views.setTextViewText(
                    R.id.widget_alarm_am_pm,
                    occurrenceTime.format(DateTimeFormatter.ofPattern("a", Locale.getDefault())).uppercase(),
                )
            }

            // Countdown Pill
            if (config.showCountdown) {
                val now = Instant.now()
                val duration = Duration.between(now, occurrence.effectiveAt)
                val countdown = formatCountdown(duration)
                views.setViewVisibility(R.id.widget_countdown_pill, View.VISIBLE)
                views.setTextViewText(R.id.widget_countdown_pill, countdown)
            } else {
                views.setViewVisibility(R.id.widget_countdown_pill, View.GONE)
            }

            val heroMinutes = Duration.between(Instant.now(), occurrence.effectiveAt).toMinutes()
            WidgetAlarmIcons(context).bind(
                views,
                alarm.id,
                alarm.label,
                minutesUntil = heroMinutes,
                urgencyArgb = if (config.timeAware && config.timeAwareScope.targets(heroMinutes).circle) {
                    WidgetProximityStyle.accentArgb(heroMinutes, theme.primaryArgb, palette = config.urgencyPalette)
                } else {
                    null
                },
                mutedRing = config.timeAware && config.timeAwareScope == WidgetTimeAwareScope.COUNTDOWN_ONLY,
            )

            // Alarm Label
            val labelNow = System.currentTimeMillis()
            views.setTextViewText(R.id.widget_alarm_label, widgetAlarmLabel(alarm.label, nextScheduledAt, labelNow))
            views.setContentDescription(R.id.widget_alarm_label,
                widgetAlarmLabelDescription(alarm.label, nextScheduledAt, labelNow))

            // Always hide schedule description (e.g. "3 specific dates") per user request to keep widget lean and clean
            views.setViewVisibility(R.id.widget_alarm_schedule, View.GONE)

            // Inline 2-step confirmation check right on the widget
            if (!isCompact || rawHeightDp >= 60) {
                val isConfirmingSkip = alarm.enabled && WidgetInlineConfirmState.isConfirming(appWidgetId, alarm.id)

                if (isConfirmingSkip) {
                    views.setViewVisibility(R.id.widget_btn_skip, View.GONE)
                    views.setViewVisibility(R.id.widget_skip_confirm_container, View.VISIBLE)

                    // Cancel confirmation click
                    val cancelIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                        action = WidgetActionReceiver.ACTION_CANCEL_SKIP_CONFIRM
                        putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
                        putExtra(WidgetActionReceiver.EXTRA_IS_COMPACT, isCompact)
                    }
                    val cancelPending = PendingIntent.getBroadcast(
                        context,
                        appWidgetId * 10 + 6,
                        cancelIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    views.setOnClickPendingIntent(R.id.widget_btn_confirm_cancel, cancelPending)

                    // Confirm skip click (second tap)
                    val confirmSkipIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                        action = WidgetActionReceiver.ACTION_SKIP_NEXT
                        putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, alarm.id)
                        putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
                    }
                    val confirmSkipPending = PendingIntent.getBroadcast(
                        context,
                        appWidgetId * 10 + 2,
                        confirmSkipIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    views.setOnClickPendingIntent(R.id.widget_btn_confirm_skip, confirmSkipPending)
                } else {
                    views.setViewVisibility(R.id.widget_skip_confirm_container, View.GONE)

                    // Skip Next button (first tap triggers inline confirmation)
                    val canSkip = alarm.enabled
                    if (canSkip) {
                        views.setViewVisibility(R.id.widget_btn_skip, View.VISIBLE)
                        val requestConfirmIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                            action = WidgetActionReceiver.ACTION_REQUEST_SKIP_CONFIRM
                            putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, appWidgetId)
                            putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, alarm.id)
                            putExtra(WidgetActionReceiver.EXTRA_IS_COMPACT, isCompact)
                        }
                        val requestConfirmPending = PendingIntent.getBroadcast(
                            context,
                            appWidgetId * 10 + 2,
                            requestConfirmIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        )
                        views.setOnClickPendingIntent(R.id.widget_btn_skip, requestConfirmPending)
                    } else {
                        views.setViewVisibility(R.id.widget_btn_skip, View.GONE)
                    }
                }
            }

            // Hero-specific voice button
            if (!isCompact) {
                val voiceIntent = Intent("com.rohitvarma.ringwise.action.SPEAK_ALARM").apply {
                    setPackage(context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                val voicePending = PendingIntent.getActivity(
                    context,
                    appWidgetId * 10 + 3,
                    voiceIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.widget_btn_voice, voicePending)
            }

            // The legacy two-button layouts use the first Later choice and the configured shortcut.
            if (config.showQuickToggle && alarm.enabled) {
                views.setViewVisibility(R.id.widget_adjust_container, View.VISIBLE)
                val adjustments = WidgetAdjustmentPreferences(context).load()
                val firstLater = adjustments.laterMinutes.first()
                views.setTextViewText(R.id.widget_btn_add_15, widgetAdjustmentLabel(firstLater))
                views.setTextViewText(R.id.widget_btn_add_30, widgetAdjustmentLabel(adjustments.quickLaterMinutes))
                views.setContentDescription(R.id.widget_btn_add_15, "$firstLater minutes later")
                views.setContentDescription(R.id.widget_btn_add_30, "${adjustments.quickLaterMinutes} minutes later")
                val nowMillis = System.currentTimeMillis()
                val effectiveAtMillis = occurrence.effectiveAt.toEpochMilli()
                for ((viewId, minutes) in listOf(R.id.widget_btn_add_15 to firstLater,
                        R.id.widget_btn_add_30 to adjustments.quickLaterMinutes)) {
                    val allowed = widgetAdjustmentAllowed(effectiveAtMillis, minutes, nowMillis, nextScheduledAt)
                    views.setBoolean(viewId, "setEnabled", allowed)
                    views.setFloat(viewId, "setAlpha", if (allowed) 1f else 0.35f)
                }

                // +15 min intent
                val adjust15Intent = Intent(context, WidgetActionReceiver::class.java).apply {
                    action = WidgetActionReceiver.ACTION_ADJUST_ALARM
                    putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, alarm.id)
                    putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, occurrence.scheduledAt.toEpochMilli())
                    putExtra(WidgetActionReceiver.EXTRA_DELTA_MINUTES, firstLater)
                }
                val adjust15Pending = PendingIntent.getBroadcast(
                    context,
                    appWidgetId * 100 + 15,
                    adjust15Intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.widget_btn_add_15, adjust15Pending)

                // +30 min intent
                val adjust30Intent = Intent(context, WidgetActionReceiver::class.java).apply {
                    action = WidgetActionReceiver.ACTION_ADJUST_ALARM
                    putExtra(WidgetActionReceiver.EXTRA_ALARM_ID, alarm.id)
                    putExtra(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI, occurrence.scheduledAt.toEpochMilli())
                    putExtra(WidgetActionReceiver.EXTRA_DELTA_MINUTES, adjustments.quickLaterMinutes)
                }
                val adjust30Pending = PendingIntent.getBroadcast(
                    context,
                    appWidgetId * 100 + 30,
                    adjust30Intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.widget_btn_add_30, adjust30Pending)
            } else {
                views.setViewVisibility(R.id.widget_adjust_container, View.GONE)
            }
        }

        WidgetBitmapBudget.deliver(appWidgetId,
            send = { appWidgetManager.updateAppWidget(appWidgetId, views) },
            redraw = { updateWidget(context, appWidgetManager, appWidgetId, isCompact) })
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


}

/**
 * The widget's glass at [widthDp] by [glassHeightDp]: Deck's stack of cards, or one surface (with
 * Ticket's notch). The home-screen widget and the settings screen's preview both draw it here.
 */
internal fun renderWidgetGlass(
    context: Context,
    config: WidgetConfiguration,
    theme: AppThemeConfiguration,
    wallpaperHarmony: WidgetWallpaperHarmony?,
    widthDp: Float,
    glassHeightDp: Float,
    collectionLayout: WidgetCollectionLayout?,
    accentArgb: Long?,
    progress: Float?,
    queueSize: Int,
): android.graphics.Bitmap {
    // Scale proportionally with 100% exact aspect ratio so corners and rims are never distorted
    val density = context.resources.displayMetrics.density
    val maxTargetDim = 320f
    val scale = (maxTargetDim / maxOf(widthDp, glassHeightDp)).coerceAtMost(density).coerceAtLeast(1.0f)
    val widthPx = (widthDp * scale).roundToInt().coerceAtLeast(100)
    val heightPx = (glassHeightDp * scale).roundToInt().coerceAtLeast(50)
    val fontScale = context.resources.configuration.fontScale
    // Deck's glass is its stack of cards; every other layout is one surface.
    return if (WidgetDeck.shown(config, collectionLayout, fontScale)) {
        WidgetDeck.renderGlass(widthPx, heightPx, config, theme, scale, wallpaperHarmony, accentArgb,
            progress, backCards = WidgetDeck.backCards(queueSize))
    } else {
        WidgetGlassRenderer.renderGlassBitmap(
            widthPx = widthPx,
            heightPx = heightPx,
            config = config,
            theme = theme,
            density = scale,
            wallpaperHarmony = wallpaperHarmony,
            proximityAccentArgb = accentArgb,
            progressFraction = progress,
        ).let { glass ->
            // Ticket's glass has a notch cut where its stub tears off.
            if (WidgetArt.ticketNotched(config, collectionLayout, fontScale)) WidgetArt.notch(glass, scale) else glass
        }
    }
}
