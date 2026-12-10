package com.rohitvarma.ringwise.wear

import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * A ring whose screen is covered by another app (as a Fitbit celebration covered one on
 * 2026-12-03) is brought forward again by the ring's normal open, and then takes the crown.
 * Emulator only: it shows a made-up ring. The screen is started by hand, because the usual
 * activity rule loses track of a screen that is relaunched through a pending intent.
 */
class RingUnderAnotherAppTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val now = System.currentTimeMillis()

    @After fun clearRing() {
        WearRingingStore.clear(context, WearRingingStore.lastChangedAt() + 1)
        WearAlarmVibration.stop(context)
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    @Test fun aCoveredRingIsBroughtForwardAndTakesTheCrown() {
        val screen = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        WearRingingStore.update(
            context,
            WearRingingState(
                occurrenceId = "covered-test-$now",
                expectedUpdatedAtEpochMilli = now,
                effectiveAtEpochMilli = now,
                title = "Covered test",
                snoozeChoicesMinutes = listOf(5, 10, 15),
                changedAtEpochMilli = maxOf(now, WearRingingStore.lastChangedAt() + 1),
            ),
        )
        compose.onNodeWithText("Covered test").assertIsDisplayed()
        assertTrue(WearAlarmNotifications.screenIsOpen)

        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("the ring screen to be covered") {
            !screen.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        assertTrue(!WearAlarmNotifications.screenIsOpen)

        // The ring's normal way to the front (phone state arriving, backup alarm, back on wrist).
        WearAlarmNotifications.openRingingScreen(context)
        waitFor("the ring screen to come back in front") {
            screen.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && screen.hasWindowFocus()
        }
        instrumentation.runOnMainSync {
            val time = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(
                time, time, MotionEvent.ACTION_SCROLL, 1,
                arrayOf(MotionEvent.PointerProperties().apply { id = 0 }),
                arrayOf(MotionEvent.PointerCoords().apply { setAxisValue(MotionEvent.AXIS_SCROLL, -1f) }),
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0,
            )
            screen.dispatchGenericMotionEvent(event)
            event.recycle()
        }
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 10_000
        while (!condition()) {
            assertTrue("timed out waiting for $what", SystemClock.uptimeMillis() < deadline)
            Thread.sleep(50)
        }
    }
}
