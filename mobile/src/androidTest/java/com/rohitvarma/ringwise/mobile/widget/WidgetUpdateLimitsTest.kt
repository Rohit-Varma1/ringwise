package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Up Next with a full queue: the update Android has to deliver and its pictures, and the colour
 * designs' words as sharp masks. With 20 alarms, one picture per word once made updates of ~333 KB that
 * Android refused (a stale widget), and pictures over the system's memory cap crash the update.
 */
@RunWith(AndroidJUnit4::class)
class WidgetUpdateLimitsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun withWidget(block: (Int, AppWidgetManager) -> Unit) {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") {
            "Run this on the test emulator, not a personal phone."
        }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8043)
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
            block(id, manager)
        } finally {
            WidgetPreferences(context).delete(id)
            host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    private fun cards(): List<WidgetAlarmCard> = List(WidgetCardSessions.CARD_LIMIT) { index ->
        val at = System.currentTimeMillis() + (14 + index * 35) * 60_000L
        WidgetAlarmCard("colour-limits-$index", 1L, "colour-limits-$index-$at", at, at,
            "Take vitamin C medicine $index", nextScheduledAt = at + 86_400_000L)
    }

    @Test fun twentyAlarmsOfEveryColourDesignStayWithinWhatAndroidDelivers() = withWidget { id, manager ->
        val cards = cards()
        for (design in WidgetColourDesigns.designs) {
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = design))
            val items = buildRingwiseWidgetCollectionItems(context, id, cards)
            val root = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
            root.setRemoteAdapter(R.id.widget_flipper, items)
            val parcel = Parcel.obtain()
            val bytes = try {
                root.writeToParcel(parcel, 0)
                parcel.dataSize()
            } finally {
                parcel.recycle()
            }
            Log.i(TAG, "$design: update $bytes bytes for ${items.itemCount} pages")
            assertTrue("$design: the update is $bytes bytes", bytes <= MAX_UPDATE_BYTES)
            // What a tap-to-flip widget really sends: whole pages only around the one on screen.
            for (around in listOf(0, 7)) {
                val windowed = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
                windowed.setRemoteAdapter(R.id.widget_flipper,
                    buildRingwiseWidgetCollectionPages(context, id, cards).items(around = around))
                val p = Parcel.obtain()
                val windowedBytes = try { windowed.writeToParcel(p, 0); p.dataSize() } finally { p.recycle() }
                Log.i(TAG, "$design: windowed update around page $around $windowedBytes bytes")
                assertTrue("$design: the windowed update is $windowedBytes bytes", windowedBytes <= MAX_WINDOWED_BYTES)
            }
            // The system service refuses pictures over its memory cap here.
            manager.updateAppWidget(id, root)

            // Every page shows its words as masks, none soft in the picture.
            for (position in 0 until items.itemCount) {
                var masks = 0
                instrumentation.runOnMainSync {
                    val page = items.getItemView(position).apply(context, FrameLayout(context))
                    masks = INK_VIEWS.count { page.findViewById<View>(it)?.visibility == View.VISIBLE }
                }
                assertTrue("$design page $position shows no word masks", masks > 0)
            }
        }
    }

    /**
     * Every Up Next design with a full queue goes to the system service, which refuses an update whose
     * pictures pass its cap (it threw and ended the app's process for Rim light and Halo glass on this
     * emulator's dense screen, 2026-10-17). Run at the emulator's density 560 to catch a dense screen.
     */
    @Test fun twentyAlarmsOfEveryDesignStayWithinTheSystemCap() = withWidget { id, manager ->
        val cards = cards()
        val refused = UpNextDesign.entries.filter { design ->
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = design))
            val root = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
            root.setRemoteAdapter(R.id.widget_flipper, buildRingwiseWidgetCollectionItems(context, id, cards))
            runCatching { manager.updateAppWidget(id, root) }.exceptionOrNull()
                ?.also { Log.e(TAG, "$design refused", it) } != null
        }
        assertTrue("Refused over the cap: $refused", refused.isEmpty())
    }

    private companion object {
        const val TAG = "ColourDesignLimits"

        /**
         * Well under the ~333 KB updates Android refused on the Pixel (2026-10-16). Measured on the
         * test emulator on 2026-10-17: 207–234 KB with every word in the picture (0.2.62), 213–251 KB
         * with the words as masks (Colour tiles the largest).
         */
        // Well under what Android delivers: a real update after a tick carries ~6 KB more than this measures, and a second
        // update can still be in flight to the home screen (Fogged glass froze at 263.9 KB on the Pixel, 2026-11-01).
        const val MAX_UPDATE_BYTES = 235_000

        // Two or three of these go in a second after a tap; well inside the home screen's shared ~512 KB inbox.
        const val MAX_WINDOWED_BYTES = 100_000

        val INK_VIEWS = intArrayOf(R.id.widget_colour_ink_1, R.id.widget_colour_ink_2, R.id.widget_colour_ink_3,
            R.id.widget_colour_ink_4, R.id.widget_colour_ink_5, R.id.widget_colour_ink_6)
    }
}
