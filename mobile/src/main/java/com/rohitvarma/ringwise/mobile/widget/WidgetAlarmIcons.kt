package com.rohitvarma.ringwise.mobile.widget

import android.content.Context
import android.widget.RemoteViews
import com.rohitvarma.ringwise.core.AlarmCategory
import com.rohitvarma.ringwise.core.suggestAlarmCategory
import com.rohitvarma.ringwise.mobile.R
import kotlin.math.roundToInt

/**
 * Each symbol carries a soft category colour for its icon and badge. The clock stays white so
 * alarms without a category keep the original look.
 */
internal enum class WidgetAlarmIcon(val title: String, val drawable: Int) {
    ALARM("Alarm", R.drawable.ic_alarm_notification),
    MEDICINE("Medicine", R.drawable.ic_widget_symbol_pill),
    CREAM("Cream", R.drawable.ic_widget_symbol_cream),
    WAKE("Wake up", R.drawable.ic_widget_symbol_sun),
    SLEEP("Sleep", R.drawable.ic_widget_symbol_moon),
    WATER("Water", R.drawable.ic_widget_symbol_water),
    EXERCISE("Exercise", R.drawable.ic_widget_symbol_exercise),
    HEALTH("Health", R.drawable.ic_widget_symbol_health),
    BILL("Bill", R.drawable.ic_widget_symbol_bill),
    PACKAGE("Package", R.drawable.ic_widget_symbol_package),
    CHORES("Chores", R.drawable.ic_widget_symbol_chores),
    PLANT("Plant", R.drawable.ic_widget_symbol_plant),
    PET("Pet", R.drawable.ic_widget_symbol_pet),
    CALL("Call", R.drawable.ic_widget_symbol_call),
    CAR("Car", R.drawable.ic_widget_symbol_car),
    ;

    val category: AlarmCategory get() = AlarmCategory.valueOf(name)

    val tintArgb: Int get() = (category.accentArgb ?: 0xFFFFFFFF).toInt()
}

/**
 * Local presentation preference keyed by stable alarm ID, shared by every widget host.
 * No saved choice means Auto: the icon is suggested from the alarm's label.
 */
internal class WidgetAlarmIcons(context: Context) {
    private val resources = context.applicationContext.resources
    private val packageName = context.packageName
    private val prefs = context.applicationContext.getSharedPreferences("widget_alarm_icons", Context.MODE_PRIVATE)

    /** The explicit choice, or null when the alarm uses Auto. */
    fun choice(alarmId: String): WidgetAlarmIcon? = runCatching {
        WidgetAlarmIcon.valueOf(prefs.getString(alarmId, null).orEmpty())
    }.getOrNull()

    fun load(alarmId: String, label: String): WidgetAlarmIcon =
        choice(alarmId) ?: suggestWidgetAlarmIcon(label) ?: WidgetAlarmIcon.ALARM

    /** Saves an explicit icon; null returns the alarm to Auto. */
    fun save(alarmId: String, icon: WidgetAlarmIcon?) {
        prefs.edit().apply {
            if (icon == null) remove(alarmId) else putString(alarmId, icon.name)
        }.apply()
    }

    /**
     * Binds the icon in its category colour plus the halo and countdown ring behind it.
     * [urgencyArgb] is the card's time-aware accent; the ring glows in it within the hour and
     * the halo pulses in the final minutes. [skipped] is null for layouts without a check overlay.
     */
    fun bind(
        views: RemoteViews,
        alarmId: String,
        label: String,
        minutesUntil: Long?,
        urgencyArgb: Long?,
        skipped: Boolean? = null,
        pop: Boolean = false,
        celebrate: Boolean = false,
        /** Countdown-only Time-aware: the ring still fills, but softly, so the pill leads. */
        mutedRing: Boolean = false,
        /** The badge frame's size in the bound layout, so the bitmap is drawn at its real size. */
        badgeSizeDp: Float = BADGE_SIZE_DP,
    ) {
        val icon = load(alarmId, label)
        views.setImageViewResource(R.id.widget_alarm_symbol, icon.drawable)
        views.setInt(R.id.widget_alarm_symbol, "setColorFilter", icon.tintArgb)
        val density = resources.displayMetrics.density
        val sizePx = (badgeSizeDp * density).roundToInt()
        val badge = WidgetIconBadge.forAlarm(icon, minutesUntil, urgencyArgb, mutedRing)
        views.setImageViewBitmap(R.id.widget_alarm_badge, badge.render(sizePx, density))

        // The flipper is only attached while pulsing, so idle cards run no animation timer.
        views.removeAllViews(R.id.widget_alarm_pulse_slot)
        if (badge.pulses) {
            val pulse = RemoteViews(packageName, R.layout.widget_badge_pulse)
            pulse.setImageViewBitmap(R.id.widget_alarm_pulse_glow, badge.renderPulse(sizePx))
            views.addView(R.id.widget_alarm_pulse_slot, pulse)
        }

        if (skipped != null) {
            views.removeAllViews(R.id.widget_alarm_done_slot)
            if (skipped) {
                // Displaying the first child on the freshly inflated flipper plays the pop-in.
                val done = if (celebrate && pop) {
                    RemoteViews(packageName, R.layout.widget_badge_celebrate).apply {
                        // Two staggered waves of confetti-coloured sparkles, whatever the icon.
                        setDisplayedChild(R.id.widget_alarm_sparkle, 0)
                        setDisplayedChild(R.id.widget_alarm_sparkle_2, 0)
                    }
                } else {
                    RemoteViews(packageName, R.layout.widget_badge_done)
                }
                if (pop) done.setDisplayedChild(R.id.widget_alarm_done, 0)
                views.addView(R.id.widget_alarm_done_slot, done)
            }
            views.setInt(R.id.widget_alarm_symbol, "setImageAlpha", if (skipped) SKIPPED_ICON_ALPHA else 255)
        }
    }

    private companion object {
        /** Matches the badge frame in the hero and compact layouts; stack cards pass their own. */
        const val BADGE_SIZE_DP = 20f
        const val SKIPPED_ICON_ALPHA = 60
    }
}

/** Picks an icon from what the alarm says; the shared rules live in [suggestAlarmCategory]. */
internal fun suggestWidgetAlarmIcon(label: String): WidgetAlarmIcon? =
    suggestAlarmCategory(label)?.let { WidgetAlarmIcon.valueOf(it.name) }

/** Remembers which skipped or done occurrences already played their pop-in in this process. */
internal object WidgetSkipPop {
    private val shown = mutableSetOf<String>()

    @Synchronized
    fun firstShow(occurrenceKey: String): Boolean = shown.add(occurrenceKey)

    /** Once the card is active again (Undo), the next skip pops again. */
    @Synchronized
    fun reset(occurrenceKey: String) {
        shown.remove(occurrenceKey)
    }
}
