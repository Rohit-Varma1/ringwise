package com.rohitvarma.ringwise.mobile.widget

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * A helper, not a test: on a throwaway emulator, every alarm removed and one daily alarm `-e minutes` (112 unless
 * given) ahead, to replay Brim on a real launcher. It removes every alarm, so it runs
 * only when asked by name with `-e brimSetup wipe`; in an ordinary test run it is skipped.
 */
@RunWith(AndroidJUnit4::class)
class BrimLoopSetupTest {
    @Test fun oneAlarm() = runBlocking {
        assumeTrue("asked for by name with -e brimSetup wipe", InstrumentationRegistry.getArguments().getString("brimSetup") == "wipe")
        check(Build.HARDWARE == "ranchu" || Build.HARDWARE == "goldfish")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val minutes = InstrumentationRegistry.getArguments().getString("minutes")?.toLong() ?: 112L
        val repo = AlarmRuntime.repository(context)
        for (alarm in repo.alarms.first()) repo.delete(alarm.id)
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val at = now.plus(minutes, ChronoUnit.MINUTES).plusSeconds(59).truncatedTo(ChronoUnit.MINUTES).atZone(zone)
        repo.save(AlarmDefinition("brim-loop-${System.currentTimeMillis()}", "Order printer ink", true,
            Schedule(zone, at.toLocalDate(), RecurrenceRule.Daily(at.toLocalTime())), wakeConfirmationMode = WakeConfirmationMode.NEVER,
            createdAt = now, updatedAt = now))
        AlarmRuntime.reconciler(context).reconcile()
        RingwiseWidgetUpdater.updateAllWidgets(context)
    }
}
