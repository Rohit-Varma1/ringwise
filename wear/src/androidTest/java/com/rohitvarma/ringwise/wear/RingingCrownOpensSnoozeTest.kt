package com.rohitvarma.ringwise.wear

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The crown on a real ringing screen, from the ring itself (not from inside the snooze list):
 * the turn opens the list at once, with or without Compose focus. Emulator only: it shows a
 * made-up ring, and its snooze has no phone to go to.
 */
class RingingCrownOpensSnoozeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val now = System.currentTimeMillis()

    private fun ring(snoozeAllowed: Boolean = true) {
        WearRingingStore.update(
            context,
            WearRingingState(
                occurrenceId = "crown-test-$now",
                expectedUpdatedAtEpochMilli = now,
                effectiveAtEpochMilli = now,
                title = "Crown test",
                snoozeChoicesMinutes = listOf(5, 10, 15),
                snoozeAllowed = snoozeAllowed,
                changedAtEpochMilli = maxOf(now, WearRingingStore.lastChangedAt() + 1),
            ),
        )
        compose.onNodeWithText("Crown test").assertIsDisplayed()
    }

    @After fun clearRing() {
        WearRingingStore.clear(context, WearRingingStore.lastChangedAt() + 1)
        WearAlarmVibration.stop(context)
    }

    /** One crown event as the watch delivers it. [units] × the scroll factor = rotary pixels. */
    private fun turnCrown(units: Float) {
        compose.runOnUiThread {
            val time = SystemClock.uptimeMillis()
            val properties = arrayOf(MotionEvent.PointerProperties().apply { id = 0 })
            val coords = arrayOf(
                MotionEvent.PointerCoords().apply { setAxisValue(MotionEvent.AXIS_SCROLL, units) },
            )
            val event = MotionEvent.obtain(
                time, time, MotionEvent.ACTION_SCROLL, 1, properties, coords,
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_ROTARY_ENCODER, 0,
            )
            compose.activity.dispatchGenericMotionEvent(event)
            event.recycle()
        }
        compose.waitForIdle()
    }

    private fun dropScreenFocus() {
        compose.runOnUiThread {
            compose.activity.window.decorView.findFocus()?.clearFocus()
            compose.activity.currentFocus?.clearFocus()
        }
        compose.waitForIdle()
    }

    @Test fun aTurnOpensTheListOnItsFirstChoiceEvenWithoutScreenFocus() {
        ring()
        dropScreenFocus()
        turnCrown(-1f)
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
    }

    @Test fun eitherDirectionOpensAndLaterTurnsMoveTheChoice() {
        ring()
        dropScreenFocus()
        turnCrown(1f)
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
        // The opening turn has ended after a pause; the next turns move the choice. The raw
        // crown value is the negative of Compose's rotary pixels: -1 is the turn that has
        // always moved to the next, longer choice (as `input rotaryencoder scroll SCROLL,-2`).
        Thread.sleep(400)
        turnCrown(-1f)
        compose.onNodeWithText("Snooze 10 min").assertIsDisplayed()
        Thread.sleep(300)
        turnCrown(1f)
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
    }

    @Test fun theSecondOpenOfARingAlreadyOnScreenDoesNotPauseIt() {
        ring()
        var pauses = 0
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) pauses++
        }
        compose.runOnUiThread { compose.activity.lifecycle.addObserver(observer) }
        assertTrue(WearAlarmNotifications.screenIsOpen)
        // What the phone's ring state does when it arrives after the watch's own backup ring.
        WearAlarmNotifications.openRingingScreen(context)
        Thread.sleep(1_500)
        compose.waitForIdle()
        assertTrue("the ring screen was paused $pauses time(s)", pauses == 0)
        // The crown still opens the list straight afterwards.
        turnCrown(-1f)
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
    }

    @Test fun aScreenPausedUnderAnotherWindowDoesNotCountAsOpen() {
        ring()
        assertTrue(WearAlarmNotifications.screenIsOpen)
        // What Android does when another window (a celebration, a call) covers the ring.
        compose.runOnUiThread {
            InstrumentationRegistry.getInstrumentation().callActivityOnPause(compose.activity)
        }
        assertTrue(!WearAlarmNotifications.screenIsOpen)
        compose.runOnUiThread {
            InstrumentationRegistry.getInstrumentation().callActivityOnResume(compose.activity)
        }
        assertTrue(WearAlarmNotifications.screenIsOpen)
    }

    @Test fun aScreenThatIsClosingDoesNotCountAsOpen() {
        ring()
        compose.runOnUiThread { compose.activity.finish() }
        assertTrue(!WearAlarmNotifications.screenIsOpen)
    }

    @Test fun aBrushOfTheCrownDoesNotOpenTheList() {
        ring()
        turnCrown(0.05f)
        compose.onNodeWithText("Snooze…").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTextCount("Snooze 5 min") == 0)
    }

    @Test fun atTheSnoozeLimitTheCrownOpensNothing() {
        ring(snoozeAllowed = false)
        turnCrown(1f)
        assertTrue(compose.onAllNodesWithTextCount("Snooze 5 min") == 0)
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(text: String): Int =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
