package com.rohitvarma.ringwise.mobile

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes

/**
 * The Home-screen icons offered in Settings > App icon. Each one is an `.LauncherIcon<suffix>`
 * activity-alias of MainActivity in the manifest; exactly one alias is enabled at a time, and that
 * alias's icon is what the launcher shows. [enabledByDefault] must match the manifest, and the
 * default must be the application icon: notifications and App info always show that one.
 */
internal enum class LauncherIcon(
    val aliasSuffix: String,
    val displayName: String,
    @ColorRes val backgroundColor: Int,
    @DrawableRes val foreground: Int,
    val enabledByDefault: Boolean = false,
) {
    LIME_WAVE("LimeWave", "Lime wave", R.color.ic_launcher_lime_wave_background,
        R.drawable.ic_launcher_lime_wave_foreground, enabledByDefault = true),
    ORIGINAL("Original", "Original", R.color.ic_launcher_background, R.drawable.app_icon_art),
    SUNRISE("Sunrise", "Sunrise", R.color.ic_launcher_sunrise_background, R.drawable.ic_launcher_sunrise_foreground),
    VOICE_RING("VoiceRing", "Voice ring", R.color.ic_launcher_voice_ring_background,
        R.drawable.ic_launcher_voice_ring_foreground),
    NIGHT_MOON("NightMoon", "Night moon", R.color.ic_launcher_night_moon_background,
        R.drawable.ic_launcher_night_moon_foreground),
    TWIN_BELL("TwinBell", "Twin bell", R.color.ic_launcher_twin_bell_background,
        R.drawable.ic_launcher_twin_bell_foreground),
    DAY_NIGHT("DayNight", "Day & night", R.color.ic_launcher_day_night_background,
        R.drawable.ic_launcher_day_night_foreground),
    MOUNTAIN_DAWN("MountainDawn", "Mountains", R.color.ic_launcher_mountain_dawn_background,
        R.drawable.ic_launcher_mountain_dawn_foreground),
    ORANGE_DIAL("OrangeDial", "Orange dial", R.color.ic_launcher_orange_dial_background,
        R.drawable.ic_launcher_orange_dial_foreground),
    ;

    /** Fully qualified alias class, resolved against the manifest namespace like `.MainActivity`. */
    val aliasClassName: String get() = "$ALIAS_PACKAGE.LauncherIcon$aliasSuffix"

    /** Whether the launcher lists this alias for a PackageManager component state. */
    fun isShown(componentState: Int): Boolean = when (componentState) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> enabledByDefault
        else -> false
    }

    companion object {
        /** The manifest namespace; this file lives beside MainActivity in it. */
        private val ALIAS_PACKAGE = LauncherIcon::class.java.name.substringBeforeLast('.')

        val DEFAULT: LauncherIcon = entries.single { it.enabledByDefault }

        /** The icon whose alias is shown; falls back to [DEFAULT] if none (or several) look enabled. */
        fun resolve(componentState: (LauncherIcon) -> Int): LauncherIcon =
            entries.singleOrNull { it.isShown(componentState(it)) } ?: DEFAULT

        /**
         * Component states that show only [chosen], preferring the manifest default so that
         * picking [DEFAULT] returns every alias to its untouched state.
         */
        fun statesFor(chosen: LauncherIcon): Map<LauncherIcon, Int> = entries.associateWith { icon ->
            val show = icon == chosen
            when {
                show == icon.enabledByDefault -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                show -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else -> PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
        }
    }
}

internal object LauncherIconSwitcher {
    fun current(context: Context): LauncherIcon {
        val packageManager = context.packageManager
        return LauncherIcon.resolve { packageManager.getComponentEnabledSetting(component(context, it)) }
    }

    /**
     * Shows [icon] on the Home screen. The new alias is enabled before the others are disabled so
     * the app always has a launcher entry, and DONT_KILL_APP keeps a ringing alarm or sync alive.
     */
    fun apply(context: Context, icon: LauncherIcon) {
        val packageManager = context.packageManager
        LauncherIcon.statesFor(icon).entries
            .sortedByDescending { (candidate, _) -> candidate == icon }
            .forEach { (candidate, state) ->
                packageManager.setComponentEnabledSetting(
                    component(context, candidate),
                    state,
                    PackageManager.DONT_KILL_APP,
                )
            }
    }

    private fun component(context: Context, icon: LauncherIcon) =
        ComponentName(context.packageName, icon.aliasClassName)
}
