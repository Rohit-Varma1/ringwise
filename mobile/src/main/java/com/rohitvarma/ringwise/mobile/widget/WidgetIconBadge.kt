package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader

/**
 * The coloured badge drawn behind a card's alarm icon: a soft halo in the icon's category colour
 * and a thin countdown ring that fills over the same window as the card's closeness meter.
 *
 * RemoteViews cannot tint or animate a ring on every Android version, so the badge is rendered
 * as a tiny bitmap per bind. The arc always takes the card's urgency colour so it matches the
 * pills, gaining a soft glow within the hour, while the icon and halo keep the category colour.
 * Until the final hour only the halo shows: the countdown pill and the glass rim already carry the
 * time left, and a resting grey ring read as a loading spinner.
 */
internal data class WidgetIconBadge(
    val categoryArgb: Int,
    val progress: Float,
    val glowArgb: Int?,
    /** The ring matches the card's urgency colour, like its pills; the halo keeps the category. */
    val arcArgb: Int = glowArgb ?: categoryArgb,
    val ringVisible: Boolean = true,
) {
    fun render(sizePx: Int, density: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = RING_STROKE_DP * density
        // Leave room for the glow so it is not clipped at the bitmap edge.
        val inset = stroke / 2f + if (glowArgb != null) GLOW_RADIUS_DP * density else density * .5f
        val ring = RectF(inset, inset, sizePx - inset, sizePx - inset)

        // Brightest at the centre and softening toward the ring, so the halo reads as a glow
        // rather than a flat coloured disc.
        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                ring.centerX(), ring.centerY(), ring.width() / 2f,
                intArrayOf(withAlpha(categoryArgb, HALO_CENTRE_ALPHA), withAlpha(categoryArgb, HALO_ALPHA)),
                null, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawOval(ring, halo)
        if (!ringVisible) return bitmap

        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = withAlpha(0xFFFFFFFF.toInt(), TRACK_ALPHA)
        }
        canvas.drawOval(ring, track)

        val sweep = progress.coerceIn(0f, 1f) * 360f
        if (sweep > 0f) {
            val arcColor = arcArgb
            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                color = arcColor
                if (glowArgb != null) setShadowLayer(GLOW_RADIUS_DP * density, 0f, 0f, arcColor)
            }
            canvas.drawArc(ring, -90f, sweep, false, arc)
        }
        return bitmap
    }

    /** True in an alarm's final minutes, when the halo softly pulses in the urgency colour. */
    val pulses: Boolean get() = glowArgb != null && progress >= PULSE_PROGRESS

    /** A soft radial glow drawn behind the badge; the flipper fades it in and out. */
    fun renderPulse(sizePx: Int): Bitmap {
        val color = glowArgb ?: categoryArgb
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val radius = sizePx / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                radius, radius, radius,
                intArrayOf(withAlpha(color, 0.70f), withAlpha(color, 0.35f), withAlpha(color, 0f)),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        Canvas(bitmap).drawCircle(radius, radius, radius, paint)
        return bitmap
    }

    companion object {
        /** Arcs switch to the urgency colour inside this many minutes. */
        const val GLOW_MINUTES = 60L

        /** The halo pulses inside this many minutes, matching the live countdown window. */
        const val PULSE_MINUTES = WidgetProximityStyle.LIVE_COUNTDOWN_MINUTES
        private val PULSE_PROGRESS = WidgetProximityStyle.progress(PULSE_MINUTES)

        private const val RING_STROKE_DP = 1.6f
        private const val GLOW_RADIUS_DP = 1.8f
        private const val HALO_ALPHA = 0.20f
        private const val HALO_CENTRE_ALPHA = 0.36f
        private const val TRACK_ALPHA = 0.16f
        /** A muted ring still fills, but as a soft hint that never outshines the countdown pill. */
        private const val MUTED_ARC_ALPHA = 0.35f

        fun forAlarm(
            icon: WidgetAlarmIcon,
            minutesUntil: Long?,
            urgencyArgb: Long?,
            muted: Boolean = false,
        ): WidgetIconBadge = WidgetIconBadge(
            categoryArgb = icon.tintArgb,
            progress = minutesUntil?.let(WidgetProximityStyle::progress) ?: 0f,
            glowArgb = urgencyArgb
                ?.takeIf { !muted && minutesUntil != null && minutesUntil <= GLOW_MINUTES }
                ?.toInt(),
            arcArgb = when {
                muted -> withAlpha(icon.tintArgb, MUTED_ARC_ALPHA)
                else -> urgencyArgb?.let(::widgetAccentOnGlass) ?: icon.tintArgb
            },
            ringVisible = minutesUntil != null && minutesUntil <= GLOW_MINUTES,
        )

        private fun withAlpha(argb: Int, alpha: Float): Int =
            (argb and 0x00FFFFFF) or ((alpha * 255).toInt() shl 24)
    }
}
