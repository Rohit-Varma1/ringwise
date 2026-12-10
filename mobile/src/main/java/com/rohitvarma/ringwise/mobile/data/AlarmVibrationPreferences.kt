package com.rohitvarma.ringwise.mobile.data

import android.content.Context

data class AlarmVibrationConfiguration(
    val enabled: Boolean,
    val pulseMillis: Int,
    val pauseMillis: Int,
    val delayUntilFullVolume: Boolean,
) {
    fun waveformTimings(): LongArray = longArrayOf(0L, pulseMillis.toLong(), pauseMillis.toLong())

    companion object {
        val SUPPORTED_PULSE_MILLIS = listOf(25, 50, 75, 100, 150, 200, 250, 500, 750, 1_000, 1_500, 2_000)
        val SUPPORTED_PAUSE_MILLIS = listOf(250, 500, 750, 1_000, 1_500, 2_000)
        val DEFAULT = AlarmVibrationConfiguration(
            enabled = true,
            pulseMillis = 500,
            pauseMillis = 1_000,
            delayUntilFullVolume = false,
        )

        fun create(
            enabled: Boolean,
            pulseMillis: Int,
            pauseMillis: Int,
            delayUntilFullVolume: Boolean,
        ): AlarmVibrationConfiguration = AlarmVibrationConfiguration(
            enabled = enabled,
            pulseMillis = pulseMillis.takeIf { it in SUPPORTED_PULSE_MILLIS }
                ?: DEFAULT.pulseMillis,
            pauseMillis = pauseMillis.takeIf { it in SUPPORTED_PAUSE_MILLIS }
                ?: DEFAULT.pauseMillis,
            delayUntilFullVolume = delayUntilFullVolume,
        )
    }
}

class AlarmVibrationPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): AlarmVibrationConfiguration = AlarmVibrationConfiguration.create(
        enabled = preferences.getBoolean(KEY_ENABLED, AlarmVibrationConfiguration.DEFAULT.enabled),
        pulseMillis = preferences.getInt(
            KEY_PULSE_MILLIS,
            AlarmVibrationConfiguration.DEFAULT.pulseMillis,
        ),
        pauseMillis = preferences.getInt(
            KEY_PAUSE_MILLIS,
            AlarmVibrationConfiguration.DEFAULT.pauseMillis,
        ),
        delayUntilFullVolume = preferences.getBoolean(
            KEY_DELAY_UNTIL_FULL_VOLUME,
            AlarmVibrationConfiguration.DEFAULT.delayUntilFullVolume,
        ),
    )

    fun save(configuration: AlarmVibrationConfiguration) {
        val normalized = AlarmVibrationConfiguration.create(
            enabled = configuration.enabled,
            pulseMillis = configuration.pulseMillis,
            pauseMillis = configuration.pauseMillis,
            delayUntilFullVolume = configuration.delayUntilFullVolume,
        )
        preferences.edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putInt(KEY_PULSE_MILLIS, normalized.pulseMillis)
            .putInt(KEY_PAUSE_MILLIS, normalized.pauseMillis)
            .putBoolean(KEY_DELAY_UNTIL_FULL_VOLUME, normalized.delayUntilFullVolume)
            .apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "alarm_vibration"
        const val KEY_ENABLED = "enabled"
        const val KEY_PULSE_MILLIS = "pulse_millis"
        const val KEY_PAUSE_MILLIS = "pause_millis"
        const val KEY_DELAY_UNTIL_FULL_VOLUME = "delay_until_full_volume"
    }
}
