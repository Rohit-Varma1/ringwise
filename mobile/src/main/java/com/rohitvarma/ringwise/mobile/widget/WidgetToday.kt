package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/**
 * Up Next's Today design: how far through today's alarms you are. Today's alarms are the ones
 * already over today (from the occurrence history) and the ones still to come before midnight.
 * A skip counts as done, since the widget's ✓ means "already done"; a missed alarm (it rang and
 * was never answered) doesn't.
 */
internal object WidgetToday {
    enum class Kind { COMPLETED, SKIPPED, MISSED, UPCOMING }

    /** One of today's alarms: when it was or is due, and how it went. */
    data class Entry(val occurrenceId: String, val alarmId: String, val label: String, val atMillis: Long, val kind: Kind)

    data class Summary(val entries: List<Entry>) {
        val done: Int get() = entries.count { it.kind == Kind.COMPLETED || it.kind == Kind.SKIPPED }
        val total: Int get() = entries.size
        val settled: List<Entry> get() = entries.filter { it.kind != Kind.UPCOMING }
    }

    /** The history's state for an occurrence that is over, or null for one that isn't. */
    fun kindOf(state: String): Kind? = when (state) {
        "COMPLETED" -> Kind.COMPLETED
        "SKIPPED" -> Kind.SKIPPED
        "MISSED", "MISSED_UNRESOLVED" -> Kind.MISSED
        else -> null
    }

    /**
     * Today in time order. A card still on show for an alarm that is already over (its Undo
     * window, or the moment after it is dismissed) counts once, as its history says.
     */
    fun summarize(settled: List<Entry>, upcoming: List<Entry>): Summary {
        val settledIds = settled.mapTo(HashSet()) { it.occurrenceId }
        return Summary((settled + upcoming.filter { it.occurrenceId !in settledIds }).sortedBy { it.atMillis })
    }

    /** "4 of 9 done", "all 9 done", or that there is nothing today. */
    fun countLabel(summary: Summary): String = when {
        summary.total == 0 -> "nothing today"
        summary.done == summary.total -> "all ${summary.total} done"
        else -> "${summary.done} of ${summary.total} done"
    }

    /**
     * The most recent of today's finished alarms that fit in [widthDp], oldest first, and how many
     * earlier ones are left out (shown as one "+N" chip of [moreDp]).
     */
    fun chipsThatFit(settled: List<Entry>, widthDp: Float, gapDp: Float, moreDp: Float,
        chipDp: (Entry) -> Float): Pair<List<Entry>, Int> {
        val shown = ArrayDeque<Entry>()
        var used = 0f
        for (index in settled.indices.reversed()) {
            val width = chipDp(settled[index]) + if (shown.isEmpty()) 0f else gapDp
            val reserve = if (index > 0) moreDp + gapDp else 0f
            if (used + width + reserve > widthDp) break
            used += width
            shown.addFirst(settled[index])
        }
        return shown.toList() to settled.size - shown.size
    }

    /** The progress bar: one segment per alarm today, in [colors] order, with small gaps. */
    fun renderBar(widthPx: Int, heightPx: Int, density: Float, colors: List<Int>): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(1), heightPx.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        if (colors.isEmpty()) return bitmap
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val gap = (if (colors.size > 16) 1.5f else 2.5f) * density
        val segment = (widthPx - gap * (colors.size - 1)) / colors.size
        val radius = heightPx / 2f
        colors.forEachIndexed { index, color ->
            paint.color = color
            val left = index * (segment + gap)
            canvas.drawRoundRect(RectF(left, 0f, left + segment, heightPx.toFloat()), radius, radius, paint)
        }
        return bitmap
    }
}
