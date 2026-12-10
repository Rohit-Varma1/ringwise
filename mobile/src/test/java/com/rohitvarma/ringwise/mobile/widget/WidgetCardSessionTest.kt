package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.*
import org.junit.Test

class WidgetCardSessionTest {
    private val cards = (1..4).map { index ->
        WidgetAlarmCard("alarm-$index", 1, "occurrence-$index", index * 60_000L,
            index * 60_000L, "Alarm $index")
    }

    @Test fun launcherLetsAMovedAlarmSettleAfterTheUndoWindow() {
        val moved = cards[0].copy(effectiveAt = 900_000)
        val fresh = listOf(cards[1], cards[2], cards[3], moved)
        val held = WidgetCardSession(cards, held = true)
            .refresh(fresh, listOf(moved, cards[1], cards[2], cards[3]), homeScreen = true,
                nowMillis = 1_000, undoSeconds = 2)
        assertEquals(listOf(moved.key, cards[1].key, cards[2].key, cards[3].key), held.cards.map { it.key })
        assertEquals(3_000, held.expiresAtMillis)
        val settled = held.refresh(fresh, held.cards, homeScreen = true, nowMillis = 3_000, undoSeconds = 2)
        assertEquals(fresh.map { it.key }, settled.cards.map { it.key })
    }

    @Test fun launcherInOrderCardsKeepNoDeadline() {
        val held = WidgetCardSession(cards, held = true)
            .refresh(cards, cards, homeScreen = true, nowMillis = 1_000, undoSeconds = 2)
        assertEquals(0, held.expiresAtMillis)
    }

    @Test fun delayingSecondPastFourthUpdatesItsTimeWithoutMovingAnyCard() {
        val moved = cards[1].copy(effectiveAt = 900_000)
        val session = WidgetCardSession(cards).beginInteraction()
            .refresh(listOf(cards[0], cards[2], cards[3], moved), listOf(cards[0], moved, cards[2], cards[3]))
        assertEquals(cards.map { it.key }, session.cards.map { it.key })
        assertEquals(900_000, session.cards[1].effectiveAt)
    }

    @Test fun skippingSecondAndThirdRetainsBothUndoCardsAndFourthSlot() {
        val held = WidgetCardSession(cards).beginInteraction()
        val afterSecond = held.refresh(cards.filterIndexed { i, _ -> i != 1 },
            cards.mapIndexed { i, card -> if (i == 1) card.copy(status = WidgetCardStatus.SKIPPED) else card })
        val afterThird = afterSecond.refresh(listOf(cards[0], cards[3]),
            afterSecond.cards.mapIndexed { i, card -> if (i == 2) card.copy(status = WidgetCardStatus.SKIPPED) else card })
        assertEquals(cards.map { it.key }, afterThird.cards.map { it.key })
        assertEquals(listOf(WidgetCardStatus.ACTIVE, WidgetCardStatus.SKIPPED,
            WidgetCardStatus.SKIPPED, WidgetCardStatus.ACTIVE), afterThird.cards.map { it.status })
    }

    @Test fun restoringOneSkipLeavesTheOtherSkipAlone() {
        val skipped = cards.mapIndexed { i, card -> if (i in 1..2) card.copy(status = WidgetCardStatus.SKIPPED) else card }
        val restored = WidgetCardSession(skipped, held = true).refresh(cards,
            skipped.mapIndexed { i, card -> if (i == 1) card.copy(status = WidgetCardStatus.ACTIVE) else card })
        assertEquals(WidgetCardStatus.ACTIVE, restored.cards[1].status)
        assertEquals(WidgetCardStatus.SKIPPED, restored.cards[2].status)
        assertEquals(cards.map { it.key }, restored.cards.map { it.key })
    }

    @Test fun unavailableCardCannotBeReplacedByANewAlarm() {
        val replacement = cards[1].copy(alarmId = "new-alarm", occurrenceId = "new-occurrence")
        val result = WidgetCardSession(cards, held = true).refresh(listOf(replacement), cards.filterIndexed { i, _ -> i != 1 })
        assertEquals(cards[1].key, result.cards[1].key)
        assertEquals(WidgetCardStatus.UNAVAILABLE, result.cards[1].status)
        assertEquals(4, result.cards.size)
    }

    @Test fun confirmedDeletionRemovesEveryRepeatedOccurrenceAndKeepsOtherSlotsStable() {
        val repeatedOccurrence = cards[1].copy(
            occurrenceId = "occurrence-2-next-day",
            scheduledAt = cards[1].scheduledAt + 86_400_000L,
            effectiveAt = cards[1].effectiveAt + 86_400_000L,
        )
        val heldCards = listOf(cards[0], cards[1], repeatedOccurrence, cards[2])
        val newAlarm = cards[3].copy(alarmId = "new-alarm", occurrenceId = "new-occurrence")
        val refreshedHeld = listOf(cards[0], cards[2])

        val result = WidgetCardSession(heldCards, held = true).refresh(
            fresh = listOf(cards[0], cards[2], newAlarm),
            refreshedHeld = refreshedHeld,
            deletedAlarmIds = setOf(cards[1].alarmId),
        )

        assertEquals(listOf(cards[0].key, cards[2].key), result.cards.map { it.key })
        assertFalse(result.cards.any { it.alarmId == cards[1].alarmId })
        assertFalse(result.cards.any { it.alarmId == newAlarm.alarmId })
        assertTrue(result.held)
    }

    @Test fun deletingTheLastHeldAlarmReleasesTheSessionForFreshAlarms() {
        val nextAlarm = cards[1]
        val result = WidgetCardSession(
            cards = listOf(cards[0].copy(status = WidgetCardStatus.SKIPPED)),
            held = true,
            expiresAtMillis = 9_000L,
        ).refresh(
            fresh = listOf(nextAlarm),
            refreshedHeld = emptyList(),
            homeScreen = true,
            nowMillis = 2_000L,
            deletedAlarmIds = setOf(cards[0].alarmId),
        )

        assertEquals(listOf(nextAlarm), result.cards)
        assertFalse(result.held)
        assertEquals(0L, result.expiresAtMillis)
    }

    @Test fun confirmedDeletionFiltersAnOlderQueueSnapshot() {
        val staleDeletedAlarm = cards[0]
        val nextAlarm = cards[1]

        val result = WidgetCardSession(listOf(staleDeletedAlarm), held = true).refresh(
            // This snapshot was read just before the alarm's deletion committed.
            fresh = listOf(staleDeletedAlarm, nextAlarm),
            refreshedHeld = emptyList(),
            deletedAlarmIds = setOf(staleDeletedAlarm.alarmId),
        )

        assertEquals(listOf(nextAlarm), result.cards)
        assertFalse(result.held)
    }

    @Test fun processRecreationPreservesHeldSlotsAndSeparateRepeatedOccurrences() {
        val repeat = cards[0].copy(occurrenceId = "tomorrow", scheduledAt = 86_460_000, effectiveAt = 86_460_000)
        val before = WidgetCardSession(listOf(cards[0].copy(status = WidgetCardStatus.SKIPPED), repeat), true)
        val restored = WidgetCardSession.decode(before.encode())
        assertEquals(before, restored)
        assertNotEquals(restored.cards[0].stableId, restored.cards[1].stableId)
    }

    @Test fun newVisitShowsFreshChronologicalListIncludingNewAlarms() {
        val newAlarm = cards[0].copy(alarmId = "new", occurrenceId = "new", scheduledAt = 30_000, effectiveAt = 30_000)
        val fresh = listOf(newAlarm) + cards
        assertEquals(fresh, WidgetCardSession().refresh(fresh, emptyList()).cards)
    }

    @Test fun stableIdDoesNotChangeWhenTimeOrSkipStateChanges() {
        assertEquals(cards[1].stableId, cards[1].copy(effectiveAt = 900_000, status = WidgetCardStatus.SKIPPED).stableId)
        assertEquals(cards[1].stableId, cards[1].copy(actionRevision = 2, occurrenceId = "rotated").stableId)
        assertEquals(cards.size, cards.map { it.stableId }.toSet().size)
    }

    @Test fun emptyWidgetDoesNotHoldBackItsFirstNewAlarm() {
        val session = WidgetCardSession().beginInteraction()
        assertFalse(session.held)
        assertEquals(cards, session.refresh(cards, emptyList()).cards)
    }

    @Test fun launcherSkipExpiresAndRefillsEvenWithoutClosingAHost() {
        val skipped = cards.mapIndexed { index, card ->
            if (index == 0) card.copy(status = WidgetCardStatus.SKIPPED) else card
        }
        val fresh = cards.drop(1)
        val undo = WidgetCardSession(cards, held = true)
            .refresh(fresh, skipped, homeScreen = true, nowMillis = 1_000)
        assertEquals(9_000L, undo.expiresAtMillis)
        assertEquals(cards[0].key, undo.cards[0].key)
        val stillUndo = undo.refresh(fresh, skipped, homeScreen = true, nowMillis = 8_999)
        assertEquals(9_000L, stillUndo.expiresAtMillis) // Rendering must not restart the countdown.
        val restoredProcess = WidgetCardSession.decode(stillUndo.encode())
        val expired = restoredProcess.refresh(fresh, skipped, homeScreen = true, nowMillis = 9_000)
        assertEquals(fresh, expired.cards)
        assertFalse(expired.held)
        assertEquals(0L, expired.expiresAtMillis)
    }

    @Test fun launcherUndoCancelsExpiryAndKeepsTheRestoredCard() {
        val session = WidgetCardSession(cards, held = true, expiresAtMillis = 9_000)
        val restored = session.refresh(cards, cards, homeScreen = true, nowMillis = 2_000)
        assertEquals(0L, restored.expiresAtMillis)
        assertEquals(cards, restored.cards)
        assertTrue(restored.held)
    }

    @Test fun anotherInteractionGivesTheUserTimeBeforeLauncherCardsMove() {
        val session = WidgetCardSession(cards, held = true, expiresAtMillis = 9_000)
            .beginInteraction(nowMillis = 8_000)
        assertEquals(16_000L, session.expiresAtMillis)
        assertFalse(session.hasExpired(9_000)) // A callback for the old deadline cannot clear it.
        assertTrue(session.hasExpired(16_000))
    }

    @Test fun embeddedPanelKeepsSkippedCardsUntilItsExplicitVisitEnds() {
        val skipped = cards.map { it.copy(status = WidgetCardStatus.SKIPPED) }
        val session = WidgetCardSession(cards, held = true)
            .refresh(emptyList(), skipped, homeScreen = false, nowMillis = 1_000)
            .refresh(emptyList(), skipped, homeScreen = false, nowMillis = 90_000)
        assertEquals(skipped, session.cards)
        assertEquals(0L, session.expiresAtMillis)
        assertTrue(session.held)
    }

    @Test fun oldSavedLauncherUndoGetsADeadlineOnItsNextRefresh() {
        val legacy = WidgetCardSession(cards.map { it.copy(status = WidgetCardStatus.SKIPPED) }, true)
            .encode().replace("\"expiresAtMillis\":0,", "")
        val decoded = WidgetCardSession.decode(legacy)
        val refreshed = decoded.refresh(emptyList(), decoded.cards, homeScreen = true, nowMillis = 5_000)
        assertEquals(13_000L, refreshed.expiresAtMillis)
    }

    @Test fun pickerReusesAdjustedAndSkippedCardsWithoutChangingTheirOrderOrUndoDeadline() {
        val displayed = listOf(cards[2].copy(effectiveAt = 900_000),
            cards[0].copy(status = WidgetCardStatus.SKIPPED), cards[3])
        val saved = WidgetCardSession.decode(
            WidgetCardSession(displayed, held = true, expiresAtMillis = 9_000).encode(),
        )
        assertEquals(displayed, saved.cardsForPresentation(8_999))
        assertEquals(9_000L, saved.expiresAtMillis)
        assertNull(saved.cardsForPresentation(9_000)) // Never revive an expired home Undo card.
    }

    @Test fun pickerRequiresFreshDataWhenSessionIsMissingOrAnActiveCardBecomesDue() {
        assertNull(WidgetCardSession().cardsForPresentation(1_000))
        val session = WidgetCardSession(cards, held = true)
        assertEquals(cards, session.cardsForPresentation(59_999))
        assertNull(session.cardsForPresentation(60_000))
    }

    @Test fun homeScreenNeverShowsAHeldCardPastItsTime() {
        // An evening card skipped from the watch: held, then past its time as Unavailable.
        val displayed = listOf(cards[0].copy(status = WidgetCardStatus.UNAVAILABLE), cards[1], cards[2])
        val session = WidgetCardSession(displayed, held = true)
        assertEquals(displayed, session.cardsForPresentation(59_999, homeScreen = true))
        assertNull(session.cardsForPresentation(60_000, homeScreen = true))
        assertEquals(displayed, session.cardsForPresentation(60_000, homeScreen = false)) // a panel keeps it
    }

    @Test fun homeScreenRefreshDropsHeldSkippedAndUnavailableCardsPastTheirTime() {
        val held = WidgetCardSession(listOf(cards[0].copy(status = WidgetCardStatus.SKIPPED), cards[1], cards[2]), held = true)
        val refreshed = held.refresh(fresh = cards.drop(1), refreshedHeld = listOf(
            cards[0].copy(status = WidgetCardStatus.UNAVAILABLE), cards[1], cards[2]), homeScreen = true, nowMillis = 61_000)
        assertEquals(listOf(cards[1], cards[2]), refreshed.cards)
        val panel = held.refresh(fresh = cards.drop(1), refreshedHeld = listOf(
            cards[0].copy(status = WidgetCardStatus.UNAVAILABLE), cards[1], cards[2]), homeScreen = false, nowMillis = 61_000)
        assertEquals(3, panel.cards.size)
    }

    @Test fun panelPickerKeepsItsHeldUndoCardsAndUnavailableTargetsUntilTheVisitEnds() {
        val displayed = listOf(cards[0].copy(status = WidgetCardStatus.SKIPPED),
            cards[1].copy(status = WidgetCardStatus.UNAVAILABLE))
        assertEquals(displayed,
            WidgetCardSession(displayed, held = true).cardsForPresentation(200_000))
        assertNull(WidgetCardSession().cardsForPresentation(200_000))
    }

    @Test fun processRecreationKeepsWhetherEachCardRepeats() {
        val daily = cards[0].copy(nextScheduledAt = cards[0].scheduledAt + 86_400_000L)
        val restored = WidgetCardSession.decode(WidgetCardSession(listOf(daily, cards[1])).encode())
        assertEquals(daily.nextScheduledAt, restored.cards[0].nextScheduledAt)
        assertNull(restored.cards[1].nextScheduledAt)
    }
}
