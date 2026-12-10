package com.rohitvarma.ringwise.mobile.widget

import android.content.res.Configuration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetHostOrientationTest {
    private val land = Configuration.ORIENTATION_LANDSCAPE
    private val port = Configuration.ORIENTATION_PORTRAIT

    @Test
    fun phoneWithAutoRotateOffDrawsForItsUprightHomeScreenEvenWhileALandscapeAppIsOpen() {
        // Rohit's Pixel: sw411dp, auto-rotate off.
        assertTrue(WidgetHostOrientation.portrait(land, 411, autoRotate = false))
        assertTrue(WidgetHostOrientation.portrait(port, 411, autoRotate = false))
    }

    @Test
    fun phoneWithAutoRotateOnFollowsItsOrientationSoARotatingHomeScreenKeepsLandscape() {
        assertFalse(WidgetHostOrientation.portrait(land, 411, autoRotate = true))
        assertTrue(WidgetHostOrientation.portrait(port, 411, autoRotate = true))
    }

    @Test
    fun largeScreensFollowTheirOrientation() {
        assertFalse(WidgetHostOrientation.portrait(land, 673, autoRotate = false))
        assertFalse(WidgetHostOrientation.portrait(land, 673, autoRotate = true))
        assertTrue(WidgetHostOrientation.portrait(port, 673, autoRotate = false))
    }

    @Test
    fun unknownWidthCountsAsAPhone() {
        assertTrue(WidgetHostOrientation.portrait(land, Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED,
            autoRotate = false))
    }
}
