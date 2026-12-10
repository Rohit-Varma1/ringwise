package com.rohitvarma.ringwise.mobile.data

import android.content.Context

data class GradualVolumeConfiguration(
    val enabled: Boolean,
    val durationSeconds: Int,
) {
    companion object {
        val DEFAULT = GradualVolumeConfiguration(enabled = true, durationSeconds = 60)
        val SUPPORTED_DURATIONS_SECONDS = listOf(30, 60, 120)

        fun create(enabled: Boolean, durationSeconds: Int): GradualVolumeConfiguration =
            GradualVolumeConfiguration(
                enabled = enabled,
                durationSeconds = durationSeconds.takeIf {
                    it in SUPPORTED_DURATIONS_SECONDS
                } ?: DEFAULT.durationSeconds,
            )
    }
}

class GradualVolumePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): GradualVolumeConfiguration = GradualVolumeConfiguration.create(
        enabled = preferences.getBoolean(KEY_ENABLED, GradualVolumeConfiguration.DEFAULT.enabled),
        durationSeconds = preferences.getInt(
            KEY_DURATION_SECONDS,
            GradualVolumeConfiguration.DEFAULT.durationSeconds,
        ),
    )

    fun save(configuration: GradualVolumeConfiguration) {
        val normalized = GradualVolumeConfiguration.create(
            configuration.enabled,
            configuration.durationSeconds,
        )
        preferences.edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putInt(KEY_DURATION_SECONDS, normalized.durationSeconds)
            .apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "gradual_volume"
        const val KEY_ENABLED = "enabled"
        const val KEY_DURATION_SECONDS = "duration_seconds"
    }
}
