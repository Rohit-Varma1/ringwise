package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetArtTest {
    @Test
    fun removedDesignsAreGoneAndListedForTheFallback() {
        // Noir and Satin were removed on 2026-11-01; a widget saved on one must open as Fill column.
        val names = UpNextDesign.entries.map { it.name }.toSet()
        assertTrue(UpNextDesign.REMOVED.containsAll(setOf("NOIR", "SATIN")))
        for (removed in UpNextDesign.REMOVED) assertFalse(removed, removed in names)
    }

    @Test
    fun onlyTheArtDesignsHaveStyles() {
        val art = setOf(UpNextDesign.AURORA, UpNextDesign.TIDE, UpNextDesign.TICKET, UpNextDesign.POSTER,
            UpNextDesign.NEON, UpNextDesign.SPLIT_FLAP, UpNextDesign.CASCADE, UpNextDesign.FUSE,
            UpNextDesign.BOKEH, UpNextDesign.METRO, UpNextDesign.PILLARS, UpNextDesign.BLOCK,
            UpNextDesign.STAINED_GLASS, UpNextDesign.CAPSULE, UpNextDesign.CHROME, UpNextDesign.RIM_LIGHT,
            UpNextDesign.HALO_GLASS, UpNextDesign.COLOR_TIDE, UpNextDesign.SIGNAL_TILES,
            UpNextDesign.ECLIPSE, UpNextDesign.SILK_CURRENT, UpNextDesign.COLOUR_TILES,
            UpNextDesign.FILL_COLUMN, UpNextDesign.BATTERY, UpNextDesign.HOURGLASS, UpNextDesign.CANDLE,
            UpNextDesign.LAVA_LAMP, UpNextDesign.SOLID_TIME, UpNextDesign.COMET, UpNextDesign.LANTERN,
            UpNextDesign.WATERFALL, UpNextDesign.DROPLET, UpNextDesign.STORM,
            UpNextDesign.WISP, UpNextDesign.CAPSULE_NOIR, UpNextDesign.CAPSULE_CHAMPAGNE, UpNextDesign.CAPSULE_FROST,
            UpNextDesign.FOGGED_GLASS, UpNextDesign.BRIM)
        for (design in UpNextDesign.entries) {
            assertEquals(design.name, design in art, design.art)
            if (design in art) assertNotNull(design.artSpec) else assertNull(design.artSpec)
        }
    }

    @Test
    fun aDesignUsesItsDefaultsUntilItsStyleIsChanged() {
        val config = WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.NEON)
        assertEquals(UpNextDesign.NEON.artSpec!!.default, config.artStyle())
        val mine = config.artStyle().copy(color = 0xFF00FF00, source = ArtColorSource.CUSTOM)
        val changed = config.copy(artStyles = mapOf(UpNextDesign.NEON to mine))
        assertEquals(mine, changed.artStyle())
        // Another design's colours are untouched.
        assertEquals(UpNextDesign.TIDE.artSpec!!.default, changed.artStyle(UpNextDesign.TIDE))
    }

    @Test
    fun progressFillsOverTheChosenHours() {
        assertEquals(0f, WidgetArt.progress(240, 4), 0.001f)
        assertEquals(0f, WidgetArt.progress(600, 4), 0.001f)
        assertEquals(0.5f, WidgetArt.progress(120, 4), 0.001f)
        assertEquals(1f, WidgetArt.progress(0, 4), 0.001f)
        assertEquals(1f, WidgetArt.progress(-5, 4), 0.001f)
        // A one-hour window is still empty two hours out.
        assertEquals(0f, WidgetArt.progress(120, 1), 0.001f)
        assertEquals(0.3f, WidgetArt.progress(42, 1), 0.001f)
    }

    @Test
    fun cascadeFadesEachLineMoreAndNeverToNothing() {
        assertEquals(1f, WidgetArt.cascadeAlpha(0, 0f), 0.001f)
        assertEquals(1f, WidgetArt.cascadeAlpha(1, 0f), 0.001f)
        assertTrue(WidgetArt.cascadeAlpha(0, 0.6f) > WidgetArt.cascadeAlpha(1, 0.6f))
        assertEquals(0.2f, WidgetArt.cascadeAlpha(1, 1f), 0.001f)
    }

    @Test
    fun artNeedsRoomAndALittleMoreWithLargeText() {
        assertTrue(WidgetArt.fits(218f, 201f, 1f))
        assertTrue(WidgetArt.fits(218f, 201f, 1.3f))
        assertFalse(WidgetArt.fits(218f, 120f, 1f))
        assertFalse(WidgetArt.fits(150f, 201f, 1f))
        assertTrue(WidgetArt.fits(218f, 170f, 1f))
        assertFalse(WidgetArt.fits(218f, 170f, 2f))
    }

    @Test
    fun onlyAPerforatedTicketNotchesItsGlass() {
        val layout = WidgetCollectionLayout(218f, 201f, 201f, 201f, launcherRows = 1, freeformHost = false,
            upNextPages = true)
        val ticket = WidgetConfiguration.DEFAULT.copy(upNextDesign = UpNextDesign.TICKET)
        assertTrue(WidgetArt.ticketNotched(ticket, layout, 1f))
        val plain = ticket.copy(artStyles = mapOf(UpNextDesign.TICKET to ticket.artStyle().copy(flag = false)))
        assertFalse(WidgetArt.ticketNotched(plain, layout, 1f))
        assertFalse(WidgetArt.ticketNotched(ticket.copy(upNextDesign = UpNextDesign.POSTER), layout, 1f))
        assertFalse(WidgetArt.ticketNotched(ticket, layout.copy(upNextPages = false), 1f))
        assertFalse(WidgetArt.ticketNotched(ticket, null, 1f))
    }

    @Test
    fun seeThroughKeepsSomeColourEvenAtItsMost() {
        assertEquals(1f, WidgetArtStyle(seeThrough = 0f).fillAlpha, 0.001f)
        assertEquals(0.15f, WidgetArtStyle(seeThrough = 1f).fillAlpha, 0.001f)
        assertEquals(0.15f, WidgetArtStyle(seeThrough = 7f).fillAlpha, 0.001f)
    }

    @Test
    fun textOnASeeThroughColourIsChosenForHowItLooksOnTheGlass() {
        val amber = 0xFFFFB45C.toInt()
        val dark = 0xFF10131A.toInt()
        val white = 0xFFFFFFFF.toInt()
        // Solid amber takes dark text.
        assertEquals(dark, widgetColorText(WidgetArt.overGlass(amber, 1f).toLong() and 0xFFFFFFFFL))
        // Mostly see-through, it is a dark brown on the glass and takes white.
        assertEquals(white, widgetColorText(WidgetArt.overGlass(amber, 0.2f).toLong() and 0xFFFFFFFFL))
        // The colour is not changed, only how much of the glass shows through it.
        assertEquals(amber, WidgetArt.overGlass(amber, 1f))
    }

    @Test
    fun behindTheOpenDelayGridAColourIsDarkEnoughForItsOwnTextAndForWhite() {
        // Rohit's Block: amber fill, with the grid's options in the same amber and its tabs in white.
        val amber = 0xFFFFB45C.toInt()
        val behindGrid = WidgetArt.overGlass(amber, 0.22f)
        assertEquals(0xFFFFFFFF.toInt(), widgetColorText(behindGrid.toLong() and 0xFFFFFFFFL))
        fun luminance(argb: Int): Double {
            fun channel(shift: Int): Double {
                val value = ((argb shr shift) and 255) / 255.0
                return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
            }
            return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
        }
        // Amber text on it clears the 4.5:1 that small text needs; on solid amber it was 1:1.
        assertTrue((luminance(amber) + 0.05) / (luminance(behindGrid) + 0.05) > 4.5)
    }

    @Test
    fun theDesignsThatFillAnAreaWithColourCanBeSeeThrough() {
        val filled = setOf(UpNextDesign.BLOCK, UpNextDesign.BOKEH, UpNextDesign.PILLARS,
            UpNextDesign.METRO, UpNextDesign.STAINED_GLASS, UpNextDesign.CAPSULE,
            UpNextDesign.HALO_GLASS, UpNextDesign.COLOR_TIDE, UpNextDesign.ECLIPSE,
            UpNextDesign.SILK_CURRENT, UpNextDesign.COLOUR_TILES,
            // Its coloured glass under the fog (2026-11-02).
            UpNextDesign.FOGGED_GLASS)
        for (design in UpNextDesign.entries) {
            design.artSpec?.let { spec ->
                assertEquals(design.name, design in filled, spec.seeThrough)
                assertEquals(design.name, 0f, spec.default.seeThrough, 0f)
            }
        }
    }
}
