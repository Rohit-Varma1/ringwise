package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.widget.WidgetColourDesigns.Align
import com.rohitvarma.ringwise.mobile.widget.WidgetColourDesigns.Face
import com.rohitvarma.ringwise.mobile.widget.WidgetColourDesigns.Text
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Hourglass, Candle, Lava lamp and Solid time at every size Up Next draws them: each word inside the
 * widget, clear of every other word (Solid time's digits with their depth) and of the chips' row.
 */
@RunWith(AndroidJUnit4::class)
class WidgetObjectDesignsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val faces = mapOf(
        Face.TALL_900 to face(R.font.big_shoulders, 900),
        Face.TIME to face(R.font.big_shoulders, 900),
        Face.BODY_700 to face(R.font.manrope, 700),
        Face.BODY_800 to face(R.font.manrope, 800),
    )
    /** The face each word's view is set in when the word names none, as the renderer has them. */
    private val viewFaces = mapOf(R.id.widget_colour_time_tall to Face.TALL_900, R.id.widget_colour_label to Face.BODY_700)
    private val designs = listOf(UpNextDesign.HOURGLASS, UpNextDesign.CANDLE, UpNextDesign.LAVA_LAMP, UpNextDesign.SOLID_TIME)

    private fun face(font: Int, weight: Int): Typeface = Typeface.create(ResourcesCompat.getFont(context, font), weight, false)

    private fun measure(face: Face, size: Float, text: String, spacing: Float): Float =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = faces[face]; textSize = size; letterSpacing = spacing }.measureText(text)

    private fun paint(text: Text) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = faces[text.face ?: viewFaces[text.view] ?: Face.BODY_800]
        textSize = text.sizeDp
    }

    /** The text as the renderer shows it: ellipsized to its widest. */
    private fun shown(text: Text): String = text.maxWidth?.let {
        android.text.TextUtils.ellipsize(text.text, android.text.TextPaint(paint(text)), it, android.text.TextUtils.TruncateAt.END)
            .toString()
    } ?: text.text

    private fun advance(text: Text) = paint(text).measureText(shown(text))

    private fun start(text: Text, all: List<Text>): Float {
        if (text.view == R.id.widget_colour_ampm && text.face == null) {
            val time = all.first { it.view == R.id.widget_colour_time_tall }
            return start(time, all) + advance(time) + 3f
        }
        return when (text.align) {
            Align.LEFT -> text.x
            Align.CENTER -> text.x - advance(text) / 2f
            Align.RIGHT -> text.x - advance(text)
        }
    }

    /** The word's ink as drawn, with any solid depth (shadows without blur) behind it. */
    private fun box(text: Text, all: List<Text>): RectF {
        val s = shown(text)
        val ink = android.graphics.Rect().also { paint(text).getTextBounds(s, 0, s.length, it) }
        val left = start(text, all)
        val glyphs = RectF(left + ink.left, text.baseline + ink.top, left + ink.right, text.baseline + ink.bottom)
        val box = RectF(glyphs)
        for (shadow in text.shadows.filter { it.blur == 0f }) box.union(RectF(glyphs).apply { offset(shadow.dx, shadow.dy) })
        return box
    }

    @Test fun everyWordFitsAndClearsTheOthersAndTheChips() {
        var cases = 0
        for (design in designs) for (width in listOf(176f, 217f, 260f)) for (height in listOf(164f, 201f, 240f)) {
            for (minutes in listOf(1L, 15L, 59L, 61L, 239L, 241L, 1439L)) for (time in listOf("1:05", "10:45", "23:59")) {
                for (repeat in listOf(null, "↻1d", "↻12mo")) for (shift in listOf(0f, 32f)) {
                    val case = "${design.name} ${width}x$height $minutes $time $repeat shift $shift"
                    val later = listOf(WidgetColourDesigns.Later("10:45", "Evening walk with the dog", 0xFFA8A0FF.toInt(), 1))
                    val page = WidgetColourDesigns.Page(width, height, "Pay the electricity and water bills", time,
                        if (time == "23:59") null else "PM", minutes, true, 0xFFFFB45C.toInt(), later, 1f, "+30m", shift, 24f,
                        0.5f, measure = ::measure, repeat = repeat)
                    val texts = WidgetColourDesigns.draw(design, page, 0.1f).texts
                    val chips = RectF(width - 12f - shift - 104f, height - 25f - 14f, width - 12f - shift, height - 25f + 14f)
                    val boxes = texts.associateWith { box(it, texts) }
                    for ((text, b) in boxes) {
                        assertTrue("$case: '${text.text}' $b outside", b.left >= 0f && b.top >= 0f && b.right <= width &&
                            b.bottom <= height)
                        if (text.view != R.id.widget_colour_chip_label) {
                            assertTrue("$case: '${text.text}' $b on the chips $chips", !RectF.intersects(b, chips))
                        }
                        for ((other, o) in boxes) {
                            if (other === text) continue
                            assertTrue("$case: '${text.text}' $b overlaps '${other.text}' $o",
                                !RectF.intersects(b, o) || minOf(b.right, o.right) - maxOf(b.left, o.left) < 0.01f ||
                                    minOf(b.bottom, o.bottom) - maxOf(b.top, o.top) < 0.01f)
                        }
                    }
                    // Each shows the countdown, and the time as its biggest word.
                    assertTrue(case, texts.any { it.view == R.id.widget_colour_countdown })
                    assertTrue(case, texts.single { it.view == R.id.widget_colour_time_tall }.sizeDp ==
                        texts.maxOf { it.sizeDp })
                    cases++
                }
            }
        }
        android.util.Log.i("ObjectDesigns", "$cases cases")
    }
}
