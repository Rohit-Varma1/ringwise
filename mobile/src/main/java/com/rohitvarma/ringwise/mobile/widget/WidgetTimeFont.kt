package com.rohitvarma.ringwise.mobile.widget

import androidx.annotation.FontRes
import com.rohitvarma.ringwise.mobile.R

/**
 * The widget's Time font (2026-10-31): the face the big time is drawn in on the designs that draw their
 * words as pictures ([WidgetColourDesigns.designs]). [DESIGN] keeps each design's own face. The others are
 * digits-only static cuts (res/font/time_*.ttf: 0–9, the colon and a space) at a lighter weight than the
 * designs' Black, and shown at [whiteAlpha] of the design's time colour so they are easier on the eyes.
 * Classic layouts (Agenda, Focus and the like) set their time as widget text, which cannot take an app font.
 */
enum class WidgetTimeFont(val label: String, @FontRes val font: Int?, val whiteAlpha: Float = 0.9f) {
    DESIGN("Design's own", null, 1f),
    BIG_SHOULDERS_BOLD("Big Shoulders Bold", R.font.time_big_shoulders_bold),
    BIG_SHOULDERS_MEDIUM("Big Shoulders Medium", R.font.time_big_shoulders_medium),
    ANTONIO("Antonio", R.font.time_antonio),
    BODONI("Bodoni Moda", R.font.time_bodoni),
    PLAYFAIR("Playfair Display", R.font.time_playfair),
    CORMORANT("Cormorant", R.font.time_cormorant),
    FRAUNCES("Fraunces Soft", R.font.time_fraunces),
    INSTRUMENT("Instrument Serif", R.font.time_instrument),
    ITALIANA("Italiana", R.font.time_italiana),
    SYNE("Syne", R.font.time_syne),
    OUTFIT("Outfit Thin", R.font.time_outfit),
    UNBOUNDED("Unbounded Light", R.font.time_unbounded),
    MICHROMA("Michroma", R.font.time_michroma),
    SPACE_GROTESK("Space Grotesk Light", R.font.time_space_grotesk),
    MANROPE("Manrope ExtraLight", R.font.time_manrope);

    companion object {
        fun parse(name: String?): WidgetTimeFont = entries.firstOrNull { it.name == name } ?: DESIGN
    }
}

/**
 * A time font ready to draw: [typeface] at [scale] times the design's size makes its digits span as much
 * height as the design's own (Big Shoulders Black, whose digits the layouts are sized for); [drop] is how far its
 * lowest digit reaches under the baseline, as a share of the drawn size (old-style 3, 4, 5, 7 and 9 hang
 * down), so the renderer lifts the line by it and nothing leaves the band the layout gave the time.
 */
internal class TimeFace(val typeface: android.graphics.Typeface, val scale: Float, val drop: Float, val whiteAlpha: Float) {
    /**
     * The size to draw [text] at where the design set it at [size] in [own] (its own face): as tall as the
     * design's digits, but never wider than the design's own time there (neither its advance nor its ink, nor
     * its ink reaching further right), so every layout keeps its room.
     */
    fun sizeFor(text: String, size: Float, own: android.graphics.Typeface?): Float {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = own; textSize = size }
        val ink = android.graphics.Rect()
        val room = paint.measureText(text)
        paint.getTextBounds(text, 0, text.length, ink)
        val roomInk = ink.width().toFloat()
        val roomRight = ink.right.toFloat()
        paint.typeface = typeface
        paint.textSize = size * scale
        val wide = paint.measureText(text)
        paint.getTextBounds(text, 0, text.length, ink)
        var fit = 1f
        if (wide > room && wide > 0f) fit = minOf(fit, room / wide)
        if (ink.width() > roomInk && ink.width() > 0) fit = minOf(fit, roomInk / ink.width())
        if (ink.right > roomRight && ink.right > 0) fit = minOf(fit, roomRight / ink.right)
        return size * scale * fit
    }

    companion object {
        private const val DIGITS = "0123456789"

        /** How far the digits reach above and below the baseline, as shares of the size. */
        private fun extent(typeface: android.graphics.Typeface?): Pair<Float, Float> {
            // Measured large: bounds are whole pixels, and at 100 px their rounding moved digits by a dp.
            val paint = android.graphics.Paint().apply { this.typeface = typeface; textSize = 2000f }
            val bounds = android.graphics.Rect().also { paint.getTextBounds(DIGITS, 0, DIGITS.length, it) }
            return -bounds.top / 2000f to bounds.bottom.coerceAtLeast(0) / 2000f
        }

        /**
         * [reference] is the face the layouts are sized for (Big Shoulders Black). The chosen font is scaled so
         * its tallest digit plus its deepest hanging one span what the reference's digits span, and lifted by
         * the hanging part, so its ink fills the same band the layout left for the time.
         */
        fun of(context: android.content.Context, font: WidgetTimeFont, reference: android.graphics.Typeface?): TimeFace? {
            val res = font.font ?: return null
            val typeface = runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, res) }.getOrNull() ?: return null
            val (up, down) = extent(typeface)
            if (up + down < 0.05f) return null
            val scale = extent(reference).first / (up + down)
            return TimeFace(typeface, scale, down, font.whiteAlpha)
        }
    }
}
