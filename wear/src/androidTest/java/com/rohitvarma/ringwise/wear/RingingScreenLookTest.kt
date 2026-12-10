package com.rohitvarma.ringwise.wear

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.wear.compose.material3.MaterialTheme
import java.io.File
import org.junit.Rule
import org.junit.Test

/**
 * Renders each ringing state on a real watch face and saves a screenshot under the app's
 * external files (ringing-look/), so the look can be reviewed without a live alarm.
 */
class RingingScreenLookTest {
    @get:Rule val compose = createComposeRule()

    private val medicine = WearRingingState(
        occurrenceId = "look-medicine",
        expectedUpdatedAtEpochMilli = 1L,
        effectiveAtEpochMilli = 1_700_000_000_000L,
        title = "Take vitamin C medicine",
        sameTimeTotal = 2,
        sameTimeOtherTitles = listOf("Water plants"),
        snoozeChoicesMinutes = listOf(5, 10, 15, 20, 30),
        changedAtEpochMilli = 1L,
    )

    @Test
    fun overviewWithVoiceAndCompanion() {
        // Busiest case: companion alarm, follow-up check and voice all at once.
        val busy = medicine.copy(wakeConfirmationDelayMinutes = 10, wakeConfirmationMaxRerings = 3)
        show(busy, ringing = true) {
            RingingOverview(
                state = busy,
                accent = ringAccentFor(busy.title),
                reduceMotion = false,
                commandStatus = null,
                voiceStatus = "Listening… say snooze or dismiss",
                onSnooze = {},
                onDismiss = {},
                onDelete = {},
            )
        }
        compose.onNodeWithText("Snooze…").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delete permanently").assertIsDisplayed()
        save("1-overview-medicine")
    }

    @Test
    fun overviewWakeWithFollowUpAndSnoozeLimit() {
        val wake = medicine.copy(
            occurrenceId = "look-wake",
            title = "Wake up now",
            sameTimeTotal = 1,
            sameTimeOtherTitles = emptyList(),
            snoozeAllowed = false,
            wakeConfirmationDelayMinutes = 10,
            wakeConfirmationMaxRerings = 3,
        )
        show(wake, ringing = true) {
            RingingOverview(
                state = wake,
                accent = ringAccentFor(wake.title),
                reduceMotion = false,
                commandStatus = CommandStatus.FAILED,
                voiceStatus = null,
                onSnooze = {},
                onDismiss = {},
                onDelete = {},
            )
        }
        compose.onNodeWithText("Snooze limit reached").assertIsDisplayed()
        save("2-overview-wake-limit")
    }

    @Test
    fun overviewPlainAlarm() {
        val plain = medicine.copy(
            occurrenceId = "look-plain",
            title = "Alarm",
            sameTimeTotal = 1,
            sameTimeOtherTitles = emptyList(),
        )
        show(plain, ringing = true) {
            RingingOverview(
                state = plain,
                accent = ringAccentFor(plain.title),
                reduceMotion = false,
                commandStatus = null,
                voiceStatus = null,
                onSnooze = {},
                onDismiss = {},
                onDelete = {},
            )
        }
        save("3-overview-plain")
    }

    /**
     * A "Have you done it?" check ringing again: the question and Yes, done lead; Snooze, Dismiss
     * and delete stay reachable under it, all inside the round face.
     */
    @Test
    fun reringAsksTheQuestionWithYesDoneFirst() {
        val rering = medicine.copy(
            occurrenceId = "look-rering",
            sameTimeTotal = 1,
            sameTimeOtherTitles = emptyList(),
            wakeConfirmationDelayMinutes = 10,
            wakeConfirmationMaxRerings = 3,
            reringCheck = true,
        )
        val taps = mutableListOf<String>()
        show(rering, ringing = true) {
            RingingOverview(
                state = rering,
                accent = ringAccentFor(rering.title),
                reduceMotion = false,
                commandStatus = null,
                voiceStatus = "Listening… say snooze or dismiss",
                onSnooze = { taps += "snooze" },
                onDismiss = { taps += "dismiss" },
                onDelete = { taps += "delete" },
                onYesDone = { taps += "done" },
            )
        }
        compose.onNodeWithText("HAVE YOU DONE IT?").assertIsDisplayed()
        compose.onNodeWithText("Yes, done").assertIsDisplayed()
        compose.onNodeWithText("Snooze").assertIsDisplayed()
        compose.onNodeWithText("Dismiss").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delete permanently").assertIsDisplayed()
        save("6-rering-yes-done")
        // Every button sits whole inside the round face.
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val radius = root.width / 2f
        listOf("rering_yes_done", "rering_snooze", "rering_dismiss").forEach { tag ->
            val box = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            // A pill's ends are half circles, so its outline reaches the box's top and bottom
            // edges only half its height in from each side.
            val inset = box.height / 2f
            listOf(
                androidx.compose.ui.geometry.Offset(box.left + inset, box.top),
                androidx.compose.ui.geometry.Offset(box.right - inset, box.top),
                androidx.compose.ui.geometry.Offset(box.left + inset, box.bottom),
                androidx.compose.ui.geometry.Offset(box.right - inset, box.bottom),
                androidx.compose.ui.geometry.Offset(box.left, box.center.y),
                androidx.compose.ui.geometry.Offset(box.right, box.center.y),
            ).forEach { corner ->
                val distance = kotlin.math.hypot(corner.x - root.center.x, corner.y - root.center.y)
                org.junit.Assert.assertTrue("$tag reaches outside the round face ($distance > $radius)", distance <= radius)
            }
        }
        compose.onNodeWithTag("rering_yes_done").performClick()
        compose.onNodeWithTag("rering_snooze").performClick()
        compose.onNodeWithTag("rering_dismiss").performClick()
        org.junit.Assert.assertEquals(listOf("done", "snooze", "dismiss"), taps)
    }

    /** A first ring, and a re-ring from a phone that does not say so, show no Yes, done. */
    @Test
    fun aFirstRingOffersNoYesDone() {
        val first = medicine.copy(wakeConfirmationDelayMinutes = 10, wakeConfirmationMaxRerings = 3)
        show(first, ringing = true) {
            RingingOverview(
                state = first,
                accent = ringAccentFor(first.title),
                reduceMotion = false,
                commandStatus = null,
                voiceStatus = null,
                onSnooze = {},
                onDismiss = {},
                onDelete = {},
            )
        }
        compose.onNodeWithText("Yes, done").assertDoesNotExist()
        compose.onNodeWithText("HAVE YOU DONE IT?").assertDoesNotExist()
    }

    @Test
    fun snoozePicker() {
        val actions = medicine.snoozeActions()
        show(medicine, ringing = false, snoozePosition = 1f / actions.lastIndex) {
            SnoozeChoiceList(
                actions = actions,
                anchorMillis = 1_700_000_000_000L,
                commandStatus = null,
                dismissLabel = medicine.dismissLabel(),
                onChoose = {},
                onDismiss = {},
                accent = ringAccentFor(medicine.title),
            )
        }
        compose.onNodeWithText("Snooze 5 min").assertIsDisplayed()
        save("4-snooze-picker")
    }

    @Test
    fun deleteConfirmation() {
        show(medicine, ringing = false) {
            RingingDeleteConfirmation(title = medicine.title, busy = false, onCancel = {}, onDelete = {})
        }
        compose.onNodeWithText("Keep alarm").assertIsDisplayed()
        save("5-delete-confirm")
    }

    private fun show(
        state: WearRingingState,
        ringing: Boolean,
        snoozePosition: Float? = null,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            MaterialTheme {
                RingingBackdrop(
                    accent = ringAccentFor(state.title),
                    ringing = ringing,
                    reduceMotion = true,
                    snoozePosition = snoozePosition,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) { content() }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun save(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.getExternalFilesDir(null), "ringing-look").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
