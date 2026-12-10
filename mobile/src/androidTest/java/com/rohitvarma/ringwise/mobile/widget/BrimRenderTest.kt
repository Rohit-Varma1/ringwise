package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Brim as whole cards (the page's own views over the card's glass, on nothing), saved to the app's cache (brim/)
 * to be laid over Rohit's home screen beside the draft; the update's size with twenty alarms; and helpers for
 * trying it on a real launcher on the test emulator (run one method with `-e class ...#method`).
 */
@RunWith(AndroidJUnit4::class)
class BrimRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val out = File(context.cacheDir, "brim").apply { mkdirs() }
    private val flow = listOf("brim-flow-a" to 38L, "brim-flow-b" to 127L, "brim-flow-c" to 318L, "brim-flow-d" to 500L)

    private fun emulatorOnly() = check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }

    private fun card(n: Int, at: Long, label: String, repeats: Boolean) =
        WidgetAlarmCard("brim-$n", 1L, "brim-$n-$at", at, at, label, nextScheduledAt = if (repeats) at + 86_400_000L else null)

    private fun clock(time: String): Long {
        val zone = ZoneId.systemDefault()
        var at = LocalDate.now(zone).atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()
        if (at < System.currentTimeMillis() + 60_000L) at += 86_400_000L
        return at
    }

    private fun withWidget(block: (Int, AppWidgetManager) -> Unit) {
        emulatorOnly()
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8049)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        try {
            manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java))
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.BRIM, opacity = 0.41f, timeTap = WidgetTimeTap.EDIT_ALARM))
            block(id, manager)
        } finally {
            WidgetPreferences(context).delete(id); host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    private fun size(manager: AppWidgetManager, id: Int, w: Int, h: Int) = manager.updateAppWidgetOptions(id, Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w)
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h)
    })

    /**
     * A page as a launcher shows it: the widget [reported] dp tall in its options, the page's view [h] dp tall, as
     * Pixel Launcher does (Rohit's widget: 214 reported, 202 shown; a test that drew the page at the reported
     * height never saw its buttons hang off the card's bottom, 2026-11-21). Saved, and every button and word must
     * lie whole inside the view, the buttons clear of its bottom edge and of the digits.
     */
    // The pages here are drawn with "Tap on time: Open alarm": the time's own tap target marks where the digits
    // are. The default (the time flips, the name opens the alarm) is WidgetTimeTapTest's.
    private fun shown(id: Int, manager: AppWidgetManager, name: String, w: Int, h: Int, reported: Int, cards: List<WidgetAlarmCard>,
        page: Int = 0, chips: Int = 3) {
        size(manager, id, w, reported)
        val started = System.nanoTime()
        val pages = buildRingwiseWidgetCollectionPages(context, id, cards)
        val drawMs = (System.nanoTime() - started) / 1_000_000
        val density = context.resources.displayMetrics.density
        val wPx = (w * density).toInt()
        val hPx = (h * density).toInt()
        val bitmap = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
        val boxes = ArrayList<Pair<String, android.graphics.Rect>>()
        instrumentation.runOnMainSync {
            val canvas = Canvas(bitmap)
            // The card's glass as Rohit has it: Smoked obsidian at 41%.
            canvas.drawRoundRect(RectF(0f, 0f, wPx.toFloat(), hPx.toFloat()), 24f * density, 24f * density,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x690B0D14 })
            // Inside a frame, as a launcher's flipper holds a page.
            val frame = FrameLayout(context)
            val view = pages.views[page].apply(context, frame)
            frame.addView(view)
            frame.measure(View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY))
            frame.layout(0, 0, wPx, hPx)
            frame.draw(canvas)
            fun box(viewId: Int, label: String) {
                val v = frame.findViewById<View>(viewId) ?: return
                // Not isShown: the frame is in no window.
                var at: View? = v
                while (at != null && at !== frame) { if (at.visibility != View.VISIBLE) return; at = at.parent as? View }
                if (v.width == 0 || v.height == 0) return
                boxes += label to android.graphics.Rect(0, 0, v.width, v.height).also { frame.offsetDescendantRectToMyCoords(v, it) }
            }
            box(R.id.widget_btn_skip_chip, "chip"); box(R.id.widget_btn_add_30_chip, "chip")
            box(R.id.widget_btn_adjust_chip, "chip"); box(R.id.widget_btn_first_chip, "chip")
            for (ink in intArrayOf(R.id.widget_colour_ink_1, R.id.widget_colour_ink_2, R.id.widget_colour_ink_3,
                    R.id.widget_colour_ink_4, R.id.widget_colour_ink_5, R.id.widget_colour_ink_6)) box(ink, "words")
            box(R.id.widget_colour_time_tall, "digits")
        }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Log.i("BrimRender", "$name: ${pages.views.size} pages drawn in $drawMs ms; $boxes")
        // -1: a state with its own buttons; they are looked at in the saved picture.
        assertTrue("$name: ${boxes.count { it.first == "chip" }} buttons show, not $chips: $boxes",
            chips < 0 || boxes.count { it.first == "chip" } == chips)
        assertTrue("$name: no words show: $boxes", boxes.any { it.first == "words" })
        for ((label, box) in boxes) {
            // A words' mask keeps two empty pixels round its ink, and a page of a half pixel more than the view is a pixel taller.
            val spare = if (label == "words") 2 else 0
            assertTrue("$name: $label at $box lie outside the ${wPx}x$hPx card",
                box.left >= -spare && box.top >= -spare && box.right <= wPx + spare && box.bottom <= hPx + spare)
        }
        val digits = boxes.first { it.first == "digits" }.second
        for ((_, box) in boxes.filter { it.first == "chip" }) {
            assertTrue("$name: a button at $box is nearer than 4 dp to the card's bottom ($hPx)", box.bottom <= hPx - 4 * density)
            assertTrue("$name: a button at $box is nearer than 3 dp to the digits at $digits", box.top >= digits.bottom + 3 * density)
        }
    }

    @Test fun renderCards() = withWidget { id, manager ->
        val now = System.currentTimeMillis()
        // The draft's card, 216 × 196 dp, on a launcher that reports it 12 dp taller, as Rohit's does.
        fun shot(name: String, w: Int, h: Int, cards: List<WidgetAlarmCard>, page: Int = 0, chips: Int = 3) =
            shown(id, manager, name, w, h, h + 12, cards, page, chips)
        fun inMinutes(m: Long, label: String = "Vacuum · alternate days") = listOf(
            card(1, now + m * 60_000L + 30_000L, label, true), card(2, now + (m + 311) * 60_000L, "Walk", false))
        for (m in longArrayOf(318, 127, 38, 4)) shot("close_$m", 216, 196, inMinutes(m))
        shot("later_page", 216, 196, listOf(card(1, now + 20 * 60_000L, "First", false)) + inMinutes(127), page = 1, chips = 4)
        for (time in listOf("01:05", "12:38", "11:11", "22:50", "10:00")) {
            shot("time_${time.replace(":", "")}", 216, 196, listOf(card(1, clock(time), "Morning workout", true), card(2, clock(time) + 3_600_000L, "Walk", false)))
        }
        shot("again_38", 216, 196, inMinutes(38))
        shot("small", 176, 164, inMinutes(38))
        shot("large", 260, 240, inMinutes(38))
        assertTrue(File(out, "close_38.png").length() > 10_000)
    }

    /**
     * Rohit's widget exactly (218 × 214 dp reported, 218 × 202 shown), first and later page; the same card on a
     * launcher that reports the height it shows; and his second Up Next widget's size (236 × 168, a smaller card
     * than the draft's) both ways.
     */
    @Test fun wholeCardShowsOnEveryLauncher() = withWidget { id, manager ->
        val now = System.currentTimeMillis()
        val cards = listOf(card(1, now + 38 * 60_000L + 30_000L, "Take allergy medicine", true),
            card(2, now + 53 * 60_000L, "Walk", false), card(3, now + 200 * 60_000L, "Call home", true))
        shown(id, manager, "pixel_first", 218, 202, 214, cards)
        shown(id, manager, "pixel_later", 218, 202, 214, cards, page = 1, chips = 4)
        shown(id, manager, "pixel_last", 218, 202, 214, cards, page = 2, chips = 4)
        shown(id, manager, "honest_first", 218, 214, 214, cards)
        shown(id, manager, "honest_later", 218, 214, 214, cards, page = 1, chips = 4)
        shown(id, manager, "short_first", 236, 168, 168, cards)
        shown(id, manager, "short_later", 236, 168, 168, cards, page = 1, chips = 4)
        shown(id, manager, "short_reported_taller", 236, 156, 168, cards)
        shown(id, manager, "smallest", 176, 164, 164, cards)
    }

    /** Rohit's widget with the first alarm skipped, ringing and done (each has its own buttons), and a 24-hour clock's widest time. */
    @Test fun everyStateShowsWhole() = withWidget { id, manager ->
        val now = System.currentTimeMillis()
        val next = card(2, now + 53 * 60_000L, "Walk", false)
        fun first(status: WidgetCardStatus, at: Long = now + 38 * 60_000L) =
            listOf(card(1, at, "Take allergy medicine", true).copy(status = status), next)
        shown(id, manager, "state_skipped", 218, 202, 214, first(WidgetCardStatus.SKIPPED), chips = -1)
        shown(id, manager, "state_ringing", 218, 202, 214, first(WidgetCardStatus.RINGING, now - 20_000L), chips = -1)
        shown(id, manager, "state_done", 218, 202, 214, first(WidgetCardStatus.DONE, now - 20_000L), chips = -1)
        shown(id, manager, "state_due_now", 218, 202, 214, first(WidgetCardStatus.ACTIVE, now + 50_000L))
        shown(id, manager, "state_far", 218, 202, 214, first(WidgetCardStatus.ACTIVE, now + 600 * 60_000L))
        shown(id, manager, "time_2250", 218, 202, 214, listOf(card(1, clock("22:50"), "Night medicine with a long name", true), next))
        shown(id, manager, "time_0001", 218, 202, 214, listOf(card(1, clock("00:01"), "A", false), next))
    }

    /**
     * A colour Rohit picks himself ("My colour") is the liquid's colour as picked: his dark green #454B1B came out
     * lime on 2026-11-29, because every dark colour was lifted to full brightness. Drawn at his level that day
     * (3 h 26 m), half full and nearly due, beside another dark colour and a bright one; the lower liquid (the
     * digits' band, the most coloured pixels) must be no brighter than the picked colour allows.
     */
    @Test fun pickedColourIsTheLiquid() = withWidget { id, manager ->
        val now = System.currentTimeMillis()
        val density = context.resources.displayMetrics.density
        for ((name, colour) in listOf("green" to 0xFF454B1B, "navy" to 0xFF14285A, "mint" to 0xFF76E6D2)) {
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.BRIM, opacity = 0.41f, timeTap = WidgetTimeTap.EDIT_ALARM,
                artStyles = mapOf(UpNextDesign.BRIM to WidgetArtStyle(source = ArtColorSource.CUSTOM, color = colour, strength = 0.8f))))
            for (m in longArrayOf(206, 100, 4)) {
                shown(id, manager, "picked_${name}_$m", 218, 202, 214,
                    listOf(card(1, now + m * 60_000L + 30_000L, "Weigh in before breakfast", true), card(2, now + (m + 150) * 60_000L, "Walk", false)))
                val picture = android.graphics.BitmapFactory.decodeFile(File(out, "picked_${name}_$m.png").path)
                // The liquid's body: the digits' lowest 6 dp (they end 153 dp down the draft), under the liquid at
                // every level, its solid coloured pixels (not the bubbles, the glass wall or the card). Their middle
                // value, channel by channel. For a dark pick it must be the picked colour: no lighter than 1.3
                // times it, no darker than half (the glass's thick sides darken it), and the same hue. The first
                // build passed a looser check while a shallow pool read pale sage (121, 126, 85 for 69, 75, 27).
                val hsv = FloatArray(3); val want = FloatArray(3)
                android.graphics.Color.colorToHSV(colour.toInt(), want)
                val body = ArrayList<Int>()
                for (y in (140 * density).toInt() until (146 * density).toInt()) for (x in 0 until picture.width) {
                    val p = picture.getPixel(x, y)
                    android.graphics.Color.colorToHSV(p, hsv)
                    if (android.graphics.Color.alpha(p) > 240 && hsv[1] > 0.3f) body += p
                }
                assertTrue("picked_${name}_$m: no liquid found (${body.size})", body.size > 200)
                fun middle(channel: (Int) -> Int) = body.map(channel).sorted()[body.size / 2]
                val mid = intArrayOf(middle { android.graphics.Color.red(it) }, middle { android.graphics.Color.green(it) }, middle { android.graphics.Color.blue(it) })
                val pick = intArrayOf(android.graphics.Color.red(colour.toInt()), android.graphics.Color.green(colour.toInt()), android.graphics.Color.blue(colour.toInt()))
                android.graphics.Color.colorToHSV(android.graphics.Color.rgb(mid[0], mid[1], mid[2]), hsv)
                val turn = Math.abs(hsv[0] - want[0]).let { minOf(it, 360f - it) }
                Log.i("BrimRender", "picked_${name}_$m: body ${mid.toList()} over ${body.size} pixels, picked ${pick.toList()}, hue off $turn")
                assertTrue("picked_${name}_$m: the body's hue is $turn degrees off", turn <= 25f)
                if (want[2] < 0.85f) for (c in 0..2) {
                    assertTrue("picked_${name}_$m: the body is ${mid.toList()}, the picked colour ${pick.toList()}",
                        mid[c] <= pick[c] * 1.3f + 10 && mid[c] >= pick[c] * 0.5f - 8)
                }
            }
        }
    }

    /** Twenty alarms: the update as it travels, whole and as a tap-to-flip widget sends it, and the system's own check. */
    @Test fun twentyAlarmsStayWithinWhatAndroidDelivers() = withWidget { id, manager ->
        size(manager, id, 216, 196)
        val cards = List(WidgetCardSessions.CARD_LIMIT) { index ->
            card(index, System.currentTimeMillis() + (14 + index * 35) * 60_000L, "Take vitamin C medicine $index", true)
        }
        fun bytes(views: RemoteViews): Int {
            val parcel = android.os.Parcel.obtain()
            return try { views.writeToParcel(parcel, 0); parcel.dataSize() } finally { parcel.recycle() }
        }
        val started = System.nanoTime()
        val pages = buildRingwiseWidgetCollectionPages(context, id, cards)
        Log.i("BrimRender", "twenty pages drawn in ${(System.nanoTime() - started) / 1_000_000} ms")
        val root = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
        root.setRemoteAdapter(R.id.widget_flipper, pages.items())
        val whole = bytes(root)
        Log.i("BrimRender", "whole update $whole bytes for ${pages.views.size} pages")
        assertTrue("the update is $whole bytes", whole <= 235_000)
        for (around in listOf(0, 7)) {
            val windowed = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
            windowed.setRemoteAdapter(R.id.widget_flipper, pages.items(around = around))
            val size = bytes(windowed)
            Log.i("BrimRender", "windowed update around page $around $size bytes")
            assertTrue("the windowed update is $size bytes", size <= 100_000)
        }
        manager.updateAppWidget(id, root)
        val again = System.nanoTime()
        buildRingwiseWidgetCollectionPages(context, id, cards)
        Log.i("BrimRender", "twenty pages drawn again in ${(System.nanoTime() - again) / 1_000_000} ms")
    }

    /** Alarms 38 minutes, about 2 hours, 5 hours and 8 hours ahead, for a launcher widget. */
    @Test fun createAlarms() = runBlocking {
        emulatorOnly()
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        flow.forEachIndexed { i, (id, minutes) ->
            val at = now.plus(minutes, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MINUTES).atZone(zone)
            val rule = if (i % 2 == 0) RecurrenceRule.Daily(at.toLocalTime()) else RecurrenceRule.Once(at.toLocalDate(), at.toLocalTime())
            AlarmRuntime.repository(context).save(AlarmDefinition(id, listOf("Vacuum · alternate days", "Walk", "Call home", "Pay the bills")[i],
                true, Schedule(zone, at.toLocalDate(), rule), wakeConfirmationMode = WakeConfirmationMode.NEVER,
                createdAt = now, updatedAt = now))
        }
        AlarmRuntime.reconciler(context).reconcile()
        RingwiseWidgetUpdater.updateAllWidgets(context)
    }

    /** Asks the launcher to add an Up Next widget (it shows its own Add sheet). */
    @Test fun askForWidget() {
        emulatorOnly()
        instrumentation.startActivitySync(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Log.i("BrimRender", "asked the launcher: ${AppWidgetManager.getInstance(context)
            .requestPinAppWidget(ComponentName(context, RingwiseUpNextWidgetProvider::class.java), null, null)}")
        Thread.sleep(1500)
    }

    /** Every Up Next widget on the launcher to the design named by `-e design` (Brim unless given), at Rohit's opacity. */
    @Test fun useDesign() {
        emulatorOnly()
        val design = InstrumentationRegistry.getArguments().getString("design")?.let(UpNextDesign::valueOf) ?: UpNextDesign.BRIM
        val manager = AppWidgetManager.getInstance(context)
        val widgets = manager.getAppWidgetIds(ComponentName(context, RingwiseUpNextWidgetProvider::class.java))
        val prefs = WidgetPreferences(context)
        for (id in widgets) prefs.save(id, prefs.load(id).copy(upNextDesign = design, opacity = 0.41f))
        RingwiseWidgetUpdater.updateAllWidgets(context)
        Log.i("BrimRender", "widgets ${widgets.toList()} on $design")
        Thread.sleep(4000)
    }

    @Test fun deleteAlarms() = runBlocking {
        flow.forEach { AlarmRuntime.repository(context).delete(it.first) }
        AlarmRuntime.reconciler(context).reconcile()
        RingwiseWidgetUpdater.updateAllWidgets(context)
    }
}
