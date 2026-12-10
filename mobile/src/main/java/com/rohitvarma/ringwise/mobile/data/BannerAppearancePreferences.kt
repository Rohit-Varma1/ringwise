package com.rohitvarma.ringwise.mobile.data

import android.content.Context

/** What pressing and sliding the banner's snooze button does. A tap always snoozes the last length. */
enum class BannerSnoozeSlide {
    /** The island fills with coral up to the thumb, with every length written along it. */
    FILL,

    /** Every length pops out in an arc round the thumb; flick toward one. */
    FAN,

    /** Roll: push up for a longer snooze, pull down for a shorter one; one big number rolls. */
    PULL,
}

/**
 * Purely visual options for the sleek banner. Every one can be switched off on its own, because
 * taste is individual and none of them affect how an alarm behaves.
 */
data class BannerAppearance(
    /** Soft accent bloom that swells and settles behind the glass. */
    val breathingHalo: Boolean = true,
    /** Two-thump heartbeat instead of a single even pulse. */
    val heartbeat: Boolean = true,
    /** While listening, the badge becomes three bouncing bars. */
    val voiceEqualiser: Boolean = true,
    /** Ringing shows the coral urgency accent, matching the widget's language. */
    val urgencyAccent: Boolean = true,
    /** A locked phone rings full screen: big targets, and the banner is for when you are already
     *  using the phone. */
    val fullScreenWhenLocked: Boolean = true,
    /** How a press-and-slide on the snooze button picks a length. */
    val snoozeSlide: BannerSnoozeSlide = BannerSnoozeSlide.FILL,
)

class BannerAppearancePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        FILE_NAME,
        Context.MODE_PRIVATE,
    )

    fun load(): BannerAppearance = BannerAppearance(
        breathingHalo = preferences.getBoolean(KEY_HALO, true),
        heartbeat = preferences.getBoolean(KEY_HEARTBEAT, true),
        voiceEqualiser = preferences.getBoolean(KEY_EQUALISER, true),
        urgencyAccent = preferences.getBoolean(KEY_URGENCY, true),
        fullScreenWhenLocked = preferences.getBoolean(KEY_LOCKED_FULL_SCREEN, true),
        snoozeSlide = preferences.getString(KEY_SNOOZE_SLIDE, null)
            ?.let { name -> runCatching { BannerSnoozeSlide.valueOf(name) }.getOrNull() }
            ?: BannerSnoozeSlide.FILL,
    )

    fun save(appearance: BannerAppearance) {
        preferences.edit()
            .putBoolean(KEY_HALO, appearance.breathingHalo)
            .putBoolean(KEY_HEARTBEAT, appearance.heartbeat)
            .putBoolean(KEY_EQUALISER, appearance.voiceEqualiser)
            .putBoolean(KEY_URGENCY, appearance.urgencyAccent)
            .putBoolean(KEY_LOCKED_FULL_SCREEN, appearance.fullScreenWhenLocked)
            .putString(KEY_SNOOZE_SLIDE, appearance.snoozeSlide.name)
            .apply()
    }

    private companion object {
        const val FILE_NAME = "banner_appearance_preferences"
        const val KEY_HALO = "breathing_halo"
        const val KEY_HEARTBEAT = "heartbeat"
        const val KEY_EQUALISER = "voice_equaliser"
        const val KEY_URGENCY = "urgency_accent"
        const val KEY_LOCKED_FULL_SCREEN = "full_screen_when_locked"
        const val KEY_SNOOZE_SLIDE = "snooze_slide"
    }
}
