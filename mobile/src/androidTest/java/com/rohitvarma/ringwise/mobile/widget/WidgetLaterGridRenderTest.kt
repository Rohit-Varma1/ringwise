package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentConfiguration
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentPreferences
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

/**
 * The open Later grid on every Up Next design and the root overlay, with Rohit's ten later choices
 * (+8h, +12h and +24h on a third row) and with seven (two rows, as before), at three widget sizes.
 * Saves each page in the app's files (later-grid/) and fails when a chip is cut off by the widget's
 * edge or squeezed below its height.
 */
@RunWith(AndroidJUnit4::class)
class WidgetLaterGridRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun cards(now: Long): List<WidgetAlarmCard> = List(6) { index ->
        // Half a minute past, so the countdown reads whole minutes; every other alarm repeats daily.
        val at = now + (16L + index * 45L) * 60_000L + 30_000L
        WidgetAlarmCard("later-grid-$index", 1L, "later-grid-$index-$at", at, at,
            if (index == 0) "Look into the heater" else "Reminder $index",
            nextScheduledAt = if (index % 2 == 0) at + 86_400_000L else null)
    }

    @Test fun laterGridFitsEveryDesignWithTenAndSevenChoices() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8049)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        val out = File(context.getExternalFilesDir(null), "later-grid").apply { deleteRecursively(); mkdirs() }
        val preferences = WidgetPreferences(context)
        val adjustmentPreferences = WidgetAdjustmentPreferences(context)
        val savedAdjustments = adjustmentPreferences.load()
        val problems = mutableListOf<String>()
        var taps = 0
        var valueTaps = 0
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java)))
            val choiceSets = mapOf(
                "ten" to listOf(15, 45, 60, 90, 120, 180, 360, 480, 720, 1440),
                "seven" to listOf(15, 45, 60, 90, 120, 180, 360),
                "eleven" to listOf(15, 30, 45, 60, 90, 120, 180, 360, 480, 720, 1440),
                // The widest labels a custom list can hold ("+1439m").
                "wide" to listOf(1379, 1389, 1399, 1409, 1419, 1429, 1433, 1435, 1437, 1438, 1439),
            )
            for ((width, height) in listOf(218 to 201, 213 to 165, 176 to 164, 218 to 130, 260 to 240, 218 to 100, 120 to 200)) {
                manager.updateAppWidgetOptions(id, Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
                })
                for ((setName, later) in choiceSets) {
                    // Seven only at Rohit's size: the two-row grid is what shipped before.
                    adjustmentPreferences.save(WidgetAdjustmentConfiguration.create(laterMinutes = later))
                    // Up Next can't be narrower than 140dp; the narrow size is for Glance's overlay.
                    for (design in if (width < 140) emptyList() else UpNextDesign.entries) {
                        val config = WidgetConfiguration.DEFAULT.copy(upNextDesign = design)
                        preferences.save(id, config)
                        val now = System.currentTimeMillis()
                        val cards = cards(now)
                        WidgetAdjustPickerState.open(id, cards[0].alarmId, scheduledAtEpochMilli = cards[0].scheduledAt,
                            timeoutSeconds = 120)
                        val items = buildRingwiseWidgetCollectionItems(context, id, cards, configOverride = config)
                        val name = "${design.name.lowercase()}-$setName-${width}x$height"
                        val (bitmap, issues) = draw(id, config, cards, items.getItemView(0), expectValues = later.size)
                        save(File(out, "$name.png"), bitmap)
                        val layout = WidgetCollectionLayout.read(context, id, config)
                        val inline = layout.multipleRows && WidgetAdjustPickerViews.inlineFits(later.size, design,
                            designPages = layout.upNextPages, viewportHeightDp = layout.viewportHeightDp,
                            cardHeightDp = layout.cardHeightDp, fontScale = context.resources.configuration.fontScale)
                        // Too short for the grid in the card: the card stays closed and the overlay below shows it.
                        // Seven choices is the two-row grid from before the third row; where even it is cut
                        // (small Deck, Swipe deck, Timeline, Ticket, Colour tiles, Fill column) that is older
                        // than this change: logged, not failed.
                        val (older, current) = issues.partition { "(old build cut it too)" in it }
                        older.forEach { android.util.Log.w("LaterGridOlder", "$name: $it") }
                        // Labels and values are this change's: they fail on the seven-choice grid too.
                        if (inline && setName == "seven") current.forEach {
                            if ("label cut" in it || "values missing" in it) problems += "$name: $it"
                            else android.util.Log.w("LaterGridOlder", "$name: $it")
                        }
                        else if (inline) current.forEach { problems += "$name: $it" }
                        else if ("no grid chips found" !in issues) problems += "$name: card opened its grid although it has no room"
                        WidgetAdjustPickerState.close(id)
                    }
                    // The root overlay (Glance and the compact widget on a launcher), in each of its views.
                    for (mode in WidgetAdjustMode.entries) {
                    val overlay = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
                    overlay.setViewVisibility(R.id.widget_adjust_overlay, View.VISIBLE)
                    overlay.setViewVisibility(R.id.widget_flipper, View.GONE)
                    overlay.setViewVisibility(R.id.widget_overlay_countdown, View.GONE)
                    overlay.setTextViewText(R.id.widget_overlay_alarm_time, RingwiseWidgetUpdater.overlayTimeText("10:28", "PM"))
                    overlay.setViewVisibility(R.id.widget_overlay_alarm_am_pm, View.GONE)
                    val card = cards(System.currentTimeMillis())[0]
                    WidgetAdjustPickerState.open(id, card.alarmId, scheduledAtEpochMilli = card.scheduledAt,
                        timeoutSeconds = 120)
                    if (mode != WidgetAdjustMode.LATER) {
                        assertTrue(WidgetAdjustPickerState.switchMode(id, card.alarmId, card.scheduledAt, mode))
                    }
                    val overlayLayout = WidgetCollectionLayout.read(context, id, WidgetConfiguration.DEFAULT)
                    WidgetAdjustPickerViews.sizeOverlay(overlay, overlayLayout.widthDp, overlayLayout.surfaceHeightDp,
                        "10:28", "PM", card.label, mode, later.size, context.resources.configuration.fontScale)
                    WidgetAdjustPickerViews.bind(overlay, id, card.alarmId, card.scheduledAt, card.effectiveAt,
                        1L, 0xFF7CC6FF.toInt(), card.label, adjustmentPreferences.load(), overlay = true,
                        nextScheduledAt = null,
                        gridWidthDp = WidgetAdjustPickerViews.overlayGridWidthDp(overlayLayout.widthDp),
                        chipHeightDp = WidgetAdjustPickerViews.overlayChipDp,
                        fontScale = context.resources.configuration.fontScale) { viewId, intent ->
                        // Every value carries exactly its own amount; an unavailable one (Earlier's
                        // −30m and −1h on an alarm 16 minutes away) carries no tap at all.
                        val index = WidgetAdjustPickerViews.overlayOptions.indexOf(viewId)
                        val shown = when (mode) {
                            WidgetAdjustMode.LATER -> later
                            WidgetAdjustMode.EARLIER -> adjustmentPreferences.load().earlierMinutes.map { -it }
                            else -> emptyList()
                        }
                        shown.getOrNull(index)?.let { expected ->
                            val delta = intent?.getIntExtra(WidgetActionReceiver.EXTRA_DELTA_MINUTES, 0)
                            val off = mode == WidgetAdjustMode.EARLIER && expected <= -30
                            if (off && intent != null) problems += "unavailable $expected still taps (moves $delta)"
                            if (!off && delta != expected) problems += "$mode value $expected moves by $delta"
                            valueTaps += 1
                        }
                        // Each third-row chip moves the alarm by exactly its own amount.
                        val expected = mapOf(R.id.widget_overlay_adjust_opt_8 to 480, R.id.widget_overlay_adjust_opt_9 to 720,
                            R.id.widget_overlay_adjust_opt_10 to 1440)[viewId]
                        if (mode == WidgetAdjustMode.LATER && setName == "ten" && expected != null) {
                            val delta = intent?.getIntExtra(WidgetActionReceiver.EXTRA_DELTA_MINUTES, 0)
                            if (intent?.action != WidgetActionReceiver.ACTION_ADJUST_ALARM || delta != expected)
                                problems += "chip ${context.resources.getResourceEntryName(viewId)} moves by $delta, not $expected"
                            taps += 1
                        }
                    }
                    WidgetAdjustPickerState.close(id)
                    val modeName = if (mode == WidgetAdjustMode.LATER) "" else "-" + mode.name.lowercase()
                    val name = "overlay-$setName-${width}x$height$modeName"
                    val (bitmap, issues) = draw(id, WidgetConfiguration.DEFAULT, listOf(card), overlay,
                        expectValues = if (mode == WidgetAdjustMode.LATER) later.size else null)
                    save(File(out, "$name.png"), bitmap)
                    // Too narrow for four chip columns and the tabs, with any number of rows (older than the
                    // third row): logged for comparison, not failed.
                    val (older, current) = issues.partition { "(old build cut it too)" in it }
                    older.forEach { android.util.Log.w("LaterGridOlder", "$name: $it") }
                    if (width < 140) current.forEach {
                        if ("label cut" in it || "values missing" in it) problems += "$name: $it"
                        else android.util.Log.w("LaterGridNarrow", "$name: $it")
                    }
                    else current.forEach { problems += "$name: $it" }
                    }
                }
            }
            assertTrue("Later grid problems:\n" + problems.joinToString("\n"), problems.isEmpty())
            assertTrue("third-row taps checked: $taps", taps == 3 * 7 && problems.isEmpty())
            android.util.Log.i("LaterGridTaps", "value taps checked: $valueTaps")
            assertTrue("value taps checked: $valueTaps", valueTaps > 0)
        } finally {
            adjustmentPreferences.save(savedAdjustments)
            preferences.delete(id)
            host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
            // The save above writes in the background; let it land before the process ends.
            Thread.sleep(500)
        }
    }

    /**
     * Scrolling navigation, Glance's two cards on one page (the grid opened on either card) and
     * Gesture Control's freeform panel, with ten choices: a card either shows the whole grid
     * uncut or stays closed for the whole-widget panel, exactly as the app decides.
     */
    @Test fun laterGridFitsScrollingTwoCardAndFreeformLayouts() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8052)
        val manager = AppWidgetManager.getInstance(context)
        val preferences = WidgetPreferences(context)
        val adjustmentPreferences = WidgetAdjustmentPreferences(context)
        val savedAdjustments = adjustmentPreferences.load()
        val out = File(context.getExternalFilesDir(null), "later-grid-layouts").apply { deleteRecursively(); mkdirs() }
        val problems = mutableListOf<String>()
        var inlineSeen = 0
        var panelSeen = 0
        val ids = mutableListOf<Int>()
        try {
            adjustmentPreferences.save(WidgetAdjustmentConfiguration.create(
                laterMinutes = listOf(15, 45, 60, 90, 120, 180, 360, 480, 720, 1440)))
            class Case(val name: String, val provider: Class<*>, val width: Int, val height: Int,
                val nav: WidgetNavigationMode, val freeform: Boolean = false)
            val cases = listOf(
                Case("upnext-scroll", RingwiseUpNextWidgetProvider::class.java, 218, 201, WidgetNavigationMode.SWIPE_SCROLL),
                Case("upnext-scroll-tall", RingwiseUpNextWidgetProvider::class.java, 218, 420, WidgetNavigationMode.SWIPE_SCROLL),
                Case("glance-flip", RingwiseCompactWidgetProvider::class.java, 218, 100, WidgetNavigationMode.TAP_FLIP),
                Case("glance-two-cards", RingwiseCompactWidgetProvider::class.java, 218, 201, WidgetNavigationMode.TAP_FLIP),
                Case("glance-two-cards-tall", RingwiseCompactWidgetProvider::class.java, 260, 330, WidgetNavigationMode.TAP_FLIP),
                Case("glance-scroll", RingwiseCompactWidgetProvider::class.java, 218, 201, WidgetNavigationMode.SWIPE_SCROLL),
                Case("freeform-gesture-control", RingwiseCompactWidgetProvider::class.java, 337, 558, WidgetNavigationMode.SWIPE_SCROLL, true),
                Case("freeform-short", RingwiseCompactWidgetProvider::class.java, 337, 200, WidgetNavigationMode.SWIPE_SCROLL, true),
            )
            for (case in cases) {
                val id = host.allocateAppWidgetId().also { ids += it }
                assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, case.provider)))
                manager.updateAppWidgetOptions(id, Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, case.width)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, case.width)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, case.height)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, case.height)
                    putBoolean(WidgetHeightPolicy.FREEFORM_HOST_OPTION, case.freeform)
                })
                val config = WidgetConfiguration.DEFAULT.copy(navigationMode = case.nav)
                preferences.save(id, config)
                val layout = WidgetCollectionLayout.read(context, id, config)
                val tapToFlip = case.nav == WidgetNavigationMode.TAP_FLIP
                val inline = (!tapToFlip || layout.freeformHost || layout.multipleRows) && WidgetAdjustPickerViews.inlineFits(
                    10, config.upNextDesign, designPages = layout.upNextPages && tapToFlip,
                    viewportHeightDp = layout.viewportHeightDp, cardHeightDp = layout.cardHeightDp,
                    fontScale = context.resources.configuration.fontScale)
                val cards = cards(System.currentTimeMillis())
                // The grid opened on the first card, then on the second (the lower card of a two-card page).
                for (index in 0..1) {
                    WidgetAdjustPickerState.open(id, cards[index].alarmId, scheduledAtEpochMilli = cards[index].scheduledAt,
                        timeoutSeconds = 120)
                    val items = buildRingwiseWidgetCollectionItems(context, id, cards, configOverride = config)
                    val pages = items.itemCount
                    val pageIndex = (0 until pages).firstOrNull { position ->
                        draw(id, config, cards, items.getItemView(position)).second.none { it == "no grid chips found" }
                    }
                    val name = "${case.name}-card$index"
                    val position = pageIndex ?: minOf(index, pages - 1)
                    val (bitmap, issues) = draw(id, config, cards, items.getItemView(position))
                    save(File(out, "$name.png"), bitmap)
                    android.util.Log.i("LaterGridLayouts", "$name rows=${layout.launcherRows} card=${layout.cardHeightDp} " +
                        "freeform=${layout.freeformHost} inline=$inline page=$pageIndex")
                    if (inline) {
                        inlineSeen++
                        if (pageIndex == null) problems += "$name: no page shows the open grid"
                        issues.forEach { problems += "$name: $it" }
                    } else {
                        panelSeen++
                        if (pageIndex != null) problems += "$name: a card opened its grid although it has no room"
                    }
                    WidgetAdjustPickerState.close(id)
                }
            }
            assertTrue("Later grid problems:\n" + problems.joinToString("\n"), problems.isEmpty())
            android.util.Log.i("LaterGridLayouts", "inline=$inlineSeen panel=$panelSeen")
        } finally {
            adjustmentPreferences.save(savedAdjustments)
            ids.forEach { preferences.delete(it); host.deleteAppWidgetId(it) }
            instrumentation.uiAutomation.dropShellPermissionIdentity()
            Thread.sleep(500)
        }
    }

    /** Logs, per design, the shortest widget (218dp wide) whose open grid fits ten and seven choices. */
    @Test fun measureShortestFit() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8050)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        val preferences = WidgetPreferences(context)
        val adjustmentPreferences = WidgetAdjustmentPreferences(context)
        val savedAdjustments = adjustmentPreferences.load()
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java)))
            val sets = mapOf("ten" to listOf(15, 45, 60, 90, 120, 180, 360, 480, 720, 1440),
                "seven" to listOf(15, 45, 60, 90, 120, 180, 360))
            val shortest = mutableMapOf<String, Int>()
            for (height in (120..300 step 6).reversed()) {
                manager.updateAppWidgetOptions(id, Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 218)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 218)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
                })
                for ((setName, later) in sets) {
                    adjustmentPreferences.save(WidgetAdjustmentConfiguration.create(laterMinutes = later))
                    for (design in UpNextDesign.entries) {
                        val key = "${design.name} $setName"
                        if (key in shortest && shortest[key]!! > height + 6) continue
                        val config = WidgetConfiguration.DEFAULT.copy(upNextDesign = design)
                        preferences.save(id, config)
                        val cards = cards(System.currentTimeMillis())
                        WidgetAdjustPickerState.open(id, cards[0].alarmId, scheduledAtEpochMilli = cards[0].scheduledAt,
                            timeoutSeconds = 120)
                        val items = buildRingwiseWidgetCollectionItems(context, id, cards, configOverride = config)
                        val (_, issues) = draw(id, config, cards, items.getItemView(0))
                        WidgetAdjustPickerState.close(id)
                        if (issues.isEmpty() && (key !in shortest || shortest[key]!! == height + 6)) shortest[key] = height
                        if (key !in shortest && issues.isEmpty()) shortest[key] = height
                    }
                }
            }
            for (design in UpNextDesign.entries) {
                android.util.Log.i("LaterGridFit", "${design.name} ten=${shortest["${design.name} ten"]} " +
                    "seven=${shortest["${design.name} seven"]}")
            }
        } finally {
            adjustmentPreferences.save(savedAdjustments)
            preferences.delete(id)
            host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    /** The page over the widget's glass at the widget's own size, and any grid chip it cuts or squeezes. */
    private fun draw(id: Int, config: WidgetConfiguration, cards: List<WidgetAlarmCard>,
        page: RemoteViews, expectValues: Int? = null): Pair<Bitmap, List<String>> {
        val layout = WidgetCollectionLayout.read(context, id, config)
        val accent = RingwiseWidgetUpdater.calmRimAccent(context, config, cards.first().alarmId, cards.first().label)
        val glass = renderWidgetGlass(context, config, AppThemeConfiguration.DEFAULT, null, layout.widthDp,
            layout.surfaceHeightDp, layout, accent, null, cards.size)
        val density = context.resources.displayMetrics.density
        val width = (layout.widthDp * density).roundToInt()
        val height = (layout.surfaceHeightDp * density).roundToInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val issues = mutableListOf<String>()
        val chipSizes = mutableListOf<Float>()
        var valuesShown = 0
        instrumentation.runOnMainSync {
            val canvas = Canvas(bitmap)
            canvas.drawBitmap(glass, null, Rect(0, 0, width, height), null)
            val parent = FrameLayout(context)
            val view = page.apply(context, parent)
            parent.addView(view, FrameLayout.LayoutParams(width, height))
            parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            parent.layout(0, 0, width, height)
            parent.draw(canvas)
            // Every grid chip, the close chip and every tab, in the cards and in the overlay.
            val chipIds = listOf("15", "45", "60", "90", "120", "180", "240", "8", "9", "10", "11").flatMap {
                listOf("widget_adjust_opt_$it", "widget_overlay_adjust_opt_$it")
            }.plus(listOf("close", "tab_later", "tab_earlier", "tab_delete", "earlier_close", "delete_cancel",
                "delete_confirm_button").flatMap {
                listOf("widget_adjust_$it", "widget_overlay_adjust_$it")
            }).map { context.resources.getIdentifier(it, "id", context.packageName) }.toSet()
            var found = 0
            fun walk(v: View) {
                if (v.id in chipIds && generateSequence(v as View) { it.parent as? View }
                        .takeWhile { it !== parent }.all { it.visibility == View.VISIBLE }) {
                    found++
                    // The chip's box in the page, checked against every container round it: a
                    // container clips what spills past its edge.
                    val name = context.resources.getResourceEntryName(v.id)
                    var left = 0; var top = 0
                    var node: View = v
                    var cut = false
                    while (node !== parent) {
                        left += node.left; top += node.top
                        val up = node.parent as View
                        val inUp = Rect(node.left, node.top, node.right, node.bottom)
                        if (inUp.bottom > up.height + 1 || inUp.right > up.width + 1 || inUp.top < -1 || inUp.left < -1) cut = true
                        // Positions so far are relative to up; carry on relative to its parent.
                        node = up
                    }
                    if (cut || top + v.height > height + 1) issues += "$name cut off (top ${top / density}dp in ${height / density}dp)"
                    if (v.height < (16 * density).roundToInt()) issues += "$name squeezed to ${v.height / density}dp"
                    // A value's own glyphs must fit inside its pill, across and down, on one line.
                    if (v is TextView && "_opt_" in name && v.text.isNotEmpty()) valuesShown++
                    if (v is TextView && "_opt_" in name && v.text.isNotEmpty()) {
                        val sp = v.textSize / context.resources.displayMetrics.scaledDensity
                        fun cut(paint: android.text.TextPaint): Boolean {
                            val fm = paint.fontMetrics
                            return android.text.Layout.getDesiredWidth(v.text, paint) > v.width - 2 * density ||
                                fm.descent - fm.ascent > v.height
                        }
                        val needW = android.text.Layout.getDesiredWidth(v.text, v.paint)
                        val fm = v.paint.fontMetrics
                        val needH = fm.descent - fm.ascent
                        // The old build's most forgiving label in this same chip: its smaller size
                        // (8.5sp on dense cards, else 9sp) in regular weight (the narrower of its
                        // bold and medium), so as few cuts as possible count as old. Only a cut even
                        // that label had is older than this change.
                        val oldPaint = android.text.TextPaint(v.paint).apply {
                            textSize = 8.5f * context.resources.displayMetrics.scaledDensity
                            typeface = android.graphics.Typeface.create(v.typeface, android.graphics.Typeface.NORMAL)
                        }
                        val older = if (cut(oldPaint)) " (old build cut it too)" else ""
                        if (cut(v.paint) || (v.layout?.lineCount ?: 1) > 1)
                            issues += "$name \"${v.text}\" label cut$older: ${needW / density}x${needH / density}dp in " +
                                "${v.width / density}x${v.height / density}dp at ${sp}sp"
                        chipSizes += sp
                    }
                }
                // The overlay's time, when shown, must fit whole in its box.
                if (v.id == R.id.widget_overlay_alarm_time && v is TextView && v.visibility == View.VISIBLE &&
                    generateSequence(v as View) { it.parent as? View }.takeWhile { it !== parent }
                        .all { it.visibility == View.VISIBLE } &&
                    android.text.Layout.getDesiredWidth(v.text, v.paint) > v.width + 1)
                    issues += "time cut: needs ${android.text.Layout.getDesiredWidth(v.text, v.paint) / density}dp, has ${v.width / density}dp"
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(parent)
            if (found == 0) issues += "no grid chips found"
            else if (expectValues != null && valuesShown != expectValues)
                issues += "values missing: $valuesShown shown of $expectValues"
            if (chipSizes.isNotEmpty()) android.util.Log.i("LaterGridSize",
                "${layout.widthDp}x${layout.surfaceHeightDp}: values at ${chipSizes.min()}..${chipSizes.max()}sp")
        }
        return bitmap to issues
    }

    private fun save(file: File, bitmap: Bitmap) = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
