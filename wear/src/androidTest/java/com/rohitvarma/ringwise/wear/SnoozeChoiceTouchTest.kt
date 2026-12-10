package com.rohitvarma.ringwise.wear

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performRotaryScrollInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.MaterialTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Exercises real touch dispatch without sending commands or changing saved alarms. */
@OptIn(ExperimentalTestApi::class)
class SnoozeChoiceTouchTest {
    @get:Rule val compose = createComposeRule()

    private val chosenMinutes = mutableListOf<Int>()
    private var dismissCount = 0
    private val status = mutableStateOf<CommandStatus?>(null)

    private val autoChosen = mutableListOf<Int>()
    private var failSends = false

    private fun show(
        choices: List<Int> = listOf(5, 10, 15, 20, 30, 45, 60),
        crownOpenedAtUptime: Long? = null,
    ) {
        compose.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier.fillMaxSize().background(Color.Black)
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    SnoozeChoiceList(
                        actions = choices.map(RingAction::Snooze),
                        anchorMillis = 1_700_000_000_000L,
                        commandStatus = status.value,
                        dismissLabel = "Dismiss",
                        onChoose = {
                            chosenMinutes += choices[it]
                            status.value = CommandStatus.SENDING
                        },
                        onDismiss = { dismissCount++ },
                        crownOpenedAtUptime = crownOpenedAtUptime,
                        onAutoChoose = {
                            autoChosen += choices[it]
                            status.value = if (failSends) CommandStatus.FAILED else CommandStatus.SENDING
                        },
                    )
                }
            }
        }
    }

    private fun swipeDurations(up: Boolean) {
        compose.onNodeWithTag("snooze_duration_picker").performTouchInput {
            val low = Offset(centerX, height * 0.85f)
            val high = Offset(centerX, height * 0.15f)
            swipe(if (up) low else high, if (up) high else low, durationMillis = 500)
        }
    }

    @Test fun fingerSwipesChangeDurationBothWaysWithoutConfirming() {
        show(listOf(5, 10))
        swipeDurations(up = true)
        compose.onNodeWithText("Snooze 10 min").assertIsDisplayed()
        swipeDurations(up = false)
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(chosenMinutes.isEmpty())
            assertEquals(0, dismissCount)
        }
    }

    @Test fun wideAdjacentTargetSelectsAndCenterTapConfirmsOnce() {
        show()
        // Tap to the side of the text, inside its newly enlarged row target.
        compose.onNodeWithText("10 min").performTouchInput { click(Offset(24f, centerY)) }
        compose.onNodeWithText("Snooze 10 min").assertIsDisplayed()
        compose.onNodeWithText("10 min").performTouchInput { click() }
        compose.onNodeWithText("10 min").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(10), chosenMinutes) }
    }

    @Test fun swipeBeginningOnSelectedValueDoesNotTriggerItsClick() {
        show()
        compose.onNodeWithText("5 min").performTouchInput {
            swipe(center, Offset(centerX, centerY - 120f), durationMillis = 500)
        }
        compose.onNodeWithText("Snooze 10 min").assertIsDisplayed()
        compose.runOnIdle { assertTrue(chosenMinutes.isEmpty()) }
        compose.onNodeWithText("Snooze 10 min").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(10), chosenMinutes) }
    }

    @Test fun crownStillWorksAfterFingerNavigation() {
        compose.mainClock.autoAdvance = false
        show()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("10 min").performTouchInput { click() }
        compose.mainClock.advanceTimeByFrame()
        rotate()
        compose.onNodeWithText("Snooze 15 min").assertIsDisplayed()
        compose.runOnIdle { assertTrue(chosenMinutes.isEmpty() && autoChosen.isEmpty()) }
        // Using the crown arms the auto-snooze even in a list opened by touch.
        compose.mainClock.advanceTimeBy(CROWN_AUTO_SNOOZE_MILLIS + 100)
        compose.runOnIdle { assertEquals(listOf(15), autoChosen) }
    }

    private fun rotate() {
        compose.onNodeWithTag("snooze_duration_picker").performRotaryScrollInput {
            rotateToScrollVertically(50f)
        }
        compose.mainClock.advanceTimeByFrame()
    }

    @Test fun crownOpenedListIgnoresOpeningTurnThenSnoozesAfterTwoStillSeconds() {
        compose.mainClock.autoAdvance = false
        show(crownOpenedAtUptime = compose.mainClock.currentTime)
        compose.mainClock.advanceTimeBy(100)
        rotate() // still the opening turn
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(CROWN_AUTO_SNOOZE_MILLIS - 200)
        compose.runOnIdle { assertTrue(autoChosen.isEmpty()) }
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle {
            assertEquals(listOf(5), autoChosen)
            assertTrue(chosenMinutes.isEmpty())
        }
    }

    @Test fun eachCrownTurnRestartsTheCountdownOnTheNewChoice() {
        compose.mainClock.autoAdvance = false
        show(crownOpenedAtUptime = compose.mainClock.currentTime)
        compose.mainClock.advanceTimeBy(400) // pause ends the opening turn
        rotate()
        compose.onNodeWithText("Snooze 10 min").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_500)
        rotate()
        compose.onNodeWithText("Snooze 15 min").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1_500)
        compose.runOnIdle { assertTrue(autoChosen.isEmpty()) }
        compose.mainClock.advanceTimeBy(700)
        compose.runOnIdle { assertEquals(listOf(15), autoChosen) }
    }

    @Test fun touchAdjustmentStopsTheAutoSnooze() {
        compose.mainClock.autoAdvance = false
        show(crownOpenedAtUptime = compose.mainClock.currentTime)
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("10 min").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(CROWN_AUTO_SNOOZE_MILLIS * 3)
        compose.runOnIdle { assertTrue(autoChosen.isEmpty()) }
        compose.onNodeWithText("Snooze 10 min").assertIsDisplayed()
        compose.runOnIdle { assertTrue(autoChosen.isEmpty() && chosenMinutes.isEmpty()) }
    }

    @Test fun touchOpenedListNeverAutoSnoozes() {
        compose.mainClock.autoAdvance = false
        show()
        compose.mainClock.advanceTimeBy(CROWN_AUTO_SNOOZE_MILLIS * 3)
        compose.runOnIdle { assertTrue(autoChosen.isEmpty() && chosenMinutes.isEmpty()) }
    }

    @Test fun failedAutoSnoozeDoesNotRetryOnItsOwn() {
        compose.mainClock.autoAdvance = false
        failSends = true
        show(crownOpenedAtUptime = compose.mainClock.currentTime)
        compose.mainClock.advanceTimeBy(CROWN_AUTO_SNOOZE_MILLIS * 4)
        compose.runOnIdle { assertEquals(listOf(5), autoChosen) }
    }

    @Test fun swipeClampsAtEndpointsAndSingleChoiceRemainsUsable() {
        show(listOf(10))
        swipeDurations(up = true)
        swipeDurations(up = false)
        compose.onNodeWithText("Snooze 10 min").assertIsDisplayed()
        compose.runOnIdle { assertTrue(chosenMinutes.isEmpty()) }
        compose.onNodeWithText("10 min").performTouchInput { click() }
        compose.runOnIdle { assertEquals(listOf(10), chosenMinutes) }
    }

    @Test fun sendingDisablesTouchAndCrownChanges() {
        status.value = CommandStatus.SENDING
        show()
        swipeDurations(up = true)
        compose.onNodeWithText("10 min").performTouchInput { click() }
        compose.onNodeWithText("5 min").performTouchInput { click() }
        compose.onNodeWithText("Snooze 5 min").performTouchInput { click() }
        compose.onNodeWithTag("snooze_duration_picker").performRotaryScrollInput {
            rotateToScrollVertically(50f)
        }
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(chosenMinutes.isEmpty())
            assertEquals(0, dismissCount)
        }
    }
}
