package com.rohitvarma.ringwise.mobile

import java.util.Locale

/**
 * Every Settings row with the words people might search for, including options that live inside
 * its page, so "tasker" finds Announce alarm name and "vibrate" finds Sound & vibration.
 */
internal enum class SettingsSearchEntry(val title: String, private val keywords: List<String>) {
    APP_THEME("App theme", listOf("theme", "colour", "color", "scene", "world", "dark", "palette",
        "sakura", "aurora", "northern lights", "ocean", "deep sea", "dunes", "cosmic", "retro", "custom")),
    APP_ICON("App icon", listOf("icon", "launcher", "logo", "app drawer", "sunrise", "moon", "twin bell",
        "lime", "day night", "mountain", "dial")),
    VOICE_CONTROLS("Voice controls", listOf("voice", "speak", "speech", "hands-free", "mic", "microphone",
        "shortcut", "home screen shortcut", "quick settings tile", "watch", "assistant", "snooze by voice")),
    ALARM_STYLE("Alarm style", listOf("style", "banner", "full screen", "full-screen", "ringing screen",
        "look", "popup", "sleek")),
    SOUND("Sound & vibration", listOf("sound", "volume", "ringtone", "tone", "music", "loud", "quiet",
        "system volume", "override", "audio", "gradual", "ramp", "fade in", "increase volume", "gentle",
        "slowly louder", "vibration", "vibrate", "buzz", "haptic", "pulse", "pattern")),
    ANNOUNCE("Announce alarm name", listOf("announce", "speak name", "tts", "text to speech", "tasker",
        "read out", "say the label", "preview")),
    SNOOZE("Smart snooze", listOf("snooze", "later", "minutes", "max snoozes", "choices", "delay")),
    FOLLOW_UP("Follow-up check", listOf("follow-up", "follow up", "wake confirmation", "are you awake",
        "re-ring", "rering", "check in")),
    AUTO_STOP("Auto-stop ringing", listOf("auto-stop", "auto stop", "timeout", "stop ringing", "missed",
        "ring duration")),
    UPCOMING_ADJUSTMENTS("Notification nudge", listOf("upcoming", "notification", "adjust", "earlier",
        "later", "step", "+15", "-15")),
    WIDGET_ADJUSTMENTS("Widget adjustments", listOf("widget", "home screen", "adjust", "earlier",
        "later", "quick", "shortcut", "minutes", "positive", "negative", "timing", "presets")),
    CLOUD_SYNC("Cloud sync", listOf("cloud", "sync", "account", "sign in", "google account", "backup online",
        "devices", "watch", "conflict", "ring on this device")),
    GOOGLE_TASKS("Google Tasks", listOf("tasks", "google tasks", "to-do", "todo", "task list", "connect")),
    HISTORY("History & reliability", listOf("history", "reliability", "missed alarms", "diagnostics", "log",
        "test alarm", "rang")),
    BACKUP("Backup & transfer", listOf("backup", "export", "import", "transfer", "migrate", "heavy sleeper",
        "restore", "file")),
    APP_UPDATES("Check for updates", listOf("update", "new version", "latest", "release", "download",
        "upgrade", "apk", "rohit downloads", "about")),
    UPDATE_NOTIFICATIONS("Update notifications", listOf("new version alert", "notify", "background check",
        "about")),
    ;

    private val haystack: String = (listOf(title) + keywords).joinToString(" ").lowercase(Locale.ROOT)

    /** Every word typed must appear somewhere in the title or keywords. */
    fun matches(query: String): Boolean {
        val words = query.lowercase(Locale.ROOT).split(Regex("\\s+")).filter(String::isNotBlank)
        return words.isEmpty() || words.all(haystack::contains)
    }
}
