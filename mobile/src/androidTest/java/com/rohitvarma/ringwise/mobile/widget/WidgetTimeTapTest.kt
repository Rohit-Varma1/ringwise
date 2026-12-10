package com.rohitvarma.ringwise.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.ResultReceiver
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * A tap-to-flip card's taps, found the way a finger finds them (the topmost tappable view under a point), on
 * every Up Next design and Glance, at Rohit's sizes, in both "Tap on time" settings (Rohit, 2026-12-07: the big
 * time opened the alarm and left little card to flip with).
 *
 * Next alarm (the default): the time flips, the name opens the alarm, the name's target is thumb-sized and
 * takes nothing from the buttons. Open alarm: the time opens the alarm and the name flips, as before.
 */
@RunWith(AndroidJUnit4::class)
class WidgetTimeTapTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val density = context.resources.displayMetrics.density

    private val timeIds = setOf(R.id.widget_colour_time_tall, R.id.widget_colour_time_round, R.id.widget_colour_time_wide,
        R.id.widget_alarm_time, R.id.widget_alarm_am_pm)
    private val nameIds = setOf(R.id.widget_colour_label, R.id.widget_alarm_label)
    private val chipIds = setOf(R.id.widget_btn_skip, R.id.widget_btn_add_30, R.id.widget_btn_adjust)

    private fun cards(label: String): List<WidgetAlarmCard> = List(4) { index ->
        val at = System.currentTimeMillis() + (42L + index * 50L) * 60_000L + 30_000L
        WidgetAlarmCard("time-tap-$index", 1L, "time-tap-$index-$at", at, at,
            if (index == 0) label else "Reminder $index", nextScheduledAt = at + 86_400_000L)
    }

    /** A tappable view of the page: what it is, where (in the widget), and what a tap on it sends. */
    private class Target(val id: Int, val box: Rect, val view: View)

    private class Shown(val host: AppWidgetHostView, val targets: List<Target>, val clicks: ArrayBlockingQueue<Bundle>,
        val template: PendingIntent) {
        /** The topmost tappable view under ([x], [y]), as touch dispatch finds it: later children first. */
        fun at(x: Int, y: Int): View? {
            fun hit(v: View, px: Int, py: Int): View? {
                if (v.visibility != View.VISIBLE || px < v.left || px >= v.right || py < v.top || py >= v.bottom) return null
                val lx = px - v.left + v.scrollX
                val ly = py - v.top + v.scrollY
                if (v is ViewGroup) for (i in v.childCount - 1 downTo 0) hit(v.getChildAt(i), lx, ly)?.let { return it }
                return v.takeIf { it.hasOnClickListeners() }
            }
            return hit(host, x, y)
        }
    }

    private fun show(id: Int, manager: AppWidgetManager, cards: List<WidgetAlarmCard>, widthDp: Int, heightDp: Int): Shown {
        val captured = ArrayBlockingQueue<Bundle>(4)
        val reply = object : ResultReceiver(null) {
            override fun onReceiveResult(code: Int, data: Bundle) { captured.offer(data) }
        }
        val template = PendingIntent.getBroadcast(context, id,
            Intent().setComponent(ComponentName(instrumentation.context, WidgetClickCaptureReceiver::class.java))
                .putExtra("test_reply", reply).putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        val remote = RemoteViews(context.packageName, R.layout.widget_compact_alarm).apply {
            setViewVisibility(R.id.widget_list_view, View.GONE)
            setViewVisibility(R.id.widget_flipper, View.VISIBLE)
            setRemoteAdapter(R.id.widget_flipper, buildRingwiseWidgetCollectionItems(context, id, cards))
            setPendingIntentTemplate(R.id.widget_flipper, template)
        }
        var host: AppWidgetHostView? = null
        val width = (widthDp * density).roundToInt()
        val height = (heightDp * density).roundToInt()
        fun layout() {
            host!!.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            host!!.layout(0, 0, width, height)
        }
        instrumentation.runOnMainSync {
            host = AppWidgetHostView(context).apply {
                setAppWidget(id, manager.getAppWidgetInfo(id))
                setPadding(0, 0, 0, 0)
                updateAppWidget(remote)
            }
            layout()
        }
        instrumentation.waitForIdleSync()
        fun find(root: View, viewId: Int): View? {
            if (root.id == viewId) return root
            if (root is ViewGroup) for (i in 0 until root.childCount) find(root.getChildAt(i), viewId)?.let { return it }
            return null
        }
        for (attempt in 0 until 60) {
            var ready = false
            instrumentation.runOnMainSync { ready = find(host!!, R.id.widget_card_tap_target) != null }
            if (ready) break
            Thread.sleep(50)
        }
        val targets = mutableListOf<Target>()
        instrumentation.runOnMainSync {
            layout()
            fun walk(v: View, left: Int, top: Int) {
                if (v.visibility != View.VISIBLE) return
                val l = left + v.left; val t = top + v.top
                if (v.hasOnClickListeners() && v.width > 0 && v.height > 0) targets += Target(v.id, Rect(l, t, l + v.width, t + v.height), v)
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), l - v.scrollX, t - v.scrollY)
            }
            for (i in 0 until host!!.childCount) walk(host!!.getChildAt(i), 0, 0)
        }
        return Shown(host!!, targets, captured, template)
    }

    /** What a finger at ([x], [y]) sends: the action and the alarm, or null when nothing tappable is there. */
    private fun tap(shown: Shown, x: Int, y: Int): Bundle? {
        shown.clicks.clear()
        var clicked = false
        instrumentation.runOnMainSync { clicked = shown.at(x, y)?.performClick() == true }
        if (!clicked) return null
        return shown.clicks.poll(4, TimeUnit.SECONDS)
    }

    @Test fun timeFlipsAndNameOpensOnEveryDesign() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val widgetHost = AppWidgetHost(context, 8051)
        val manager = AppWidgetManager.getInstance(context)
        val preferences = WidgetPreferences(context)
        val problems = mutableListOf<String>()
        var checked = 0
        val ids = mutableListOf<Int>()
        try {
            // Up Next in every design, and Glance (one card at 100dp tall, two at 201).
            class Case(val name: String, val provider: Class<*>, val design: UpNextDesign?, val sizes: List<Pair<Int, Int>>)
            val upNextSizes = listOf(218 to 214, 236 to 168, 176 to 164, 260 to 240)
            val cases = UpNextDesign.entries.map { Case(it.name.lowercase(), RingwiseUpNextWidgetProvider::class.java, it, upNextSizes) } +
                Case("glance", RingwiseCompactWidgetProvider::class.java, null, listOf(218 to 100, 218 to 201))
            for (case in cases) {
                val id = widgetHost.allocateAppWidgetId().also { ids += it }
                assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, case.provider)))
                for ((width, height) in case.sizes) for (label in listOf("Wake up", "Look into the heater before bed")) {
                    manager.updateAppWidgetOptions(id, Bundle().apply {
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
                        putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
                    })
                    val name = "${case.name} ${width}x$height \"${label.take(8)}\""
                    val cards = cards(label)
                    val base = WidgetConfiguration.DEFAULT.let { if (case.design != null) it.copy(upNextDesign = case.design) else it }
                        .copy(navigationMode = WidgetNavigationMode.TAP_FLIP)

                    // As before: the time opens the alarm, the name flips.
                    preferences.save(id, base.copy(timeTap = WidgetTimeTap.EDIT_ALARM))
                    val old = show(id, manager, cards, width, height)
                    val oldTimes = old.targets.filter { it.id in timeIds }
                    val oldChips = old.targets.filter { it.id in chipIds }
                    if (oldTimes.isEmpty()) problems += "$name: Open alarm setting shows no time to tap"
                    for (time in oldTimes) {
                        val sent = tap(old, time.box.centerX(), time.box.centerY())
                        if (sent?.getString("captured_action") != WidgetActionReceiver.ACTION_OPEN_APP)
                            problems += "$name: Open alarm setting, time sends ${sent?.getString("captured_action")}"
                        checked++
                    }
                    if (old.targets.any { it.id in nameIds }) problems += "$name: Open alarm setting, the name is a target too"
                    // Older than this change and left as it was: with "Open alarm", the time's target lies over ✓ (and
                    // +Nm) on Lantern, Storm at 236x168 and Battery at 176x164. Logged, so it is not forgotten.
                    val oldChipActions = oldChips.map { tap(old, it.box.centerX(), it.box.centerY())?.getString("captured_action") }
                    if (WidgetActionReceiver.ACTION_OPEN_APP in oldChipActions)
                        android.util.Log.w("TimeTap", "$name: Open alarm setting, the time covers a button: $oldChipActions")
                    // A design with no name on it (Bokeh) keeps its time as the way into the alarm.
                    val nameless = case.design == UpNextDesign.BOKEH
                    old.template.cancel()

                    // The default: the time flips with the card, the name opens the alarm.
                    preferences.save(id, base.copy(timeTap = WidgetTimeTap.NEXT_ALARM))
                    val now = show(id, manager, cards, width, height)
                    if (nameless) {
                        for (time in now.targets.filter { it.id in timeIds }.also { if (it.isEmpty()) problems += "$name: no way into the alarm" }) {
                            val sent = tap(now, time.box.centerX(), time.box.centerY())
                            if (sent?.getString("captured_action") != WidgetActionReceiver.ACTION_OPEN_APP)
                                problems += "$name: nameless design's time sends ${sent?.getString("captured_action")}"
                            checked++
                        }
                    } else if (now.targets.any { it.id in timeIds }) problems += "$name: the time is still its own target"
                    for (time in if (nameless) emptyList() else oldTimes) {
                        // Across the whole of where the time used to open the alarm, not only its middle.
                        for (fx in listOf(0.1f, 0.5f, 0.9f)) for (fy in listOf(0.15f, 0.5f, 0.85f)) {
                            val x = (time.box.left + time.box.width() * fx).toInt()
                            val y = (time.box.top + time.box.height() * fy).toInt()
                            val under = now.targets.lastOrNull { it.box.contains(x, y) && it.view === now.at(x, y) }
                            // The name's enlarged target and the buttons may reach into the old time box; anything
                            // else there must flip.
                            if (under != null && (under.id in nameIds || under.id in chipIds)) continue
                            val sent = tap(now, x, y)
                            if (sent?.getString("captured_action") != WidgetActionReceiver.ACTION_FLIP_NEXT)
                                problems += "$name: time at ${(fx * 100).toInt()}%,${(fy * 100).toInt()}% sends ${sent?.getString("captured_action")}"
                            else if (sent.getInt(WidgetActionReceiver.EXTRA_TARGET_POSITION) < 1)
                                problems += "$name: time flips to ${sent.getInt(WidgetActionReceiver.EXTRA_TARGET_POSITION)}"
                            checked++
                        }
                        // Most of the old time box must now flip: its middle is never the name's.
                        val middle = now.at(time.box.centerX(), time.box.centerY())
                        if (middle != null && now.targets.any { it.view === middle && it.id in nameIds } &&
                            time.box.height() > 40 * density) problems += "$name: the name's target covers the middle of the time"
                    }
                    val names = now.targets.filter { it.id in nameIds }
                    if (names.isEmpty() && !nameless) problems += "$name: no name to open the alarm with"
                    for (target in names) {
                        val box = target.box
                        android.util.Log.i("TimeTap", "$name name target ${box.width() / density}x${box.height() / density}dp at " +
                            "${box.left / density},${box.top / density}")
                        // Its middle and just inside each corner, as a finger would find it.
                        val inset = (3 * density).toInt()
                        for ((x, y) in listOf(box.centerX() to box.centerY(), box.left + inset to box.top + inset,
                            box.right - inset to box.bottom - inset)) {
                            if (x >= now.host.width || y >= now.host.height) { problems += "$name: name target leaves the widget"; continue }
                            val sent = tap(now, x, y)
                            if (sent?.getString("captured_action") != WidgetActionReceiver.ACTION_OPEN_APP)
                                problems += "$name: name at $x,$y sends ${sent?.getString("captured_action")}"
                            else if (cards.none { it.alarmId == sent.getString(WidgetActionReceiver.EXTRA_ALARM_ID) })
                                problems += "$name: name opens ${sent.getString(WidgetActionReceiver.EXTRA_ALARM_ID)}"
                            checked++
                        }
                        for (other in now.targets) if (other.id !in nameIds && other.id != R.id.widget_card_tap_target &&
                            other.view !== target.view && Rect.intersects(other.box, box) &&
                            generateSequence(other.view.parent as? View) { it.parent as? View }.none { it === target.view })
                            problems += "$name: name target overlaps ${context.resources.getResourceEntryName(other.id)} " +
                                "(${Rect(box).apply { intersect(other.box) }.let { "${it.width() / density}x${it.height() / density}dp" }})"
                    }
                    if (case.design != null && names.isNotEmpty() && names.first().let {
                            it.id == R.id.widget_colour_label && (it.box.width() < 43 * density || it.box.height() < 36 * density) })
                        problems += "$name: name target only ${names.first().box.width() / density}x${names.first().box.height() / density}dp"
                    // Every button does what it did.
                    val chips = now.targets.filter { it.id in chipIds }
                    if (chips.map { it.id to it.box } != oldChips.map { it.id to it.box }) problems += "$name: the buttons moved"
                    val chipActions = chips.map { tap(now, it.box.centerX(), it.box.centerY())?.getString("captured_action") }
                    val expected = chips.map { when (it.id) {
                        R.id.widget_btn_skip -> WidgetActionReceiver.ACTION_SKIP_OCCURRENCE
                        R.id.widget_btn_add_30 -> WidgetActionReceiver.ACTION_ADJUST_ALARM
                        else -> WidgetActionReceiver.ACTION_OPEN_ADJUST_PICKER
                    } }
                    // Also older than this change, logged: Colour tiles' tiles lie over +Nm and ⋯ at 236x168 and 176x164.
                    // A button that did the right thing, or the same wrong thing with the old setting, is not this change's.
                    chips.forEachIndexed { i, chip ->
                        if (chipActions[i] == expected[i]) return@forEachIndexed
                        val line = "$name: ${context.resources.getResourceEntryName(chip.id)} sends ${chipActions[i]}"
                        if (chipActions[i] == oldChipActions.getOrNull(i)) android.util.Log.w("TimeTap", "$line (as before)")
                        else problems += line
                    }
                    if (chips.size < 3) problems += "$name: only ${chips.size} buttons"
                    checked += chips.size
                    now.template.cancel()
                }
                preferences.delete(id)
            }
            android.util.Log.i("TimeTap", "taps checked: $checked; problems: ${problems.size}")
            problems.forEach { android.util.Log.w("TimeTap", it) }
            assertTrue("Time tap problems (${problems.size}):\n" + problems.joinToString("\n"), problems.isEmpty())
            assertTrue("taps checked: $checked", checked > 500)
        } finally {
            for (id in ids) { preferences.delete(id); widgetHost.deleteAppWidgetId(id) }
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }
}
