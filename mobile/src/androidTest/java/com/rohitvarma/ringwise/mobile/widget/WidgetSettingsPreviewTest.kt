package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.roundToInt

/** The settings screen's preview: every design draws from unsaved settings, and the saved ones stay. */
@RunWith(AndroidJUnit4::class)
class WidgetSettingsPreviewTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun everyDesignPreviewsFromUnsavedSettingsWithoutTouchingTheSavedOnes() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8047)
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
            val saved = WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.FILL_COLUMN, opacity = 0.41f)
            WidgetPreferences(context).save(id, saved)
            val density = context.resources.displayMetrics.density
            for (design in UpNextDesign.entries) {
                val unsaved = saved.copy(upNextDesign = design, opacity = 0.9f)
                val parts = WidgetPreviewRenderer.parts(context, id, unsaved, AppThemeConfiguration.DEFAULT, null, 34L)
                assertTrue("$design: no page", parts.page != null)
                var width = 0
                var height = 0
                var coloured = 0
                instrumentation.runOnMainSync {
                    val picture = WidgetPreviewRenderer.draw(context, parts)
                    width = picture.width
                    height = picture.height
                    // Something is drawn: not just one flat colour.
                    val first = picture.getPixel(width / 2, height / 2)
                    for (y in 0 until height step 7) for (x in 0 until width step 7) if (picture.getPixel(x, y) != first) coloured++
                }
                assertEquals("$design width", (218 * density).roundToInt(), width)
                assertTrue("$design: blank preview", coloured > 50)
            }
            assertEquals(saved, WidgetPreferences(context).load(id))
        } finally {
            WidgetPreferences(context).delete(id)
            host.deleteHost()
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }
}
