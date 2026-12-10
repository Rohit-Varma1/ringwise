package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetHeightPolicyTest {
    @Test
    fun expandedLauncherFitsTwoCompleteRowsButCompactSizeKeepsOne() {
        assertEquals(1, WidgetHeightPolicy.launcherRowCount(95f, 218f, 1f))
        assertEquals(1, WidgetHeightPolicy.launcherRowCount(191f, 218f, 1f))
        assertEquals(2, WidgetHeightPolicy.launcherRowCount(202f, 218f, 1f))
        assertEquals(3, WidgetHeightPolicy.launcherRowCount(310f, 218f, 1f))
    }

    @Test
    fun narrowWidthLargeTextAndExplicitHeightDoNotForceExtraRows() {
        assertEquals(1, WidgetHeightPolicy.launcherRowCount(202f, 180f, 1f))
        assertEquals(1, WidgetHeightPolicy.launcherRowCount(202f, 218f, 1.3f))
        assertEquals(1, WidgetHeightPolicy.launcherRowCount(202f, 218f, 1f, 150f))
        assertEquals(2, WidgetHeightPolicy.launcherRowCount(260f, 280f, 1.3f))
    }

    @Test
    fun freeformHostUsesSeveralFixedHeightCardsInsideATallViewport() {
        assertEquals(
            150f,
            WidgetHeightPolicy.freeformCardHeightDp(
                rawHeightDp = 540f,
                requestedHeightDp = 0f,
            ),
        )
    }

    @Test
    fun freeformHostRespectsExplicitCardHeightAndSmallViewportBounds() {
        assertEquals(
            120f,
            WidgetHeightPolicy.freeformCardHeightDp(
                rawHeightDp = 540f,
                requestedHeightDp = 120f,
            ),
        )
        assertEquals(
            58f,
            WidgetHeightPolicy.freeformCardHeightDp(
                rawHeightDp = 58f,
                requestedHeightDp = 150f,
            ),
        )
    }

    @Test
    fun freeformGlassUsesFullViewportWithoutChangingOrdinaryWidgetGlass() {
        assertEquals(
            540f,
            WidgetHeightPolicy.glassSurfaceHeightDp(
                rawHeightDp = 540f,
                cardHeightDp = 150f,
                freeformHost = true,
            ),
        )
        assertEquals(
            150f,
            WidgetHeightPolicy.glassSurfaceHeightDp(
                rawHeightDp = 540f,
                cardHeightDp = 150f,
                freeformHost = false,
            ),
        )
    }
}
