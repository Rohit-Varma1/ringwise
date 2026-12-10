package com.rohitvarma.ringwise.mobile.announcement

import android.content.Context

internal class AnnouncementPreferences(context: Context) {
    val store = context.applicationContext.getSharedPreferences("alarm_announcement", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = store.getBoolean("enabled", false)
        set(value) { store.edit().putBoolean("enabled", value).apply() }
    var automationAllowed: Boolean
        get() = store.getBoolean("automation_allowed", false)
        set(value) { store.edit().putBoolean("automation_allowed", value).apply() }
    var volume: Int
        get() = store.getInt("volume", 25).coerceIn(1, 100)
        set(value) { store.edit().putInt("volume", value.coerceIn(1, 100)).apply() }

    // Claim before initialization: a restarted service must not repeat a private title.
    fun claim(occurrence: String, revision: Long): Boolean {
        val key = "$occurrence:$revision"
        if (store.getString("last_attempt", null) == key) return false
        val recorded = store.edit().putString("last_attempt", key).commit()
        return enabled && recorded
    }
}

internal fun announcementEnabledCommand(value: String?): Boolean? = when (value) {
    "on" -> true
    "off" -> false
    else -> null
}
