package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import kotlin.math.max
import kotlin.math.roundToInt

object WidgetGlassRenderer {

    /**
     * Renders a frosted glass surface into a high-DPI Bitmap.
     */
    fun renderGlassBitmap(
        widthPx: Int,
        heightPx: Int,
        config: WidgetConfiguration,
        theme: AppThemeConfiguration,
        density: Float,
        wallpaperHarmony: WidgetWallpaperHarmony? = null,
        proximityAccentArgb: Long? = null,
        progressFraction: Float? = null,
    ): Bitmap {
        val safeW = max(widthPx, 10)
        val safeH = max(heightPx, 10)
        val bitmap = Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val radius = (config.cornerRadiusDp * density).coerceAtMost(minOf(safeW, safeH) / 2f)
        val rect = RectF(0f, 0f, safeW.toFloat(), safeH.toFloat())

        // 1. The chosen tint always owns the glass body. Time-aware styling is an accent layer so
        // Obsidian, Frosted Ice, App Theme, and Custom stay recognizable when it is enabled.
        val baseTintArgb = when (config.tintMode) {
            WidgetTintMode.MATCH_APP_THEME -> theme.primaryArgb
            WidgetTintMode.FROST_WHITE -> 0xFFFFFFFFL
            WidgetTintMode.SMOKED_OBSIDIAN -> 0xFF141824L
            WidgetTintMode.CUSTOM -> config.customTintArgb
        }
        val wallpaperAccentArgb = wallpaperHarmony?.let { harmony ->
            val wallpaperWeight = when (config.tintMode) {
                WidgetTintMode.FROST_WHITE -> 0.22f
                WidgetTintMode.SMOKED_OBSIDIAN -> 0.48f
                WidgetTintMode.MATCH_APP_THEME,
                WidgetTintMode.CUSTOM,
                -> 0.34f
            }
            blendOpaqueArgb(baseTintArgb, harmony.accentArgb, wallpaperWeight)
        }
        // Auto follows urgency or wallpaper; Fixed keeps the decorative edge independent of card accents.
        val automaticAccent = proximityAccentArgb ?: wallpaperAccentArgb ?: baseTintArgb
        val accentArgb = if (config.rimMode == WidgetRimMode.FIXED) config.rimColorArgb else automaticAccent
        val showRim = config.rimMode != WidgetRimMode.OFF
        val rimScale = config.rimWidthDp.coerceIn(0.5f, 3f) / 1.35f

        // Respect the user's translucency exactly; time-aware mode must not silently thicken it.
        val opacity = config.opacity
        val baseAlpha = (opacity * 255).roundToInt().coerceIn(15, 245)

        // 2. Base Frosted Glass Fill
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            val r = Color.red(baseTintArgb.toInt())
            val g = Color.green(baseTintArgb.toInt())
            val b = Color.blue(baseTintArgb.toInt())

            if (config.tintMode == WidgetTintMode.FROST_WHITE) {
                // Frosted white glass: soft luminous white with deep opacity
                color = Color.argb(baseAlpha, 230, 238, 255)
            } else {
                // Blend tint slightly with dark obsidian for high contrast readability
                val bgR = (r * 0.22f + 12 * 0.78f).roundToInt().coerceIn(0, 255)
                val bgG = (g * 0.22f + 16 * 0.78f).roundToInt().coerceIn(0, 255)
                val bgB = (b * 0.22f + 28 * 0.78f).roundToInt().coerceIn(0, 255)
                color = Color.argb(baseAlpha, bgR, bgG, bgB)
            }
        }
        canvas.drawRoundRect(rect, radius, radius, basePaint)

        // 3. Wallpaper-aware inner reflection. This is a translucent optical layer, not a new base
        // tint, so the chosen glass and exact user-selected opacity remain authoritative.
        wallpaperHarmony?.let { harmony ->
            val reflectionColor = harmony.accentArgb.toInt()
            val reflectionAlpha = when (config.tintMode) {
                WidgetTintMode.FROST_WHITE -> 36
                WidgetTintMode.SMOKED_OBSIDIAN -> 58
                WidgetTintMode.MATCH_APP_THEME,
                WidgetTintMode.CUSTOM,
                -> 46
            }
            val reflectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = RadialGradient(
                    safeW * 0.12f,
                    safeH * 0.04f,
                    maxOf(safeW, safeH) * 0.82f,
                    intArrayOf(
                        Color.argb(
                            reflectionAlpha,
                            Color.red(reflectionColor),
                            Color.green(reflectionColor),
                            Color.blue(reflectionColor),
                        ),
                        Color.argb(
                            (reflectionAlpha * 0.28f).roundToInt(),
                            Color.red(reflectionColor),
                            Color.green(reflectionColor),
                            Color.blue(reflectionColor),
                        ),
                        Color.TRANSPARENT,
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(rect, radius, radius, reflectionPaint)

            // A restrained colored catch-light makes the harmony readable at normal launcher size.
            // It fades before reaching the lower-right edge, leaving Time-aware free to own the
            // outer urgency border.
            if (showRim) {
                val rimReflection = if (config.rimMode == WidgetRimMode.FIXED) accentArgb.toInt() else reflectionColor
                val harmonyRimInset = 1.6f * density
                val harmonyRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.05f * density * rimScale
                    shader = LinearGradient(
                        0f,
                        0f,
                        safeW * 0.78f,
                        safeH * 0.64f,
                        Color.argb(
                            (reflectionAlpha * 1.10f).roundToInt().coerceAtMost(72),
                            Color.red(rimReflection),
                            Color.green(rimReflection),
                            Color.blue(rimReflection),
                        ),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRoundRect(
                    RectF(
                        harmonyRimInset,
                        harmonyRimInset,
                        safeW - harmonyRimInset,
                        safeH - harmonyRimInset,
                    ),
                    (radius - harmonyRimInset).coerceAtLeast(0f),
                    (radius - harmonyRimInset).coerceAtLeast(0f),
                    harmonyRimPaint,
                )
            }

            // Light wallpapers need a quiet dark trailing edge so translucent glass does not wash
            // into the background. It changes edge contrast only, never the body opacity.
            if (harmony.isLight) {
                val edgeInset = 0.9f * density
                val separationPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 1.4f * density
                    shader = LinearGradient(
                        0f,
                        0f,
                        safeW.toFloat(),
                        safeH.toFloat(),
                        Color.TRANSPARENT,
                        Color.argb(52, 5, 9, 16),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRoundRect(
                    RectF(edgeInset, edgeInset, safeW - edgeInset, safeH - edgeInset),
                    (radius - edgeInset).coerceAtLeast(0f),
                    (radius - edgeInset).coerceAtLeast(0f),
                    separationPaint,
                )
            }
        }

        // Directional bevel: a bright upper-left face and a shaded lower-right face.
        // The light lives at the edge, leaving the selected body tint and opacity intact.
        if (config.specularHighlight) {
            val bevelInset = 1.8f * density
            val bevelRect = RectF(bevelInset, bevelInset, safeW - bevelInset, safeH - bevelInset)
            val bevelRadius = (radius - bevelInset).coerceAtLeast(0f)
            val bevelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.3f * density
                shader = LinearGradient(
                    safeW * 0.08f, 0f, safeW * 0.92f, safeH.toFloat(),
                    intArrayOf(Color.argb(105, 255, 255, 255), Color.argb(12, 255, 255, 255),
                        Color.argb(72, 2, 5, 12)),
                    floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(bevelRect, bevelRadius, bevelRadius, bevelPaint)

            // A narrow inner catch-light gives the glass thickness without a white veil.
            val innerInset = 4.2f * density
            val innerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 0.7f * density
                shader = LinearGradient(0f, 0f, safeW * 0.65f, safeH * 0.55f,
                    Color.argb(66, 255, 255, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(
                RectF(innerInset, innerInset, safeW - innerInset, safeH - innerInset),
                (radius - innerInset).coerceAtLeast(0f), (radius - innerInset).coerceAtLeast(0f), innerPaint,
            )
        }

        // 5. Luminous Glowing Border
        if (config.borderGlow && showRim) {
            val strokeW = (config.borderWidthDp * density * rimScale).coerceAtLeast(0.5f)
            val inset = strokeW / 2f
            val borderRect = RectF(
                rect.left + inset,
                rect.top + inset,
                rect.right - inset,
                rect.bottom - inset,
            )
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW

                val r = Color.red(accentArgb.toInt())
                val g = Color.green(accentArgb.toInt())
                val b = Color.blue(accentArgb.toInt())

                val startAlpha = (opacity * 190).roundToInt().coerceIn(30, 220)
                val endAlpha = (opacity * 40).roundToInt().coerceIn(10, 80)

                shader = LinearGradient(
                    0f,
                    0f,
                    safeW.toFloat(),
                    safeH.toFloat(),
                    Color.argb(startAlpha, r, g, b),
                    Color.argb(endAlpha, r, g, b),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(borderRect, radius - inset, radius - inset, borderPaint)
        }

        // The closeness meter follows the perimeter clockwise from the top centre. It is
        // painted with the normal widget refresh, never with a frame-by-frame update loop.
        progressFraction?.takeIf { showRim }?.let { fraction ->
            drawProgressRim(canvas, safeW.toFloat(), safeH.toFloat(), radius, density,
                accentArgb.toInt(), fraction.coerceIn(0f, 1f), config.rimWidthDp)
        }

        return bitmap
    }
    private fun drawProgressRim(
        canvas: Canvas, width: Float, height: Float, radius: Float, density: Float,
        accent: Int, fraction: Float, widthDp: Float,
    ) {
        val thickness = widthDp.coerceIn(0.5f, 3f)
        val scale = thickness / 1.35f
        val inset = maxOf(3.1f, thickness * 1.5f) * density
        val bounds = RectF(inset, inset, width - inset, height - inset)
        if (bounds.width() <= 0f || bounds.height() <= 0f) return
        val r = (radius - inset).coerceIn(0f, minOf(bounds.width(), bounds.height()) / 2f)
        val diameter = r * 2f
        val rim = Path().apply {
            moveTo(bounds.centerX(), bounds.top)
            lineTo(bounds.right - r, bounds.top)
            arcTo(RectF(bounds.right - diameter, bounds.top, bounds.right, bounds.top + diameter), 270f, 90f)
            lineTo(bounds.right, bounds.bottom - r)
            arcTo(RectF(bounds.right - diameter, bounds.bottom - diameter, bounds.right, bounds.bottom), 0f, 90f)
            lineTo(bounds.left + r, bounds.bottom)
            arcTo(RectF(bounds.left, bounds.bottom - diameter, bounds.left + diameter, bounds.bottom), 90f, 90f)
            lineTo(bounds.left, bounds.top + r)
            arcTo(RectF(bounds.left, bounds.top, bounds.left + diameter, bounds.top + diameter), 180f, 90f)
            close()
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = accent
            strokeWidth = 1.15f * density * scale
            alpha = 32
        }
        canvas.drawPath(rim, paint)
        if (fraction <= 0f) return
        val measure = PathMeasure(rim, true)
        val lit = Path()
        measure.getSegment(0f, measure.length * fraction, lit, true)
        paint.strokeWidth = 3.8f * density * scale
        paint.alpha = 36
        canvas.drawPath(lit, paint)
        paint.strokeWidth = thickness * density
        paint.alpha = 220
        canvas.drawPath(lit, paint)
        // A small bright tip makes the current position easy to find, even on light wallpaper.
        if (fraction < 1f) {
            val tip = FloatArray(2)
            measure.getPosTan(measure.length * fraction, tip, null)
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(220, 255, 255, 255)
            canvas.drawCircle(tip[0], tip[1], 0.9f * density * scale, paint)
        }
    }

}
