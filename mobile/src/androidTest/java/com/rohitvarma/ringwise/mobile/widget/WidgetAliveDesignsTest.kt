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
 * The alive designs at every size Up Next draws them: each word inside the widget, clear of every other
 * word, of the chips (a row, or Waterfall's rail) and of the moving part where one stands beside the words
 * (Clear water's and Fogged glass's drop, Waterfall's channel); every moving part inside the widget.
 */
@RunWith(AndroidJUnit4::class)
class WidgetAliveDesignsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val faces = mapOf(
        Face.TALL_900 to face(R.font.big_shoulders, 900),
        Face.TIME to face(R.font.big_shoulders, 900),
        Face.TALL_500 to ResourcesCompat.getFont(context, R.font.time_big_shoulders_medium)!!,
        Face.TALL_700 to ResourcesCompat.getFont(context, R.font.time_big_shoulders_bold)!!,
        Face.BODY_700 to face(R.font.manrope, 700),
        Face.BODY_800 to face(R.font.manrope, 800),
    )
    private val viewFaces = mapOf(R.id.widget_colour_time_tall to Face.TALL_900, R.id.widget_colour_label to Face.BODY_700)

    private fun face(font: Int, weight: Int): Typeface = Typeface.create(ResourcesCompat.getFont(context, font), weight, false)

    private fun measure(face: Face, size: Float, text: String, spacing: Float): Float =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = faces[face]; textSize = size; letterSpacing = spacing }.measureText(text)

    private fun paint(text: Text) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = faces[text.face ?: viewFaces[text.view] ?: Face.BODY_800]
        textSize = text.sizeDp
    }

    private fun shown(text: Text): String = text.maxWidth?.let {
        android.text.TextUtils.ellipsize(text.text, android.text.TextPaint(paint(text)), it, android.text.TextUtils.TruncateAt.END)
            .toString()
    } ?: text.text

    private fun advance(text: Text) = paint(text).measureText(shown(text))

    /** The word's left edge as the renderer places it: AM/PM with no face follows the time word before it. */
    private fun start(text: Text, all: List<Text>): Float {
        if (text.view == R.id.widget_colour_ampm && text.face == null) {
            val time = all.take(all.indexOf(text)).last { it.view == R.id.widget_colour_time_tall || it.view == R.id.widget_colour_time_round }
            return start(time, all) + advance(time) + 3f
        }
        return when (text.align) {
            Align.LEFT -> text.x
            Align.CENTER -> text.x - advance(text) / 2f
            Align.RIGHT -> text.x - advance(text)
        }
    }

    private fun box(text: Text, all: List<Text>): RectF {
        val s = shown(text)
        val ink = android.graphics.Rect().also { paint(text).getTextBounds(s, 0, s.length, it) }
        val left = start(text, all)
        return RectF(left + ink.left, text.baseline + ink.top, left + ink.right, text.baseline + ink.bottom)
    }

    private fun clear(a: RectF, b: RectF) = !RectF.intersects(a, b) ||
        minOf(a.right, b.right) - maxOf(a.left, b.left) < 0.01f || minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) < 0.01f

    @Test fun everyWordFitsAndClearsTheOthersTheChipsAndTheMovingParts() {
        var cases = 0
        for (design in WidgetColourDesigns.alive) for (width in listOf(176f, 217f, 260f)) for (height in listOf(164f, 201f, 240f)) {
            for (minutes in listOf(1L, 15L, 59L, 61L, 239L, 241L, 1439L)) for (time in listOf("1:05", "10:45", "23:59")) {
                for (repeat in listOf(null, "↻1d", "↻12mo")) for (shift in listOf(0f, 32f)) {
                    val case = "${design.name} ${width}x$height $minutes $time $repeat shift $shift"
                    val later = listOf(WidgetColourDesigns.Later("10:45", "Evening walk with the dog", 0xFFA8A0FF.toInt(), 1))
                    val page = WidgetColourDesigns.Page(width, height, "Pay the electricity and water bills", time,
                        if (time == "23:59") null else "PM", minutes, true, 0xFFFFB45C.toInt(), later, 1f, "+30m", shift, 24f,
                        0.5f, measure = ::measure, repeat = repeat,
                        place = { t -> WidgetColourDesigns.Placed(paint(t), shown(t), start(t, listOf(t)), t.baseline) })
                    val drawn = WidgetColourDesigns.draw(design, page, 0.1f)
                    val texts = drawn.texts
                    // The chips: a row ending chipsRight from the right edge (the extra chip widens it to the
                    // left), or Waterfall's rail of four 32dp buttons down the right edge from 14dp.
                    val chips = if (drawn.rail) RectF(width - 54f, 12f, width, 12f + 4 * 36f)
                        else RectF(width - drawn.chipsRightDp - 104f - shift, height - drawn.chipsFromBottomDp - 14f,
                            width - drawn.chipsRightDp, height - drawn.chipsFromBottomDp + 14f)
                    val boxes = texts.associateWith { box(it, texts) }
                    for ((text, b) in boxes) {
                        assertTrue("$case: '${text.text}' $b outside", b.left >= 0f && b.top >= 0f && b.right <= width &&
                            b.bottom <= height)
                        if (text.view != R.id.widget_colour_chip_label) {
                            assertTrue("$case: '${text.text}' $b on the chips $chips", clear(b, chips))
                        }
                        for ((other, o) in boxes) {
                            if (other === text) continue
                            assertTrue("$case: '${text.text}' $b overlaps '${other.text}' $o", clear(b, o))
                        }
                        // The drop and the channel stand beside the words, never under them.
                        for (part in drawn.motion) {
                            if (part.view != R.id.widget_motion_water_shade && part.view != R.id.widget_motion_fall_clip) continue
                            val m = RectF(part.left, part.top, part.left + part.width, part.top + part.height)
                            assertTrue("$case: '${text.text}' $b under the moving part $m", clear(b, m))
                        }
                    }
                    for (part in drawn.motion) {
                        // Comet's ring may reach past the card's edge by its glow; the rest stay inside.
                        if (part.view == R.id.widget_motion_comet || part.view == R.id.widget_motion_moon) continue
                        assertTrue("$case: moving part ${part.view} outside", part.left >= 0f && part.top >= -0.01f &&
                            part.left + part.width <= width + 0.01f && part.top + part.height <= height + 0.01f)
                    }
                    assertTrue("$case: no moving part", drawn.motion.isNotEmpty())
                    assertTrue(case, texts.any { it.view == R.id.widget_colour_countdown })
                    assertTrue(case, texts.any { it.view == R.id.widget_colour_time_tall })
                    cases++
                }
            }
        }
        android.util.Log.i("AliveDesigns", "$cases cases")
    }
}
