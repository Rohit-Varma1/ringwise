package com.rohitvarma.ringwise.mobile.data

import android.content.Context

data class WakeConfirmationConfiguration(
    val enabled: Boolean,
    val delayMinutes: Int,
    val maxReringAttempts: Int,
) {
    companion object {
        val DEFAULT = WakeConfirmationConfiguration(
            enabled = false,
            delayMinutes = 10,
            maxReringAttempts = 1,
        )

        val SUPPORTED_DELAY_MINUTES = listOf(5, 10, 15, 20, 30)
        val SUPPORTED_RERING_ATTEMPTS = 1..3

        fun create(
            enabled: Boolean,
            delayMinutes: Int,
            maxReringAttempts: Int,
        ) = WakeConfirmationConfiguration(
            enabled = enabled,
            delayMinutes = delayMinutes.takeIf { it in SUPPORTED_DELAY_MINUTES }
                ?: DEFAULT.delayMinutes,
            maxReringAttempts = maxReringAttempts.coerceIn(SUPPORTED_RERING_ATTEMPTS),
        )
    }
}

class WakeConfirmationPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): WakeConfirmationConfiguration = WakeConfirmationConfiguration.create(
        enabled = preferences.getBoolean(KEY_ENABLED, WakeConfirmationConfiguration.DEFAULT.enabled),
        delayMinutes = preferences.getInt(
            KEY_DELAY_MINUTES,
            WakeConfirmationConfiguration.DEFAULT.delayMinutes,
        ),
        maxReringAttempts = preferences.getInt(
            KEY_MAX_RERING_ATTEMPTS,
            WakeConfirmationConfiguration.DEFAULT.maxReringAttempts,
        ),
    )

    fun save(configuration: WakeConfirmationConfiguration) {
        val normalized = WakeConfirmationConfiguration.create(
            enabled = configuration.enabled,
            delayMinutes = configuration.delayMinutes,
            maxReringAttempts = configuration.maxReringAttempts,
        )
        preferences.edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putInt(KEY_DELAY_MINUTES, normalized.delayMinutes)
            .putInt(KEY_MAX_RERING_ATTEMPTS, normalized.maxReringAttempts)
            .apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "wake_confirmation"
        const val KEY_ENABLED = "enabled"
        const val KEY_DELAY_MINUTES = "delay_minutes"
        const val KEY_MAX_RERING_ATTEMPTS = "max_rering_attempts"
    }
}
