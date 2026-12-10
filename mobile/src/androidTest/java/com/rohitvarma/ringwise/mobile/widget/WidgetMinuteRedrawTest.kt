package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import android.util.Log
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The minute's countdown redraw of a tap-to-flip widget draws only the pages that go whole; the rest keep their
 * old drawing, go as stand-ins, and are drawn again before a flip shows them (2026-11-01: drawing all 20 pages
 * every minute got Ringwise stopped for background processor use).
 */
@RunWith(AndroidJUnit4::class)
class WidgetMinuteRedrawTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun withWidget(block: (Int) -> Unit) {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") {
            "Run this on the test emulator, not a personal phone."
        }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8044)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java)))
            manager.updateAppWidgetOptions(id, Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 201)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 201)
            })
            block(id)
        } finally {
            WidgetPreferences(context).delete(id)
            host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    private val start = System.currentTimeMillis()
    private fun cards(label: String = "Take vitamin C medicine"): List<WidgetAlarmCard> =
        List(WidgetCardSessions.CARD_LIMIT) { index ->
            val at = start + (14 + index * 35) * 60_000L
            WidgetAlarmCard("minute-redraw-$index", 1L, "minute-redraw-$index-$at", at, at, "$label $index",
                nextScheduledAt = at + 86_400_000L)
        }

    private fun bytes(views: RemoteViews): Int {
        val p = Parcel.obtain()
        return try { views.writeToParcel(p, 0); p.dataSize() } finally { p.recycle() }
    }

    private fun bytes(items: RemoteViews.RemoteCollectionItems): Int {
        val root = RemoteViews(context.packageName, com.rohitvarma.ringwise.mobile.R.layout.widget_compact_alarm)
        root.setRemoteAdapter(com.rohitvarma.ringwise.mobile.R.id.widget_flipper, items)
        return bytes(root)
    }

    @Test fun theMinuteRedrawDrawsOnlyThePagesThatGoWhole() = withWidget { id ->
        for (design in listOf(UpNextDesign.DROPLET, UpNextDesign.FOGGED_GLASS, UpNextDesign.FILL_COLUMN)) {
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = design,
                navigationMode = WidgetNavigationMode.TAP_FLIP))
            val cards = cards()
            var t = SystemClock.elapsedRealtime()
            val full = buildRingwiseWidgetCollectionPages(context, id, cards)
            val fullMs = SystemClock.elapsedRealtime() - t
            val count = full.views.size
            assertTrue("$design: $count pages", count > WidgetCollectionPages.WINDOW_MIN_PAGES)
            assertTrue(full.stale.isEmpty())

            // A minute later, same cards, page 0 on screen: pages 0–3 drawn, the rest kept and stale.
            t = SystemClock.elapsedRealtime()
            val minute = buildRingwiseWidgetCollectionPages(context, id, cards, reuse = full, around = 0)
            val minuteMs = SystemClock.elapsedRealtime() - t
            Log.i(TAG, "$design: all $count pages ${fullMs} ms, minute redraw ${minuteMs} ms")
            val window = WidgetCollectionPages.window(0, count)
            assertEquals(setOf(0, 1, 2, 3), window)
            assertEquals("$design stale pages", (0 until count).toSet() - window, minute.stale)
            for (i in 0 until count) {
                if (i in window) assertNotSame("$design page $i not drawn", full.views[i], minute.views[i])
                else assertSame("$design page $i drawn", full.views[i], minute.views[i])
            }
            assertEquals(window, minute.fullAround(0))
            // Stale pages never go whole, not even when sent without a window.
            assertTrue(bytes(minute.items()) < bytes(full.items()) / 2)
            assertEquals(bytes(full.items(around = 0)), bytes(minute.items(around = 0)))

            // A flip to page 5: its window's stale pages are drawn again, like a full draw's.
            val flipped = redrawStaleRingwiseWidgetCollectionPages(context, id, minute, WidgetCollectionPages.window(5, count))!!
            assertEquals((0 until count).toSet() - WidgetCollectionPages.window(5, count) - window, flipped.stale)
            assertEquals(WidgetCollectionPages.window(5, count), flipped.fullAround(5))
            // Against a fresh full draw: a page once sent in a collection hands its pictures to that update's
            // shared store, so [full]'s pages no longer measure alone as they did.
            val fresh = buildRingwiseWidgetCollectionPages(context, id, cards)
            for (i in 4..8) {
                assertNotSame("$design page $i kept on flip", minute.views[i], flipped.views[i])
                assertEquals("$design page $i differs from a full draw", bytes(fresh.views[i]), bytes(flipped.views[i]))
            }
            assertTrue("$design flip update", bytes(flipped.items(around = 5)) <= 100_000)
            instrumentation.runOnMainSync {
                flipped.views[5].apply(context, FrameLayout(context))
            }

            // The next minute, from page 5: its window drawn, everything else (page 1–3 too) stale.
            val next = buildRingwiseWidgetCollectionPages(context, id, cards, reuse = flipped, around = 5)
            assertEquals((0 until count).toSet() - WidgetCollectionPages.window(5, count), next.stale)

            // Anything besides the clock changed: every page is drawn.
            assertTrue("$design: new cards", buildRingwiseWidgetCollectionPages(context, id, cards("Walk the dog"),
                reuse = minute, around = 0).stale.isEmpty())
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.SOLID_TIME,
                navigationMode = WidgetNavigationMode.TAP_FLIP))
            assertTrue("$design: another design", buildRingwiseWidgetCollectionPages(context, id, cards,
                reuse = minute, around = 0).stale.isEmpty())
            assertTrue("$design: no window", buildRingwiseWidgetCollectionPages(context, id, cards,
                reuse = minute, around = null).stale.isEmpty())
        }
    }

    private companion object { const val TAG = "MinuteRedraw" }
}
