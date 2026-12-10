package com.rohitvarma.ringwise.mobile.widget

import android.app.UiAutomation
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

/**
 * A redraw while a landscape app is open still draws for the phone's upright home screen. Rohit's Pixel
 * (2026-11-07 17:01): Chrome web app landscape, minute redraw, Storm read the landscape size (467×108), fell back
 * to the plain card, and the upright home screen showed it stretched.
 */
@RunWith(AndroidJUnit4::class)
class WidgetSidewaysRedrawTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private fun landscape() = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun waitFor(what: String, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + 10_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < until) { "Timed out waiting for $what" }
            SystemClock.sleep(100)
        }
    }

    @Test fun stormDrawsForTheUprightHomeScreenWhileALandscapeAppIsOpen() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") {
            "Run this on the test emulator, not a personal phone."
        }
        assertTrue("phone-sized screen", context.resources.configuration.smallestScreenWidthDp < 600)
        val automation = instrumentation.uiAutomation
        // Put back after: setRotation leaves its own values in these.
        val autoRotate = Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1)
        val userRotation = Settings.System.getInt(context.contentResolver, Settings.System.USER_ROTATION, 0)
        automation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8045)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java)))
            // Rohit's Up Next widget on his Pixel's home screen.
            manager.updateAppWidgetOptions(id, Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 467)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 108)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 201)
            })
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.STORM,
                navigationMode = WidgetNavigationMode.TAP_FLIP, tintMode = WidgetTintMode.SMOKED_OBSIDIAN))
            val start = System.currentTimeMillis()
            val cards = List(4) { index ->
                val at = start + (38 + index * 45) * 60_000L
                WidgetAlarmCard("sideways-$index", 1L, "sideways-$index-$at", at, at, "Replace oppo screen guard",
                    nextScheduledAt = at + 86_400_000L)
            }

            val upright = buildRingwiseWidgetCollectionPages(context, id, cards)
            val uprightLayout = upright.views[0].layoutId
            assertNotEquals("upright Storm page is the plain card", R.layout.widget_upnext_card, uprightLayout)

            // A landscape app in front, as the Chrome web app was.
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            SystemClock.sleep(1500)
            automation.setRotation(UiAutomation.ROTATION_FREEZE_90)
            waitFor("Ringwise to see landscape", ::landscape)

            val layout = WidgetCollectionLayout.read(context, id, WidgetPreferences(context).load(id))
            assertEquals(218f, layout.widthDp)
            assertTrue("viewport ${layout.viewportHeightDp}", layout.viewportHeightDp > 164f)
            val sideways = buildRingwiseWidgetCollectionPages(context, id, cards)
            assertEquals("Storm page drawn while sideways", uprightLayout, sideways.views[0].layoutId)
            // A minute redraw while sideways keeps the upright drawing too (same size, so only its window is drawn).
            val minute = buildRingwiseWidgetCollectionPages(context, id, cards, reuse = sideways, around = 0)
            assertEquals(uprightLayout, minute.views[0].layoutId)

            // The page as the upright home screen would show it, saved for a look.
            val density = context.resources.displayMetrics.density
            val bitmap = Bitmap.createBitmap((218 * density).roundToInt(), (201 * density).roundToInt(),
                Bitmap.Config.ARGB_8888)
            instrumentation.runOnMainSync {
                val frame = FrameLayout(context)
                frame.addView(sideways.views[0].apply(context, frame))
                frame.measure(View.MeasureSpec.makeMeasureSpec(bitmap.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(bitmap.height, View.MeasureSpec.EXACTLY))
                frame.layout(0, 0, bitmap.width, bitmap.height)
                frame.draw(Canvas(bitmap))
            }
            File(context.filesDir, "sideways_storm_page.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } finally {
            automation.setRotation(UiAutomation.ROTATION_FREEZE_0)
            automation.setRotation(UiAutomation.ROTATION_UNFREEZE)
            WidgetPreferences(context).delete(id)
            host.deleteAppWidgetId(id)
            automation.dropShellPermissionIdentity()
            listOf("settings put system user_rotation $userRotation",
                "settings put system accelerometer_rotation $autoRotate",
                "input keyevent KEYCODE_HOME").forEach { command ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                    .use { it.readBytes() }
            }
        }
    }
}
