package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.content.res.ResourcesCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Brim's check on the graphics chip's pictures ([WidgetBrim.whole]): a loop once came out at 581 KB where the loops
 * either side were 3.5 to 4.7 MB, it was kept, and the widget showed bare glass for about one second in every 7.2 s
 * loop.
 *
 * Real loops in every closeness must all pass (a check that turns good loops into stills would lose the motion he
 * kept); real pictures spoiled the ways a chip can spoil them must all fail; and through the widget's own drawing, a
 * spoiled loop is drawn again, then falls back to the still, then to plain digits, and nothing spoiled is kept.
 */
@RunWith(AndroidJUnit4::class)
class BrimPicturesCheckTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val face = Typeface.create(ResourcesCompat.getFont(context, R.font.big_shoulders), 900, false)
    private val phases = List(WidgetBrim.FRAMES) { WidgetBrim.TAU * it / WidgetBrim.FRAMES }
    private val lilac = 0xFFB9A6FF.toInt()
    private val amber = 0xFFFFB45C.toInt()
    private val his = WidgetBrim.Scene(572, 496, 2.544f, lilac, WidgetBrim.closeness(112), WidgetBrim.pace(112), "7:00", face)

    @After fun noDamage() { WidgetBrim.damage = null }

    private fun check(frames: List<Bitmap>, scene: WidgetBrim.Scene): String? {
        val mask = WidgetBrim.mask(scene)
        return WidgetBrim.whole(frames.map { WidgetBrim.coverIn(it, mask) }, WidgetBrim.digitPixels(mask)).also { mask.recycle() }
    }

    private fun erase(bitmap: Bitmap) = bitmap.eraseColor(Color.TRANSPARENT)

    /** His card today (572 × 496 px, 7:00, lilac, 1h52m), and others from far off to due, all pass. */
    @Test fun realLoopsPass() {
        val cases = listOf(
            "his 7:00 at 112 min" to his,
            "far 10:50" to WidgetBrim.Scene(566, 513, 2.625f, amber, WidgetBrim.closeness(500), WidgetBrim.pace(500), "10:50", face),
            "38 min 12:00" to WidgetBrim.Scene(566, 513, 2.625f, amber, WidgetBrim.closeness(38), WidgetBrim.pace(38), "12:00", face),
            "4 min 11:11" to WidgetBrim.Scene(620, 698, 2.625f, amber, WidgetBrim.closeness(4), WidgetBrim.pace(4), "11:11", face),
            "due 22:50" to WidgetBrim.Scene(572, 496, 2.544f, lilac, 1f, WidgetBrim.pace(0), "22:50", face),
            "not active 1:05" to WidgetBrim.Scene(572, 496, 2.544f, lilac, 0f, WidgetBrim.pace(120), "1:05", face),
            "small card 9:41" to WidgetBrim.Scene(462, 431, 2.1f, amber, WidgetBrim.closeness(70), WidgetBrim.pace(70), "9:41", face),
            // A dark colour picked by hand (2026-11-29: his green #454B1B, drawn as picked) at his level that day, and nearly due.
            "picked dark green 5:01 at 206 min" to WidgetBrim.Scene(572, 496, 2.544f, 0xFF454B1B.toInt(), WidgetBrim.closeness(206), WidgetBrim.pace(206), "5:01", face, deep = WidgetBrim.PICKED_DEEP),
            "picked dark green 5:01 at 4 min" to WidgetBrim.Scene(572, 496, 2.544f, 0xFF454B1B.toInt(), WidgetBrim.closeness(4), WidgetBrim.pace(4), "5:01", face, deep = WidgetBrim.PICKED_DEEP),
            "picked near black 5:01 at 206 min" to WidgetBrim.Scene(572, 496, 2.544f, 0xFF0A0F0A.toInt(), WidgetBrim.closeness(206), WidgetBrim.pace(206), "5:01", face, deep = WidgetBrim.PICKED_DEEP),
        )
        for ((name, scene) in cases) {
            val frames = WidgetBrim.pictures(scene, phases)   // throws if the check fails a good loop twice
            val mask = WidgetBrim.mask(scene)
            val n = WidgetBrim.digitPixels(mask)
            val covers = frames.map { WidgetBrim.coverIn(it, mask) }
            val inside = covers.map { it.inside.toDouble() / (n * 255) }
            val total = covers.map { it.total }
            Log.i("BrimCheck", "$name: inside the digits ${"%.3f".format(inside.min())}..${"%.3f".format(inside.max())} of full, " +
                "spread inside ${"%.2f".format((inside.max() - inside.min()) * 100 / inside.max())}%, " +
                "in all ${"%.2f".format((total.max() - total.min()) * 100.0 / total.max())}%")
            assertNull(name, WidgetBrim.whole(covers, n))
            mask.recycle(); frames.forEach { it.recycle() }
        }
    }

    /** Real pictures of his card, spoiled the ways a chip's answer can be wrong, all fail. */
    @Test fun spoiledPicturesFail() {
        fun spoiled(name: String, spoil: (List<Bitmap>) -> Unit) {
            val frames = WidgetBrim.pictures(his, phases)
            assertNull("$name: the loop before spoiling", check(frames, his))
            spoil(frames)
            val problem = check(frames, his)
            Log.i("BrimCheck", "$name: $problem")
            assertNotNull(name, problem)
            frames.forEach { it.recycle() }
        }
        spoiled("20 of 24 empty, as the 17:08 loop may have been") { f -> f.drop(4).forEach(::erase) }
        spoiled("every picture empty") { f -> f.forEach(::erase) }
        spoiled("one picture empty") { f -> erase(f[9]) }
        spoiled("one picture drawn at half strength") { f ->
            val half = f[9].copy(Bitmap.Config.ARGB_8888, true)
            erase(f[9]); Canvas(f[9]).drawBitmap(half, 0f, 0f, Paint().apply { alpha = 128 }); half.recycle()
        }
        // The digits gone from one picture but as much paint as before elsewhere: a count over the whole card misses this.
        spoiled("one picture's digits empty, paint moved outside them") { f ->
            val before = WidgetBrim.coverIn(f[5], WidgetBrim.mask(his)).total
            erase(f[5])
            val canvas = Canvas(f[5])
            canvas.drawColor(0, PorterDuff.Mode.CLEAR)
            val strip = (before / 255 / f[5].width).toFloat().coerceAtMost(f[5].height * 0.2f)
            canvas.drawRect(0f, 0f, f[5].width.toFloat(), strip, Paint().apply { color = Color.WHITE })
        }
        spoiled("stray paint over one picture") { f ->
            Canvas(f[3]).drawRect(0f, f[3].height * 0.8f, f[3].width.toFloat(), f[3].height.toFloat(), Paint().apply { color = Color.WHITE })
        }
        assertNotNull(WidgetBrim.whole(emptyList(), 100))
        assertNotNull(WidgetBrim.whole(listOf(WidgetBrim.Cover(1, 1)), 0))
    }

    /** One spoiled answer is drawn again and the second, good one is used; two spoiled answers throw. */
    @Test fun spoiledOnceIsDrawnAgain() {
        WidgetBrim.damage = { attempt, frames -> if (attempt == 0) frames.drop(4).forEach(::erase) }
        val frames = WidgetBrim.pictures(his, phases)
        assertNull("the second drawing is whole", check(frames, his))
        assertEquals(WidgetBrim.FRAMES, frames.size)
        frames.forEach { it.recycle() }
        WidgetBrim.damage = { _, frames -> frames.drop(4).forEach(::erase) }
        try {
            WidgetBrim.pictures(his, phases); fail("two spoiled answers must throw")
        } catch (expected: IllegalStateException) {
            Log.i("BrimCheck", "two spoiled answers: ${expected.message}")
        }
    }

    // ---- Through the widget's own drawing (Android 17 emulator only: it binds a widget to this test's host, and only
    // Android 17 and later get the loop; elsewhere these are skipped).

    private val density get() = context.resources.displayMetrics.density

    private fun withBrimWidget(block: (Int) -> Unit) {
        assumeTrue("the test emulator", Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")
        assumeTrue("the loop is only made on Android 17 and later", Build.VERSION.SDK_INT >= WidgetBrim.PLAYER_SDK)
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8051)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        try {
            manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java))
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.BRIM, opacity = 0.41f))
            // His card: 218 dp wide, 201 reported (the page is drawn 12 dp shorter, as on his launcher).
            manager.updateAppWidgetOptions(id, Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 218); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 201); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 201)
            })
            File(context.cacheDir, "brim_drawings").listFiles()?.forEach { it.delete() }
            WidgetColourDesigns.brimForgetMemory()
            block(id)
        } finally {
            WidgetBrim.damage = null
            WidgetColourDesigns.brimRecordKeys = false
            WidgetColourDesigns.brimKeysSeen.clear()
            WidgetPreferences(context).delete(id); host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    private fun cards(minutes: Long): List<WidgetAlarmCard> {
        val at = System.currentTimeMillis() + minutes * 60_000L + 30_000L
        return listOf(WidgetAlarmCard("check-1", 1L, "check-1-$at", at, at, "Order printer ink", nextScheduledAt = at + 86_400_000L),
            WidgetAlarmCard("check-2", 1L, "check-2-$at", at + 3_600_000L, at + 3_600_000L, "Walk"))
    }

    /** What the widget keeps on disk: its drawings (loops) and stills, by file name. */
    private fun kept(): Set<String> = File(context.cacheDir, "brim_drawings").listFiles()?.map { it.name }.orEmpty()
        .filter { it.endsWith(".drawing") || it.endsWith(".still") }.toSet()

    /** The first card as drawn: whether it carries a loop for the launcher, and its bright pixels inside the digits' band. */
    private class FirstCard(val loop: Boolean, val digitsBright: Int)

    /**
     * The widget's first page applied and drawn as a launcher's frame holds it (218 × 189 dp, as on his Pixel). The
     * digits stand between 58 and 153 dp down (the draft's); their band is measured, 12 dp in from each side. The
     * page is drawn on nothing (transparent), so a card without digits counts next to none there; a loop's drawing is
     * drawn too (its first moment), so a loop card counts its digits as well. Measured on the emulator, 2026-11-24:
     * still 26,034, plain digits 43,959, loop 17,804 to 23,630 (pictures saved to cache/brim/check_*.png).
     */
    private fun firstCard(id: Int, minutes: Long, name: String): FirstCard {
        val pages = buildRingwiseWidgetCollectionPages(context, id, cards(minutes))
        val w = (218 * density).toInt(); val h = (189 * density).toInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        var loop = false
        instrumentation.runOnMainSync {
            val frame = FrameLayout(context)
            frame.addView(pages.views[0].apply(context, frame))
            frame.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            frame.layout(0, 0, w, h)
            frame.draw(Canvas(bitmap))
            loop = (frame.findViewById<ViewGroup>(R.id.widget_art_live)?.childCount ?: 0) > 0
        }
        val top = (62 * density).toInt(); val bottom = (150 * density).toInt(); val side = (12 * density).toInt()
        var bright = 0
        val row = IntArray(w)
        for (y in top until bottom) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in side until w - side) {
                val p = row[x]
                if ((p ushr 24) > 128 && (Color.red(p) + Color.green(p) + Color.blue(p)) / 3 > 140) bright++
            }
        }
        File(context.cacheDir, "brim").apply { mkdirs() }.let { dir ->
            File(dir, "check_$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        bitmap.recycle()
        Log.i("BrimCheck", "$name: loop $loop, bright pixels in the digits' band $bright")
        return FirstCard(loop, bright)
    }

    /** A first card whose digits really show: well over this many bright pixels in their band (his 7:00 has thousands). */
    private val shows = 1500

    /**
     * His first card drawn by the widget with the chip spoiling answers, each case at its own alarm time so nothing
     * kept by an earlier case is used. Every loop spoiled: the card is the still (its digits drawn, no loop) and no
     * loop is kept. Everything spoiled: plain digits drawn, no loop, nothing kept. Spoiled once: the loop, kept.
     */
    @Test fun widgetFallsBackAndKeepsNothingSpoiled() = withBrimWidget { id ->
        WidgetColourDesigns.brimRecordKeys = true
        fun drawn(minutes: Long, name: String): Pair<FirstCard, Set<String>> {
            val before = kept()
            val card = firstCard(id, minutes, name)
            return card to (kept() - before)
        }

        WidgetBrim.damage = { _, frames -> if (frames.size > 1) frames.drop(4).forEach(::erase) }
        val (still, kept1) = drawn(131, "loops_spoiled")
        assertTrue("loops spoiled: the first card still carries a loop", !still.loop)
        assertTrue("loops spoiled: the first card's digits do not show (${still.digitsBright})", still.digitsBright > shows)
        assertTrue("loops spoiled: a loop was kept: $kept1", kept1.none { it.endsWith(".drawing") })

        WidgetBrim.damage = { _, frames -> frames.forEach(::erase) }
        val (plain, kept2) = drawn(149, "all_spoiled")
        assertTrue("all spoiled: the first card still carries a loop", !plain.loop)
        assertTrue("all spoiled: the plain digits do not show (${plain.digitsBright})", plain.digitsBright > shows)
        assertTrue("all spoiled: something was kept: $kept2", kept2.isEmpty())

        WidgetBrim.damage = { attempt, frames -> if (attempt == 0 && frames.size > 1) frames.drop(4).forEach(::erase) }
        val (looped, kept3) = drawn(167, "spoiled_once")
        assertTrue("spoiled once: the first card has no loop", looped.loop)
        assertEquals("spoiled once: the redrawn loop was not kept: $kept3", 1, kept3.count { it.endsWith(".drawing") })
    }

    /**
     * After an update to the check, what the last build kept is not used: pictures planted under the previous
     * version's keys (what the 17:45 build of 2026-11-24 could have kept for this very card, spoiled here) are left
     * alone, and the card is drawn afresh and checked.
     */
    @Test fun anUpdateLeavesTheLastChecksPicturesBehind() = withBrimWidget { id ->
        WidgetColourDesigns.brimRecordKeys = true
        val first = firstCard(id, 188, "fresh")
        assertTrue("the card has no loop to begin with", first.loop)
        val current = WidgetColourDesigns.brimKeysSeen.toList().distinct()
        val version = "${WidgetColourDesigns.BRIM_CACHE_VERSION}|"
        val older = "${WidgetColourDesigns.BRIM_CACHE_VERSION - 1}|"
        val ours = kept()
        assertTrue("nothing was kept: $ours", ours.isNotEmpty())
        // The same card's pictures under the previous version's keys, spoiled: an empty still, a drawing of nothing.
        val planted = current.mapNotNull { seen ->
            val kind = seen.substringBefore(':'); val key = seen.substringAfter(':')
            if (!key.startsWith(version)) return@mapNotNull null
            val file = WidgetColourDesigns.brimFile(older + key.removePrefix(version), kind) ?: return@mapNotNull null
            if (kind == "still") {
                val empty = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
                file.outputStream().use { empty.compress(Bitmap.CompressFormat.PNG, 100, it) }; empty.recycle()
            } else file.writeBytes(ByteArray(64))
            file to file.readBytes()
        }
        assertTrue("nothing planted", planted.isNotEmpty())
        // As a fresh process after the update: nothing in memory, and this version's own files gone.
        File(context.cacheDir, "brim_drawings").listFiles()?.filter { it.name in ours }?.forEach { it.delete() }
        WidgetColourDesigns.brimForgetMemory()
        val again = firstCard(id, 188, "after_update")
        assertTrue("after the update the card lost its loop", again.loop)
        val now = kept()
        assertTrue("this version's pictures were not drawn afresh: $ours vs $now", now.containsAll(ours))
        for ((file, bytes) in planted) assertTrue("${file.name} (the previous version's) was used or changed", file.readBytes().contentEquals(bytes))
        Log.i("BrimCheck", "update: planted ${planted.map { it.first.name }}, drawn afresh $ours")
    }
}
