package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Typeface
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Brim's 24 pictures as this device draws them, at the size, colour and closeness of the draft's own pictures
 * captured from the draft page (566 × 513 at 2.625 pixels a dp, "10:50", amber, 38 minutes, with the draft's dark
 * card and rim on), saved to the app's cache (brim_match/) to be compared with them picture by picture on the Mac.
 */
@RunWith(AndroidJUnit4::class)
class BrimDraftMatchTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * The widget's own 24 pictures for a card given by `-e w`, `h`, `time`, `minutes` and `accent` (hex), as the
     * widget draws them (no dark card, no rim, the stepped level), to cache/brim_scene/: for comparing with
     * screenshots of that card on another device, whose graphics chip may not draw as this one does.
     */
    @Test fun drawAScene() {
        val args = InstrumentationRegistry.getArguments()
        val out = File(context.cacheDir, "brim_scene").apply { deleteRecursively(); mkdirs() }
        val face = Typeface.create(ResourcesCompat.getFont(context, R.font.big_shoulders), 900, false)
        val minutes = args.getString("minutes")!!.toLong()
        val scene = WidgetBrim.Scene(args.getString("w")!!.toInt(), args.getString("h")!!.toInt(), 2.625f,
            args.getString("accent")!!.toLong(16).toInt(), WidgetBrim.closeness(minutes), WidgetBrim.pace(minutes), args.getString("time")!!, face)
        WidgetBrim.pictures(scene, List(WidgetBrim.FRAMES) { 6.283185307f * it / WidgetBrim.FRAMES }).forEachIndexed { k, frame ->
            File(out, "%02d.png".format(k)).outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun drawTheDraftsPictures() {
        val out = File(context.cacheDir, "brim_match").apply { deleteRecursively(); mkdirs() }
        val face = Typeface.create(ResourcesCompat.getFont(context, R.font.big_shoulders), 900, false)
        val minutes = 38L
        // The draft's own closeness for 38 minutes, not the widget's stepped one.
        val scene = WidgetBrim.Scene(566, 513, 2.625f, 0xFFFFB45C.toInt(), 1f - minutes / 240f, WidgetBrim.pace(minutes),
            "10:50", face, see = 0.5f, rim = 1f)
        val measured = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG or
            android.graphics.Paint.LINEAR_TEXT_FLAG).apply { typeface = face; textSize = 86f }
        Log.i("BrimMatch", "widths here: " + listOf("10:50", "1:05", "12:38", "11:11").joinToString { "$it=${measured.measureText(it)}" })
        WidgetBrim.mask(scene).let { mask -> File(out, "mask.png").outputStream().use { mask.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val started = System.nanoTime()
        val frames = WidgetBrim.pictures(scene, List(WidgetBrim.FRAMES) { 6.283185307f * it / WidgetBrim.FRAMES })
        val drawn = (System.nanoTime() - started) / 1_000_000
        assertEquals(WidgetBrim.FRAMES, frames.size)
        frames.forEachIndexed { k, frame ->
            File(out, "%02d.png".format(k)).outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        // The quick PNG must give back the very pixels Android's own PNG does.
        for (frame in listOf(frames[0], frames[6], Bitmap.createBitmap(frames[13], 3, 124, 560, 279))) {
            val quickStarted = System.nanoTime()
            val quick = WidgetBrim.png(frame)
            val quickMs = (System.nanoTime() - quickStarted) / 1_000_000
            val ownStarted = System.nanoTime()
            val own = java.io.ByteArrayOutputStream().also { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            val ownMs = (System.nanoTime() - ownStarted) / 1_000_000
            val a = android.graphics.BitmapFactory.decodeByteArray(quick, 0, quick.size)
            val b = android.graphics.BitmapFactory.decodeByteArray(own, 0, own.size)
            assertEquals(frame.width, a.width); assertEquals(frame.height, a.height)
            val pa = IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
            val pb = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
            val ps = IntArray(frame.width * frame.height).also { frame.getPixels(it, 0, frame.width, 0, 0, frame.width, frame.height) }
            org.junit.Assert.assertArrayEquals("quick PNG against Android's", pb, pa)
            org.junit.Assert.assertArrayEquals("quick PNG against the picture", ps, pa)
            Log.i("BrimMatch", "png ${frame.width}x${frame.height}: quick ${quick.size / 1024} KB in $quickMs ms, Android's ${own.size / 1024} KB in $ownMs ms")
        }
        val packing = System.nanoTime()
        val document = WidgetBrim.document(frames, WidgetBrim.loopSeconds(minutes))
        Log.i("BrimMatch", "24 pictures drawn in $drawn ms; part that moves ${WidgetBrim.movingBox(frames)}; " +
            "drawing ${document?.size?.div(1024)} KB packed in ${(System.nanoTime() - packing) / 1_000_000} ms")
    }
}
