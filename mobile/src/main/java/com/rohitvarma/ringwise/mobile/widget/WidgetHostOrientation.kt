package com.rohitvarma.ringwise.mobile.widget

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings

/**
 * Which of the launcher's two widget sizes to draw for: portrait (min width, max height) or landscape
 * (max width, min height).
 *
 * Following Ringwise's own orientation drew the short landscape card whenever a redraw ran while a landscape app was
 * open, and the upright home screen then showed it stretched (Rohit's Pixel, 2026-11-07 17:01: Chrome web app
 * landscape, minute redraw, Storm fell back to the plain card). A phone's home screen can only turn with auto-rotate
 * on, so with it off (as Rohit keeps it) a phone always draws for portrait. With auto-rotate on, or on a larger
 * screen (a fold's inner screen, tablets), the home screen may turn with the app, so the orientation is followed.
 * That case still has the old gap (a landscape app over an upright home screen); covering it would mean sending both
 * sizes in every update, whose extra cost is not measured.
 */
internal object WidgetHostOrientation {
    /** Smallest width at which Android treats the screen as a tablet, whose home screen can rotate. */
    private const val ROTATING_HOME_MIN_DP = 600

    fun portrait(context: Context): Boolean {
        val configuration = context.resources.configuration
        val autoRotate = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
        }.getOrDefault(true)
        return portrait(configuration.orientation, configuration.smallestScreenWidthDp, autoRotate)
    }

    fun portrait(orientation: Int, smallestScreenWidthDp: Int, autoRotate: Boolean): Boolean =
        orientation != Configuration.ORIENTATION_LANDSCAPE ||
            (smallestScreenWidthDp < ROTATING_HOME_MIN_DP && !autoRotate)
}
