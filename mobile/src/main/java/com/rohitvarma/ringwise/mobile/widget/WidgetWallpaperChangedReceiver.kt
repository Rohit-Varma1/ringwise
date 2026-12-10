package com.rohitvarma.ringwise.mobile.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Repaints widget reflections when Android reports that the system wallpaper changed. */
class WidgetWallpaperChangedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_WALLPAPER_CHANGED) {
            RingwiseWidgetUpdater.updateAllWidgets(context)
        }
    }
}
