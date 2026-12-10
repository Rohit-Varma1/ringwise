package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppThemeConfigurationTest {
    @Test
    fun presetsAlwaysUseTheirReviewedColors() {
        val configuration = AppThemeConfiguration.create(
            preset = AppThemePreset.NEON_BERRY,
            primaryArgb = 0xFF000000,
            accentArgb = 0xFF000000,
        )

        assertEquals(AppThemePreset.NEON_BERRY.primaryArgb, configuration.primaryArgb)
        assertEquals(AppThemePreset.NEON_BERRY.accentArgb, configuration.accentArgb)
    }

    @Test
    fun customColorsRoundTripThroughHexCodec() {
        val primary = AppThemeColorCodec.parse("#E91E63")
        val accent = AppThemeColorCodec.parse("ffea00")

        assertEquals(0xFFE91E63, primary)
        assertEquals(0xFFFFEA00, accent)
        assertEquals("#E91E63", AppThemeColorCodec.format(requireNotNull(primary)))
        assertEquals("#FFEA00", AppThemeColorCodec.format(requireNotNull(accent)))
    }

    @Test
    fun malformedCustomHexIsRejected() {
        assertNull(AppThemeColorCodec.parse("#12345"))
        assertNull(AppThemeColorCodec.parse("pink"))
        assertNull(AppThemeColorCodec.parse("#11223Z"))
    }

    @Test
    fun invalidStoredCustomColorsFallBackSafely() {
        val configuration = AppThemeConfiguration.custom(
            primaryArgb = -1,
            accentArgb = 0x1FFFFFFFF,
        )

        assertEquals(AppThemePreset.CUSTOM.primaryArgb, configuration.primaryArgb)
        assertEquals(AppThemePreset.CUSTOM.accentArgb, configuration.accentArgb)
    }

    @Test
    fun reviewedPresetsUseUniqueOpaqueColorPairs() {
        val reviewed = AppThemePreset.entries.filterNot { it == AppThemePreset.CUSTOM }
        val colorPairs = reviewed.map { it.primaryArgb to it.accentArgb }

        assertEquals(22, reviewed.size)
        assertEquals(reviewed.size, colorPairs.distinct().size)
        assertTrue(
            reviewed.all { preset ->
                preset.primaryArgb ushr 24 == 0xFFL && preset.accentArgb ushr 24 == 0xFFL
            },
        )
    }
}
