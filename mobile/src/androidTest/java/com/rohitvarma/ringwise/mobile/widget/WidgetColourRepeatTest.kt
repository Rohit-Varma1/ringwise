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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The ↻ badge on Fill column, Colour tiles and Battery: beside the countdown (Battery: under it,
 * right-aligned), inside the design's margin, clear of every other word, or not shown at all.
 */
@RunWith(AndroidJUnit4::class)
class WidgetColourRepeatTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val faces = mapOf(
        Face.TALL_900 to face(R.font.big_shoulders, 900),
        Face.TIME to face(R.font.big_shoulders, 900),
        Face.ROUND_TEXT_800 to face(R.font.bricolage_text, 800),
        Face.BODY_600 to face(R.font.manrope, 600),
        Face.BODY_700 to face(R.font.manrope, 700),
        Face.BODY_800 to face(R.font.manrope, 800),
    )
    /** The face each word's view is set in when the word names none, as the renderer has them. */
    private val viewFaces = mapOf(
        R.id.widget_colour_time_tall to Face.TALL_900, R.id.widget_colour_label to Face.BODY_700,
        R.id.widget_colour_tile_1_time to Face.ROUND_TEXT_800, R.id.widget_colour_tile_2_time to Face.ROUND_TEXT_800,
        R.id.widget_colour_tile_3_time to Face.ROUND_TEXT_800, R.id.widget_colour_tile_1_name to Face.BODY_700,
        R.id.widget_colour_tile_2_name to Face.BODY_700, R.id.widget_colour_tile_3_name to Face.BODY_700,
    )
    private val designs = listOf(UpNextDesign.FILL_COLUMN, UpNextDesign.COLOUR_TILES, UpNextDesign.BATTERY)

    private fun face(font: Int, weight: Int): Typeface = Typeface.create(ResourcesCompat.getFont(context, font), weight, false)

    private fun measure(face: Face, size: Float, text: String, spacing: Float): Float =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = faces[face]; textSize = size; letterSpacing = spacing }.measureText(text)

    private fun texts(design: UpNextDesign, width: Float, minutes: Long, time: String, repeat: String?): List<Text> {
        val later = listOf(
            WidgetColourDesigns.Later("8:30", "Order wiper fluid", 0xFFA8A0FF.toInt(), 1),
            WidgetColourDesigns.Later("10:45", "Take allergy medicine", 0xFF76E6D2.toInt(), 2),
            WidgetColourDesigns.Later("11:59", "Weigh in before breakfast", 0xFFFF2D4F.toInt(), 3),
        )
        val page = WidgetColourDesigns.Page(width, 201f, "Take vitamin C medicine", time, "PM", minutes, true,
            0xFFFFB45C.toInt(), later, 1f, "+30m", 0f, 24f, 0.5f, measure = ::measure, repeat = repeat)
        return WidgetColourDesigns.draw(design, page, 0.1f).texts
    }

    /** Where the renderer starts a word: its alignment, and AM/PM three dp after the time. */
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

    private fun paint(text: Text) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = faces[text.face ?: viewFaces[text.view] ?: Face.BODY_800]
        textSize = text.sizeDp
        letterSpacing = text.letterSpacingEm
    }

    private fun advance(text: Text): Float = paint(text).measureText(text.text)

    /** The word's ink as drawn: its glyphs' own bounds, placed where the renderer starts it. */
    private fun box(text: Text, all: List<Text>): RectF {
        val ink = android.graphics.Rect().also { paint(text).getTextBounds(text.text, 0, text.text.length, it) }
        val left = start(text, all)
        return RectF(left + ink.left, text.baseline + ink.top, left + ink.right, text.baseline + ink.bottom)
    }

    @Test fun aOneTimeAlarmHasNoBadgeAndNothingMoves() {
        for (design in designs) {
            val plain = texts(design, 218f, 42, "6:39", repeat = null)
            assertNull(design.name, plain.firstOrNull { it.view == R.id.widget_colour_repeat })
        }
        // Battery's countdown stays at the right edge without a badge.
        val countdown = texts(UpNextDesign.BATTERY, 218f, 42, "6:39", null).single { it.view == R.id.widget_colour_countdown }
        assertEquals(218f - 14f, countdown.x, 0f)
    }

    @Test fun theBadgeSitsOnTheCountdownLineBesideIt() {
        for (design in listOf(UpNextDesign.FILL_COLUMN, UpNextDesign.COLOUR_TILES)) {
            val texts = texts(design, 218f, 17, "12:34", repeat = "↻1d")
            val countdown = texts.single { it.view == R.id.widget_colour_countdown }
            val badge = texts.singleOrNull { it.view == R.id.widget_colour_repeat }
            assertTrue("${design.name}: no badge at the usual size", badge != null)
            assertEquals(design.name, countdown.baseline, badge!!.baseline, 0f)
            // Six dp after the countdown's advance, on either alignment.
            assertEquals(design.name, start(countdown, texts) + advance(countdown) + 6f, start(badge, texts), 0.05f)
        }
    }

    @Test fun batteryStacksTheBadgeUnderItsCountdown() {
        // A 2:00 PM alarm, 1h 39m away, back in 8h.
        for (time in listOf("2:00", "12:34")) {
            val texts = texts(UpNextDesign.BATTERY, 217f, 99, time, repeat = "↻8h")
            val countdown = texts.single { it.view == R.id.widget_colour_countdown }
            val badge = texts.singleOrNull { it.view == R.id.widget_colour_repeat }
            assertTrue("$time: no badge", badge != null)
            assertEquals(217f - 14f, countdown.x, 0f)
            assertEquals(Align.RIGHT, badge!!.align)
            assertEquals(countdown.x, badge.x, 0f)
            assertEquals(132f, badge.baseline, 0f)
        }
    }

    @Test fun theBadgeStaysInsideItsMarginAndClearOfEveryWordOrIsLeftOut() {
        val margins = mapOf(UpNextDesign.FILL_COLUMN to 12f, UpNextDesign.COLOUR_TILES to 88f, UpNextDesign.BATTERY to 14f)
        var shown = 0
        var left = 0
        for (design in designs) for (width in listOf(150f, 180f, 217f, 260f)) {
            for (minutes in listOf(1L, 59L, 61L, 719L, 1439L, 2880L)) for (time in listOf("1:05", "10:45", "12:34")) {
                for (repeat in listOf("↻45m", "↻1d", "↻7d", "↻12mo")) {
                    val case = "${design.name} $width $minutes $time $repeat"
                    val texts = texts(design, width, minutes, time, repeat)
                    val badge = texts.firstOrNull { it.view == R.id.widget_colour_repeat }
                    if (badge == null) {
                        left++
                        // At Rohit's width it shows unless the countdown is half a day or more.
                        assertTrue("$case: left out", width != 217f || minutes >= 719L)
                        continue
                    }
                    shown++
                    val b = box(badge, texts)
                    val end = maxOf(b.right, start(badge, texts) + advance(badge))
                    assertTrue("$case: past the margin at $end", end <= width - margins.getValue(design) + 0.01f)
                    assertTrue("$case: off the left edge", b.left >= 0f)
                    for (other in texts) {
                        if (other === badge) continue
                        val o = box(other, texts)
                        assertTrue("$case: overlaps '${other.text}' $o with $b", !RectF.intersects(o, b) ||
                            // Touching edges are not an overlap.
                            minOf(o.right, b.right) - maxOf(o.left, b.left) < 0.01f)
                    }
                    if (design == UpNextDesign.BATTERY) {
                        val time = texts.single { it.view == R.id.widget_colour_time_tall }
                        assertTrue("$case: badge within 6 dp of the time",
                            start(badge, texts) >= start(time, texts) + advance(time) + 6f - 0.05f)
                    }
                }
            }
        }
        android.util.Log.i("ColourRepeat", "shown $shown, left out $left")
    }
}
