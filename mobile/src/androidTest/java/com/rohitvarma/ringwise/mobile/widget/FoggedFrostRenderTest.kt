package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Fogged glass at several Frost and See-through settings, in blue, yellow and red, drawn as whole cards over a
 * busy wallpaper and smoked card glass, saved to the app's cache (frost/) for a look. Also saves the default
 * look's shapes and words (default_*.png / .txt) to compare with an earlier build's.
 */
@RunWith(AndroidJUnit4::class)
class FoggedFrostRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val out = File(context.cacheDir, "frost").apply { mkdirs() }

    @Test fun renderFrostLevels() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8046)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        try {
            manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java))
            manager.updateAppWidgetOptions(id, Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 218); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 201); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 201)
            })
            val at = System.currentTimeMillis() + 52 * 60_000L
            val cards = listOf(WidgetAlarmCard("frost-1", 1L, "frost-1-$at", at, at, "Take vitamin D tablet", nextScheduledAt = at + 86_400_000L))
            val colours = listOf("blue" to 0xFF4F8DFFL, "yellow" to 0xFFFFC83DL, "red" to 0xFFFF4F4FL)
            val settings = listOf("f80_s0" to (0.8f to 0f), "f50_s0" to (0.5f to 0f), "f25_s0" to (0.25f to 0f),
                "f0_s0" to (0f to 0f), "f80_s50" to (0.8f to 0.5f), "f40_s50" to (0.4f to 0.5f), "f25_s100" to (0.25f to 1f),
                "f100_s0" to (1f to 0f))
            val density = context.resources.displayMetrics.density
            val wPx = (218 * density).toInt()
            val hPx = (201 * density).toInt()
            for ((name, argb) in colours) for ((label, fs) in settings) {
                val style = WidgetArtStyle(source = ArtColorSource.CUSTOM, color = argb, strength = fs.first, seeThrough = fs.second)
                WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.FOGGED_GLASS,
                    artStyles = mapOf(UpNextDesign.FOGGED_GLASS to style)))
                val pages = buildRingwiseWidgetCollectionPages(context, id, cards)
                val bitmap = Bitmap.createBitmap(wPx, hPx, Bitmap.Config.ARGB_8888)
                instrumentation.runOnMainSync {
                    val canvas = Canvas(bitmap)
                    // A busy wallpaper, then the card's smoked glass (Rohit's widget: 64% Smoked obsidian).
                    canvas.drawRect(0f, 0f, wPx.toFloat(), hPx.toFloat(), Paint().apply {
                        shader = LinearGradient(0f, 0f, wPx.toFloat(), hPx.toFloat(),
                            intArrayOf(0xFFE0457B.toInt(), 0xFF3A2C8F.toInt(), 0xFF12B5C9.toInt(), 0xFFF2E86D.toInt()), null, Shader.TileMode.CLAMP)
                    })
                    val stripe = Paint().apply { color = 0x55FFFFFF }
                    var x = -hPx.toFloat()
                    while (x < wPx) { canvas.drawLine(x, hPx.toFloat(), x + hPx, 0f, stripe.apply { strokeWidth = 6f * density }); x += 22f * density }
                    canvas.drawRoundRect(RectF(0f, 0f, wPx.toFloat(), hPx.toFloat()), 24f * density, 24f * density,
                        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xA30B0D14.toInt() })
                    val view = pages.views[0].apply(context, FrameLayout(context))
                    view.measure(View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY))
                    view.layout(0, 0, wPx, hPx)
                    view.draw(canvas)
                }
                File(out, "${name}_$label.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            Log.i("FrostRender", "saved to $out")
        } finally {
            WidgetPreferences(context).delete(id); host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    /** The default look's shapes and words, to compare between builds: it must not change. */
    @Test fun saveDefaultLook() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }
        val measure = { _: WidgetColourDesigns.Face, size: Float, text: String, _: Float ->
            Paint().apply { textSize = size }.measureText(text)
        }
        for ((name, accent) in listOf("blue" to 0xFF4F8DFF.toInt(), "red" to 0xFFFF4F4F.toInt())) {
            val page = WidgetColourDesigns.Page(218f, 201f, "Take vitamin D tablet", "9:50", "PM", 52L, true, accent, emptyList(),
                0.8f, "+30m", 0f, 24f, 0.6f, measure = measure, repeat = "↻1d")
            val drawn = WidgetColourDesigns.draw(UpNextDesign.FOGGED_GLASS, page, 2.5f)
            File(out, "default_$name.png").outputStream().use { drawn.shapes.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(out, "default_$name.txt").writeText(drawn.texts.joinToString("\n") {
                "${it.view} ${it.text} ${it.sizeDp} ${Integer.toHexString(it.color)} ${it.x} ${it.baseline}"
            } + "\n" + drawn.motion.joinToString("\n") { "${it.view} ${it.tint?.let(Integer::toHexString)} ${it.alpha}" })
        }
    }
}
