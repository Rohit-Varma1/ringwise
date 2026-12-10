package com.rohitvarma.ringwise.mobile.widget

import android.content.Context
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * What a widget update's pictures may weigh. Every page of an Up Next widget travels in one
 * update, and Android refuses one whose pictures pass 1.5 screens of ARGB: the update call throws,
 * which ended Ringwise's process (2026-10-17, Rim light and Halo glass with 20 alarms on a dense
 * screen). Each page draws its pictures within an equal share of [PAGE_SHARE] of that cap; the
 * rest is left for the widget's glass and small pictures. If Android still refuses an update, the
 * widget's share is tightened and it is drawn again.
 */
internal object WidgetBitmapBudget {
    /** The share of Android's cap that a widget's pages may use between them. */
    const val PAGE_SHARE = 0.65f

    /** Each refused update shrinks the widget's share by this much, down to [FLOOR]. */
    private const val TIGHTEN = 0.7f
    private const val FLOOR = 0.25f
    private const val TAG = "WidgetBitmapBudget"

    private val tightened = ConcurrentHashMap<Int, Float>()

    /** The widget's share now, 1 until Android has refused one of its updates. */
    fun shareOf(appWidgetId: Int): Float = tightened[appWidgetId] ?: 1f

    /** The bytes of pictures each of [pages] pages may hold. */
    fun pageBytes(context: Context, appWidgetId: Int, pages: Int): Float {
        val screen = context.resources.displayMetrics
        val cap = screen.widthPixels.toFloat() * screen.heightPixels * 4f * 1.5f
        return cap * PAGE_SHARE * shareOf(appWidgetId) / pages.coerceAtLeast(1)
    }

    /** True for Android's refusal of an update whose pictures pass its cap. */
    fun isOverCap(error: Throwable): Boolean =
        error is IllegalArgumentException && error.message?.contains("bitmap memory") == true

    /**
     * Sends an update through [send]. If Android refuses it over the cap, tightens the widget's
     * share and calls [redraw] while the share can still go down; never lets the refusal end the app.
     * True when [send] went through.
     */
    fun deliver(appWidgetId: Int, send: () -> Unit, redraw: () -> Unit,
        log: (String) -> Unit = { Log.w(TAG, it) }): Boolean {
        try {
            send()
            return true
        } catch (error: RuntimeException) {
            if (!isOverCap(error)) throw error
            val share = shareOf(appWidgetId)
            log("Widget $appWidgetId update refused at share $share: ${error.message}")
            if (share <= FLOOR) return false
            tightened[appWidgetId] = maxOf(FLOOR, share * TIGHTEN)
            redraw()
            return false
        }
    }
}
