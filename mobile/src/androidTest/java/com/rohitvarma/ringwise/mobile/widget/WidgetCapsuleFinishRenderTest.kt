package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

/**
 * Capsule and its three finishes as the home screen draws them, with a full queue of 20 alarms: the
 * first page in each closeness state (far, later, soon, due) plus skipped and ringing, and a later
 * page, saved as pictures in the app's files (capsule-render/) to compare with the drafts. Every
 * design's full queue also goes to the system service, which refuses pictures over its cap.
 *
 * Uses the widget settings saved under [SOURCE_WIDGET] when there are any (copy Rohit's in to see
 * his), else the defaults. Times are drawn from now, so set the emulator's clock to 13:04 for the
 * drafts' times.
 */
@RunWith(AndroidJUnit4::class)
class WidgetCapsuleFinishRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /** The next two alarms carry the drafts' small-capsule colours: mint, peach and sky. */
    private class Later(val label: String, val minutes: Long, val icon: WidgetAlarmIcon)

    private class State(val key: String, val label: String, val minutes: Long, val status: WidgetCardStatus,
        val later: List<Later>)

    private val mint = WidgetAlarmIcon.MEDICINE
    private val peach = WidgetAlarmIcon.CREAM
    private val sky = WidgetAlarmIcon.CALL

    private val states = listOf(
        State("far", "Call home", 551, WidgetCardStatus.ACTIVE, listOf(Later("Evening walk", 581, mint), Later("Read", 626, sky))),
        State("later", "Pay the bills", 161, WidgetCardStatus.ACTIVE, listOf(Later("Call mum", 206, peach), Later("Gym", 296, mint))),
        State("soon", "Team stand-up", 16, WidgetCardStatus.ACTIVE, listOf(Later("Lunch", 36, mint), Later("Plants", 69, peach))),
        State("due", "Water the plants", 4, WidgetCardStatus.ACTIVE, listOf(Later("Stand-up", 16, sky), Later("Lunch", 36, mint))),
        State("skipped", "Team stand-up", 16, WidgetCardStatus.SKIPPED, listOf(Later("Lunch", 36, mint), Later("Gym", 69, peach))),
        State("ringing", "Team stand-up", 0, WidgetCardStatus.RINGING, listOf(Later("Lunch", 36, mint), Later("Gym", 69, peach))),
    )

    private fun cards(state: State, now: Long): List<WidgetAlarmCard> {
        val icons = WidgetAlarmIcons(context)
        val first = listOf(state.label to state.minutes) + state.later.map { it.label to it.minutes }
        val rest = List(WidgetCardSessions.CARD_LIMIT - first.size) { "Reminder ${it + 1}" to 700L + it * 45L }
        return (first + rest).mapIndexed { index, (label, minutes) ->
            icons.save("capsule-render-$index", state.later.getOrNull(index - 1)?.icon)
            // Half a minute past, so the countdown reads the chosen minutes for the next half minute.
            val at = now + minutes * 60_000L + 30_000L
            WidgetAlarmCard("capsule-render-$index", 1L, "capsule-render-$index-$at", at, at, label,
                status = if (index == 0) state.status else WidgetCardStatus.ACTIVE,
                nextScheduledAt = if (index % 2 == 0) at + 86_400_000L else null)
        }
    }

    @Test fun capsuleFinishesAtEveryStateWithAFullQueue() {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") { "Run this on the test emulator." }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8048)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        val out = File(context.getExternalFilesDir(null), "capsule-render").apply { deleteRecursively(); mkdirs() }
        val preferences = WidgetPreferences(context)
        val base = if (preferences.hasSaved(SOURCE_WIDGET)) preferences.load(SOURCE_WIDGET) else WidgetConfiguration.DEFAULT
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java)))
            manager.updateAppWidgetOptions(id, Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 201)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 201)
            })
            val now = System.currentTimeMillis()
            val refused = mutableListOf<String>()
            for (design in DESIGNS) {
                val config = base.copy(upNextDesign = design)
                preferences.save(id, config)
                for (state in states) {
                    val cards = cards(state, now)
                    val started = System.nanoTime()
                    val items = buildRingwiseWidgetCollectionItems(context, id, cards, configOverride = config)
                    val millis = (System.nanoTime() - started) / 1_000_000
                    Log.i(TAG, "$design ${state.key}: ${items.itemCount} pages drawn in $millis ms")
                    for (page in if (state.key == "soon") listOf(0, 1, 3) else listOf(0)) {
                        save(File(out, "${design.name.lowercase()}-${state.key}-p$page.png"), draw(id, config, cards, items, page))
                    }
                    if (state.key == "soon") {
                        val root = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
                        root.setRemoteAdapter(R.id.widget_flipper, items)
                        runCatching { manager.updateAppWidget(id, root) }.exceptionOrNull()?.let {
                            Log.e(TAG, "$design refused", it)
                            refused += design.name
                        }
                        Log.i(TAG, "$design system picture memory: ${systemPictureBytes(id)} bytes")
                    }
                }
            }
            // Two other widget sizes, in case the widget is resized.
            for ((width, height) in listOf(176 to 164, 260 to 240)) {
                manager.updateAppWidgetOptions(id, Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, width)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, width)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, height)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, height)
                })
                for (design in DESIGNS) {
                    val config = base.copy(upNextDesign = design)
                    preferences.save(id, config)
                    val cards = cards(states.first { it.key == "soon" }, now)
                    val items = buildRingwiseWidgetCollectionItems(context, id, cards, configOverride = config)
                    save(File(out, "${design.name.lowercase()}-soon-${width}x$height.png"), draw(id, config, cards, items, 0))
                    val root = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
                    root.setRemoteAdapter(R.id.widget_flipper, items)
                    runCatching { manager.updateAppWidget(id, root) }.exceptionOrNull()?.let { refused += "${design.name} ${width}x$height" }
                }
            }
            assertTrue("Refused over the cap: $refused", refused.isEmpty())
        } finally {
            preferences.delete(id)
            host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    /** The page at [position] over the widget's glass, at the widget's own size, as the preview draws it. */
    private fun draw(id: Int, config: WidgetConfiguration, cards: List<WidgetAlarmCard>,
        items: RemoteViews.RemoteCollectionItems, position: Int): Bitmap {
        val layout = WidgetCollectionLayout.read(context, id, config)
        val accent = RingwiseWidgetUpdater.calmRimAccent(context, config, cards.first().alarmId, cards.first().label)
        val glass = renderWidgetGlass(context, config, AppThemeConfiguration.DEFAULT, null, layout.widthDp,
            layout.surfaceHeightDp, layout, accent, null, cards.size)
        val density = context.resources.displayMetrics.density
        val width = (layout.widthDp * density).roundToInt()
        val height = (layout.surfaceHeightDp * density).roundToInt()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        instrumentation.runOnMainSync {
            val canvas = Canvas(bitmap)
            canvas.drawBitmap(glass, null, Rect(0, 0, width, height), null)
            val parent = FrameLayout(context)
            val view = items.getItemView(position).apply(context, parent)
            parent.addView(view, FrameLayout.LayoutParams(width, height))
            parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            parent.layout(0, 0, width, height)
            parent.draw(canvas)
        }
        return bitmap
    }

    /** What the system service holds of this widget's pictures, from its dump. */
    private fun systemPictureBytes(id: Int): Long? {
        val dump = instrumentation.uiAutomation.executeShellCommand("dumpsys appwidget").let { pfd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
        }
        val block = dump.substringAfter("id=$id\n", "").substringBefore("\n  [")
        return Regex("views_bitmap_memory=(\\d+)").find(block)?.groupValues?.get(1)?.toLong()
    }

    private fun save(file: File, bitmap: Bitmap) = file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private companion object {
        const val TAG = "CapsuleFinishRender"
        const val SOURCE_WIDGET = 35
        val DESIGNS = listOf(UpNextDesign.CAPSULE, UpNextDesign.CAPSULE_NOIR, UpNextDesign.CAPSULE_CHAMPAGNE,
            UpNextDesign.CAPSULE_FROST)
    }
}
