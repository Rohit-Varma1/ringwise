package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A widget saved on a removed design (Noir and Satin, 2026-11-01) opens as Fill column and keeps its other settings. */
@RunWith(AndroidJUnit4::class)
class WidgetRemovedDesignTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun aWidgetSavedOnNoirOrSatinOpensAsFillColumn() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") {
            "Run this on the test emulator, not a personal phone."
        }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8044)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        val prefs = WidgetPreferences(context)
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java)))
            prefs.save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.STORM, opacity = 0.41f))
            for (removed in listOf("NOIR", "SATIN")) {
                // The names WidgetPreferences stores under (its constants are private).
                context.getSharedPreferences("ringwise_widget_preferences", Context.MODE_PRIVATE).edit()
                    .putString("widget_${id}_upnext_design", removed).commit()
                val loaded = prefs.load(id)
                assertEquals(removed, UpNextDesign.FILL_COLUMN, loaded.upNextDesign)
                assertEquals(removed, 0.41f, loaded.opacity, 0.001f)
            }
            // Liquid metal, tried on Rohit's phone for a night and removed: back to Hourglass, where his widget was.
            context.getSharedPreferences("ringwise_widget_preferences", Context.MODE_PRIVATE).edit()
                .putString("widget_${id}_upnext_design", "LIQUID_METAL").commit()
            java.io.File(context.cacheDir, "liquid_loops").apply { mkdirs(); java.io.File(this, "x.loop").writeText("x") }
            val back = prefs.load(id)
            assertEquals(UpNextDesign.HOURGLASS, back.upNextDesign)
            assertEquals(0.41f, back.opacity, 0.001f)
            assertTrue(!java.io.File(context.cacheDir, "liquid_loops").exists())
        } finally {
            prefs.delete(id)
            host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }
}
