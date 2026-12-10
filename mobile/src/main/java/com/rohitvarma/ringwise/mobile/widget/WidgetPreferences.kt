package com.rohitvarma.ringwise.mobile.widget

import android.content.Context
import android.content.SharedPreferences

enum class WidgetTintMode {
    MATCH_APP_THEME,
    FROST_WHITE,
    SMOKED_OBSIDIAN,
    CUSTOM,
}

internal data class StoredWidgetAppearance(
    val tintMode: WidgetTintMode,
    val timeAware: Boolean,
)

/**
 * Decodes the persisted appearance while migrating widgets saved with the old PROXIMITY tint.
 * That legacy mode did not remember which base glass the user preferred, so App Theme is the
 * closest visual match while retaining the time-aware behavior.
 */
internal fun decodeWidgetAppearance(
    tintModeName: String?,
    storedTimeAware: Boolean?,
): StoredWidgetAppearance {
    val legacyTimeAware = tintModeName == LEGACY_PROXIMITY_TINT_MODE
    val tintMode = if (legacyTimeAware) {
        WidgetTintMode.MATCH_APP_THEME
    } else {
        runCatching { WidgetTintMode.valueOf(tintModeName.orEmpty()) }
            .getOrDefault(WidgetConfiguration.DEFAULT.tintMode)
    }
    return StoredWidgetAppearance(
        tintMode = tintMode,
        timeAware = storedTimeAware ?: legacyTimeAware,
    )
}

private const val LEGACY_PROXIMITY_TINT_MODE = "PROXIMITY"

/**
 * How the compact widget moves between upcoming alarms.
 *
 * [SWIPE_SCROLL] keeps the ListView: fluid thumb scrolling, but a slow drag can rest between cards.
 * [TAP_FLIP] advances complete pages; taller launcher widgets can show multiple alarm rows.
 */
enum class WidgetNavigationMode {
    SWIPE_SCROLL,
    TAP_FLIP,
}

/**
 * What a tap on a tap-to-flip card's time does (Rohit, 2026-12-07: the big time left little card to flip with).
 * [NEXT_ALARM]: the time flips like the rest of the card and the alarm's name opens the alarm.
 * [EDIT_ALARM]: the time opens the alarm, as it did before.
 */
enum class WidgetTimeTap { NEXT_ALARM, EDIT_ALARM }

enum class WidgetRimMode { AUTO, FIXED, OFF }

/**
 * How an Ringwise Up Next widget lays out its page. Every design shows the same alarms with the same
 * actions (skip/Undo, quick later, the delay picker, time opens the editor, tap to peek); only
 * the arrangement differs. [AGENDA] is the original card with rows.
 */
enum class UpNextDesign {
    AGENDA, FOCUS, NEXT_12_HOURS, TIMELINE, DECK, TODAY, SWIPE_DECK,

    // Art designs: one alarm with a drawn look ([WidgetArt]), each with its own colours ([artSpec]).
    AURORA, TIDE, TICKET, POSTER, NEON, SPLIT_FLAP, CASCADE, FUSE,

    // Art designs with a scene: lights, a line or columns for the alarms after this one.
    BOKEH, METRO, PILLARS,

    // Art designs that draw only the time.
    BLOCK,

    // Art designs built on an object: a leaded window, a glass capsule.
    STAINED_GLASS, CAPSULE,

    // Art designs about the digits themselves: polished metal, two lights.
    CHROME, RIM_LIGHT,

    // Urgency-first designs, sharing the existing art page and occurrence actions.
    HALO_GLASS, COLOR_TIDE, SIGNAL_TILES, ECLIPSE, SILK_CURRENT,

    // Colour-first objects: a grid of tiles, a column that fills, a battery.
    COLOUR_TILES, FILL_COLUMN, BATTERY,

    // Objects in the alarm's colour (2026-10-19): sand that runs, a candle that burns down, lava that
    // rises, and the time itself as a solid.
    HOURGLASS, CANDLE, LAVA_LAMP, SOLID_TIME,

    // Alive designs (2026-10-21): an object that keeps moving on its own. A comet circling the time, a
    // lamp swinging over it, light falling beside stacked digits, a drop running down the glass (shown as
    // Clear water since 2026-11-01: a drop of clear water whose light is the alarm's colour).
    COMET, LANTERN, WATERFALL, DROPLET,

    // Alive designs for a grown-up (2026-10-22): a storm over the time, smoke rising past it.
    STORM, WISP,

    // Capsule's finishes (2026-10-25): smoked glass with white digits, a gold frame round a fizzing liquid,
    // and satin frosted glass. Kept last so saved designs keep their places.
    CAPSULE_NOIR, CAPSULE_CHAMPAGNE, CAPSULE_FROST,

    // Fogged glass (2026-11-01): the card is fogged glass, the time wiped clear in it, a drop clearing a streak.
    FOGGED_GLASS,

    // Brim (2026-11-21): the time blown from clear glass, filling with a glowing liquid as the alarm comes.
    BRIM;

    companion object {
        /**
         * Designs removed on 2026-10-19 (and Signal light), and Noir and Satin on 2026-11-01; a widget saved
         * on one opens as Fill column.
         */
        val REMOVED = setOf("SIGNAL_LIGHT", "PRISM_SLAB", "LED_FIELD", "LIGHTBOX", "SUNSET", "PRISM_VAULT", "GEL",
            "STACKED", "EDGE_LIT", "SPOTLIGHT", "BACKLIT", "FORGE", "STRING_LIGHTS", "NOIR", "SATIN")
    }
}

/**
 * A widget's look and behaviour. The defaults are the look Rohit settled on for his home screen
 * (October 2026): smoked obsidian glass at 64% beside Glassy Health, countdown-only urgency colour
 * so the rim stays a calm teal, 24dp corners, tap to flip, a 2-second Undo and a 5-second peek.
 * Brand-new widgets start from them unless they can copy a widget already on the home screen.
 */
data class WidgetConfiguration(
    val opacity: Float = 0.64f,
    val tintMode: WidgetTintMode = WidgetTintMode.SMOKED_OBSIDIAN,
    /** Adds urgency accents and a closeness meter without replacing the selected base glass. */
    val timeAware: Boolean = true,
    /** Which parts follow the urgency colour while [timeAware] is on. */
    val timeAwareScope: WidgetTimeAwareScope = WidgetTimeAwareScope.COUNTDOWN_ONLY,
    val undoSeconds: Int = 2,
    val undoStyle: WidgetUndoStyle = WidgetUndoStyle.BEAT,
    /** The big time's face on the designs drawn as pictures ([WidgetTimeFont]); the design's own by default. */
    val timeFont: WidgetTimeFont = WidgetTimeFont.DESIGN,
    val urgencyPalette: WidgetUrgencyPalette = WidgetUrgencyPalette(far = 0xFF76E6D2),
    val customTintArgb: Long = 0xFF7CC6FF,
    val specularHighlight: Boolean = true,
    val borderGlow: Boolean = true,
    val borderWidthDp: Float = 1.0f,
    val rimMode: WidgetRimMode = WidgetRimMode.AUTO,
    val rimColorArgb: Long = 0xFF76E6D2,
    val rimWidthDp: Float = 0.93f,
    val cornerRadiusDp: Float = 24f,
    val showCountdown: Boolean = true,
    val showQuickToggle: Boolean = true,
    /** Explicit card height in dp, or 0 to let [WidgetHeightPolicy] grow the card in small steps. */
    val cardHeightDp: Float = 0f,
    /** How much of every extra launcher row the card grows by when [cardHeightDp] is 0. */
    val resizeGrowth: Float = WidgetHeightPolicy.DEFAULT_GROWTH_FRACTION,
    /** Swipe scrolling or tap to flip between upcoming alarms. */
    val navigationMode: WidgetNavigationMode = WidgetNavigationMode.TAP_FLIP,
    /** Tap to flip only: whether the time flips too (the name then opens the alarm) or opens the alarm itself. */
    val timeTap: WidgetTimeTap = WidgetTimeTap.NEXT_ALARM,
    /** Seconds a peeked card stays before sliding back to the next alarm; 0 parks it instead. */
    val peekReturnSeconds: Int = DEFAULT_PEEK_RETURN_SECONDS,
    /** Up Next only: which page design it shows. */
    val upNextDesign: UpNextDesign = UpNextDesign.AGENDA,
    /** Up Next only: the colours chosen for each art design; a design not listed uses its defaults. */
    val artStyles: Map<UpNextDesign, WidgetArtStyle> = emptyMap(),
) {
    /** The look of [design], which must be an art design. */
    fun artStyle(design: UpNextDesign = upNextDesign): WidgetArtStyle =
        artStyles[design] ?: design.artSpec?.default ?: WidgetArtStyle()

    companion object {
        val DEFAULT = WidgetConfiguration()

        const val DEFAULT_PEEK_RETURN_SECONDS = 5
    }
}

class WidgetPreferences(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    /**
     * Up Next always pages by alarm and sizes its own card, so its navigation and card height
     * settings are fixed whatever was stored.
     */
    fun load(appWidgetId: Int): WidgetConfiguration = (if (hasSaved(appWidgetId)) {
        loadStored(appWidgetId)
    } else {
        // A widget that was never configured shows the defaults, not a mix of older fallbacks.
        WidgetConfiguration.DEFAULT
    }).let { config ->
        if (RingwiseWidgetKinds.isUpNext(appContext, appWidgetId)) {
            config.copy(navigationMode = WidgetNavigationMode.TAP_FLIP, cardHeightDp = 0f)
        } else config
    }

    /** True once this widget's settings have been saved at least once. */
    fun hasSaved(appWidgetId: Int): Boolean = prefs.contains(keyPrefix(appWidgetId) + KEY_TINT_MODE)

    private fun loadStored(appWidgetId: Int): WidgetConfiguration {
        val prefix = keyPrefix(appWidgetId)
        val tintModeName = prefs.getString(prefix + KEY_TINT_MODE, WidgetConfiguration.DEFAULT.tintMode.name)
            ?: WidgetConfiguration.DEFAULT.tintMode.name
        val appearance = decodeWidgetAppearance(
            tintModeName = tintModeName,
            storedTimeAware = if (prefs.contains(prefix + KEY_TIME_AWARE)) {
                prefs.getBoolean(prefix + KEY_TIME_AWARE, WidgetConfiguration.DEFAULT.timeAware)
            } else {
                null
            },
        )

        return WidgetConfiguration(
            opacity = prefs.getFloat(prefix + KEY_OPACITY, WidgetConfiguration.DEFAULT.opacity).coerceIn(0.10f, 0.95f),
            tintMode = appearance.tintMode,
            timeAware = appearance.timeAware,
            undoSeconds = WidgetUndoTiming.seconds(prefs.getInt(prefix + "undo_seconds", WidgetUndoTiming.DEFAULT_SECONDS)),
            undoStyle = WidgetUndoStyle.parse(prefs.getString(prefix + "undo_style", null)),
            timeFont = WidgetTimeFont.parse(prefs.getString(prefix + "time_font", null)),
            urgencyPalette = WidgetUrgencyPalette(
                far = if (prefs.contains(prefix + "urgency_far")) prefs.getLong(prefix + "urgency_far", 0) else null,
                later = prefs.getLong(prefix + "urgency_later", 0xFFA8A0FF),
                soon = prefs.getLong(prefix + "urgency_soon", 0xFFFFB45C),
                imminent = prefs.getLong(prefix + "urgency_imminent", 0xFFFF6F61),
            ),
            customTintArgb = prefs.getLong(prefix + KEY_CUSTOM_TINT, WidgetConfiguration.DEFAULT.customTintArgb),
            specularHighlight = prefs.getBoolean(prefix + KEY_SPECULAR, WidgetConfiguration.DEFAULT.specularHighlight),
            borderGlow = prefs.getBoolean(prefix + KEY_BORDER_GLOW, WidgetConfiguration.DEFAULT.borderGlow),
            borderWidthDp = prefs.getFloat(prefix + KEY_BORDER_WIDTH, WidgetConfiguration.DEFAULT.borderWidthDp).coerceIn(0.5f, 2.5f),
            timeAwareScope = runCatching {
                WidgetTimeAwareScope.valueOf(prefs.getString(prefix + KEY_TIME_AWARE_SCOPE, "FULL").orEmpty())
            }.getOrDefault(WidgetTimeAwareScope.FULL),
            rimMode = runCatching {
                WidgetRimMode.valueOf(prefs.getString(prefix + KEY_RIM_MODE, "AUTO").orEmpty())
            }.getOrDefault(WidgetRimMode.AUTO),
            rimColorArgb = prefs.getLong(prefix + KEY_RIM_COLOR, WidgetConfiguration.DEFAULT.rimColorArgb),
            rimWidthDp = prefs.getFloat(prefix + KEY_RIM_WIDTH, WidgetConfiguration.DEFAULT.rimWidthDp).coerceIn(0.5f, 3f),
            cornerRadiusDp = prefs.getFloat(prefix + KEY_CORNER_RADIUS, WidgetConfiguration.DEFAULT.cornerRadiusDp).coerceIn(12f, 36f),
            showCountdown = prefs.getBoolean(prefix + KEY_COUNTDOWN, WidgetConfiguration.DEFAULT.showCountdown),
            showQuickToggle = prefs.getBoolean(prefix + KEY_QUICK_TOGGLE, WidgetConfiguration.DEFAULT.showQuickToggle),
            cardHeightDp = prefs.getFloat(prefix + KEY_CARD_HEIGHT, WidgetConfiguration.DEFAULT.cardHeightDp).coerceIn(0f, MAX_CARD_HEIGHT_DP),
            resizeGrowth = prefs.getFloat(prefix + KEY_RESIZE_GROWTH, WidgetConfiguration.DEFAULT.resizeGrowth)
                .coerceIn(WidgetHeightPolicy.MIN_GROWTH_FRACTION, WidgetHeightPolicy.MAX_GROWTH_FRACTION),
            navigationMode = runCatching {
                WidgetNavigationMode.valueOf(
                    prefs.getString(prefix + KEY_NAVIGATION_MODE, WidgetConfiguration.DEFAULT.navigationMode.name)
                        ?: WidgetConfiguration.DEFAULT.navigationMode.name,
                )
            }.getOrDefault(WidgetConfiguration.DEFAULT.navigationMode),
            timeTap = runCatching {
                WidgetTimeTap.valueOf(prefs.getString(prefix + KEY_TIME_TAP, null) ?: WidgetConfiguration.DEFAULT.timeTap.name)
            }.getOrDefault(WidgetConfiguration.DEFAULT.timeTap),
            peekReturnSeconds = prefs.getInt(prefix + KEY_PEEK_RETURN, WidgetConfiguration.DEFAULT.peekReturnSeconds)
                .coerceIn(0, MAX_PEEK_RETURN_SECONDS),
            upNextDesign = runCatching {
                val saved = prefs.getString(prefix + KEY_UPNEXT_DESIGN, null) ?: UpNextDesign.AGENDA.name
                // A removed design's widget keeps a colour design rather than falling back to Agenda.
                UpNextDesign.valueOf(when (saved) {
                    // Liquid metal was on Rohit's phone for one night (2026-11-20, an unreleased trial he had
                    // removed): his widget was on Hourglass before it, so that is what it opens as. The trial
                    // also kept pictures in the app's cache; they go with it.
                    LIQUID_METAL_TRIAL -> {
                        java.io.File(appContext.cacheDir, "liquid_loops").deleteRecursively()
                        UpNextDesign.HOURGLASS.name
                    }
                    in UpNextDesign.REMOVED -> UpNextDesign.FILL_COLUMN.name
                    else -> saved
                })
            }.getOrDefault(UpNextDesign.AGENDA),
            artStyles = UpNextDesign.entries.mapNotNull { design ->
                val spec = design.artSpec ?: return@mapNotNull null
                val key = prefix + artKey(design)
                if (!prefs.contains(key + "source")) return@mapNotNull null
                val default = spec.default
                design to WidgetArtStyle(
                    source = runCatching { ArtColorSource.valueOf(prefs.getString(key + "source", null).orEmpty()) }
                        .getOrDefault(default.source),
                    color = prefs.getLong(key + "color", default.color),
                    second = prefs.getLong(key + "second", default.second),
                    third = prefs.getLong(key + "third", default.third),
                    strength = prefs.getFloat(key + "strength", default.strength).coerceIn(0f, 1f),
                    hours = prefs.getInt(key + "hours", default.hours).coerceIn(1, 12),
                    seeThrough = prefs.getFloat(key + "see_through", default.seeThrough).coerceIn(0f, 1f),
                    flag = prefs.getBoolean(key + "flag", default.flag),
                )
            }.toMap(),
        )
    }

    fun save(appWidgetId: Int, config: WidgetConfiguration) {
        val prefix = keyPrefix(appWidgetId)
        prefs.edit().apply {
            for ((design, style) in config.artStyles) {
                val key = prefix + artKey(design)
                putString(key + "source", style.source.name)
                putLong(key + "color", style.color)
                putLong(key + "second", style.second)
                putLong(key + "third", style.third)
                putFloat(key + "strength", style.strength.coerceIn(0f, 1f))
                putInt(key + "hours", style.hours.coerceIn(1, 12))
                putFloat(key + "see_through", style.seeThrough.coerceIn(0f, 1f))
                putBoolean(key + "flag", style.flag)
            }
            if (config.urgencyPalette.far == null) remove(prefix + "urgency_far")
            else putLong(prefix + "urgency_far", config.urgencyPalette.far)
            putInt(prefix + "undo_seconds", WidgetUndoTiming.seconds(config.undoSeconds))
            putString(prefix + "undo_style", config.undoStyle.name)
            putString(prefix + "time_font", config.timeFont.name)
            putLong(prefix + "urgency_later", config.urgencyPalette.later)
            putLong(prefix + "urgency_soon", config.urgencyPalette.soon)
            putLong(prefix + "urgency_imminent", config.urgencyPalette.imminent)
        }
            .putFloat(prefix + KEY_OPACITY, config.opacity.coerceIn(0.10f, 0.95f))
            .putString(prefix + KEY_TINT_MODE, config.tintMode.name)
            .putBoolean(prefix + KEY_TIME_AWARE, config.timeAware)
            .putString(prefix + KEY_TIME_AWARE_SCOPE, config.timeAwareScope.name)
            .putLong(prefix + KEY_CUSTOM_TINT, config.customTintArgb)
            .putBoolean(prefix + KEY_SPECULAR, config.specularHighlight)
            .putBoolean(prefix + KEY_BORDER_GLOW, config.borderGlow)
            .putFloat(prefix + KEY_BORDER_WIDTH, config.borderWidthDp)
            .putString(prefix + KEY_RIM_MODE, config.rimMode.name)
            .putLong(prefix + KEY_RIM_COLOR, config.rimColorArgb)
            .putFloat(prefix + KEY_RIM_WIDTH, config.rimWidthDp.coerceIn(0.5f, 3f))
            .putFloat(prefix + KEY_CORNER_RADIUS, config.cornerRadiusDp)
            .putBoolean(prefix + KEY_COUNTDOWN, config.showCountdown)
            .putBoolean(prefix + KEY_QUICK_TOGGLE, config.showQuickToggle)
            .putFloat(prefix + KEY_CARD_HEIGHT, config.cardHeightDp.coerceIn(0f, MAX_CARD_HEIGHT_DP))
            .putFloat(
                prefix + KEY_RESIZE_GROWTH,
                config.resizeGrowth.coerceIn(WidgetHeightPolicy.MIN_GROWTH_FRACTION, WidgetHeightPolicy.MAX_GROWTH_FRACTION),
            )
            .putString(prefix + KEY_NAVIGATION_MODE, config.navigationMode.name)
            .putString(prefix + KEY_TIME_TAP, config.timeTap.name)
            .putInt(prefix + KEY_PEEK_RETURN, config.peekReturnSeconds.coerceIn(0, MAX_PEEK_RETURN_SECONDS))
            .putString(prefix + KEY_UPNEXT_DESIGN, config.upNextDesign.name)
            .apply()
    }

    /**
     * Remembers the smallest height this widget has ever reported, which is one launcher grid row.
     * [WidgetHeightPolicy] uses it as the anchor for its small-step growth.
     */
    fun recordSingleRowHeightDp(appWidgetId: Int, rawHeightDp: Float): Float {
        val prefix = keyPrefix(appWidgetId)
        val stored = prefs.getFloat(prefix + KEY_SINGLE_ROW_HEIGHT, 0f)
        if (rawHeightDp < MIN_PLAUSIBLE_HEIGHT_DP) {
            return stored.takeIf { it > 0f } ?: rawHeightDp
        }
        val next = if (stored <= 0f) rawHeightDp else minOf(stored, rawHeightDp)
        if (next != stored) {
            prefs.edit().putFloat(prefix + KEY_SINGLE_ROW_HEIGHT, next).apply()
        }
        return next
    }

    fun getPageIndex(appWidgetId: Int): Int {
        val prefix = keyPrefix(appWidgetId)
        return prefs.getInt(prefix + KEY_PAGE_INDEX, 0)
    }

    /** Preserve the first visible occurrence as the launcher switches between one/two/three rows. */
    fun pageIndexForRows(appWidgetId: Int, rows: Int): Int {
        val key = keyPrefix(appWidgetId) + KEY_PAGE_ROWS
        val previousRows = prefs.getInt(key, 1).coerceAtLeast(1)
        val page = getPageIndex(appWidgetId) * previousRows / rows.coerceAtLeast(1)
        prefs.edit().putInt(key, rows).apply()
        return page
    }

    fun setPageIndex(appWidgetId: Int, index: Int) {
        val prefix = keyPrefix(appWidgetId)
        prefs.edit().putInt(prefix + KEY_PAGE_INDEX, index.coerceAtLeast(0)).apply()
    }

    /** The line of a pending peek return, kept here so it survives the process being stopped. */
    internal fun peekLineWindow(appWidgetId: Int): WidgetPeekLine.Window? {
        val prefix = keyPrefix(appWidgetId)
        val endsAt = prefs.getLong(prefix + KEY_PEEK_LINE_END, 0L)
        return if (endsAt > 0L) WidgetPeekLine.Window(prefs.getLong(prefix + KEY_PEEK_LINE_START, 0L), endsAt) else null
    }

    internal fun setPeekLineWindow(appWidgetId: Int, window: WidgetPeekLine.Window?) {
        val prefix = keyPrefix(appWidgetId)
        if (window == null) {
            if (!prefs.contains(prefix + KEY_PEEK_LINE_END)) return
            prefs.edit().remove(prefix + KEY_PEEK_LINE_START).remove(prefix + KEY_PEEK_LINE_END).apply()
        } else {
            prefs.edit().putLong(prefix + KEY_PEEK_LINE_START, window.startedAt)
                .putLong(prefix + KEY_PEEK_LINE_END, window.endsAt).apply()
        }
    }

    fun delete(appWidgetId: Int) {
        val prefix = keyPrefix(appWidgetId)
        prefs.edit()
            .apply {
                for (design in UpNextDesign.entries) for (field in ART_FIELDS) remove(prefix + artKey(design) + field)
            }
            .remove(prefix + "undo_seconds").remove(prefix + "undo_style").remove(prefix + "time_font")
            .remove(prefix + "urgency_far").remove(prefix + "urgency_later")
            .remove(prefix + "urgency_soon").remove(prefix + "urgency_imminent")
            .remove(prefix + KEY_OPACITY)
            .remove(prefix + KEY_TINT_MODE)
            .remove(prefix + KEY_TIME_AWARE)
            .remove(prefix + KEY_TIME_AWARE_SCOPE)
            .remove(prefix + KEY_CUSTOM_TINT)
            .remove(prefix + KEY_SPECULAR)
            .remove(prefix + KEY_BORDER_GLOW)
            .remove(prefix + KEY_BORDER_WIDTH)
            .remove(prefix + KEY_RIM_MODE)
            .remove(prefix + KEY_RIM_COLOR)
            .remove(prefix + KEY_RIM_WIDTH)
            .remove(prefix + KEY_CORNER_RADIUS)
            .remove(prefix + KEY_COUNTDOWN)
            .remove(prefix + KEY_QUICK_TOGGLE)
            .remove(prefix + KEY_CARD_HEIGHT)
            .remove(prefix + KEY_RESIZE_GROWTH)
            .remove(prefix + KEY_NAVIGATION_MODE)
            .remove(prefix + KEY_TIME_TAP)
            .remove(prefix + KEY_PEEK_RETURN)
            .remove(prefix + KEY_PEEK_LINE_START)
            .remove(prefix + KEY_PEEK_LINE_END)
            .remove(prefix + KEY_SINGLE_ROW_HEIGHT)
            .remove(prefix + KEY_PAGE_INDEX)
            .remove(prefix + KEY_PAGE_ROWS)
            .remove(prefix + KEY_UPNEXT_DESIGN)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "ringwise_widget_preferences"
        const val LIQUID_METAL_TRIAL = "LIQUID_METAL"
        const val KEY_OPACITY = "opacity"
        const val KEY_TINT_MODE = "tint_mode"
        const val KEY_TIME_AWARE = "time_aware"
        const val KEY_TIME_AWARE_SCOPE = "time_aware_scope"
        const val KEY_CUSTOM_TINT = "custom_tint"
        const val KEY_SPECULAR = "specular"
        const val KEY_BORDER_GLOW = "border_glow"
        const val KEY_BORDER_WIDTH = "border_width"
        const val KEY_RIM_MODE = "rim_mode"
        const val KEY_RIM_COLOR = "rim_color"
        const val KEY_RIM_WIDTH = "rim_width"
        const val KEY_CORNER_RADIUS = "corner_radius"
        const val KEY_COUNTDOWN = "countdown"
        const val KEY_QUICK_TOGGLE = "quick_toggle"
        const val KEY_PAGE_ROWS = "page_rows"
        const val KEY_CARD_HEIGHT = "card_height_dp"
        const val KEY_RESIZE_GROWTH = "resize_growth"
        const val KEY_NAVIGATION_MODE = "navigation_mode"
        const val KEY_TIME_TAP = "time_tap"
        const val KEY_UPNEXT_DESIGN = "upnext_design"
        const val KEY_PEEK_RETURN = "peek_return_seconds"
        const val KEY_PEEK_LINE_START = "peek_line_start"
        const val KEY_PEEK_LINE_END = "peek_line_end"
        const val KEY_SINGLE_ROW_HEIGHT = "single_row_height_dp"
        const val KEY_PAGE_INDEX = "page_index"

        const val MAX_CARD_HEIGHT_DP = 260f
        const val MIN_PLAUSIBLE_HEIGHT_DP = 40f
        const val MAX_PEEK_RETURN_SECONDS = 120

        val ART_FIELDS = listOf("source", "color", "second", "third", "strength", "hours", "flag", "see_through")

        fun artKey(design: UpNextDesign) = "art_${design.name}_"

        fun keyPrefix(appWidgetId: Int) = "widget_${appWidgetId}_"
    }
}
