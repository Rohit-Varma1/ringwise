package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration

/**
 * Up Next's Deck design: the alarm's card in front, lowered by [TOP_DP], with the next two alarms'
 * cards tucked behind it above, each narrower and fainter. The widget's glass takes that shape
 * ([renderGlass]) and the page lays the alarms on it (widget_upnext_deck_page), so both read
 * their geometry from here.
 */
internal object WidgetDeck {
    /** Where the front card starts, and each back card's top and side inset. */
    const val TOP_DP = 37f
    const val BACK_1_TOP_DP = 18f
    const val BACK_1_INSET_DP = 18f
    const val BACK_2_INSET_DP = 36f

    /** The front card without its clock: paddings, header, the clock row's margin, buttons, slack. */
    const val CARD_FIXED_DP = 12f + 24f + 4f + 34f + 12f + 6f

    /** What the delay grid adds when open: its tabs and two chip rows with their margins. */
    const val PICKER_DP = 6f + 24f + 4f + 52f
    const val MIN_CLOCK_SP = 22f
    const val MAX_CLOCK_SP = 46f

    /** Opacity of each back card relative to the front card's glass. */
    private const val BACK_1_OPACITY = 0.78f
    private const val BACK_2_OPACITY = 0.6f

    /** The clock's line height without font padding (a 30sp clock measured 35.3dp). */
    const val CLOCK_LINE_EM = 1.18f

    /**
     * Whether a widget [viewportDp] tall fits the front card with the smallest clock. The glass and
     * the page both ask, with the system [fontScale], so they always agree on the shape.
     */
    fun fits(viewportDp: Float, fontScale: Float): Boolean =
        viewportDp - TOP_DP >= CARD_FIXED_DP + MIN_CLOCK_SP * CLOCK_LINE_EM * fontScale.coerceIn(0.85f, 2.2f)

    /**
     * Whether this widget shows the Swipe deck, Android's own card stack. Its cards are 90% of the
     * stack each way, so the cards behind can show above and to the side.
     */
    fun swipeShown(config: WidgetConfiguration, layout: WidgetCollectionLayout?): Boolean =
        layout != null && layout.upNextPages && config.upNextDesign == UpNextDesign.SWIPE_DECK &&
            config.navigationMode == WidgetNavigationMode.TAP_FLIP

    /** Each card's share of the stack's width and height (StackView's PERSPECTIVE_SHIFT_FACTOR). */
    const val SWIPE_CARD_SHARE = 0.9f

    /**
     * A Swipe deck card's glass on a solid backing in the glass's own base colour. The stack lays
     * its cards over each other, and even the glass's most opaque setting lets the text of the
     * cards behind show through faintly.
     */
    fun solidCard(glass: Bitmap, config: WidgetConfiguration, theme: AppThemeConfiguration, density: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(glass.width, glass.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = (config.cornerRadiusDp * density).coerceAtMost(minOf(glass.width, glass.height) / 2f)
        val tint = when (config.tintMode) {
            WidgetTintMode.MATCH_APP_THEME -> theme.primaryArgb
            WidgetTintMode.FROST_WHITE -> 0xFFFFFFFFL
            WidgetTintMode.SMOKED_OBSIDIAN -> 0xFF141824L
            WidgetTintMode.CUSTOM -> config.customTintArgb
        }.toInt()
        // The same blend the glass's base fill uses, without its translucency.
        val backing = if (config.tintMode == WidgetTintMode.FROST_WHITE) 0xFFE6EEFF.toInt() else {
            fun channel(shift: Int, dark: Int) = (((tint shr shift) and 255) * 0.22f + dark * 0.78f).toInt().coerceIn(0, 255)
            (0xFF shl 24) or (channel(16, 12) shl 16) or (channel(8, 16) shl 8) or channel(0, 28)
        }
        canvas.drawRoundRect(RectF(0f, 0f, glass.width.toFloat(), glass.height.toFloat()), radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = backing })
        canvas.drawBitmap(glass, 0f, 0f, null)
        return bitmap
    }

    /** Whether this widget shows Deck, and so needs its glass in Deck's shape. */
    fun shown(config: WidgetConfiguration, layout: WidgetCollectionLayout?, fontScale: Float): Boolean =
        layout != null && layout.upNextPages && config.upNextDesign == UpNextDesign.DECK &&
            config.navigationMode == WidgetNavigationMode.TAP_FLIP && fits(layout.viewportHeightDp, fontScale)

    /** Cards behind the front one: the next two alarms, wrapping round as flipping does. */
    fun backCards(itemCount: Int): Int = (itemCount - 1).coerceIn(0, 2)

    /** The alarms on the back cards for the one at [position] in front, nearest first. */
    fun backPositions(position: Int, itemCount: Int): List<Int> =
        (1..backCards(itemCount)).map { (position + it) % itemCount }

    /**
     * The widget's glass in Deck's shape: [WidgetGlassRenderer.renderGlassBitmap] for the front
     * card, and the same glass, narrower, fainter and without the coloured rim, for each back card.
     * The back cards are clipped where the front card covers them, so its translucent glass
     * doesn't show their edges through it.
     */
    fun renderGlass(widthPx: Int, heightPx: Int, config: WidgetConfiguration, theme: AppThemeConfiguration,
        density: Float, wallpaperHarmony: WidgetWallpaperHarmony?, proximityAccentArgb: Long?,
        progressFraction: Float?, backCards: Int): Bitmap {
        val topPx = (TOP_DP * density).toInt()
        val front = WidgetGlassRenderer.renderGlassBitmap(widthPx, heightPx - topPx, config, theme, density,
            wallpaperHarmony, proximityAccentArgb, progressFraction)
        val bitmap = Bitmap.createBitmap(widthPx.coerceAtLeast(10), heightPx.coerceAtLeast(10), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = (config.cornerRadiusDp * density).coerceAtMost(minOf(widthPx, heightPx - topPx) / 2f)

        canvas.save()
        canvas.clipOutPath(Path().apply {
            addRoundRect(RectF(0f, topPx.toFloat(), widthPx.toFloat(), heightPx.toFloat()), radius, radius,
                Path.Direction.CW)
        })
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
            color = 0x24FFFFFF
        }
        // Farthest first, so the nearer card sits over it.
        for (card in backCards.coerceIn(0, 2) downTo 1) {
            val inset = (if (card == 2) BACK_2_INSET_DP else BACK_1_INSET_DP) * density
            val top = if (card == 2) 0f else BACK_1_TOP_DP * density
            val cardRadius = config.cornerRadiusDp * (if (card == 2) 0.8f else 0.88f)
            val width = (widthPx - inset * 2).toInt()
            val height = (topPx - top + radius * 2).toInt()
            if (width < 10 || height < 10) continue
            val back = WidgetGlassRenderer.renderGlassBitmap(width, height,
                config.copy(opacity = config.opacity * (if (card == 2) BACK_2_OPACITY else BACK_1_OPACITY),
                    rimMode = WidgetRimMode.OFF, cornerRadiusDp = cardRadius),
                theme, density, wallpaperHarmony)
            canvas.drawBitmap(back, inset, top, null)
            val half = edge.strokeWidth / 2f
            canvas.drawRoundRect(RectF(inset + half, top + half, inset + width - half, top + height - half),
                cardRadius * density, cardRadius * density, edge)
        }
        canvas.restore()
        canvas.drawBitmap(front, 0f, topPx.toFloat(), null)
        return bitmap
    }
}
