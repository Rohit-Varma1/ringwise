package com.rohitvarma.ringwise.mobile.data

import android.content.Context
import android.media.RingtoneManager
import android.net.Uri

enum class AlarmSoundType {
    ALARM,
    RINGTONE,
    ;

    val androidType: Int
        get() = when (this) {
            ALARM -> RingtoneManager.TYPE_ALARM
            RINGTONE -> RingtoneManager.TYPE_RINGTONE
        }

    val displayName: String
        get() = when (this) {
            ALARM -> "Alarm"
            RINGTONE -> "Ringtone"
        }
}

data class AlarmSoundConfiguration(
    val type: AlarmSoundType,
    val uriString: String?,
    val useSystemVolume: Boolean,
    val volumePercent: Int,
    val enabled: Boolean = true,
) {
    val selectedUri: Uri?
        get() = uriString?.takeIf(String::isNotBlank)?.let(Uri::parse)

    companion object {
        const val MIN_VOLUME_PERCENT = 1
        const val MAX_VOLUME_PERCENT = 100
        const val MAX_URI_LENGTH = 4_096

        val DEFAULT = AlarmSoundConfiguration(
            type = AlarmSoundType.ALARM,
            uriString = null,
            useSystemVolume = true,
            volumePercent = 100,
        )

        fun create(
            type: AlarmSoundType,
            uriString: String?,
            useSystemVolume: Boolean,
            volumePercent: Int,
            enabled: Boolean = true,
        ): AlarmSoundConfiguration = AlarmSoundConfiguration(
            enabled = enabled,
            type = type,
            uriString = uriString?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_URI_LENGTH),
            useSystemVolume = useSystemVolume,
            volumePercent = volumePercent.coerceIn(MIN_VOLUME_PERCENT, MAX_VOLUME_PERCENT),
        )
    }
}

class AlarmSoundPreferences(context: Context) {
    private val applicationContext = context.applicationContext
    private val preferences = applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): AlarmSoundConfiguration {
        val type = runCatching {
            AlarmSoundType.valueOf(
                preferences.getString(KEY_TYPE, AlarmSoundConfiguration.DEFAULT.type.name)
                    ?: AlarmSoundConfiguration.DEFAULT.type.name,
            )
        }.getOrDefault(AlarmSoundConfiguration.DEFAULT.type)
        return AlarmSoundConfiguration.create(
            enabled = preferences.getBoolean(KEY_ENABLED, AlarmSoundConfiguration.DEFAULT.enabled),
            type = type,
            uriString = preferences.getString(KEY_URI, null),
            useSystemVolume = preferences.getBoolean(
                KEY_USE_SYSTEM_VOLUME,
                AlarmSoundConfiguration.DEFAULT.useSystemVolume,
            ),
            volumePercent = preferences.getInt(
                KEY_VOLUME_PERCENT,
                AlarmSoundConfiguration.DEFAULT.volumePercent,
            ),
        )
    }

    fun save(configuration: AlarmSoundConfiguration) {
        val normalized = AlarmSoundConfiguration.create(
            enabled = configuration.enabled,
            type = configuration.type,
            uriString = configuration.uriString,
            useSystemVolume = configuration.useSystemVolume,
            volumePercent = configuration.volumePercent,
        )
        preferences.edit()
            .putBoolean(KEY_ENABLED, normalized.enabled)
            .putString(KEY_TYPE, normalized.type.name)
            .putString(KEY_URI, normalized.uriString)
            .putBoolean(KEY_USE_SYSTEM_VOLUME, normalized.useSystemVolume)
            .putInt(KEY_VOLUME_PERCENT, normalized.volumePercent)
            .apply()
    }

    fun displayTitle(configuration: AlarmSoundConfiguration): String {
        val uri = configuration.selectedUri
            ?: RingtoneManager.getDefaultUri(configuration.type.androidType)
        return runCatching {
            uri?.let { RingtoneManager.getRingtone(applicationContext, it) }
                ?.getTitle(applicationContext)
        }.getOrNull()?.takeIf(String::isNotBlank)
            ?: "Default ${configuration.type.displayName.lowercase()}"
    }

    private companion object {
        const val PREFERENCES_NAME = "alarm_sound"
        const val KEY_ENABLED = "enabled"
        const val KEY_TYPE = "type"
        const val KEY_URI = "uri"
        const val KEY_USE_SYSTEM_VOLUME = "use_system_volume"
        const val KEY_VOLUME_PERCENT = "volume_percent"
    }
}
