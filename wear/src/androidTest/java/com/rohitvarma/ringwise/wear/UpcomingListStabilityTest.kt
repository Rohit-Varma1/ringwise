package com.rohitvarma.ringwise.wear

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performRotaryScrollInput
import androidx.test.platform.app.InstrumentationRegistry
import androidx.wear.compose.material3.MaterialTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Acting on one upcoming card must never move the others: every state of a card keeps its
 * height, so the card under the finger is still the one the user meant to tap.
 */
class UpcomingListStabilityTest {
    @get:Rule val compose = createComposeRule()

    private val now = System.currentTimeMillis()
    private val alarms = listOf(
        occurrence("a", "Apply lotion at night", now + 40 * MINUTE),
        occurrence("b", "Replace oppo screen guard", now + 50 * MINUTE),
        occurrence("c", "Take vitamin C medicine", now + 26 * HOUR),
    )
    private val shown = mutableStateOf(alarms)
    private val marks = mutableStateOf<Map<String, WearComplicationSessionMark>>(emptyMap())
    private val status = mutableStateOf<WearUpcomingAlarmActionStatus?>(null)
    private val deleted = mutableListOf<String>()
    private val undone = mutableListOf<String>()

    @Test
    fun cardsKeepTheirPlaceThroughEveryState() {
        show()
        save("1-list")
        val baseline = alarms.map(::bounds)

        fun assertStable(state: String) {
            compose.waitForIdle()
            alarms.forEachIndexed { index, alarm ->
                val current = bounds(alarm)
                assertEquals("$state: height of ${alarm.backupId}", baseline[index].height, current.height, 0.5f)
                assertEquals("$state: top of ${alarm.backupId}", baseline[index].top, current.top, 0.5f)
            }
        }

        // Delete confirmation swaps the action row in place.
        clickFirstDelete()
        compose.onNodeWithText("Cancel").assertExists()
        save("2-confirm-delete")
        assertStable("confirm delete")
        compose.onNodeWithText("Cancel").performClick()
        assertStable("cancel delete")

        // Live status messages (voice / set-alarm launches) show as a short label.
        val request = WearUpcomingAlarmActionRequest(alarms[0], WearUpcomingAlarmAction.SKIP)
        status.value = WearUpcomingAlarmActionStatus.Sending(request)
        assertStable("sending")
        status.value = WearUpcomingAlarmActionStatus.Unconfirmed(
            request,
            "Still waiting for phone sync. Check the phone before retrying.",
        )
        assertStable("unconfirmed")
        status.value = null

        // Session marks from a complication visit.
        marks.value = mapOf(
            "a" to WearComplicationSessionMark(WearUpcomingAlarmAction.SKIP, "r1"),
            "b" to WearComplicationSessionMark(WearUpcomingAlarmAction.MOVE_LATER, "r2", movedMinutes = 15),
            "c" to WearComplicationSessionMark(WearUpcomingAlarmAction.DELETE, "r3", failed = true),
        )
        compose.onNodeWithText("SKIPPED").assertExists()
        save("3-marks")
        assertStable("marks")

        // A moved alarm gains the restore button beside the others, not a new row.
        shown.value = alarms.mapIndexed { index, alarm ->
            if (index == 1) alarm.copy(effectiveAtEpochMilli = alarm.effectiveAtEpochMilli + 15 * MINUTE) else alarm
        }
        compose.onNodeWithContentDescription("Restore normal", substring = true).assertExists()
        save("4-restore")
        assertStable("restore available")
    }

    /**
     * A repeating alarm shows ↻ and how soon it rings again; a one-time alarm shows nothing, and
     * the badge moves no card. The dial runs to +12h, but stops short of an alarm's next ring.
     */
    @Test
    fun repeatBadgeAndTheLongerDialKeepEveryCardInPlace() {
        // First with no badges, to learn where every card sits.
        show(moveLaterMaxMinutes = 720)
        val baseline = alarms.map(::bounds)
        shown.value = listOf(
            alarms[0].copy(nextScheduledAtEpochMilli = alarms[0].scheduledAtEpochMilli + 24 * HOUR),
            alarms[1].copy(nextScheduledAtEpochMilli = alarms[1].scheduledAtEpochMilli + 8 * HOUR),
            alarms[2],
        )
        compose.waitForIdle()
        compose.onNodeWithTag("repeat_badge_a", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("↻1d", useUnmergedTree = true).assertExists()
        // The gap counts from now, as on the phone: this one rings in 50 minutes and again 8 hours later.
        compose.onNodeWithText("↻9h", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("repeat_badge_c", useUnmergedTree = true).assertDoesNotExist()
        save("5-repeat-badges")
        alarms.forEachIndexed { index, alarm ->
            assertEquals("badge: top of ${alarm.backupId}", baseline[index].top, bounds(alarm).top, 0.5f)
            assertEquals("badge: height of ${alarm.backupId}", baseline[index].height, bounds(alarm).height, 0.5f)
        }

        fun turnToTheEnd(card: Int, expected: String) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("+15").and(hasClickAction()))[card].performClick()
            repeat(16) { compose.onNodeWithContentDescription("More").performClick() }
            compose.onNodeWithText("$expected ✓").assertExists()
            alarms.forEachIndexed { index, alarm ->
                assertEquals("dial at $expected: top of ${alarm.backupId}", baseline[index].top, bounds(alarm).top, 0.5f)
                assertEquals("dial at $expected: height of ${alarm.backupId}", baseline[index].height, bounds(alarm).height, 0.5f)
            }
        }
        // Daily: the whole dial, to twelve hours.
        turnToTheEnd(0, "+12h")
        save("6-dial-12h")
        compose.onNodeWithContentDescription("Cancel").performClick()
        // Every eight hours: six is the last stop that lands before the next ring.
        turnToTheEnd(1, "+6h")
        save("7-dial-stops-before-next-ring")
        compose.onNodeWithContentDescription("Cancel").performClick()
    }

    /**
     * A skipped card shows Undo in the row its buttons had, without moving any card. Tapping it
     * asks the phone to undo, and the card takes its buttons back.
     */
    @Test
    fun aSkippedCardOffersUndoInPlace() {
        show(canUndoSkip = true)
        val baseline = alarms.map(::bounds)
        fun assertStable(state: String) {
            compose.waitForIdle()
            alarms.forEachIndexed { index, alarm ->
                assertEquals("$state: top of ${alarm.backupId}", baseline[index].top, bounds(alarm).top, 0.5f)
                assertEquals("$state: height of ${alarm.backupId}", baseline[index].height, bounds(alarm).height, 0.5f)
            }
        }
        marks.value = mapOf("a" to WearComplicationSessionMark(WearUpcomingAlarmAction.SKIP, "r1"))
        compose.onNodeWithTag("undo_skip_a").assertExists()
        save("8-skipped-with-undo")
        assertStable("skipped with undo")

        compose.onNodeWithTag("undo_skip_a").performClick()
        assertEquals(listOf("a"), undone)
        // What the activity does once the request is sent.
        marks.value = mapOf("a" to WearComplicationSessionMark(WearUpcomingAlarmAction.UNDO_SKIP, "r2"))
        compose.onNodeWithTag("undo_skip_a").assertDoesNotExist()
        compose.onNodeWithText("UNDONE").assertExists()
        save("9-undone")
        assertStable("undone")

        // The phone refused (the alarm's time had passed): still skipped, Undo still there.
        marks.value = mapOf("a" to WearComplicationSessionMark(WearUpcomingAlarmAction.UNDO_SKIP, "r2", failed = true))
        compose.onNodeWithTag("undo_skip_a").assertExists()
        compose.onNodeWithText("NOT UNDONE").assertExists()
        assertStable("undo failed")
    }

    @Test
    fun anOlderPhoneGetsNoUndoOnASkippedCard() {
        show()
        marks.value = mapOf("a" to WearComplicationSessionMark(WearUpcomingAlarmAction.SKIP, "r1"))
        compose.onNodeWithText("SKIPPED").assertExists()
        compose.onNodeWithTag("undo_skip_a").assertDoesNotExist()
    }

    @Test
    fun anOlderPhoneKeepsTheDialAtTwoHours() {
        show()
        compose.onAllNodes(androidx.compose.ui.test.hasText("+15").and(hasClickAction()))[0].performClick()
        repeat(16) { compose.onNodeWithContentDescription("More").performClick() }
        compose.onNodeWithText("+2h ✓").assertExists()
    }

    /** The first trash button belongs to the first card. */
    /**
     * Pushing past the dial's last stop says why, in place of the title, then the title returns.
     * A repeating alarm names its next ring; otherwise the phone's longest move is named.
     */
    @Test
    fun theDialSaysWhyItCannotGoLater() {
        show(moveLaterMaxMinutes = 720)
        val baseline = alarms.map(::bounds)
        val repeating = alarms[0].copy(nextScheduledAtEpochMilli = alarms[0].scheduledAtEpochMilli + 25 * MINUTE)
        shown.value = listOf(repeating, alarms[1], alarms[2])
        compose.waitForIdle()
        compose.onAllNodes(androidx.compose.ui.test.hasText("+15").and(hasClickAction()))[0].performClick()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("+20 ✓").assertExists()
        compose.onNodeWithTag("dial_limit_note").assertDoesNotExist()
        compose.mainClock.autoAdvance = false
        // The crown past the end: +30 would reach the next ring.
        compose.onRoot().performRotaryScrollInput { rotateToScrollVertically(60f) }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("+20 ✓").assertExists()
        val expected = "Rings again " + wearAlarmTimeText(
            repeating.nextScheduledAtEpochMilli!!,
            android.text.format.DateFormat.is24HourFormat(InstrumentationRegistry.getInstrumentation().targetContext),
        )
        compose.onNodeWithTag("dial_limit_note").assertExists()
        compose.onNodeWithText(expected).assertExists()
        save("8-dial-limit-repeat")
        alarms.forEachIndexed { index, alarm ->
            assertEquals("note: top of ${alarm.backupId}", baseline[index].top, bounds(alarm).top, 0.5f)
            assertEquals("note: height of ${alarm.backupId}", baseline[index].height, bounds(alarm).height, 0.5f)
        }
        compose.mainClock.advanceTimeBy(DIAL_LIMIT_NOTE_MILLIS + 100)
        compose.onNodeWithTag("dial_limit_note").assertDoesNotExist()
        compose.onNodeWithText(alarms[0].title).assertExists()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithContentDescription("Cancel").performClick()

        // A one-time alarm at the phone's longest move.
        compose.onAllNodes(androidx.compose.ui.test.hasText("+15").and(hasClickAction()))[1].performClick()
        repeat(16) { compose.onNodeWithContentDescription("More").performClick() }
        compose.onNodeWithText("Longest move is +12h").assertExists()
        save("9-dial-limit-longest")
    }

    /** After tapping +15, turning the crown moves the dial (not the list). */
    @Test
    fun crownTurnsTheMoveLaterDial() {
        show(moveLaterMaxMinutes = 720)
        compose.onAllNodes(androidx.compose.ui.test.hasText("+15").and(hasClickAction()))[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("+15 ✓").assertExists()
        repeat(2) {
            compose.onRoot().performRotaryScrollInput { rotateToScrollVertically(60f) }
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
        }
        compose.onNodeWithText("+15 ✓").assertDoesNotExist()
    }

    private fun clickFirstDelete() {
        compose.onAllNodes(hasContentDescription("Delete permanently").and(hasClickAction()))[0]
            .performClick()
    }

    private fun show(moveLaterMaxMinutes: Int = 120, canUndoSkip: Boolean = false) {
        compose.setContent {
            MaterialTheme {
                val items = shown.value.map { occurrence ->
                    occurrence to wearNextAlarmPresentation(
                        occurrence = occurrence,
                        connection = WearPhoneConnectionState(known = true, connected = true),
                        hasOfflineBackup = false,
                        exactAlarmReady = true,
                    )
                }
                ReadyScreen(
                    notificationPermissionReady = true,
                    upcomingAlarms = items,
                    adjustmentMinutes = 15,
                    phoneConnected = true,
                    showVoiceAction = false,
                    moveLaterMaxMinutes = moveLaterMaxMinutes,
                    canUndoSkip = canUndoSkip,
                    onUndoSkip = { undone += it.backupId },
                    voiceAlarmStatus = null,
                    upcomingActionStatus = status.value,
                    sessionMarks = marks.value,
                    onRequestNotificationPermission = {},
                    onStartVoiceInput = {},
                    onSkipNext = {},
                    onDeleteAlarm = { deleted += it.backupId },
                    onMoveLater = { _, _ -> },
                    onRestoreNormal = {},
                )
            }
        }
        compose.waitForIdle()
    }

    private fun bounds(occurrence: WearOfflineOccurrence): Rect =
        compose.onNodeWithTag("upcoming_card_${occurrence.backupId}").fetchSemanticsNode().boundsInRoot

    private fun occurrence(id: String, title: String, at: Long) = WearOfflineOccurrence(
        backupId = id,
        occurrenceId = "occ-$id",
        alarmId = "alarm-$id",
        alarmRevision = 1L,
        scheduledAtEpochMilli = at,
        effectiveAtEpochMilli = at,
        expectedUpdatedAtEpochMilli = 1L,
        title = title,
        snoozeCount = 0,
    )

    private fun save(name: String) {
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.getExternalFilesDir(null), "upcoming-look").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}
