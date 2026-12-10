package com.rohitvarma.ringwise.mobile.data

import android.content.Context
import java.time.Duration

data class RingingTimeoutConfiguration(
    val minutes: Int,
) {
    val duration: Duration
        get() = Duration.ofMinutes(minutes.toLong())

    companion object {
        val SUPPORTED_MINUTES = listOf(2, 3, 5, 6, 10, 15, 30)
        val DEFAULT = RingingTimeoutConfiguration(minutes = 5)

        fun create(minutes: Int): RingingTimeoutConfiguration = RingingTimeoutConfiguration(
            minutes = minutes.takeIf { it in SUPPORTED_MINUTES } ?: DEFAULT.minutes,
        )
    }
}

class RingingTimeoutPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): RingingTimeoutConfiguration = RingingTimeoutConfiguration.create(
        preferences.getInt(KEY_MINUTES, RingingTimeoutConfiguration.DEFAULT.minutes),
    )

    fun save(configuration: RingingTimeoutConfiguration) {
        preferences.edit()
            .putInt(KEY_MINUTES, RingingTimeoutConfiguration.create(configuration.minutes).minutes)
            .apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "ringing_timeout"
        const val KEY_MINUTES = "minutes"
    }
}
