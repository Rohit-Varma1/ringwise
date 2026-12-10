package com.rohitvarma.ringwise.mobile.data

import android.content.Context
import java.util.Locale

enum class AppThemePreset(
    val displayName: String,
    val description: String,
    val primaryArgb: Long,
    val accentArgb: Long,
) {
    MIDNIGHT(
        displayName = "Midnight",
        description = "Ringwise's original blue and amber",
        primaryArgb = 0xFF7CC6FF,
        accentArgb = 0xFFFFC857,
    ),
    NEON_BERRY(
        displayName = "Neon Berry",
        description = "Electric pink with a lime spark",
        primaryArgb = 0xFFFF63B7,
        accentArgb = 0xFFC8F560,
    ),
    SUNSET(
        displayName = "Sunset",
        description = "Warm coral and golden yellow",
        primaryArgb = 0xFFFF7A72,
        accentArgb = 0xFFFFD166,
    ),
    OCEAN(
        displayName = "Ocean",
        description = "Bright aqua and seafoam",
        primaryArgb = 0xFF4CC9F0,
        accentArgb = 0xFF72E6B1,
    ),
    FOREST(
        displayName = "Forest",
        description = "Fresh green with warm sunlight",
        primaryArgb = 0xFF69DB9C,
        accentArgb = 0xFFFFC857,
    ),
    AURORA(
        displayName = "Aurora",
        description = "Glowing turquoise and soft violet",
        primaryArgb = 0xFF5EEAD4,
        accentArgb = 0xFFC4B5FD,
    ),
    LAVENDER_HAZE(
        displayName = "Lavender Haze",
        description = "Dreamy lavender with a blush glow",
        primaryArgb = 0xFFB9A7FF,
        accentArgb = 0xFFFF9FD4,
    ),
    ROSE_GOLD(
        displayName = "Rose Gold",
        description = "Polished rose with warm champagne",
        primaryArgb = 0xFFFFA3B8,
        accentArgb = 0xFFF4C27A,
    ),
    CITRUS_POP(
        displayName = "Citrus Pop",
        description = "Juicy orange with an electric lime twist",
        primaryArgb = 0xFFFFA24C,
        accentArgb = 0xFFBDEB67,
    ),
    MIAMI_NIGHTS(
        displayName = "Miami Nights",
        description = "Hot pink with a turquoise afterglow",
        primaryArgb = 0xFFFF5CB6,
        accentArgb = 0xFF4FF0D0,
    ),
    ULTRAVIOLET(
        displayName = "Ultraviolet",
        description = "Electric violet with a crisp cyan spark",
        primaryArgb = 0xFFC084FC,
        accentArgb = 0xFF67E8F9,
    ),
    CHERRY_NOIR(
        displayName = "Cherry Noir",
        description = "Deep ruby with a champagne glow",
        primaryArgb = 0xFFFF6685,
        accentArgb = 0xFFF6C177,
    ),
    EMERALD_LUXE(
        displayName = "Emerald Luxe",
        description = "Jewel emerald with polished gold",
        primaryArgb = 0xFF5EE6A8,
        accentArgb = 0xFFF4C76B,
    ),
    CYBER_LIME(
        displayName = "Cyber Lime",
        description = "Electric lime with a violet pulse",
        primaryArgb = 0xFFC9F35B,
        accentArgb = 0xFFA78BFA,
    ),
    COSMIC_INK("Cosmic Ink", "Nebula glow, starlight and constellations", 0xFFD1B3FF, 0xFF75E2FF),
    RETRO_ARCADE("Retro Arcade", "Neon sunset over a midnight grid", 0xFFFF80C8, 0xFFFFD780),
    JADE_GARDEN("Jade Garden", "Botanical line art in a moonlit garden", 0xFF91E2BD, 0xFFE8C79C),
    PRISM_PARTY("Prism Party", "Playful geometry in coral, lilac and aqua", 0xFFA7C6FF, 0xFFFFAC8C),
    NORTHERN_LIGHTS("Northern Lights", "Aurora ribbons over a polar night", 0xFF7CF5C8, 0xFFB9A3FF),
    SAKURA_NIGHT("Sakura Night", "Blossoms drifting through a plum dusk", 0xFFFFA7C4, 0xFFFFD6A5),
    DEEP_SEA("Deep Sea", "Light rays and rising bubbles in the deep", 0xFF5FD3F3, 0xFF7CF0C0),
    GOLDEN_DUNES("Golden Dunes", "Moonlit dunes under a warm starry sky", 0xFFFFC46B, 0xFFFF9470),
    CUSTOM(
        displayName = "Custom",
        description = "Choose your own primary and accent",
        primaryArgb = 0xFFE91E63,
        accentArgb = 0xFFFFEA00,
    ),
}

data class AppThemeConfiguration(
    val preset: AppThemePreset,
    val primaryArgb: Long,
    val accentArgb: Long,
) {
    companion object {
        val DEFAULT = fromPreset(AppThemePreset.MIDNIGHT)

        fun fromPreset(preset: AppThemePreset): AppThemeConfiguration = AppThemeConfiguration(
            preset = preset,
            primaryArgb = preset.primaryArgb,
            accentArgb = preset.accentArgb,
        )

        fun custom(primaryArgb: Long, accentArgb: Long): AppThemeConfiguration =
            AppThemeConfiguration(
                preset = AppThemePreset.CUSTOM,
                primaryArgb = primaryArgb.asOpaqueColorOr(AppThemePreset.CUSTOM.primaryArgb),
                accentArgb = accentArgb.asOpaqueColorOr(AppThemePreset.CUSTOM.accentArgb),
            )

        fun create(
            preset: AppThemePreset,
            primaryArgb: Long,
            accentArgb: Long,
        ): AppThemeConfiguration = if (preset == AppThemePreset.CUSTOM) {
            custom(primaryArgb, accentArgb)
        } else {
            fromPreset(preset)
        }
    }
}

object AppThemeColorCodec {
    fun parse(value: String): Long? {
        val digits = value.trim().removePrefix("#")
        if (digits.length != 6 || digits.any { !it.isDigit() && it.lowercaseChar() !in 'a'..'f' }) {
            return null
        }
        return digits.toLongOrNull(16)?.let { rgb -> 0xFF000000L or rgb }
    }

    fun format(argb: Long): String = String.format(
        Locale.US,
        "#%06X",
        argb and 0xFFFFFF,
    )
}

class AppThemePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): AppThemeConfiguration {
        val preset = runCatching {
            AppThemePreset.valueOf(
                preferences.getString(KEY_PRESET, AppThemeConfiguration.DEFAULT.preset.name)
                    ?: AppThemeConfiguration.DEFAULT.preset.name,
            )
        }.getOrDefault(AppThemeConfiguration.DEFAULT.preset)
        return AppThemeConfiguration.create(
            preset = preset,
            primaryArgb = preferences.getLong(KEY_PRIMARY, preset.primaryArgb),
            accentArgb = preferences.getLong(KEY_ACCENT, preset.accentArgb),
        )
    }

    fun save(configuration: AppThemeConfiguration) {
        val normalized = AppThemeConfiguration.create(
            preset = configuration.preset,
            primaryArgb = configuration.primaryArgb,
            accentArgb = configuration.accentArgb,
        )
        preferences.edit()
            .putString(KEY_PRESET, normalized.preset.name)
            .putLong(KEY_PRIMARY, normalized.primaryArgb)
            .putLong(KEY_ACCENT, normalized.accentArgb)
            .apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "app_theme"
        const val KEY_PRESET = "preset"
        const val KEY_PRIMARY = "primary_argb"
        const val KEY_ACCENT = "accent_argb"
    }
}

private fun Long.asOpaqueColorOr(fallback: Long): Long =
    takeIf { it in 0xFF000000L..0xFFFFFFFFL } ?: fallback
