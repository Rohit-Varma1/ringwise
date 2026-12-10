package com.rohitvarma.ringwise.mobile.widget

import kotlin.math.pow

/** Null far colour keeps the existing time-of-day/app-theme behaviour. */
data class WidgetUrgencyPalette(
    val far: Long? = null,
    val later: Long = 0xFFA8A0FF,
    val soon: Long = 0xFFFFB45C,
    val imminent: Long = 0xFFFF6F61,
)

internal fun parseWidgetColor(text: String): Long? = text.trim().removePrefix("#")
    .takeIf { it.length == 6 && it.all { char -> char in "0123456789abcdefABCDEF" } }
    ?.toLongOrNull(16)?.or(0xFF000000)

/** Pick the better contrasting text even for a very dark custom capsule. */
internal fun widgetColorText(argb: Long): Int {
    fun channel(shift: Int): Double {
        val value = ((argb shr shift) and 255) / 255.0
        return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
    }
    val luminance = 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    return if (luminance > 0.179) 0xFF10131A.toInt() else 0xFFFFFFFF.toInt()
}

/** Keep dark user colours readable on glass; badges and rims keep the exact RGB. */
internal fun widgetAccentOnGlass(argb: Long): Int {
    if (widgetColorText(argb) != 0xFFFFFFFF.toInt()) return argb.toInt()
    fun channel(shift: Int): Long {
        val value = (argb shr shift) and 255
        return (value + (255 - value) * .45).toLong()
    }
    return (0xFF000000 or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)).toInt()
}

/**
 * Text for a pill tinted with [argb] as translucent glass: the colour lifted toward white, so it
 * stays legible on the dark glass and still reads as that alarm's colour.
 */
internal fun widgetPillTextOnTint(argb: Int): Int {
    fun channel(shift: Int): Int {
        val value = (argb shr shift) and 255
        return (value + (255 - value) * 0.55).toInt().coerceIn(0, 255)
    }
    return (0xFF000000.toInt()) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

/**
 * A dustier urgency colour for the minimal Countdown scope: blended toward a cool grey so each
 * band keeps its hue (coral, amber, periwinkle) without the saturated pop of the full palette.
 */
internal fun widgetMutedAccent(argb: Long): Long {
    fun channel(shift: Int): Long {
        val value = (argb shr shift) and 255
        val grey = (MUTED_ACCENT_GREY shr shift) and 255
        return (value * (1 - MUTED_ACCENT_BLEND) + grey * MUTED_ACCENT_BLEND).toLong().coerceIn(0, 255)
    }
    return 0xFF000000 or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

private const val MUTED_ACCENT_GREY = 0xFF7A808CL
private const val MUTED_ACCENT_BLEND = 0.45
