package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint

/**
 * Up Next's Timeline design: a rail down the left edge from "now", through the alarm on show (its
 * icon sits on the rail), to a dot beside each later alarm's row.
 */
internal object WidgetTimeline {
    const val MAX_ROWS = 4
    const val ROW_MIN_DP = 22f
    const val ROW_MAX_DP = 25f

    /** How the page splits its height: the clock's size, [rows] later alarms of [rowDp] each, and the card. */
    data class Plan(val rows: Int, val rowDp: Float, val cardDp: Float, val clockSp: Float)

    /**
     * [spaceDp] is the height between the "now" line and the bottom padding. The card is
     * [cardBaseDp] plus its clock ([clockDpPerSp] for each sp). Rows come first: as many as fit,
     * up to [MAX_ROWS], under a card whose clock is [comfortClockSp]. Then the clock grows into what
     * is left, up to the top of [clockRange] (what the width allows), then the rows up to
     * [ROW_MAX_DP], and the card keeps any rest. The gap line ([gapDp]) only shows above rows. While
     * the delay grid is open the card takes the whole height, and the clock keeps its size so
     * nothing jumps.
     */
    fun plan(spaceDp: Float, cardBaseDp: Float, clockDpPerSp: Float, clockRange: ClosedFloatingPointRange<Float>,
        comfortClockSp: Float, gapDp: Float, later: Int, pickerOpen: Boolean): Plan {
        val comfort = comfortClockSp.coerceIn(clockRange)
        var rows = minOf(later, MAX_ROWS).coerceAtLeast(0)
        while (rows > 0 && cardBaseDp + comfort * clockDpPerSp + gapDp + rows * ROW_MIN_DP > spaceDp) rows--
        val rowsMinDp = if (rows > 0) gapDp + rows * ROW_MIN_DP else 0f
        val clockSp = ((spaceDp - rowsMinDp - cardBaseDp) / clockDpPerSp).coerceIn(clockRange)
        if (pickerOpen || rows == 0) return Plan(0, 0f, spaceDp, clockSp)
        val leftover = (spaceDp - rowsMinDp - cardBaseDp - clockSp * clockDpPerSp).coerceAtLeast(0f)
        val rowDp = minOf(ROW_MIN_DP + leftover / rows, ROW_MAX_DP)
        return Plan(rows, rowDp, spaceDp - gapDp - rows * rowDp, clockSp)
    }

    /** The line between the alarm on show and the next one: "10 min later", "1h 20m later". */
    fun gapLabel(gapMillis: Long): String {
        val minutes = gapMillis / 60_000L
        val hours = minutes / 60
        val days = hours / 24
        return when {
            minutes < 1 -> "at the same time"
            minutes < 60 -> "$minutes min later"
            hours < 24 -> if (minutes % 60 == 0L) "${hours}h later" else "${hours}h ${minutes % 60}m later"
            else -> if (hours % 24 == 0L) "${days}d later" else "${days}d ${hours % 24}h later"
        }
    }

    /** A later alarm's dot: its centre's y, its colour, and whether it is skipped or done. */
    data class Dot(val centerY: Float, val colorArgb: Int, val settled: Boolean)

    /**
     * The rail, [widthPx] wide with the line at its middle. A ring marks now at [nowY]; a line in the
     * alarm's colour runs from it to the alarm's icon (centre [badgeY], [badgeRadius] round), and a
     * faint line carries on down through the later alarms' [dots].
     */
    fun render(widthPx: Int, heightPx: Int, density: Float, nowY: Float, badgeY: Float, badgeRadius: Float,
        accentArgb: Int, accentStrong: Boolean, dots: List<Dot>): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val x = widthPx / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

        val nowRadius = 4.5f * density
        // The lines nearly touch the ring and the icon, so they read as one rail rather than dashes.
        val gap = 1f * density
        // Now to the alarm on show, in its colour: the time left, drawn.
        val accentTop = nowY + nowRadius + gap
        val accentBottom = badgeY - badgeRadius - gap
        if (accentBottom > accentTop) {
            paint.color = (accentArgb and 0x00FFFFFF) or ((if (accentStrong) 0xFF else 0x80) shl 24)
            paint.strokeWidth = 2.5f * density
            canvas.drawLine(x, accentTop, x, accentBottom, paint)
        }

        // The alarm on show to the last later alarm.
        dots.lastOrNull()?.let { last ->
            val top = badgeY + badgeRadius + gap
            if (last.centerY > top) {
                paint.color = 0x29FFFFFF
                paint.strokeWidth = 1.5f * density
                canvas.drawLine(x, top, x, last.centerY, paint)
            }
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(x, nowY, nowRadius - paint.strokeWidth / 2f, paint)

        paint.style = Paint.Style.FILL
        val dotRadius = 3.5f * density
        for (dot in dots) {
            paint.color = (dot.colorArgb and 0x00FFFFFF) or ((if (dot.settled) 0x73 else 0xFF) shl 24)
            canvas.drawCircle(x, dot.centerY, dotRadius, paint)
        }
        return bitmap
    }
}
