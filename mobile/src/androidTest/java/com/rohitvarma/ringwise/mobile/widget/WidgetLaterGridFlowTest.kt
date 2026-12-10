package com.rohitvarma.ringwise.mobile.widget

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentPreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Helpers for trying the Later grid on a real home-screen widget on the test emulator, and the
 * one-time addition of +8h, +12h and +24h to a saved list. Run one method at a time with
 * `-e class ...#method`; the taps themselves are made on the launcher with adb.
 */
@RunWith(AndroidJUnit4::class)
class WidgetLaterGridFlowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun emulatorOnly() = check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish") {
        "Run this on the test emulator."
    }

    /** A saved seven-choice list gains the long choices once; removing one later sticks. */
    @Test fun longChoicesAreAddedOnceAndRemovalSticks() {
        emulatorOnly()
        val prefs = context.getSharedPreferences("widget_adjustment_preferences", android.content.Context.MODE_PRIVATE)
        val before = prefs.all.toMap()
        try {
            prefs.edit().clear().putString("later", "15,45,60,90,120,180,360").commit()
            val first = WidgetAdjustmentPreferences(context).load()
            assertEquals(listOf(15, 45, 60, 90, 120, 180, 360, 480, 720, 1440), first.laterMinutes)
            // Rohit removes +24h in Settings; the next load must not add it back.
            WidgetAdjustmentPreferences(context).save(com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentConfiguration
                .create(first.earlierMinutes, first.laterMinutes - 1440, first.quickLaterMinutes))
            assertEquals(listOf(15, 45, 60, 90, 120, 180, 360, 480, 720),
                WidgetAdjustmentPreferences(context).load().laterMinutes)
            // A fresh install with no saved list keeps the defaults.
            prefs.edit().clear().commit()
            assertEquals(com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentConfiguration.DEFAULT.laterMinutes,
                WidgetAdjustmentPreferences(context).load().laterMinutes)
        } finally {
            prefs.edit().clear().apply {
                before.forEach { (key, value) ->
                    when (value) {
                        is String -> putString(key, value)
                        is Int -> putInt(key, value)
                        is Boolean -> putBoolean(key, value)
                    }
                }
            }.commit()
        }
    }

    /** Ten later choices, as on Rohit's phone after the update. */
    @Test fun useTenChoices() {
        emulatorOnly()
        // Written synchronously: the app process ends with the test, before a background write lands.
        context.getSharedPreferences("widget_adjustment_preferences", android.content.Context.MODE_PRIVATE).edit()
            .putString("later", "15,45,60,90,120,180,360,480,720,1440").putBoolean("long_later_added", true).commit()
        RingwiseWidgetUpdater.updateAllWidgets(context)
    }

    /** A one-time alarm 3 hours ahead and a daily one 2 hours ahead. */
    @Test fun createFlowAlarms() = runBlocking {
        emulatorOnly()
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        listOf("grid-flow-once" to 180L, "grid-flow-daily" to 120L).forEach { (id, minutes) ->
            val at = now.plus(minutes, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MINUTES).atZone(zone)
            val rule = if (id.endsWith("once")) RecurrenceRule.Once(at.toLocalDate(), at.toLocalTime())
                else RecurrenceRule.Daily(at.toLocalTime())
            AlarmRuntime.repository(context).save(AlarmDefinition(id, if (id.endsWith("once")) "Grid once" else "Grid daily",
                true, Schedule(zone, at.toLocalDate(), rule), wakeConfirmationMode = WakeConfirmationMode.NEVER,
                createdAt = now, updatedAt = now))
        }
        AlarmRuntime.reconciler(context).reconcile()
        RingwiseWidgetUpdater.updateAllWidgets(context)
    }

    /** Logs the moves the widget made to the flow alarms. */
    @Test fun logFlowMoves() = runBlocking {
        val events = AlarmRuntime.database(context).reliabilityEventDao().recentOfType(
            ReliabilityEventType.ADJUSTED.name, System.currentTimeMillis() - 3_600_000L, 100)
        events.filter { it.alarmId.startsWith("grid-flow") }.forEach {
            Log.i("LaterGridFlow", "${it.alarmId} ${it.detail}")
        }
    }

    @Test fun deleteFlowAlarms() = runBlocking {
        listOf("grid-flow-once", "grid-flow-daily").forEach { AlarmRuntime.repository(context).delete(it) }
        AlarmRuntime.reconciler(context).reconcile()
        RingwiseWidgetUpdater.updateAllWidgets(context)
    }
}
