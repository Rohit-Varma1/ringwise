package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetCollectionLayoutTest {
    @Test
    fun panelRetainsIndependentRowsAndFullHeightWhileLauncherUsesCompletePages() {
        val panel = layout(height = 546f, freeform = true)
        assertEquals(150f, panel.cardHeightDp)
        assertEquals(546f, panel.surfaceHeightDp)
        assertEquals(1, panel.launcherRows)

        val launcher = layout(height = 202f)
        assertEquals(101f, launcher.cardHeightDp)
        assertEquals(202f, launcher.surfaceHeightDp)
        assertEquals(2, launcher.launcherRows)
    }

    @Test
    fun panelExplicitHeightAndSmallViewportStillUseExistingPolicy() {
        assertEquals(120f, layout(546f, true, WidgetConfiguration(cardHeightDp = 120f)).cardHeightDp)
        assertEquals(58f, layout(58f, true).cardHeightDp)
    }

    @Test
    fun compactAndLegacyLaunchersKeepSingleCardAppearance() {
        assertEquals(95f, layout(95f).surfaceHeightDp)
        val legacy = layout(202f, supportsRowHeight = false)
        assertEquals(1, legacy.launcherRows)
        assertEquals(WidgetHeightPolicy.cardHeightDp(202f, 95f, 0f), legacy.surfaceHeightDp)
    }

    @Test
    fun upNextKeepsOneCardAndFillsTheRestWithRows() {
        // Rohit's Pixel home screen: 218 x 202 dp.
        val upNext = upNext(218f, 202f)
        assertEquals(3, upNext.agendaRows)
        assertEquals(29f, upNext.agendaRowDp)
        assertEquals(103f, upNext.cardHeightDp)
        assertEquals(202f, upNext.surfaceHeightDp)
        assertEquals(1, upNext.launcherRows)
        assertEquals(true, upNext.multipleRows)
    }

    @Test
    fun upNextGivesANarrowCardRoomForItsChipsBelowTheClock() {
        val narrow = upNext(150f, 250f)
        assertEquals(3, narrow.agendaRows)
        assertEquals(151f, narrow.cardHeightDp)
    }

    @Test
    fun upNextTooShortOrWithLargeTextFallsBackToASingleCard() {
        val short = upNext(218f, 120f)
        assertEquals(0, short.agendaRows)
        assertEquals(false, short.multipleRows)
        assertEquals(WidgetHeightPolicy.cardHeightDp(120f, 95f, 0f), short.cardHeightDp)

        assertEquals(0, upNext(218f, 202f, fontScale = 1.3f).agendaRows)
        assertEquals(0, upNext(218f, 202f, freeform = true).agendaRows)
    }

    @Test
    fun designsThatFitThemselvesKeepTheWholeWidgetWithLargeText() {
        for (design in listOf(UpNextDesign.TIMELINE, UpNextDesign.NEXT_12_HOURS, UpNextDesign.DECK, UpNextDesign.TODAY,
            UpNextDesign.SWIPE_DECK) + UpNextDesign.entries.filter { it.art }) {
            val large = upNext(218f, 202f, fontScale = 1.3f, design = design)
            assertEquals(0, large.agendaRows)
            assertEquals(true, large.upNextPages)
            assertEquals(202f, large.cardHeightDp)
            assertEquals(202f, large.surfaceHeightDp)
            assertEquals(true, large.multipleRows)
        }
        // The original design and Focus still need their rows.
        assertEquals(false, upNext(218f, 202f, fontScale = 1.3f, design = UpNextDesign.FOCUS).upNextPages)
        assertEquals(false, upNext(218f, 202f, freeform = true, design = UpNextDesign.TIMELINE).upNextPages)
    }

    private fun layout(
        height: Float,
        freeform: Boolean = false,
        config: WidgetConfiguration = WidgetConfiguration.DEFAULT,
        supportsRowHeight: Boolean = true,
    ) = WidgetCollectionLayout.resolve(218f, height, 95f, 1f, freeform, config, supportsRowHeight)

    private fun upNext(width: Float, height: Float, fontScale: Float = 1f, freeform: Boolean = false,
        design: UpNextDesign = UpNextDesign.AGENDA) =
        WidgetCollectionLayout.resolve(width, height, 95f, fontScale, freeform,
            WidgetConfiguration.DEFAULT.copy(upNextDesign = design), supportsRowHeight = true, upNext = true)
}
