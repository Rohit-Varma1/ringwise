package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetConfigurationTest {

    @Test
    fun defaultConfiguration_isRohitsHomeScreenLook() {
        val config = WidgetConfiguration.DEFAULT

        assertEquals(0.64f, config.opacity, 0.001f)
        assertEquals(WidgetTintMode.SMOKED_OBSIDIAN, config.tintMode)
        assertEquals(true, config.timeAware)
        assertEquals(WidgetTimeAwareScope.COUNTDOWN_ONLY, config.timeAwareScope)
        assertEquals(WidgetRimMode.AUTO, config.rimMode)
        assertEquals(0xFF76E6D2, config.urgencyPalette.far)
        assertEquals(WidgetNavigationMode.TAP_FLIP, config.navigationMode)
        assertEquals(WidgetTimeTap.NEXT_ALARM, config.timeTap)
        assertEquals(2, config.undoSeconds)
        assertEquals(5, config.peekReturnSeconds)
        assertTrue(config.specularHighlight)
        assertTrue(config.borderGlow)
        assertEquals(1.0f, config.borderWidthDp, 0.001f)
        assertEquals(24f, config.cornerRadiusDp, 0.001f)
        assertTrue(config.showCountdown)
        assertTrue(config.showQuickToggle)
    }

    @Test
    fun customConfiguration_preservesCustomValues() {
        val custom = WidgetConfiguration(
            opacity = 0.85f,
            tintMode = WidgetTintMode.CUSTOM,
            timeAware = true,
            customTintArgb = 0xFF50E3C2L,
            specularHighlight = false,
            borderGlow = true,
            borderWidthDp = 2.0f,
            cornerRadiusDp = 32f,
            showCountdown = false,
            showQuickToggle = true,
        )

        assertEquals(0.85f, custom.opacity, 0.001f)
        assertEquals(WidgetTintMode.CUSTOM, custom.tintMode)
        assertEquals(true, custom.timeAware)
        assertEquals(0xFF50E3C2L, custom.customTintArgb)
        assertEquals(false, custom.specularHighlight)
        assertEquals(true, custom.borderGlow)
        assertEquals(2.0f, custom.borderWidthDp, 0.001f)
        assertEquals(32f, custom.cornerRadiusDp, 0.001f)
        assertEquals(false, custom.showCountdown)
        assertEquals(true, custom.showQuickToggle)
    }

    @Test
    fun legacyProximityTint_migratesToAppThemeWithTimeAwareEnabled() {
        val appearance = decodeWidgetAppearance(
            tintModeName = "PROXIMITY",
            storedTimeAware = null,
        )

        assertEquals(WidgetTintMode.MATCH_APP_THEME, appearance.tintMode)
        assertEquals(true, appearance.timeAware)
    }

    @Test
    fun timeAware_isIndependentFromTheSelectedGlassTint() {
        val appearance = decodeWidgetAppearance(
            tintModeName = WidgetTintMode.SMOKED_OBSIDIAN.name,
            storedTimeAware = true,
        )

        assertEquals(WidgetTintMode.SMOKED_OBSIDIAN, appearance.tintMode)
        assertEquals(true, appearance.timeAware)
    }
}
