package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapsuleFinishTest {
    private fun rgb(shade: FloatArray) = CapsuleRamp.argb(shade) and 0xFFFFFF

    private fun hex(r: Int, g: Int, b: Int) = (r shl 16) or (g shl 8) or b

    /** The shades the 2026-10-25 drafts drew, computed by the drafts page's own code. */
    @Test
    fun shadesMatchTheDrafts() {
        class Expected(val mid: Int, val bright: Int, val glint: Int, val deep: Int, val abyss: Int, val night: Int,
            val light: Boolean, val noirUnder: Int)
        val drafts = mapOf(
            0xFF76E6D2.toInt() to Expected(hex(118, 230, 210), hex(186, 255, 241), hex(236, 255, 251), hex(22, 113, 100),
                hex(2, 42, 36), hex(0, 14, 11), true, hex(245, 255, 253)),
            0xFFA8A0FF.toInt() to Expected(hex(168, 160, 255), hex(222, 222, 255), hex(249, 249, 255), hex(78, 62, 156),
                hex(27, 13, 71), hex(8, 0, 34), true, hex(250, 250, 255)),
            0xFFFFB45C.toInt() to Expected(hex(255, 180, 92), hex(255, 235, 213), hex(255, 249, 243), hex(131, 80, 0),
                hex(49, 27, 1), hex(18, 6, 0), true, hex(255, 252, 249)),
            0xFFBF0A30.toInt() to Expected(hex(191, 10, 48), hex(225, 109, 111), hex(230, 179, 177), hex(88, 6, 19),
                hex(31, 0, 3), hex(10, 0, 0), false, hex(251, 235, 235)),
            0xFF7EE8A6.toInt() to Expected(hex(126, 232, 166), hex(199, 254, 216), hex(238, 255, 243), hex(20, 116, 67),
                hex(1, 43, 21), hex(0, 14, 4), true, hex(247, 255, 250)),
            0xFF9AA0A6.toInt() to Expected(hex(154, 160, 166), hex(206, 210, 215), hex(248, 250, 252), hex(69, 74, 80),
                hex(22, 25, 28), hex(4, 6, 7), true, hex(248, 249, 249)),
        )
        for ((color, want) in drafts) {
            val ramp = CapsuleRamp(color)
            val name = Integer.toHexString(color)
            assertEquals("$name mid", want.mid, rgb(ramp.mid))
            assertEquals("$name bright", want.bright, rgb(ramp.bright))
            assertEquals("$name glint", want.glint, rgb(ramp.glint))
            assertEquals("$name deep", want.deep, rgb(ramp.deep))
            assertEquals("$name abyss", want.abyss, rgb(ramp.abyss))
            assertEquals("$name night", want.night, rgb(ramp.night))
            assertEquals("$name light", want.light, ramp.lightMid)
            assertEquals("$name Noir digits", want.noirUnder, CapsuleFinish.NOIR.digits(ramp).under and 0xFFFFFF)
        }
    }

    @Test
    fun digitsAreTheDraftsColours() {
        val amber = CapsuleRamp(0xFFFFB45C.toInt())
        val crimson = CapsuleRamp(0xFFBF0A30.toInt())
        // Champagne: a deep shade under the liquid on a light colour, champagne on a dark one; gold above.
        assertEquals(hex(49, 27, 1), CapsuleFinish.CHAMPAGNE.digits(amber).under and 0xFFFFFF)
        assertEquals(0xFFF7EAD0.toInt(), CapsuleFinish.CHAMPAGNE.digits(crimson).under)
        assertEquals(0xFFECD6A8.toInt(), CapsuleFinish.CHAMPAGNE.digits(amber).above)
        // Noir's white above is at 97%; Frost is white throughout.
        assertEquals(247, CapsuleFinish.NOIR.digits(amber).aboveAlpha)
        assertEquals(0xFFFFFFFF.toInt(), CapsuleFinish.FROST.digits(crimson).under)
        assertEquals(0xFFFFFFFF.toInt(), CapsuleFinish.FROST.digits(crimson).above)
        assertNull(CapsuleFinish.CHAMPAGNE.shadow(amber))
    }

    @Test
    fun onlyTheFinishesHaveOne() {
        assertEquals(CapsuleFinish.NOIR, CapsuleFinish.of(UpNextDesign.CAPSULE_NOIR))
        assertEquals(CapsuleFinish.CHAMPAGNE, CapsuleFinish.of(UpNextDesign.CAPSULE_CHAMPAGNE))
        assertEquals(CapsuleFinish.FROST, CapsuleFinish.of(UpNextDesign.CAPSULE_FROST))
        val others = UpNextDesign.entries - setOf(UpNextDesign.CAPSULE_NOIR, UpNextDesign.CAPSULE_CHAMPAGNE,
            UpNextDesign.CAPSULE_FROST)
        for (design in others) assertNull(design.name, CapsuleFinish.of(design))
    }

    /** Every page's glass and time together stay inside the widget's budget, at any page count. */
    @Test
    fun glassStaysInsideTheBudget() {
        for (density in listOf(2.625f, 3.5f, 2f)) for (share in listOf(1f, 0.7f, 0.49f, 0.25f)) {
            // A Pixel 11 Pro's cap: 1.5 screens of ARGB, of which the pages may use 65%.
            val budget = 1080f * 2410f * 4f * 1.5f * 0.65f * share
            val ink = 2f * (191f * density) * (92f * density)
            val glassPerDensity = 219f * 200f * 4f
            for (pages in 1..20) {
                val units = (0 until pages).map {
                    CapsuleFinish.glassUnit(it, pages, budget, ink, glassPerDensity, density)
                }
                val total = units.sumOf { (ink + it * it * glassPerDensity).toDouble() }
                val even = kotlin.math.sqrt(((budget * 0.96f - pages * ink) / pages / glassPerDensity).coerceAtLeast(0f))
                val floor = minOf(density, even)
                // Inside the budget whenever an even share would be; never softer than an even share would be on page one.
                if (budget * 0.96f >= pages * ink) assertTrue("$density $share $pages: $total > $budget", total <= budget)
                assertTrue("$density $share $pages: first page ${units[0]} < $floor", units[0] >= floor - 1e-4f)
                for (unit in units) assertTrue(unit <= density + 1e-4f)
            }
        }
    }

    @Test
    fun theNextAlarmGetsFullSharpnessOnRohitsPixel() {
        // 20 pages on a Pixel 11 Pro (density 2.625) with his 219 x 200 dp widget.
        val density = 2.625f
        val budget = 1080f * 2410f * 4f * 1.5f * 0.65f
        val ink = 2f * Math.round(191f * density) * Math.round(92f * density)
        val glassPerDensity = 219f * 200f * 4f
        assertEquals(density, CapsuleFinish.glassUnit(0, 20, budget, ink, glassPerDensity, density), 1e-4f)
        assertEquals(density * 0.75f, CapsuleFinish.glassUnit(1, 20, budget, ink, glassPerDensity, density), 1e-4f)
        val later = CapsuleFinish.glassUnit(10, 20, budget, ink, glassPerDensity, density)
        assertTrue("later pages at $later", later >= density * 0.3f && later < density * 0.45f)
    }
}
