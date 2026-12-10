package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetWallpaperHarmonyTest {

    @Test
    fun lightFallbackClassifiesDarkAndLightWallpaperColors() {
        assertEquals(false, isLightOpaqueArgb(0xFF101522L))
        assertEquals(true, isLightOpaqueArgb(0xFFF4F0E8L))
    }

    @Test
    fun blendOpaqueArgb_combinesWallpaperWithSelectedGlass() {
        assertEquals(
            0xFF800080L,
            blendOpaqueArgb(0xFFFF0000L, 0xFF0000FFL, 0.5f),
        )
    }

    @Test
    fun blendOpaqueArgb_clampsTheWallpaperAmount() {
        assertEquals(0xFF123456L, blendOpaqueArgb(0xFF123456L, 0xFFFFFFFFL, -1f))
        assertEquals(0xFFFFFFFFL, blendOpaqueArgb(0xFF123456L, 0xFFFFFFFFL, 2f))
    }
}
