package com.rohitvarma.ringwise.mobile

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.rohitvarma.ringwise.mobile.data.AppThemePreset

/** Scene themes whose artwork has slow moving parts on the alarm list. */
internal val AppThemePreset.hasAmbientMotion: Boolean
    get() = this in setOf(AppThemePreset.NORTHERN_LIGHTS, AppThemePreset.SAKURA_NIGHT,
        AppThemePreset.DEEP_SEA, AppThemePreset.GOLDEN_DUNES)

/** False when the user has turned animations off in Android settings. */
internal fun ambientMotionAllowed(preset: AppThemePreset = Palette.preset): Boolean =
    preset.hasAmbientMotion && ValueAnimator.areAnimatorsEnabled()

/**
 * The slow moving layer of a scene theme: aurora curtains sway, petals drift down, light rays
 * breathe while bubbles rise, and dune stars twinkle. Only placed behind the alarm list, never on
 * the ringing screen, and only when [ambientMotionAllowed].
 */
@Composable
internal fun ThemeAmbience(preset: AppThemePreset = Palette.preset, modifier: Modifier = Modifier.fillMaxSize()) {
    if (!ambientMotionAllowed(preset)) return
    val transition = rememberInfiniteTransition(label = "themeAmbience")
    // A long linear cycle for drift, and a slow back-and-forth wave for sway and shimmer.
    val drift by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(60_000, easing = LinearEasing)),
        label = "ambientDrift",
    )
    val wave by transition.animateFloat(
        initialValue = 0f, targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Restart),
        label = "ambientWave",
    )
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val unit = minOf(w, h)
        when (preset) {
            AppThemePreset.NORTHERN_LIGHTS -> drawAuroraRibbons(w, h, phase = wave)
            AppThemePreset.SAKURA_NIGHT -> drawPetals(w, h, unit, phase = drift)
            AppThemePreset.DEEP_SEA -> {
                drawLightRays(w, h, shimmer = wave)
                drawBubbles(w, h, unit, phase = drift)
            }
            AppThemePreset.GOLDEN_DUNES ->
                drawStars(w, h * .55f, unit, count = 36, color = Color(0xFFFFF1D6), twinkle = wave * 2f)
            else -> Unit
        }
    }
}
