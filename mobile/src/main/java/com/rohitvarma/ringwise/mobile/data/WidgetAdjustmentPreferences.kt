package com.rohitvarma.ringwise.mobile.data

import android.content.Context
import androidx.core.content.edit

/** Positive minute amounts; the Earlier picker applies the negative sign when binding actions. */
@ConsistentCopyVisibility
data class WidgetAdjustmentConfiguration private constructor(
    val earlierMinutes: List<Int>,
    val laterMinutes: List<Int>,
    val quickLaterMinutes: Int,
) {
    companion object {
        const val MAX_EARLIER_CHOICES = 4
        /** Two rows of the widget's grid hold seven beside its close chip; a third row adds four. */
        const val MAX_LATER_CHOICES = 11
        /** Long moves Rohit asked for (2026-11-16), added once to a list saved before there was room. */
        val LONG_LATER_MINUTES = listOf(480, 720, 1440)
        const val MAX_MINUTES = 1440
        val DEFAULT = WidgetAdjustmentConfiguration(
            earlierMinutes = listOf(5, 15, 30, 60),
            laterMinutes = listOf(15, 45, 60, 90, 120, 180, 240),
            quickLaterMinutes = 30,
        )

        fun create(
            earlierMinutes: Collection<Int> = DEFAULT.earlierMinutes,
            laterMinutes: Collection<Int> = DEFAULT.laterMinutes,
            quickLaterMinutes: Int = DEFAULT.quickLaterMinutes,
        ): WidgetAdjustmentConfiguration = WidgetAdjustmentConfiguration(
            earlierMinutes = normalize(earlierMinutes, MAX_EARLIER_CHOICES, DEFAULT.earlierMinutes),
            laterMinutes = normalize(laterMinutes, MAX_LATER_CHOICES, DEFAULT.laterMinutes),
            quickLaterMinutes = quickLaterMinutes.takeIf { it in 1..MAX_MINUTES }
                ?: DEFAULT.quickLaterMinutes,
        )

        private fun normalize(values: Collection<Int>, limit: Int, fallback: List<Int>): List<Int> =
            values.filter { it in 1..MAX_MINUTES }.distinct().sorted().take(limit).ifEmpty { fallback }

        fun validChoices(values: List<Int>, limit: Int): Boolean =
            values.size in 1..limit && values.all { it in 1..MAX_MINUTES } &&
                values.distinct().size == values.size
    }
}

class WidgetAdjustmentPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        "widget_adjustment_preferences", Context.MODE_PRIVATE,
    )

    fun load(): WidgetAdjustmentConfiguration {
        addLongLaterChoicesOnce()
        return WidgetAdjustmentConfiguration.create(
            earlierMinutes = readChoices("earlier", WidgetAdjustmentConfiguration.DEFAULT.earlierMinutes),
            laterMinutes = readChoices("later", WidgetAdjustmentConfiguration.DEFAULT.laterMinutes),
            quickLaterMinutes = preferences.getInt("quick_later", WidgetAdjustmentConfiguration.DEFAULT.quickLaterMinutes),
        )
    }

    /**
     * The grid held only seven later choices until 2026-11-16, so a saved list may be full of
     * shorter ones. Adds +8h, +12h and +24h to it once; removing them afterwards sticks.
     */
    private fun addLongLaterChoicesOnce() {
        if (preferences.getBoolean("long_later_added", false)) return
        val saved = preferences.getString("later", null)?.split(',')?.mapNotNull(String::toIntOrNull)
        preferences.edit {
            if (saved != null) {
                putString("later", WidgetAdjustmentConfiguration.create(laterMinutes =
                    saved + WidgetAdjustmentConfiguration.LONG_LATER_MINUTES).laterMinutes.joinToString(","))
            }
            putBoolean("long_later_added", true)
        }
    }

    fun save(configuration: WidgetAdjustmentConfiguration) {
        val normalized = WidgetAdjustmentConfiguration.create(
            configuration.earlierMinutes, configuration.laterMinutes, configuration.quickLaterMinutes,
        )
        preferences.edit {
            putString("earlier", normalized.earlierMinutes.joinToString(","))
            putString("later", normalized.laterMinutes.joinToString(","))
            putInt("quick_later", normalized.quickLaterMinutes)
        }
    }

    private fun readChoices(key: String, fallback: List<Int>): List<Int> =
        preferences.getString(key, null)?.split(',')?.mapNotNull(String::toIntOrNull) ?: fallback
}
