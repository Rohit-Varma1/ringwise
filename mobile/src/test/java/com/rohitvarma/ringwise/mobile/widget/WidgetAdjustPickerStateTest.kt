package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentConfiguration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WidgetAdjustPickerStateTest {

    @Test
    fun repeatedAlarmOpensOnlyTheSelectedOccurrencesPicker() {
        WidgetAdjustPickerState.open(1, "daily", scheduledAtEpochMilli = 1000L)
        assertTrue(WidgetAdjustPickerState.isOpen(1, "daily", 1000L))
        assertFalse(WidgetAdjustPickerState.isOpen(1, "daily", 2000L))
    }

    @Test
    fun expandedTapPageOpensOnlyTheTappedOccurrencesInlinePicker() {
        WidgetAdjustPickerState.open(1, "daily", scheduledAtEpochMilli = 2000L)
        assertTrue(shouldShowInlineAdjustPicker(false, 1, "daily", 2000L, multipleRows = true))
        assertFalse(shouldShowInlineAdjustPicker(false, 1, "daily", 1000L, multipleRows = true))
        assertFalse(shouldShowInlineAdjustPicker(false, 1, "daily", 2000L))
    }

    @Test
    fun aRedrawAskedForBeforeTheGridOpenedLeavesItOpen() {
        val opened = System.currentTimeMillis()
        WidgetAdjustPickerState.open(1, "daily", scheduledAtEpochMilli = 1000L, nowMillis = opened)
        assertFalse(WidgetAdjustPickerState.closeForRedraw(1, requestedAtMillis = opened - 1_000L))
        assertFalse(WidgetAdjustPickerState.closeForRedraw(1, requestedAtMillis = opened))
        assertTrue(WidgetAdjustPickerState.isOpen(1, "daily", 1000L))
    }

    @Test
    fun aRedrawAskedForAfterTheGridOpenedClosesIt() {
        val opened = System.currentTimeMillis()
        WidgetAdjustPickerState.open(1, "daily", scheduledAtEpochMilli = 1000L, nowMillis = opened)
        assertTrue(WidgetAdjustPickerState.closeForRedraw(1, requestedAtMillis = opened + 1L))
        assertFalse(WidgetAdjustPickerState.isOpen(1, "daily", 1000L))
        assertTrue(WidgetAdjustPickerState.closeForRedraw(1, requestedAtMillis = opened + 5_000L))
    }

    @Before
    fun setUp() {
        WidgetAdjustPickerState.close(1)
        WidgetAdjustPickerState.close(2)
    }

    @Test
    fun openingGrid_showsItForTheCorrectWidgetAndAlarmOnly() {
        WidgetAdjustPickerState.open(appWidgetId = 1, alarmId = "alarm-123")

        assertTrue(WidgetAdjustPickerState.isOpen(appWidgetId = 1, alarmId = "alarm-123"))
        assertFalse(WidgetAdjustPickerState.isOpen(appWidgetId = 1, alarmId = "alarm-456"))
        assertFalse(WidgetAdjustPickerState.isOpen(appWidgetId = 2, alarmId = "alarm-123"))
    }

    @Test
    fun openingGridForAnotherAlarm_replacesThePreviousAlarm() {
        WidgetAdjustPickerState.open(appWidgetId = 1, alarmId = "alarm-123")
        WidgetAdjustPickerState.open(appWidgetId = 1, alarmId = "alarm-456")

        assertFalse(WidgetAdjustPickerState.isOpen(appWidgetId = 1, alarmId = "alarm-123"))
        assertTrue(WidgetAdjustPickerState.isOpen(appWidgetId = 1, alarmId = "alarm-456"))
    }

    @Test
    fun closingGrid_hidesItImmediately() {
        WidgetAdjustPickerState.open(appWidgetId = 1, alarmId = "alarm-123")
        assertTrue(WidgetAdjustPickerState.isOpen(appWidgetId = 1, alarmId = "alarm-123"))

        WidgetAdjustPickerState.close(1)

        assertFalse(WidgetAdjustPickerState.isOpen(appWidgetId = 1, alarmId = "alarm-123"))
    }

    @Test
    fun freeformHost_showsPickerOnlyInsideTheTappedAlarmRow() {
        WidgetAdjustPickerState.open(appWidgetId = 1, alarmId = "alarm-123")

        assertTrue(
            shouldShowInlineAdjustPicker(
                freeformHost = true,
                appWidgetId = 1,
                alarmId = "alarm-123",
            ),
        )
        assertFalse(
            shouldShowInlineAdjustPicker(
                freeformHost = true,
                appWidgetId = 1,
                alarmId = "alarm-456",
            ),
        )
        assertFalse(
            shouldShowInlineAdjustPicker(
                freeformHost = false,
                appWidgetId = 1,
                alarmId = "alarm-123",
            ),
        )
    }

    @Test
    fun expiredGrid_returnsFalse() {
        // Request with a negative timeout so it expires immediately.
        WidgetAdjustPickerState.open(appWidgetId = 1, alarmId = "alarm-123", timeoutSeconds = -1)

        assertFalse(WidgetAdjustPickerState.isOpen(appWidgetId = 1, alarmId = "alarm-123"))
    }

    /**
     * The auto-close job clears the state only if [WidgetAdjustPickerState.isOpen] still says the grid
     * is open. Setting the two timers equal made that check fail on wake, which left the grid on
     * screen until an unrelated refresh — so pin the ordering.
     */
    @Test
    fun autoCloseFiresWhileTheGridStillCountsAsOpen() {
        assertTrue(
            "auto-close must fire before the state expires",
            WidgetAdjustPickerState.AUTO_CLOSE_MILLIS <
            WidgetAdjustPickerState.PICKER_TIMEOUT_SECONDS * 1000L,
        )
    }

    @Test fun deleteProgressCanOutliveTheConfirmationAutoCloseAndRecoveryWindows() {
        assertTrue(WidgetAdjustPickerState.DELETE_CONFIRM_AUTO_CLOSE_MILLIS <
            WidgetActionFeedbackState.DELETE_RECOVERY_MILLIS)
        assertTrue(WidgetAdjustPickerState.DELETE_PENDING_TIMEOUT_MILLIS >
            WidgetActionFeedbackState.DELETE_RECOVERY_MILLIS)
    }

    /**
     * +30m is always visible between Skip and Later, so the expanded panel must not duplicate it.
     * Pin the whole replacement ladder so the seven panel slots and their view ids cannot drift.
     */
    @Test
    fun offeredDelays_areTheAgreedLadderInAscendingOrder() {
        assertEquals(
            listOf(15, 45, 60, 90, 120, 180, 240),
            WidgetAdjustPickerState.options(WidgetAdjustMode.LATER),
        )
    }

    @Test fun tabsSwitchOnlyTheOpenOccurrenceAndReopeningDefaultsToLater() {
        WidgetAdjustPickerState.open(1, "daily", scheduledAtEpochMilli = 1000)
        WidgetAdjustPickerState.open(2, "daily", scheduledAtEpochMilli = 1000)
        assertTrue(WidgetAdjustPickerState.switchMode(1, "daily", 1000, WidgetAdjustMode.EARLIER))
        assertEquals(WidgetAdjustMode.EARLIER, WidgetAdjustPickerState.mode(1, "daily", 1000))
        assertEquals(WidgetAdjustMode.LATER, WidgetAdjustPickerState.mode(2, "daily", 1000))
        assertFalse(WidgetAdjustPickerState.switchMode(1, "daily", 2000, WidgetAdjustMode.LATER))
        assertFalse(WidgetAdjustPickerState.switchMode(1, "other", 1000, WidgetAdjustMode.LATER))
        assertEquals(WidgetAdjustMode.EARLIER, WidgetAdjustPickerState.mode(1, "daily", 1000))
        WidgetAdjustPickerState.open(1, "daily", scheduledAtEpochMilli = 1000)
        assertEquals(WidgetAdjustMode.LATER, WidgetAdjustPickerState.mode(1, "daily", 1000))
    }

    @Test fun pendingDeleteKeepsItsConfirmationOpenForTheExactOccurrence() {
        WidgetAdjustPickerState.open(1, "daily", scheduledAtEpochMilli = 1000)
        assertTrue(WidgetAdjustPickerState.switchMode(1, "daily", 1000, WidgetAdjustMode.LATER))
        assertFalse(WidgetAdjustPickerState.extendForPendingAction(1, "daily", 1000))
        assertTrue(WidgetAdjustPickerState.switchMode(1, "daily", 1000, WidgetAdjustMode.DELETE_CONFIRM))

        assertFalse(WidgetAdjustPickerState.extendForPendingAction(1, "daily", 2000))
        assertTrue(WidgetAdjustPickerState.extendForPendingAction(1, "daily", 1000))
        assertTrue(WidgetAdjustPickerState.isOpen(1, "daily", 1000))
        assertEquals(WidgetAdjustMode.DELETE_CONFIRM, WidgetAdjustPickerState.mode(1, "daily", 1000))
        assertTrue(WidgetAdjustPickerState.DELETE_PENDING_TIMEOUT_MILLIS >
            WidgetActionFeedbackState.DELETE_RECOVERY_MILLIS)
    }

    @Test fun oldTabCannotReopenClosedOrExpiredPicker() {
        WidgetAdjustPickerState.open(1, "daily", scheduledAtEpochMilli = 1000)
        WidgetAdjustPickerState.close(1)
        assertFalse(WidgetAdjustPickerState.switchMode(1, "daily", 1000, WidgetAdjustMode.EARLIER))
        WidgetAdjustPickerState.open(1, "daily", timeoutSeconds = -1, scheduledAtEpochMilli = 1000)
        assertFalse(WidgetAdjustPickerState.switchMode(1, "daily", 1000, WidgetAdjustMode.EARLIER))
    }

    @Test fun earlierHasFourSignedOptionsAndLaterRetainsItsSevenChoices() {
        assertEquals(listOf(-5, -15, -30, -60), WidgetAdjustPickerState.options(WidgetAdjustMode.EARLIER))
        assertEquals(listOf("−5m", "−15m", "−30m", "−1h"),
            WidgetAdjustPickerState.options(WidgetAdjustMode.EARLIER).map(::widgetAdjustmentLabel))
        assertEquals(listOf("+15m", "+45m", "+1h", "+1.5h", "+2h", "+3h", "+4h"),
            WidgetAdjustPickerState.options(WidgetAdjustMode.LATER).map(::widgetAdjustmentLabel))
    }

    @Test fun configuredAmountsProduceSignedPickerActionsAndDeleteStillHasNoAmounts() {
        val custom = WidgetAdjustmentConfiguration.create(listOf(7, 12), listOf(22, 75, 360), 25)
        assertEquals(listOf(-7, -12), WidgetAdjustPickerState.options(WidgetAdjustMode.EARLIER, custom))
        assertEquals(listOf(22, 75, 360), WidgetAdjustPickerState.options(WidgetAdjustMode.LATER, custom))
        assertEquals(emptyList<Int>(), WidgetAdjustPickerState.options(WidgetAdjustMode.DELETE_CONFIRM, custom))
        assertEquals(listOf("−7m", "−12m"),
            WidgetAdjustPickerState.options(WidgetAdjustMode.EARLIER, custom).map(::widgetAdjustmentLabel))
        assertEquals("+25m", widgetAdjustmentLabel(custom.quickLaterMinutes))
    }

    @Test fun earlierChoicesRespectTheSchedulersLeadTimeAndTheCurrentAdjustedTime() {
        val now = 1_000_000L
        val inFifteenMinutes = now + 15 * 60_000L
        assertTrue(widgetAdjustmentAllowed(inFifteenMinutes, -5, now))
        assertFalse(widgetAdjustmentAllowed(inFifteenMinutes, -15, now))
        assertFalse(widgetAdjustmentAllowed(inFifteenMinutes, -30, now))
        assertFalse(widgetAdjustmentAllowed(now + 5 * 60_000L + 30_000, -5, now))
        assertTrue(widgetAdjustmentAllowed(now + 5 * 60_000L + 30_001, -5, now))
        // A previously delayed occurrence is adjusted from its displayed time.
        assertTrue(widgetAdjustmentAllowed(inFifteenMinutes + 30 * 60_000L, -30, now))
    }

    @Test fun laterChoicesStopShortOfTheAlarmsNextRing() {
        // Yesterday's 5:10 PM daily alarm, pushed to 1:10 PM today; today's own ring is 5:10 PM.
        val hour = 60 * 60_000L
        val now = 0L
        val effectiveAt = now + hour
        val nextRing = effectiveAt + 4 * hour
        assertTrue(widgetAdjustmentAllowed(effectiveAt, 180, now, nextRing))
        assertTrue(widgetAdjustmentAllowed(effectiveAt, 239, now, nextRing))
        assertFalse(widgetAdjustmentAllowed(effectiveAt, 240, now, nextRing))
        assertFalse(widgetAdjustmentAllowed(effectiveAt, 360, now, nextRing))
        // A one-time alarm has no next ring to collide with.
        assertTrue(widgetAdjustmentAllowed(effectiveAt, 360, now, null))
    }
}
