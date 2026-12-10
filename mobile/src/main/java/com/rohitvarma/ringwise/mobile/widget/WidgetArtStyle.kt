package com.rohitvarma.ringwise.mobile.widget

/** Where an art design's main colour comes from. */
enum class ArtColorSource {
    /** Your alarm colours: how close the alarm is. */
    URGENCY,

    /** The alarm's own colour, as on its icon. */
    ALARM,

    /** One colour you pick. */
    CUSTOM,
}

/**
 * One art design's look. Every design reads the same few fields and [ArtStyleSpec] says what each
 * means for it, so a new design needs no new storage.
 */
data class WidgetArtStyle(
    val source: ArtColorSource = ArtColorSource.URGENCY,
    /** The main colour while [source] is [ArtColorSource.CUSTOM]. */
    val color: Long = 0xFF76E6D2,
    val second: Long = 0xFFFFFFFF,
    val third: Long = 0xFF22252C,
    val strength: Float = 0.8f,
    val hours: Int = 4,
    val flag: Boolean = true,
    /**
     * How see-through the design's colour is: 0 is solid, 1 lets nearly all of the glass through.
     * The colour itself stays the same. Offered by the designs that fill an area with colour.
     */
    val seeThrough: Float = 0f,
) {
    /** The colour's opacity for [seeThrough]; it never quite vanishes. */
    val fillAlpha: Float get() = 1f - seeThrough.coerceIn(0f, 1f) * MOST_SEE_THROUGH

    private companion object {
        const val MOST_SEE_THROUGH = 0.85f
    }
}

/** A design's defaults and the settings it offers; a null label hides that setting. */
data class ArtStyleSpec(
    val name: String,
    val default: WidgetArtStyle,
    val colorLabel: String,
    val secondLabel: String? = null,
    val thirdLabel: String? = null,
    val strengthLabel: String? = null,
    val hoursLabel: String? = null,
    val flagLabel: String? = null,
    /** True for a design whose colour fills an area, which can then be made see-through. */
    val seeThrough: Boolean = false,
    /** A line under the [strengthLabel] slider saying what it does, where the label alone does not. */
    val strengthHint: String? = null,
)

/** The settings of an art design, or null for the designs built from the card. */
val UpNextDesign.artSpec: ArtStyleSpec?
    get() = when (this) {
        UpNextDesign.AURORA -> ArtStyleSpec("Aurora", WidgetArtStyle(color = 0xFFA8A0FF),
            colorLabel = "Glow colour", strengthLabel = "Glow strength")
        UpNextDesign.TIDE -> ArtStyleSpec("Tide",
            WidgetArtStyle(source = ArtColorSource.CUSTOM, color = 0xFF4FD6C4, strength = 0.85f),
            colorLabel = "Water colour", strengthLabel = "Water strength", hoursLabel = "Hours to fill")
        UpNextDesign.TICKET -> ArtStyleSpec("Ticket",
            WidgetArtStyle(source = ArtColorSource.CUSTOM, color = 0xFF4FD6C4, second = 0xFF4FD6C4, strength = 0f),
            colorLabel = "Time colour", secondLabel = "Ticket tint", strengthLabel = "Tint strength",
            flagLabel = "Perforation and notches")
        UpNextDesign.POSTER -> ArtStyleSpec("Poster", WidgetArtStyle(color = 0xFFFFB45C),
            colorLabel = "Colon colour", secondLabel = "Digit colour", flagLabel = "Tall condensed digits")
        UpNextDesign.NEON -> ArtStyleSpec("Neon",
            WidgetArtStyle(source = ArtColorSource.CUSTOM, color = 0xFFFF4FA3, second = 0xFF7DEBFF),
            colorLabel = "Tube colour", secondLabel = "Name colour", strengthLabel = "Glow strength")
        UpNextDesign.SPLIT_FLAP -> ArtStyleSpec("Split-flap",
            WidgetArtStyle(source = ArtColorSource.CUSTOM, color = 0xFFFFB45C, second = 0xFFF6F2E6, third = 0xFF262930),
            colorLabel = "Line time colour", secondLabel = "Digit colour", thirdLabel = "Flap colour")
        UpNextDesign.CASCADE -> ArtStyleSpec("Cascade",
            WidgetArtStyle(source = ArtColorSource.CUSTOM, color = 0xFFFFFFFF, strength = 0.6f),
            colorLabel = "Time colour", strengthLabel = "How fast the list fades")
        UpNextDesign.FUSE -> ArtStyleSpec("Fuse", WidgetArtStyle(color = 0xFFFFB45C),
            colorLabel = "Spark colour", hoursLabel = "Hours to burn")
        UpNextDesign.BOKEH -> ArtStyleSpec("Bokeh",
            WidgetArtStyle(source = ArtColorSource.ALARM, color = 0xFF7EE8A6, strength = 0.85f),
            colorLabel = "Front light colour", strengthLabel = "Glow strength", seeThrough = true)
        UpNextDesign.METRO -> ArtStyleSpec("Metro", WidgetArtStyle(source = ArtColorSource.ALARM, color = 0xFF7EE8A6),
            colorLabel = "Line colour", hoursLabel = "Hours the train takes", seeThrough = true)
        UpNextDesign.PILLARS -> ArtStyleSpec("Pillars",
            WidgetArtStyle(source = ArtColorSource.ALARM, color = 0xFF7EE8A6, strength = 0.8f),
            colorLabel = "Next column colour", strengthLabel = "Glow strength", seeThrough = true)
        UpNextDesign.BLOCK -> ArtStyleSpec("Block", WidgetArtStyle(source = ArtColorSource.ALARM, color = 0xFF7EE8A6),
            colorLabel = "Block colour", hoursLabel = "Hours to fill", seeThrough = true)
        UpNextDesign.STAINED_GLASS -> ArtStyleSpec("Stained glass",
            WidgetArtStyle(source = ArtColorSource.ALARM, color = 0xFF7EE8A6),
            colorLabel = "Big pane colour", hoursLabel = "Hours to light up", seeThrough = true)
        UpNextDesign.CAPSULE -> ArtStyleSpec("Capsule",
            WidgetArtStyle(source = ArtColorSource.ALARM, color = 0xFF7EE8A6, strength = 0.8f),
            colorLabel = "Liquid colour", strengthLabel = "Glow strength", hoursLabel = "Hours to fill", seeThrough = true)
        // The finishes start in the urgency colours, as their drafts showed them.
        UpNextDesign.CAPSULE_NOIR -> ArtStyleSpec("Capsule Noir", WidgetArtStyle(strength = 0.8f),
            colorLabel = "Liquid colour", strengthLabel = "Glow strength", hoursLabel = "Hours to fill")
        UpNextDesign.CAPSULE_CHAMPAGNE -> ArtStyleSpec("Capsule Champagne", WidgetArtStyle(strength = 0.8f),
            colorLabel = "Liquid colour", strengthLabel = "Glow strength", hoursLabel = "Hours to fill")
        UpNextDesign.CAPSULE_FROST -> ArtStyleSpec("Capsule Frost", WidgetArtStyle(strength = 0.8f),
            colorLabel = "Liquid colour", strengthLabel = "Glow strength", hoursLabel = "Hours to fill")
        UpNextDesign.CHROME -> ArtStyleSpec("Chrome",
            WidgetArtStyle(source = ArtColorSource.ALARM, color = 0xFFA99BFF, strength = 0.8f),
            colorLabel = "Reflection colour", strengthLabel = "Glow strength", hoursLabel = "Hours to fill")
        UpNextDesign.RIM_LIGHT -> ArtStyleSpec("Rim light",
            WidgetArtStyle(source = ArtColorSource.ALARM, color = 0xFFA99BFF, second = 0xFFFF9D6E, strength = 0.85f),
            colorLabel = "Cool light colour", secondLabel = "Warm light colour", strengthLabel = "Light strength",
            hoursLabel = "Hours to warm")
        UpNextDesign.HALO_GLASS -> ArtStyleSpec("Halo Glass", WidgetArtStyle(),
            colorLabel = "Halo colour", strengthLabel = "Halo strength", hoursLabel = "Hours to brighten", seeThrough = true)
        UpNextDesign.COLOR_TIDE -> ArtStyleSpec("Color Tide", WidgetArtStyle(),
            colorLabel = "Tide colour", strengthLabel = "Light strength", hoursLabel = "Hours to rise", seeThrough = true)
        UpNextDesign.SIGNAL_TILES -> ArtStyleSpec("Signal Tiles", WidgetArtStyle(),
            colorLabel = "Countdown colour", strengthLabel = "Glow strength")
        UpNextDesign.ECLIPSE -> ArtStyleSpec("Eclipse", WidgetArtStyle(),
            colorLabel = "Corona colour", strengthLabel = "Corona strength", hoursLabel = "Hours to brighten", seeThrough = true)
        UpNextDesign.SILK_CURRENT -> ArtStyleSpec("Silk Current", WidgetArtStyle(),
            colorLabel = "Silk colour", strengthLabel = "Silk strength", hoursLabel = "Hours to gather", seeThrough = true)
        UpNextDesign.COLOUR_TILES -> ArtStyleSpec("Colour tiles", WidgetArtStyle(strength = 0.8f),
            colorLabel = "Big tile colour", strengthLabel = "Glow strength", seeThrough = true)
        UpNextDesign.FILL_COLUMN -> ArtStyleSpec("Fill column", WidgetArtStyle(strength = 0.8f),
            colorLabel = "Fill colour", strengthLabel = "Glow strength", hoursLabel = "Hours to fill")
        UpNextDesign.BATTERY -> ArtStyleSpec("Battery", WidgetArtStyle(strength = 0.8f),
            colorLabel = "Cell colour", strengthLabel = "Glow strength", hoursLabel = "Hours in the battery")
        UpNextDesign.HOURGLASS -> ArtStyleSpec("Hourglass", WidgetArtStyle(strength = 0.8f), colorLabel = "Sand colour")
        UpNextDesign.CANDLE -> ArtStyleSpec("Candle", WidgetArtStyle(strength = 0.8f), colorLabel = "Wax colour")
        UpNextDesign.LAVA_LAMP -> ArtStyleSpec("Lava lamp", WidgetArtStyle(strength = 0.8f), colorLabel = "Lava colour")
        UpNextDesign.SOLID_TIME -> ArtStyleSpec("Solid time", WidgetArtStyle(strength = 0.8f), colorLabel = "Digit colour")
        UpNextDesign.COMET -> ArtStyleSpec("Comet", WidgetArtStyle(strength = 0.8f), colorLabel = "Comet colour")
        UpNextDesign.LANTERN -> ArtStyleSpec("Lantern", WidgetArtStyle(strength = 0.8f), colorLabel = "Light colour")
        UpNextDesign.WATERFALL -> ArtStyleSpec("Waterfall", WidgetArtStyle(strength = 0.8f), colorLabel = "Water colour")
        UpNextDesign.DROPLET -> ArtStyleSpec("Clear water", WidgetArtStyle(strength = 0.8f), colorLabel = "Light colour")
        // Frost is the strength slot: its default 80% is the fog as designed (2026-11-02: Rohit wanted the alarm's
        // colour to bleed through more at times, and the glass to show through a little).
        UpNextDesign.FOGGED_GLASS -> ArtStyleSpec("Fogged glass", WidgetArtStyle(strength = 0.8f), colorLabel = "Light colour",
            strengthLabel = "Frost", seeThrough = true,
            strengthHint = "80% is the fog as designed. Lower thins it so the alarm's colour shows through strongly.")
        UpNextDesign.STORM -> ArtStyleSpec("Storm", WidgetArtStyle(strength = 0.8f), colorLabel = "Cloud colour")
        UpNextDesign.BRIM -> ArtStyleSpec("Brim", WidgetArtStyle(strength = 0.8f), colorLabel = "Liquid colour")
        UpNextDesign.WISP -> ArtStyleSpec("Wisp", WidgetArtStyle(strength = 0.8f), colorLabel = "Smoke colour")
        else -> null
    }

/** True for the designs drawn by [WidgetArt] rather than built from the card and rows. */
val UpNextDesign.art: Boolean get() = artSpec != null
