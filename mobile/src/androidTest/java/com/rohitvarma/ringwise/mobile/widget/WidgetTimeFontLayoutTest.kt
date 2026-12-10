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
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every Time font (2026-10-31) on every design drawn as a picture, at the sizes Up Next draws them: the time,
 * set as the renderer sets it (the font's scale, its lift, measured in the font), stays inside the widget,
 * off the chips and clear of every other word, wherever the design's own face does.
 */
@RunWith(AndroidJUnit4::class)
class WidgetTimeFontLayoutTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun face(font: Int, weight: Int): Typeface = Typeface.create(ResourcesCompat.getFont(context, font), weight, false)
    private val faces = mapOf(
        Face.TALL_900 to face(R.font.big_shoulders, 900),
        Face.TIME to face(R.font.big_shoulders, 900),
        Face.TALL_500 to ResourcesCompat.getFont(context, R.font.time_big_shoulders_medium)!!,
        Face.TALL_700 to ResourcesCompat.getFont(context, R.font.time_big_shoulders_bold)!!,
        Face.ROUND_800 to face(R.font.bricolage, 800),
        Face.ROUND_TEXT_800 to face(R.font.bricolage_text, 800),
        Face.WIDE_800 to face(R.font.unbounded, 800),
        Face.BODY_600 to face(R.font.manrope, 600),
        Face.BODY_700 to face(R.font.manrope, 700),
        Face.BODY_800 to face(R.font.manrope, 800),
    )
    private val timeViews = setOf(R.id.widget_colour_time_tall, R.id.widget_colour_time_round, R.id.widget_colour_time_wide)
    private val viewFaces = mapOf(R.id.widget_colour_time_tall to Face.TALL_900, R.id.widget_colour_time_round to Face.ROUND_800,
        R.id.widget_colour_time_wide to Face.WIDE_800, R.id.widget_colour_label to Face.BODY_700,
        R.id.widget_colour_tile_1_time to Face.ROUND_TEXT_800, R.id.widget_colour_tile_2_time to Face.ROUND_TEXT_800,
        R.id.widget_colour_tile_3_time to Face.ROUND_TEXT_800)

    private class Set(val tf: TimeFace?)

    private fun measure(set: Set) = { face: Face, size: Float, text: String, spacing: Float ->
        val tf = set.tf.takeIf { face == Face.TIME }
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf?.typeface ?: faces[face]; textSize = size * (tf?.scale ?: 1f); letterSpacing = spacing
        }.measureText(text)
    }

    private fun paint(set: Set, text: Text): Paint {
        val tf = set.tf.takeIf { text.view in timeViews }
        val own = faces[text.face ?: viewFaces[text.view] ?: Face.BODY_800]
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf?.typeface ?: own
            textSize = when {
                tf == null -> text.sizeDp
                text.face == Face.TIME -> text.sizeDp * tf.scale
                else -> tf.sizeFor(text.text, text.sizeDp, own)
            }
            letterSpacing = text.letterSpacingEm
        }
    }

    private fun shown(set: Set, text: Text): String = text.maxWidth?.let {
        android.text.TextUtils.ellipsize(text.text, android.text.TextPaint(paint(set, text)), it, android.text.TextUtils.TruncateAt.END).toString()
    } ?: text.text

    private fun advance(set: Set, text: Text) = paint(set, text).measureText(shown(set, text))

    private fun start(set: Set, text: Text, all: List<Text>): Float {
        if (text.view == R.id.widget_colour_ampm && text.face == null) {
            val time = all.take(all.indexOf(text)).last { it.view in timeViews }
            return start(set, time, all) + advance(set, time) + 3f
        }
        return when (text.align) {
            Align.LEFT -> text.x
            Align.CENTER -> text.x - advance(set, text) / 2f
            Align.RIGHT -> text.x - advance(set, text)
        }
    }

    private fun box(set: Set, text: Text, all: List<Text>): RectF {
        val s = shown(set, text)
        val p = paint(set, text)
        val lift = if (text.view in timeViews) (set.tf?.drop ?: 0f) * p.textSize else 0f
        // Ink measured ten times larger: bounds are whole pixels, a dp each at the test's scale.
        val ink = android.graphics.Rect().also { Paint(p).apply { textSize = p.textSize * 10f }.getTextBounds(s, 0, s.length, it) }
        val left = start(set, text, all)
        return RectF(left + ink.left / 10f, text.baseline - lift + ink.top / 10f, left + ink.right / 10f, text.baseline - lift + ink.bottom / 10f)
    }

    private fun clear(a: RectF, b: RectF) = !RectF.intersects(a, b) ||
        minOf(a.right, b.right) - maxOf(a.left, b.left) < 0.01f || minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) < 0.01f

    /** What the time touches on one page: outside, the chips, or another word (by its text). */
    private fun faults(set: Set, design: UpNextDesign, page: WidgetColourDesigns.Page): kotlin.collections.Set<String> {
        val drawn = WidgetColourDesigns.draw(design, page, 0.1f)
        val texts = drawn.texts
        val w = page.width
        val h = page.height
        val chips = if (drawn.rail) RectF(w - 54f, 12f, w, 12f + 4 * 36f)
            else RectF(w - drawn.chipsRightDp - 104f - page.chipShift, h - drawn.chipsFromBottomDp - 14f,
                w - drawn.chipsRightDp, h - drawn.chipsFromBottomDp + 14f)
        val out = HashSet<String>()
        for (time in texts.filter { it.view in timeViews }) {
            val b = box(set, time, texts)
            if (b.left < -0.5f || b.top < -0.5f || b.right > w + 0.5f || b.bottom > h + 0.5f) out += "outside ${time.text}"
            if (!clear(b, chips)) out += "chips"
            for (other in texts) {
                if (other === time || other.view in timeViews) continue
                // The quick delay's label lies on its chip: touching it is touching the chips.
                if (!clear(b, box(set, other, texts))) out += if (other.view == R.id.widget_colour_chip_label) "chips" else "word ${other.view}:${other.text}"
            }
        }
        return out
    }

    @Test fun everyTimeFontLoadsAndKeepsTheTimeWhereTheDesignPutsIt() {
        val reference = faces[Face.TALL_900]
        val sets = WidgetTimeFont.entries.associateWith { font ->
            Set(TimeFace.of(context, font, reference)).also {
                if (font != WidgetTimeFont.DESIGN) assertNotNull("${font.name} did not load", it.tf)
            }
        }
        var cases = 0
        val problems = ArrayList<String>()
        for (design in WidgetColourDesigns.designs) for (width in listOf(176f, 217f, 260f)) for (height in listOf(164f, 201f, 240f)) {
            for (minutes in listOf(15L, 241L, 845L)) for (time in listOf("1:05", "10:45", "23:59")) for (shift in listOf(0f, 32f)) {
                val later = listOf(WidgetColourDesigns.Later("10:45", "Evening walk with the dog", 0xFFA8A0FF.toInt(), 1),
                    WidgetColourDesigns.Later("11:30", "Water plants", 0xFF76E6D2.toInt(), 2),
                    WidgetColourDesigns.Later("12:00", "Call home", 0xFFFFB45C.toInt(), 3))
                fun page(set: Set) = WidgetColourDesigns.Page(width, height, "Pick up allergy medicine from the pharmacy", time,
                    if (time == "23:59") null else "PM", minutes, true, 0xFFFFB45C.toInt(), later, 1f, "+30m", shift, 24f,
                    0.5f, measure = measure(set), repeat = "↻1d",
                    place = { t -> WidgetColourDesigns.Placed(paint(set, t), shown(set, t), start(set, t, listOf(t)),
                        t.baseline - (if (t.view in timeViews) (set.tf?.drop ?: 0f) * paint(set, t).textSize else 0f)) })
                val base = faults(sets.getValue(WidgetTimeFont.DESIGN), design, page(sets.getValue(WidgetTimeFont.DESIGN)))
                for ((font, set) in sets) {
                    if (font == WidgetTimeFont.DESIGN) continue
                    val extra = faults(set, design, page(set)) - base
                    if (extra.isNotEmpty()) problems += "${font.name} on ${design.name} ${width}x$height $minutes $time shift $shift: $extra (design's own: $base)"
                    cases++
                }
            }
        }
        android.util.Log.i("TimeFonts", "$cases cases, ${problems.size} problems")
        problems.groupBy { it.substringAfter(" on ").substringBefore(" ") }.forEach { (d, list) ->
            android.util.Log.e("TimeFonts", "design $d: ${list.size} " + list.groupingBy { it.substringBefore(" on ") }.eachCount())
            android.util.Log.e("TimeFonts", "  e.g. " + list.first())
            android.util.Log.e("TimeFonts", "  kinds " + list.flatMap { it.substringAfter(": [").removeSuffix("]").split(", ").map { k -> k.substringBefore(":").substringBefore(" ") } }.groupingBy { it }.eachCount())
        }
        assertTrue("${problems.size} of $cases cases: ${problems.take(10).joinToString("\n")}", problems.isEmpty())
    }
}
