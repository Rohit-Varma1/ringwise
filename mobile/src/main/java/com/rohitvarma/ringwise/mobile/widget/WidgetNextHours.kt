package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * The strip in Up Next's "Next 12 hours" design: now at the left, every alarm in the next twelve
 * hours as a tick in its colour, and the card's alarm as a taller tick. RemoteViews can't tell
 * where in a picture a tap landed, so the strip is covered by [ZONES] one-hour tap zones
 * ([zoneTargets]).
 */
internal object WidgetNextHours {
    const val ZONES = 12
    const val WINDOW_MILLIS = 12 * 3_600_000L

    /** One alarm on the strip: its position in the widget's list, when it rings, and its colour. */
    data class Mark(val index: Int, val atMillis: Long, val colorArgb: Int)

    /**
     * The alarm each zone brings up. A zone with alarms shows its first one; a tap on the zone that
     * holds the card's alarm moves on to the next one in that hour, so close alarms (9:50 and
     * 10:00) are each a tap away. An empty zone shows the nearest alarm. -1 when there are none.
     */
    fun zoneTargets(marks: List<Mark>, cardIndex: Int, nowMillis: Long,
        zones: Int = ZONES, windowMillis: Long = WINDOW_MILLIS): IntArray {
        val zoneMillis = windowMillis / zones
        return IntArray(zones) { zone ->
            if (marks.isEmpty()) return@IntArray -1
            val start = nowMillis + zone * zoneMillis
            val end = if (zone == zones - 1) nowMillis + windowMillis + 1 else start + zoneMillis
            val inZone = marks.filter { it.atMillis in start until end }
            if (inZone.isEmpty()) {
                val middle = start + zoneMillis / 2
                marks.minBy { abs(it.atMillis - middle) }.index
            } else {
                val card = inZone.indexOfFirst { it.index == cardIndex }
                if (card >= 0) inZone[(card + 1) % inZone.size].index else inZone.first().index
            }
        }
    }

    /** Local-time boundaries (12 AM, 6 AM, 12 PM, 6 PM) inside the window, for the strip's labels. */
    fun boundaries(nowMillis: Long, zone: ZoneId, windowMillis: Long = WINDOW_MILLIS): List<Instant> {
        val start = Instant.ofEpochMilli(nowMillis).atZone(zone)
        var next = start.truncatedTo(ChronoUnit.HOURS)
        while (next.hour % 6 != 0 || !next.isAfter(start)) next = next.plusHours(1)
        val out = mutableListOf<Instant>()
        while (next.toInstant().toEpochMilli() < nowMillis + windowMillis) {
            out += next.toInstant()
            next = next.plusHours(6)
        }
        return out
    }

    fun render(widthPx: Int, heightPx: Int, density: Float, scaledDensity: Float, nowMillis: Long,
        marks: List<Mark>, cardIndex: Int, cardArgb: Int, zone: ZoneId, is24Hour: Boolean,
        windowMillis: Long = WINDOW_MILLIS): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val inset = 4f * density
        val trackY = 12f * density
        val span = widthPx - inset * 2
        fun xOf(millis: Long) = inset + span * ((millis - nowMillis).toFloat() / windowMillis).coerceIn(0f, 1f)

        paint.color = 0x29FFFFFF
        paint.strokeWidth = 2f * density
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(inset, trackY, widthPx - inset, trackY, paint)

        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9f * scaledDensity
            color = 0x8CFFFFFF.toInt()
            typeface = Typeface.create("google-sans-medium", Typeface.NORMAL)
        }
        val baseline = heightPx - 2f * density
        val nowLabel = "now"
        canvas.drawText(nowLabel, 0f, baseline, text)
        val nowLabelEnd = text.measureText(nowLabel) + 6f * density
        for (boundary in boundaries(nowMillis, zone, windowMillis)) {
            val x = xOf(boundary.toEpochMilli())
            paint.color = 0x38FFFFFF
            paint.strokeWidth = 1f * density
            canvas.drawLine(x, trackY - 6f * density, x, trackY + 6f * density, paint)
            val local = boundary.atZone(zone)
            val label = if (is24Hour) "%02d:00".format(local.hour) else when (local.hour) {
                0 -> "12 AM"
                12 -> "12 PM"
                else -> if (local.hour < 12) "${local.hour} AM" else "${local.hour - 12} PM"
            }
            val half = text.measureText(label) / 2f
            val centre = x.coerceIn(half, widthPx - half)
            if (centre - half > nowLabelEnd) canvas.drawText(label, centre - half, baseline, text)
        }

        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(inset, trackY, 3.5f * density, paint)

        val tick = 3f * density
        for (mark in marks.filter { it.index != cardIndex }) {
            paint.color = (mark.colorArgb and 0x00FFFFFF) or (0xE6 shl 24)
            val x = xOf(mark.atMillis)
            canvas.drawRoundRect(RectF(x - tick / 2, trackY - 7f * density, x + tick / 2, trackY + 7f * density),
                tick / 2, tick / 2, paint)
        }
        marks.firstOrNull { it.index == cardIndex }?.let { mark ->
            val x = xOf(mark.atMillis)
            paint.color = (cardArgb and 0x00FFFFFF) or (0x47 shl 24)
            canvas.drawRoundRect(RectF(x - 4.5f * density, 0f, x + 4.5f * density, trackY * 2f), 4.5f * density,
                4.5f * density, paint)
            paint.color = cardArgb or (0xFF shl 24)
            canvas.drawRoundRect(RectF(x - 2.5f * density, 1.5f * density, x + 2.5f * density, trackY * 2f - 1.5f * density),
                2.5f * density, 2.5f * density, paint)
        }
        return bitmap
    }
}

/** Focus's progress bar: how far into the alarm's last four hours we are, in its colour. */
internal object WidgetFocusBar {
    fun render(widthPx: Int, heightPx: Int, fraction: Float, argb: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = heightPx / 2f
        paint.color = 0x1FFFFFFF
        canvas.drawRoundRect(RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat()), radius, radius, paint)
        val filled = widthPx * fraction.coerceIn(0f, 1f)
        if (filled > 0f) {
            paint.color = argb or (0xFF shl 24)
            canvas.drawRoundRect(RectF(0f, 0f, filled.coerceAtLeast(heightPx.toFloat()), heightPx.toFloat()),
                radius, radius, paint)
        }
        return bitmap
    }
}
