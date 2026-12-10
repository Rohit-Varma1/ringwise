package com.rohitvarma.ringwise.mobile.data

import android.content.Context

class SnoozeConfiguration private constructor(
    val choices: List<Int>,
    val lastUsedMinutes: Int?,
    /** Null means unlimited snoozes for each scheduled occurrence. */
    val maxSnoozes: Int?,
) {
    fun canSnooze(snoozeCount: Int): Boolean = maxSnoozes == null || snoozeCount < maxSnoozes

    companion object {
        const val MIN_CHOICES = 2
        const val MAX_CHOICES = 12
        const val MIN_MAX_SNOOZES = 1
        const val MAX_MAX_SNOOZES = 99
        val DEFAULT_CHOICES = listOf(5, 10, 15, 20, 30)
        val SUPPORTED_CHOICES = listOf(5, 10, 15, 20, 30, 45, 60)
        val QUICK_MAX_SNOOZES = listOf(1, 2, 3, 5, 10)

        fun create(
            choices: Collection<Int>,
            lastUsedMinutes: Int? = null,
            maxSnoozes: Int? = null,
        ): SnoozeConfiguration {
            val normalized = choices
                .asSequence()
                .filter { it in 1..180 }
                .distinct()
                .take(MAX_CHOICES)
                .sorted()
                .toList()
                .ifEmpty { DEFAULT_CHOICES }
            return SnoozeConfiguration(
                choices = normalized,
                lastUsedMinutes = lastUsedMinutes?.takeIf { it in normalized },
                maxSnoozes = maxSnoozes?.takeIf { it in MIN_MAX_SNOOZES..MAX_MAX_SNOOZES },
            )
        }
    }
}

class SnoozePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        FILE_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): SnoozeConfiguration {
        val choices = preferences.getString(KEY_CHOICES, null)
            ?.split(',')
            ?.mapNotNull(String::toIntOrNull)
            ?: SnoozeConfiguration.DEFAULT_CHOICES
        val lastUsed = preferences.getInt(KEY_LAST_USED, NO_LAST_USED)
            .takeUnless { it == NO_LAST_USED }
        val maxSnoozes = preferences.getInt(KEY_MAX_SNOOZES, UNLIMITED_SNOOZES)
            .takeUnless { it == UNLIMITED_SNOOZES }
        return SnoozeConfiguration.create(choices, lastUsed, maxSnoozes)
    }

    fun saveChoices(choices: Collection<Int>) {
        val current = load()
        val updated = SnoozeConfiguration.create(
            choices,
            current.lastUsedMinutes,
            current.maxSnoozes,
        )
        save(updated)
    }

    fun save(configuration: SnoozeConfiguration) {
        val normalized = SnoozeConfiguration.create(
            configuration.choices,
            configuration.lastUsedMinutes,
            configuration.maxSnoozes,
        )
        preferences.edit()
            .putString(KEY_CHOICES, normalized.choices.joinToString(","))
            .apply {
                normalized.lastUsedMinutes?.let { putInt(KEY_LAST_USED, it) }
                    ?: remove(KEY_LAST_USED)
                normalized.maxSnoozes?.let { putInt(KEY_MAX_SNOOZES, it) }
                    ?: remove(KEY_MAX_SNOOZES)
            }
            .apply()
    }

    fun recordUsed(minutes: Int) {
        val configuration = load()
        if (minutes !in configuration.choices) return
        preferences.edit().putInt(KEY_LAST_USED, minutes).apply()
    }

    companion object {
        private const val FILE_NAME = "snooze_preferences"
        private const val KEY_CHOICES = "choices"
        private const val KEY_LAST_USED = "last_used"
        private const val KEY_MAX_SNOOZES = "max_snoozes"
        private const val NO_LAST_USED = -1
        private const val UNLIMITED_SNOOZES = -1
    }
}
