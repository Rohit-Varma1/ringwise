package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetDeckTest {
    @Test
    fun twoCardsSitBehindWhenThereAreEnoughAlarms() {
        assertEquals(0, WidgetDeck.backCards(0))
        assertEquals(0, WidgetDeck.backCards(1))
        assertEquals(1, WidgetDeck.backCards(2))
        assertEquals(2, WidgetDeck.backCards(3))
        assertEquals(2, WidgetDeck.backCards(20))
    }

    @Test
    fun theCardsBehindAreTheNextAlarmsWrappingRoundLikeFlipping() {
        assertEquals(listOf(1, 2), WidgetDeck.backPositions(0, 20))
        assertEquals(listOf(19, 0), WidgetDeck.backPositions(18, 20))
        assertEquals(listOf(0, 1), WidgetDeck.backPositions(19, 20))
        // With two alarms the one behind is the other one; with one there is nothing behind.
        assertEquals(listOf(0), WidgetDeck.backPositions(1, 2))
        assertEquals(emptyList<Int>(), WidgetDeck.backPositions(0, 1))
    }

    @Test
    fun rohitsWidgetFitsEvenWithLargeText() {
        assertTrue(WidgetDeck.fits(201f, 1f))
        assertTrue(WidgetDeck.fits(201f, 1.3f))
        // The front card needs its header, the smallest clock and the buttons under the deck.
        val shortest = WidgetDeck.TOP_DP + WidgetDeck.CARD_FIXED_DP + WidgetDeck.MIN_CLOCK_SP * WidgetDeck.CLOCK_LINE_EM
        assertTrue(WidgetDeck.fits(shortest + 0.5f, 1f))
        assertFalse(WidgetDeck.fits(shortest - 0.5f, 1f))
    }

    @Test
    fun theGlassTakesDecksShapeOnlyWhenTheDeckIsShown() {
        val deck = WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.DECK)
        fun layout(height: Float, upNextPages: Boolean = true) = WidgetCollectionLayout(218f, height, height, height,
            launcherRows = 1, freeformHost = false, upNextPages = upNextPages)
        assertTrue(WidgetDeck.shown(deck, layout(201f), 1f))
        assertFalse(WidgetDeck.shown(deck, layout(201f, upNextPages = false), 1f))
        assertFalse(WidgetDeck.shown(deck, layout(120f), 1f))
        assertFalse(WidgetDeck.shown(deck, null, 1f))
        assertFalse(WidgetDeck.shown(WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.TIMELINE),
            layout(201f), 1f))
    }

    @Test
    fun theStackReplacesTheFlipperOnlyForTheSwipeDeck() {
        val swipe = WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.SWIPE_DECK)
        val page = WidgetCollectionLayout(218f, 201f, 201f, 201f, launcherRows = 1, freeformHost = false,
            upNextPages = true)
        assertTrue(WidgetDeck.swipeShown(swipe, page))
        assertFalse(WidgetDeck.swipeShown(swipe, page.copy(upNextPages = false)))
        assertFalse(WidgetDeck.swipeShown(swipe, null))
        assertFalse(WidgetDeck.swipeShown(WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.DECK), page))
        // The original Deck shapes the widget's glass; the Swipe deck's cards carry their own.
        assertFalse(WidgetDeck.shown(swipe, page, 1f))
    }
}
