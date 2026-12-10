package com.rohitvarma.ringwise.mobile.data

import android.content.Context

/** How a ringing alarm presents itself. */
enum class RingingPresentationMode {
    /** Full-screen ringing screen, the default. */
    FULL_SCREEN,

    /** Small frosted capsule pinned to the top of the screen. */
    POPUP_CARD,

    /** No takeover at all: a heads-up notification with the snooze and dismiss actions. */
    NOTIFICATION_ONLY,
}

class RingingPresentationPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        FILE_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): RingingPresentationMode {
        val name = preferences.getString(KEY_MODE, null) ?: return DEFAULT
        return runCatching { RingingPresentationMode.valueOf(name) }.getOrDefault(DEFAULT)
    }

    fun save(mode: RingingPresentationMode) {
        preferences.edit().putString(KEY_MODE, mode.name).apply()
    }

    companion object {
        val DEFAULT = RingingPresentationMode.FULL_SCREEN

        private const val FILE_NAME = "ringing_presentation_preferences"
        private const val KEY_MODE = "mode"
    }
}
