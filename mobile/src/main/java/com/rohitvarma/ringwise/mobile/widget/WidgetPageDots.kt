package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * Up Next's page dots, one per alarm. The card's alarm is a bright pill, the alarms in the rows
 * beneath it are dimmer dots, and the rest are faint, so the dots show both where the card is and
 * how much of the list is on screen. RemoteViews cannot draw a row of dots itself, so they are a
 * small bitmap.
 */
internal object WidgetPageDots {
    enum class Dot { CARD, ROW, HIDDEN }

    /** Dots are only worth showing when some alarm is out of sight or the card is not the first. */
    fun shown(count: Int, card: Int, rows: Int): Boolean = count > 1 && (card > 0 || count > rows + 1)

    fun states(count: Int, card: Int, rows: Int): List<Dot> = List(count) { index ->
        when (index) {
            card -> Dot.CARD
            in card + 1..card + rows -> Dot.ROW
            else -> Dot.HIDDEN
        }
    }

    fun render(dots: List<Dot>, density: Float): Bitmap {
        val dot = DOT_DP * density
        val pill = PILL_DP * density
        val gap = GAP_DP * density
        val width = dots.sumOf { (if (it == Dot.CARD) pill else dot).toDouble() }.toFloat() + gap * (dots.size - 1)
        val bitmap = Bitmap.createBitmap(width.roundToInt().coerceAtLeast(1), dot.roundToInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var x = 0f
        for (state in dots) {
            val w = if (state == Dot.CARD) pill else dot
            paint.color = when (state) {
                Dot.CARD -> 0xE6FFFFFF.toInt()
                Dot.ROW -> 0x73FFFFFF
                Dot.HIDDEN -> 0x33FFFFFF
            }
            canvas.drawRoundRect(RectF(x, 0f, x + w, dot), dot / 2f, dot / 2f, paint)
            x += w + gap
        }
        return bitmap
    }

    private const val DOT_DP = 3f
    private const val PILL_DP = 8f
    private const val GAP_DP = 3.5f
}
