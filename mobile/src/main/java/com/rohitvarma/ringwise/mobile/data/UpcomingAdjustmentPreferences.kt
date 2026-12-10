package com.rohitvarma.ringwise.mobile.data

import android.content.Context

class UpcomingAdjustmentPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        FILE_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): Int = normalize(preferences.getInt(KEY_MINUTES, DEFAULT_MINUTES))

    fun save(minutes: Int) {
        preferences.edit().putInt(KEY_MINUTES, normalize(minutes)).apply()
    }

    companion object {
        const val DEFAULT_MINUTES = 10
        val SUPPORTED_MINUTES = listOf(5, 10, 15, 20, 30)

        fun normalize(minutes: Int): Int =
            minutes.takeIf { it in SUPPORTED_MINUTES } ?: DEFAULT_MINUTES

        private const val FILE_NAME = "upcoming_adjustment_preferences"
        private const val KEY_MINUTES = "minutes"
    }
}
