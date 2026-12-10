package com.rohitvarma.ringwise.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetHostView
import android.content.Intent
import android.os.ResultReceiver
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.mobile.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

/** Real RemoteViews inflation on an isolated emulator, including every action-state layout. */
@RunWith(AndroidJUnit4::class)
class WidgetAtmosphereRenderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val designs = UpNextDesign.entries.filter(WidgetAtmosphere::supports)

    private fun withWidget(block: (Int, AppWidgetManager) -> Unit) {
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") {
            "Run this rendering matrix on the test emulator, not a personal phone."
        }
        instrumentation.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        val host = AppWidgetHost(context, 8042)
        val manager = AppWidgetManager.getInstance(context)
        val id = host.allocateAppWidgetId()
        try {
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, ComponentName(context, RingwiseUpNextWidgetProvider::class.java)))
            manager.updateAppWidgetOptions(id, Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 218)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 202)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 202)
            })
            block(id, manager)
        } finally {
            WidgetAdjustPickerState.close(id)
            WidgetPreferences(context).delete(id)
            host.deleteAppWidgetId(id)
            instrumentation.uiAutomation.dropShellPermissionIdentity()
        }
    }

    private fun card(minutes: Int = 42, status: WidgetCardStatus = WidgetCardStatus.ACTIVE): WidgetAlarmCard {
        val at = System.currentTimeMillis() + minutes * 60_000L
        return WidgetAlarmCard("atmosphere-render-fixture", 1L, "fixture-$at", at, at,
            "Wake up", status, nextScheduledAt = at + 86_400_000L)
    }

    private fun views(ctx: Context, id: Int, cards: List<WidgetAlarmCard>): RemoteViews {
        val factory = RingwiseWidgetStackFactory(ctx, id, cards)
        factory.onDataSetChanged()
        return try { requireNotNull(factory.getViewAt(0)) } finally { factory.onDestroy() }
    }

    private fun checkAndCapture(ctx: Context, remote: RemoteViews, name: String, picker: Boolean, signal: Boolean = false) {
        var failure: Throwable? = null
        instrumentation.runOnMainSync {
            try {
                val density = ctx.resources.displayMetrics.density
                val width = (218 * density).roundToInt()
                val height = (202 * density).roundToInt()
                val parent = FrameLayout(ctx)
                val root = remote.apply(ctx, parent)
                parent.addView(root, FrameLayout.LayoutParams(width, height))
                parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                parent.layout(0, 0, width, height)
                fun visible(view: View): Boolean {
                    var current: View? = view
                    while (current != null) {
                        if (current.visibility != View.VISIBLE) return false
                        current = current.parent as? View
                    }
                    return true
                }
                fun visibleInside(id: Int) {
                    val target = root.findViewById<View>(id)
                    assertNotNull("$name missing $id", target)
                    assertTrue("$name hidden $id", visible(target))
                    val rect = Rect(0, 0, target.width, target.height)
                    parent.offsetDescendantRectToMyCoords(target, rect)
                    assertTrue("$name $id out of bounds: $rect in ${width}x$height",
                        rect.left >= 0 && rect.top >= 0 && rect.right <= width && rect.bottom <= height &&
                            rect.width() > 0 && rect.height() > 0)
                }
                visibleInside(R.id.widget_alarm_time)
                if (picker) {
                    visibleInside(R.id.widget_adjust_picker)
                } else {
                    visibleInside(R.id.widget_btn_skip)
                    if (name.contains("ACTIVE")) {
                        visibleInside(R.id.widget_btn_add_30)
                        visibleInside(R.id.widget_btn_adjust)
                    }
                    val countdown = root.findViewById<View>(R.id.widget_countdown_live)
                    visibleInside(if (visible(countdown)) R.id.widget_countdown_live else R.id.widget_countdown_pill)
                    if (signal) {
                        val box = root.findViewById<View>(R.id.widget_art_countdown_box)
                        assertTrue("Signal tile must span the content width", box.width > width * 0.8)
                    }
                }
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(0xFF101820.toInt())
                parent.draw(canvas)
                if (signal && name.endsWith("ACTIVE_380")) {
                    val box = root.findViewById<View>(R.id.widget_art_countdown_box)
                    val rect = Rect(0, 0, box.width, box.height)
                    parent.offsetDescendantRectToMyCoords(box, rect)
                    val sample = bitmap.getPixel(rect.centerX(), rect.top + (3 * density).roundToInt())
                    assertTrue("Signal's far-mint tile must not inherit category-pill opacity",
                        android.graphics.Color.green(sample) > 160)
                }
                val folder = File(ctx.getExternalFilesDir(null), "atmosphere-checks").apply { mkdirs() }
                File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            } catch (t: Throwable) { failure = t }
        }
        failure?.let { throw it }
    }

    @Test fun everyDesignFitsThePixelAndItsInteractionStates() = withWidget { id, _ ->
        for (design in designs) {
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = design,
                undoSeconds = 5, undoStyle = WidgetUndoStyle.SECONDS, timeAwareScope = WidgetTimeAwareScope.FULL))
            for (minutes in listOf(380, 130, 42, 8, 1)) {
                val first = card(minutes)
                checkAndCapture(context, views(context, id, listOf(first, card(minutes + 35))),
                    "${design}_ACTIVE_$minutes", false, design == UpNextDesign.SIGNAL_TILES)
            }
            for (status in listOf(WidgetCardStatus.SKIPPED, WidgetCardStatus.RINGING, WidgetCardStatus.DONE)) {
                checkAndCapture(context, views(context, id, listOf(card(status = status), card(100))),
                    "${design}_$status", false, design == UpNextDesign.SIGNAL_TILES)
            }
            for (mode in WidgetAdjustMode.entries) {
                val first = card()
                WidgetAdjustPickerState.open(id, first.alarmId, scheduledAtEpochMilli = first.scheduledAt)
                WidgetAdjustPickerState.switchMode(id, first.alarmId, first.scheduledAt, mode)
                checkAndCapture(context, views(context, id, listOf(first, card(100))), "${design}_$mode", true)
                WidgetAdjustPickerState.close(id)
            }
        }
    }

    @Test fun largeTextAndTwentyPagesStayWithinHostLimits() = withWidget { id, manager ->
        val large = context.createConfigurationContext(Configuration(context.resources.configuration).apply { fontScale = 1.3f })
        for (design in designs) {
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = design))
            val first = card()
            checkAndCapture(large, views(large, id, listOf(first)), "${design}_ACTIVE_large", false,
                design == UpNextDesign.SIGNAL_TILES)
            WidgetAdjustPickerState.open(id, first.alarmId, scheduledAtEpochMilli = first.scheduledAt)
            checkAndCapture(large, views(large, id, listOf(first)), "${design}_picker_large", true)
            WidgetAdjustPickerState.close(id)
            val root = RemoteViews(context.packageName, R.layout.widget_compact_alarm)
            root.setRemoteAdapter(R.id.widget_flipper, buildRingwiseWidgetCollectionItems(context, id,
                List(20) { index -> card(42 + index * 35).copy(alarmId = "fixture-$index") }))
            // The actual system service enforces the aggregate bitmap allocation cap here.
            manager.updateAppWidget(id, root)
        }
    }

    @Test fun farAwayMaterialKeepsItsLight() {
        // Compare the same hue at opposite ends of the progress window. Distance must not
        // suppress the material's light again; hue still comes from the user's urgency palette.
        for (design in listOf(UpNextDesign.ECLIPSE, UpNextDesign.SILK_CURRENT)) {
            fun energy(progress: Float): Long {
                val image = WidgetAtmosphere.render(context.resources, design, 218f, 202f, 1f,
                    24f, 0xFF76E6D2.toInt(), progress, 0.8f, 58f, 50f, 20f)
                var total = 0L
                for (y in 32 until 160) for (x in 10 until 208) {
                    total += android.graphics.Color.green(image.getPixel(x, y))
                }
                image.recycle()
                return total
            }
            assertTrue("$design must retain luminous material beyond four hours", energy(0f) > energy(1f) * 0.8)
        }
    }
    @Test fun nativeTapTargetsKeepTheirExactOccurrenceAndActions() = withWidget { id, manager ->
        // Collection rows are root namespaces; View.findViewById deliberately stops at them.
        fun descendant(root: View, id: Int): View? {
            if (root.id == id) return root
            if (root is android.view.ViewGroup) {
                for (index in 0 until root.childCount) descendant(root.getChildAt(index), id)?.let { return it }
            }
            return null
        }
        fun click(cards: List<WidgetAlarmCard>, viewId: Int): Bundle {
            val captured = ArrayBlockingQueue<Bundle>(1)
            val reply = object : ResultReceiver(null) {
                override fun onReceiveResult(code: Int, data: Bundle) { captured.offer(data) }
            }
            val template = PendingIntent.getBroadcast(context, id,
                Intent().setComponent(ComponentName(instrumentation.context, WidgetClickCaptureReceiver::class.java))
                    .putExtra("test_reply", reply).putExtra(WidgetActionReceiver.EXTRA_APPWIDGET_ID, id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            val remote = RemoteViews(context.packageName, R.layout.widget_compact_alarm).apply {
                setViewVisibility(R.id.widget_list_view, View.GONE)
                setViewVisibility(R.id.widget_flipper, View.VISIBLE)
                setRemoteAdapter(R.id.widget_flipper, buildRingwiseWidgetCollectionItems(context, id, cards))
                setPendingIntentTemplate(R.id.widget_flipper, template)
            }
            var hostView: AppWidgetHostView? = null
            var clicked = false
            instrumentation.runOnMainSync {
                hostView = AppWidgetHostView(context).apply {
                    setAppWidget(id, manager.getAppWidgetInfo(id))
                    setPadding(0, 0, 0, 0)
                    updateAppWidget(remote)
                    val density = context.resources.displayMetrics.density
                    measure(View.MeasureSpec.makeMeasureSpec((218 * density).roundToInt(), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec((202 * density).roundToInt(), View.MeasureSpec.EXACTLY))
                    layout(0, 0, measuredWidth, measuredHeight)
                }
            }
            instrumentation.waitForIdleSync()
            for (attempt in 0 until 40) {
                var ready = false
                instrumentation.runOnMainSync { ready = descendant(hostView!!, viewId) != null }
                if (ready) break
                Thread.sleep(50)
            }
            var targetDescription = ""
            instrumentation.runOnMainSync {
                hostView!!.measure(View.MeasureSpec.makeMeasureSpec(hostView!!.measuredWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(hostView!!.measuredHeight, View.MeasureSpec.EXACTLY))
                hostView!!.layout(0, 0, hostView!!.measuredWidth, hostView!!.measuredHeight)
                val target = descendant(hostView!!, viewId)
                fun tree(v: View): String = v.javaClass.simpleName + ":" + v.id +
                    (if (v is TextView) ":" + v.text else "") +
                    (if (v is android.view.ViewGroup) (0 until v.childCount).joinToString { tree(v.getChildAt(it)) } else "")
                targetDescription = if (target == null) tree(hostView!!) else target.toString()
                clicked = target?.performClick() == true
            }
            assertTrue("Native target $viewId must remain clickable: $targetDescription", clicked)
            val result = captured.poll(4, TimeUnit.SECONDS)
            template.cancel()
            return requireNotNull(result) { "No fill-in broadcast from $viewId" }
        }
        for (design in designs) {
            WidgetPreferences(context).save(id, WidgetConfiguration.DEFAULT.copy(upNextDesign = design))
            val first = card()
            val second = card(100)
            for ((viewId, action) in listOf(
                R.id.widget_btn_skip to WidgetActionReceiver.ACTION_SKIP_OCCURRENCE,
                R.id.widget_btn_add_30 to WidgetActionReceiver.ACTION_ADJUST_ALARM,
                R.id.widget_btn_adjust to WidgetActionReceiver.ACTION_OPEN_ADJUST_PICKER,
                // The name opens the alarm; the time flips with the card (WidgetTimeTap.NEXT_ALARM, the default).
                R.id.widget_alarm_label to WidgetActionReceiver.ACTION_OPEN_APP,
            )) {
                val intent = click(listOf(first, second), viewId)
                assertEquals(design.name, action, intent.getString("captured_action"))
                assertEquals(first.alarmId, intent.getString(WidgetActionReceiver.EXTRA_ALARM_ID))
                assertEquals(first.scheduledAt, intent.getLong(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI))
                assertEquals(first.actionRevision, intent.getLong(WidgetActionReceiver.EXTRA_ALARM_REVISION))
            }
            val flip = click(listOf(first, second), R.id.widget_card_tap_target)
            assertEquals(WidgetActionReceiver.ACTION_FLIP_NEXT, flip.getString("captured_action"))
            assertEquals(1, flip.getInt(WidgetActionReceiver.EXTRA_TARGET_POSITION))
            val undo = click(listOf(first.copy(status = WidgetCardStatus.SKIPPED), second), R.id.widget_btn_skip)
            assertEquals(WidgetActionReceiver.ACTION_UNDO_OCCURRENCE, undo.getString("captured_action"))
            assertEquals(first.alarmId, undo.getString(WidgetActionReceiver.EXTRA_ALARM_ID))
            assertEquals(first.scheduledAt, undo.getLong(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI))
            val moved = first.copy(effectiveAt = first.effectiveAt + 15 * 60_000L)
            WidgetMoveUndo.mark(id, first.alarmId, first.scheduledAt, first.effectiveAt, moved.effectiveAt)
            try {
                val moveUndo = click(listOf(moved, second), R.id.widget_btn_skip)
                assertEquals(WidgetActionReceiver.ACTION_UNDO_MOVE, moveUndo.getString("captured_action"))
                assertEquals(first.scheduledAt, moveUndo.getLong(WidgetActionReceiver.EXTRA_SCHEDULED_AT_EPOCH_MILLI))
            } finally { WidgetMoveUndo.clear(id) }
            WidgetAdjustPickerState.open(id, first.alarmId, scheduledAtEpochMilli = first.scheduledAt)
            try {
                val tab = click(listOf(first, second), R.id.widget_adjust_tab_earlier)
                assertEquals(WidgetActionReceiver.ACTION_SET_ADJUST_MODE, tab.getString("captured_action"))
                assertEquals(WidgetAdjustMode.EARLIER.name, tab.getString(WidgetActionReceiver.EXTRA_ADJUST_MODE))
                val later = click(listOf(first, second), R.id.widget_adjust_opt_15)
                assertEquals(WidgetActionReceiver.ACTION_ADJUST_ALARM, later.getString("captured_action"))
                assertEquals(15, later.getInt(WidgetActionReceiver.EXTRA_DELTA_MINUTES))
                WidgetAdjustPickerState.switchMode(id, first.alarmId, first.scheduledAt, WidgetAdjustMode.EARLIER)
                val earlier = click(listOf(first, second), R.id.widget_adjust_opt_15)
                assertEquals(-5, earlier.getInt(WidgetActionReceiver.EXTRA_DELTA_MINUTES))
                val close = click(listOf(first, second), R.id.widget_adjust_earlier_close)
                assertEquals(WidgetActionReceiver.ACTION_CLOSE_ADJUST_PICKER, close.getString("captured_action"))
                WidgetAdjustPickerState.switchMode(id, first.alarmId, first.scheduledAt, WidgetAdjustMode.DELETE_CONFIRM)
                val delete = click(listOf(first, second), R.id.widget_adjust_delete_confirm_button)
                assertEquals(WidgetActionReceiver.ACTION_DELETE_ALARM, delete.getString("captured_action"))
                assertEquals(first.alarmId, delete.getString(WidgetActionReceiver.EXTRA_ALARM_ID))
                val cancel = click(listOf(first, second), R.id.widget_adjust_delete_cancel)
                assertEquals(WidgetActionReceiver.ACTION_CLOSE_ADJUST_PICKER, cancel.getString("captured_action"))
            } finally { WidgetAdjustPickerState.close(id) }
        }
    }

}
