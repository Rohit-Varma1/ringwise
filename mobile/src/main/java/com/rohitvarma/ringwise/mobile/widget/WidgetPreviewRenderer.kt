package com.rohitvarma.ringwise.mobile.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

/**
 * The settings screen's preview: the widget as the home screen draws it, from the same page code
 * ([buildRingwiseWidgetCollectionItems]) and glass ([renderWidgetGlass]), with settings that are not
 * saved yet and sample alarms. Nothing here touches the widget on the home screen.
 */
@RequiresApi(Build.VERSION_CODES.S)
internal object WidgetPreviewRenderer {
    /** What [draw] needs, built off the main thread. */
    class Parts(val page: RemoteViews?, val glass: Bitmap, val widthDp: Float, val heightDp: Float)

    /**
     * Sample alarms: the first [minutesUntil] away and repeating daily (so its ↻ badge shows), then
     * three more, one-time and repeating, the next two hours apart.
     */
    fun sampleCards(minutesUntil: Long, nowMillis: Long = System.currentTimeMillis()): List<WidgetAlarmCard> {
        // Half a minute past, so the countdown reads the chosen minutes for the next half minute.
        val first = nowMillis + minutesUntil * 60_000L + 30_000L
        return listOf(
            Triple("Morning workout", 0L, true),
            Triple("Take medicine", 95L, true),
            Triple("Pay the bills", 215L, false),
            Triple("Walk", 400L, true),
        ).mapIndexed { index, (label, after, repeats) ->
            val at = first + after * 60_000L
            WidgetAlarmCard("settings-preview-$index", 1L, "settings-preview-$index-$at", at, at, label,
                nextScheduledAt = if (repeats) at + 86_400_000L else null)
        }
    }

    /** Builds the first page and the glass for [config]; off the main thread. */
    fun parts(context: Context, appWidgetId: Int, config: WidgetConfiguration, theme: AppThemeConfiguration,
        wallpaperHarmony: WidgetWallpaperHarmony?, minutesUntil: Long): Parts {
        val layout = WidgetCollectionLayout.read(context, appWidgetId, config)
        val cards = sampleCards(minutesUntil)
        val items = buildRingwiseWidgetCollectionItems(context, appWidgetId, cards, configOverride = config)
        val page = if (items.itemCount > 0) items.getItemView(0) else null
        val minutes = Duration.between(Instant.now(), Instant.ofEpochMilli(cards.first().effectiveAt)).toMinutes()
        val timeAwareGlass = config.timeAware && config.timeAwareScope == WidgetTimeAwareScope.FULL
        val accent = if (timeAwareGlass) {
            WidgetProximityStyle.accentArgb(minutes, theme.primaryArgb, java.time.LocalTime.now().hour, config.urgencyPalette)
        } else {
            RingwiseWidgetUpdater.calmRimAccent(context, config, cards.first().alarmId, cards.first().label)
        }
        val progress = if (timeAwareGlass) WidgetProximityStyle.progress(minutes) else null
        val glass = renderWidgetGlass(context, config, theme, wallpaperHarmony, layout.widthDp, layout.surfaceHeightDp,
            layout, accent, progress, cards.size)
        return Parts(page, glass, layout.widthDp, layout.surfaceHeightDp)
    }

    /** Lays the page over the glass at the widget's own size; on the main thread. */
    fun draw(context: Context, parts: Parts): Bitmap {
        val density = context.resources.displayMetrics.density
        val width = (parts.widthDp * density).roundToInt().coerceAtLeast(1)
        val height = (parts.heightDp * density).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawBitmap(parts.glass, null, Rect(0, 0, width, height), null)
        parts.page?.let { page ->
            val parent = FrameLayout(context)
            val view = page.apply(context, parent)
            parent.addView(view, FrameLayout.LayoutParams(width, height))
            parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            parent.layout(0, 0, width, height)
            parent.draw(canvas)
        }
        return bitmap
    }
}
