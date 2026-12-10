package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.*
import org.junit.Test

class WidgetUrgencyPaletteTest {
    @Test fun customColoursRespectEveryBoundaryAndAutomaticFarBand() {
        val palette = WidgetUrgencyPalette(null, 1, 2, 3)
        listOf(15L to 3L, 16L to 2L, 60L to 2L, 61L to 1L, 240L to 1L).forEach { (minutes, expected) ->
            assertEquals(expected, WidgetProximityStyle.accentArgb(minutes, 4, 12, palette))
        }
        assertEquals(4L, WidgetProximityStyle.accentArgb(241, 4, 12, palette))
        assertEquals(5L, WidgetProximityStyle.accentArgb(241, 4, 12, palette.copy(far = 5)))
    }
    @Test fun hexInputIsOpaqueAndRejectsMalformedColours() {
        assertEquals(0xFF76E6D2, parseWidgetColor("#76e6d2"))
        listOf("", "FFF", "1234567", "00GG00").forEach { assertNull(parseWidgetColor(it)) }
        assertEquals(0xFFFFFFFF.toInt(), widgetColorText(0xFF000000))
        assertEquals(0xFF10131A.toInt(), widgetColorText(0xFFFFFFFF))
    }

    @Test
    fun mutedAccentKeepsEachBandsHueButSoftensIt() {
        assertEquals(0xFFC37674, widgetMutedAccent(0xFFFF6F61)) // coral -> dusty rose
        assertEquals(0xFFC39C71, widgetMutedAccent(0xFFFFB45C)) // amber -> muted gold
        assertEquals(0xFF9391CB, widgetMutedAccent(0xFFA8A0FF)) // periwinkle -> soft lavender
    }
}
