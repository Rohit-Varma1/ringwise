package com.rohitvarma.ringwise.mobile.widget

import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import kotlin.math.pow
import kotlin.math.roundToInt

data class WidgetWallpaperHarmony(
    val accentArgb: Long,
    val isLight: Boolean,
) {
    companion object {
        /**
         * Reads only Android's system-provided wallpaper palette, never the wallpaper bitmap.
         * Live wallpapers do not always publish WallpaperColors, so Android 12+ falls back to the
         * wallpaper-derived Material You accent that the system has already calculated.
         */
        fun fromSystem(context: Context): WidgetWallpaperHarmony? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
            val wallpaperColors = runCatching {
                WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            }.getOrNull()
            if (wallpaperColors != null) {
                val primaryArgb = wallpaperColors.primaryColor.toArgb().toLong() and 0xFFFFFFFFL
                return WidgetWallpaperHarmony(
                    accentArgb = primaryArgb,
                    isLight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        wallpaperColors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0
                    } else {
                        isLightOpaqueArgb(primaryArgb)
                    },
                )
            }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            return runCatching {
                WidgetWallpaperHarmony(
                    accentArgb = context.getColor(android.R.color.system_accent1_500).toLong() and 0xFFFFFFFFL,
                    isLight = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK !=
                        Configuration.UI_MODE_NIGHT_YES,
                )
            }.getOrNull()
        }
    }
}

/** Android 8.1-11 expose wallpaper colors but not their light/dark hint. */
internal fun isLightOpaqueArgb(argb: Long): Boolean {
    fun linearChannel(shift: Int): Double {
        val encoded = ((argb shr shift) and 0xFF).toDouble() / 255.0
        return if (encoded <= 0.04045) encoded / 12.92 else ((encoded + 0.055) / 1.055).pow(2.4)
    }

    val luminance = 0.2126 * linearChannel(16) +
        0.7152 * linearChannel(8) +
        0.0722 * linearChannel(0)
    return luminance > 0.5
}

/** Blends opaque ARGB colors without depending on Android's graphics runtime in unit tests. */
internal fun blendOpaqueArgb(firstArgb: Long, secondArgb: Long, secondFraction: Float): Long {
    val amount = secondFraction.coerceIn(0f, 1f)
    val first = firstArgb.toInt()
    val second = secondArgb.toInt()

    fun blendedChannel(shift: Int): Long {
        val start = first ushr shift and 0xFF
        val end = second ushr shift and 0xFF
        return (start + (end - start) * amount).roundToInt().coerceIn(0, 255).toLong()
    }

    return 0xFF000000L or
        (blendedChannel(16) shl 16) or
        (blendedChannel(8) shl 8) or
        blendedChannel(0)
}
