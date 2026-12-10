package com.rohitvarma.ringwise.wear

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import androidx.wear.compose.material3.MaterialTheme
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * "Have you done it?" and missed-alarm cards on the watch's list: they sit above the alarms, can
 * be answered there, and no state of them moves any card (the next tap must land where it was aimed).
 */
class PendingCheckListTest {
    @get:Rule val compose = createComposeRule()

    private val now = System.currentTimeMillis()
    private val alarms = listOf(
        occurrence("a", "Apply lotion at night", now + 40 * MINUTE),
        occurrence("b", "Replace oppo screen guard", now + 50 * MINUTE),
    )
    private val done = WearPendingCheck(
        kind = WearAlarmProtocol.CHECK_KIND_DONE,
        occurrenceId = "occ-done",
        alarmId = "alarm-done",
        expectedUpdatedAtEpochMilli = 10L,
        title = "Take vitamin C medicine",
        effectiveAtEpochMilli = now - 3 * MINUTE,
        dueAtEpochMilli = now + 7 * MINUTE,
    )
    private val sameName = done.copy(
        occurrenceId = "occ-done-2",
        expectedUpdatedAtEpochMilli = 11L,
        effectiveAtEpochMilli = now - 63 * MINUTE,
        dueAtEpochMilli = now + 2 * MINUTE,
    )
    private val missed = WearPendingCheck(
        kind = WearAlarmProtocol.CHECK_KIND_MISSED,
        occurrenceId = "occ-missed",
        alarmId = "alarm-missed",
        expectedUpdatedAtEpochMilli = 20L,
        title = "Water plants",
        effectiveAtEpochMilli = now - 45 * MINUTE,
        dueAtEpochMilli = 0L,
    )

    private val checks = mutableStateOf(listOf(done))
    private val listed = mutableStateOf(setOf(done.checkId, sameName.checkId, missed.checkId))
    private val statuses = mutableStateOf<Map<String, WearCheckAnswerStatus>>(emptyMap())
    private val shownAlarms = mutableStateOf(alarms)
    private val connected = mutableStateOf(true)
    private val unshown = mutableStateOf(0)
    private val answers = mutableListOf<Pair<String, String>>()
    private var showNewTaps = 0

    @Test
    fun theCheckSitsAboveTheAlarmsAndYesDoneAnswersExactlyIt() {
        show()
        compose.onNodeWithText("Done?").assertIsDisplayed()
        compose.onNodeWithText("Yes, done").assertIsDisplayed()
        // The name and when it rang are on the card before anything is tapped.
        compose.onNodeWithText("Take vitamin C medicine", substring = true).assertExists()
        assertTrue("check card is above the first alarm", checkBounds(done).bottom <= alarmBounds(alarms[0]).top)
        save("1-check-above-alarms")

        compose.onNodeWithTag("check_done_${done.checkId}").performClick()
        assertEquals(listOf(done.checkId to WearAlarmProtocol.ANSWER_DONE), answers)
    }

    @Test
    fun noStateOfACheckCardMovesAnyCard() {
        checks.value = listOf(done, missed)
        show()
        val baseline = (listOf(checkBounds(done), checkBounds(missed)) + alarms.map(::alarmBounds))
        fun assertStable(state: String) {
            compose.waitForIdle()
            val current = (listOf(checkBounds(done), checkBounds(missed)) + alarms.map(::alarmBounds))
            current.forEachIndexed { index, bounds ->
                assertEquals("$state: top of card $index", baseline[index].top, bounds.top, 0.5f)
                assertEquals("$state: height of card $index", baseline[index].height, bounds.height, 0.5f)
            }
        }
        // Check cards are exactly as tall as alarm cards.
        assertEquals(alarmBounds(alarms[0]).height, checkBounds(done).height, 0.5f)
        assertEquals(alarmBounds(alarms[0]).height, checkBounds(missed).height, 0.5f)
        save("2-check-and-missed")

        statuses.value = mapOf(done.checkId to WearCheckAnswerStatus.Sending("r1", WearAlarmProtocol.ANSWER_DONE))
        compose.onNodeWithText("SENDING…").assertExists()
        compose.onNodeWithTag("check_done_${done.checkId}").assertIsNotEnabled()
        assertStable("sending")

        statuses.value = mapOf(done.checkId to WearCheckAnswerStatus.Unconfirmed("r1", WearAlarmProtocol.ANSWER_DONE))
        compose.onNodeWithText("NO REPLY").assertExists()
        assertStable("no reply")

        statuses.value = mapOf(
            done.checkId to WearCheckAnswerStatus.Failed("r1", WearAlarmProtocol.ANSWER_DONE, "not connected", notSent = true),
        )
        compose.onNodeWithText("NOT SENT").assertExists()
        compose.onNodeWithTag("check_done_${done.checkId}").assertIsEnabled()
        save("3-not-sent")
        assertStable("not sent")

        statuses.value = mapOf(
            done.checkId to WearCheckAnswerStatus.Answered("r1", WearAlarmProtocol.ANSWER_DONE, "Done."),
            missed.checkId to WearCheckAnswerStatus.Answered("r2", WearAlarmProtocol.ANSWER_REMIND, "Rings again."),
        )
        compose.onNodeWithText("DONE").assertExists()
        compose.onNodeWithText("Won't ask again this time").assertExists()
        compose.onNodeWithText("IN 10 MIN").assertExists()
        compose.onNodeWithTag("check_done_${done.checkId}").assertDoesNotExist()
        save("4-answered")
        assertStable("answered")

        // Answered on the phone or in a browser while the list is open: the card closes in place.
        statuses.value = emptyMap()
        listed.value = emptySet()
        compose.onNodeWithTag("check_done_${done.checkId}").assertDoesNotExist()
        compose.onNodeWithTag("check_done_${missed.checkId}").assertDoesNotExist()
        save("5-ended-elsewhere")
        assertStable("ended elsewhere")
    }

    @Test
    fun aMissedAlarmOffersDoneAndTenMinutes() {
        checks.value = listOf(missed)
        show()
        compose.onNodeWithText("Missed").assertIsDisplayed()
        compose.onNodeWithTag("check_remind_${missed.checkId}").performClick()
        compose.onNodeWithTag("check_done_${missed.checkId}").performClick()
        assertEquals(
            listOf(missed.checkId to WearAlarmProtocol.ANSWER_REMIND, missed.checkId to WearAlarmProtocol.ANSWER_DONE),
            answers,
        )
    }

    @Test
    fun twoChecksWithTheSameNameEachHaveTheirOwnCardAndButton() {
        checks.value = listOf(sameName, done)
        show()
        compose.onNodeWithTag("check_done_${done.checkId}").performClick()
        assertEquals(listOf(done.checkId to WearAlarmProtocol.ANSWER_DONE), answers)
        // The two cards read differently: each shows when its alarm rang.
        val use24 = android.text.format.DateFormat.is24HourFormat(InstrumentationRegistry.getInstrumentation().targetContext)
        compose.onNodeWithText(wearAlarmTimeText(done.effectiveAtEpochMilli, use24), substring = true).assertExists()
        compose.onNodeWithText(wearAlarmTimeText(sameName.effectiveAtEpochMilli, use24), substring = true).assertExists()
        save("6-two-same-name")
    }

    @Test
    fun aCheckShowsWithNoUpcomingAlarmAtAll() {
        shownAlarms.value = emptyList()
        show()
        compose.onNodeWithText("Yes, done").assertIsDisplayed()
        compose.onNodeWithText("No upcoming alarm to manage.").assertDoesNotExist()
        save("7-check-only")
    }

    @Test
    fun withThePhoneOutOfReachTheButtonIsOff() {
        connected.value = false
        show()
        compose.onNodeWithTag("check_done_${done.checkId}").assertIsNotEnabled()
    }

    @Test
    fun aCheckArrivingDuringTheVisitIsAnnouncedWithoutMovingCards() {
        checks.value = emptyList()
        show()
        val baseline = alarms.map(::alarmBounds)
        compose.onNodeWithTag("new_checks_hint").assertDoesNotExist()

        unshown.value = 1
        compose.waitForIdle()
        compose.onNodeWithText("NEW CHECK · TAP TO SHOW").assertHasClickAction()
        save("8-new-check-hint")
        alarms.forEachIndexed { index, alarm ->
            assertEquals("hint: top of ${alarm.backupId}", baseline[index].top, alarmBounds(alarm).top, 0.5f)
        }
        compose.onNodeWithTag("new_checks_hint").performClick()
        assertEquals(1, showNewTaps)
    }

    @Test
    fun aLongNameStaysOnOneLineInsideTheCard() {
        val long = done.copy(title = "Take the second vitamin C tablet with a full glass of water after dinner")
        checks.value = listOf(long)
        show()
        assertEquals(alarmBounds(alarms[0]).height, checkBounds(long).height, 0.5f)
        save("9-long-name")
    }

    private fun show() {
        compose.setContent {
            MaterialTheme {
                val items = shownAlarms.value.map { occurrence ->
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
                    phoneConnected = connected.value,
                    showVoiceAction = false,
                    voiceAlarmStatus = null,
                    upcomingActionStatus = null,
                    sessionMarks = emptyMap(),
                    onRequestNotificationPermission = {},
                    onStartVoiceInput = {},
                    onSkipNext = {},
                    onDeleteAlarm = {},
                    onMoveLater = { _, _ -> },
                    onRestoreNormal = {},
                    checks = checks.value,
                    listedCheckIds = listed.value,
                    checkAnswerStatuses = statuses.value,
                    unshownChecks = unshown.value,
                    onShowNewChecks = { showNewTaps += 1 },
                    onAnswerCheck = { check, answer -> answers += check.checkId to answer },
                )
            }
        }
        compose.waitForIdle()
    }

    private fun checkBounds(check: WearPendingCheck): Rect = unclipped("check_card_${check.checkId}")

    private fun alarmBounds(occurrence: WearOfflineOccurrence): Rect = unclipped("upcoming_card_${occurrence.backupId}")

    /** Where the card really is, even where the list has scrolled part of it out of view. */
    private fun unclipped(tag: String): Rect {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        return Rect(node.positionInRoot, androidx.compose.ui.geometry.Size(node.size.width.toFloat(), node.size.height.toFloat()))
    }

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
        val dir = File(context.getExternalFilesDir(null), "check-look").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
