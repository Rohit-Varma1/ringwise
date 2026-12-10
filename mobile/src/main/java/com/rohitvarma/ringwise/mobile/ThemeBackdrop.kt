package com.rohitvarma.ringwise.mobile

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.rohitvarma.ringwise.mobile.data.AppThemePreset

internal val AppThemePreset.hasIllustratedScene: Boolean
    get() = this in setOf(AppThemePreset.COSMIC_INK, AppThemePreset.RETRO_ARCADE,
        AppThemePreset.JADE_GARDEN, AppThemePreset.PRISM_PARTY, AppThemePreset.NORTHERN_LIGHTS,
        AppThemePreset.SAKURA_NIGHT, AppThemePreset.DEEP_SEA, AppThemePreset.GOLDEN_DUNES)

/**
 * Static, cached illustration: no idle animation, timers or alarm-time GPU loops.
 * With [ambient], the parts that [ThemeAmbience] animates are left out so nothing is drawn twice.
 */
internal fun Modifier.themeBackdrop(preset: AppThemePreset = Palette.preset, ambient: Boolean = false): Modifier {
    if (!preset.hasIllustratedScene) return background(Palette.AppBackground)
    return drawWithCache {
        val w = size.width
        val h = size.height
        val unit = minOf(w, h)
        val colors = when (preset) {
            AppThemePreset.COSMIC_INK -> listOf(Color(0xFF1B123A), Color(0xFF060A19))
            AppThemePreset.RETRO_ARCADE -> listOf(Color(0xFF32102E), Color(0xFF080E27))
            AppThemePreset.JADE_GARDEN -> listOf(Color(0xFF12342D), Color(0xFF071512))
            AppThemePreset.NORTHERN_LIGHTS -> listOf(Color(0xFF0B1B2E), Color(0xFF03070F))
            AppThemePreset.SAKURA_NIGHT -> listOf(Color(0xFF2A1426), Color(0xFF0C0710))
            AppThemePreset.DEEP_SEA -> listOf(Color(0xFF06283A), Color(0xFF020A12))
            AppThemePreset.GOLDEN_DUNES -> listOf(Color(0xFF2A1A10), Color(0xFF0C0806))
            else -> listOf(Color(0xFF1B2442), Color(0xFF0B1025))
        }
        val background = Brush.verticalGradient(colors)
        val glow = Brush.radialGradient(
            listOf(Color(preset.primaryArgb).copy(alpha = 0.22f), Color.Transparent),
            center = Offset(w * 0.9f, h * 0.16f), radius = w * 0.85f,
        )
        onDrawBehind {
            drawRect(background)
            drawRect(glow)
            when (preset) {
                AppThemePreset.COSMIC_INK -> {
                    drawCircle(Brush.radialGradient(listOf(Color(0xFF8050D4).copy(alpha = 0.23f), Color.Transparent),
                        center = Offset(w * 0.1f, h * 0.65f), radius = w * 0.65f), w * 0.65f, Offset(w * 0.1f, h * 0.65f))
                    for (i in 0..45) {
                        val x = ((i * 73 + 19) % 101) / 101f * w
                        val y = ((i * 41 + 7) % 103) / 103f * h
                        drawCircle(Color(0xFFDBD5FF).copy(alpha = if (i % 4 == 0) 0.48f else 0.20f),
                            unit * if (i % 4 == 0) 0.0025f else 0.0015f, Offset(x, y))
                    }
                    val stars = listOf(Offset(w*.65f,h*.07f),Offset(w*.81f,h*.12f),Offset(w*.72f,h*.22f),Offset(w*.91f,h*.28f))
                    stars.zipWithNext().forEach { (a,b) -> drawLine(Color(0xFF9FBDF4).copy(alpha=.22f),a,b,unit*.001f) }
                    stars.forEach { drawCircle(Color(0xFFABDEFF).copy(alpha=.65f),unit*.004f,it) }
                }
                AppThemePreset.RETRO_ARCADE -> {
                    val center = Offset(w*.78f,h*.17f)
                    drawCircle(Brush.verticalGradient(listOf(Color(0xFFFFD277).copy(alpha=.32f),Color(0xFFF65CAC).copy(alpha=.08f))),unit*.18f,center)
                    for(i in 0..6) {
                        val y=center.y+unit*.025f*i
                        drawLine(colors.first().copy(alpha=.55f),Offset(center.x-unit*.19f,y),Offset(center.x+unit*.19f,y),unit*.007f)
                    }
                    val horizon = h*.55f
                    for(i in -5..9) drawLine(Color(0xFF74D7F7).copy(alpha=.14f),Offset(w*.5f,horizon),Offset(w*i/4f,h),unit*.0013f)
                    for(i in 1..9) {
                        val y=horizon+(h-horizon)*(i*i/81f)
                        drawLine(Color(0xFFFF79C9).copy(alpha=.19f),Offset(0f,y),Offset(w,y),unit*.0015f)
                    }
                }
                AppThemePreset.JADE_GARDEN -> {
                    for(side in 0..1) {
                        val x = if(side==0) w*.04f else w*.96f
                        val stem=Path().apply { moveTo(x,h); cubicTo(x+w*.22f,h*.62f,x-w*.16f,h*.25f,x,h*.06f) }
                        drawPath(stem,Color(0xFFD7BE8C).copy(alpha=.19f),style=Stroke(unit*.0018f))
                        for(i in 1..9) {
                            val y=h*i/10f
                            val dir=if((i+side)%2==0) 1f else -1f
                            val leaf=Path().apply { moveTo(x,y); quadraticTo(x+dir*w*.3f,y-h*.10f,x+dir*w*.2f,y-h*.13f); quadraticTo(x+dir*w*.04f,y-h*.13f,x,y); close() }
                            drawPath(leaf,Color(if(i%2==0) 0xFF92D1AE else 0xFFD9C9A0).copy(alpha=.06f))
                            drawPath(leaf,Color(0xFF93CFAD).copy(alpha=.18f),style=Stroke(unit*.0013f))
                        }
                    }
                }
                AppThemePreset.NORTHERN_LIGHTS -> {
                    drawStars(w, h, unit, count = 40, color = Color(0xFFD8F4FF))
                    if (!ambient) drawAuroraRibbons(w, h, phase = 0f)
                    // A low mountain line anchors the sky.
                    val ridge = Path().apply {
                        moveTo(0f, h * .40f); lineTo(w * .18f, h * .33f); lineTo(w * .31f, h * .38f)
                        lineTo(w * .52f, h * .29f); lineTo(w * .70f, h * .37f); lineTo(w * .86f, h * .31f)
                        lineTo(w, h * .36f); lineTo(w, h * .44f); lineTo(0f, h * .44f); close()
                    }
                    drawPath(ridge, Color(0xFF071220).copy(alpha = .85f))
                }
                AppThemePreset.SAKURA_NIGHT -> {
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE3EC).copy(alpha = .22f), Color.Transparent),
                        center = Offset(w * .80f, h * .12f), radius = unit * .30f), unit * .30f, Offset(w * .80f, h * .12f))
                    drawCircle(Color(0xFFFFEEF3).copy(alpha = .55f), unit * .07f, Offset(w * .80f, h * .12f))
                    // Kept to the right third so it never sits behind titles or subtitles.
                    val branch = Path().apply {
                        moveTo(w * 1.02f, h * .02f); cubicTo(w * .88f, h * .05f, w * .78f, h * .11f, w * .66f, h * .14f)
                        moveTo(w * .86f, h * .06f); cubicTo(w * .84f, h * .10f, w * .80f, h * .15f, w * .77f, h * .19f)
                    }
                    drawPath(branch, Color(0xFF3B1E2C).copy(alpha = .95f), style = Stroke(unit * .012f))
                    listOf(.67f to .13f, .72f to .11f, .78f to .16f, .80f to .08f, .88f to .05f, .95f to .03f)
                        .forEachIndexed { i, (fx, fy) -> drawBlossom(Offset(w * fx, h * fy), unit * (if (i % 2 == 0) .028f else .022f)) }
                    if (!ambient) drawPetals(w, h, unit, phase = 0f)
                }
                AppThemePreset.DEEP_SEA -> {
                    if (!ambient) {
                        drawLightRays(w, h, shimmer = 0f)
                        drawBubbles(w, h, unit, phase = 0f)
                    }
                }
                AppThemePreset.GOLDEN_DUNES -> {
                    if (!ambient) drawStars(w, h * .55f, unit, count = 36, color = Color(0xFFFFF1D6))
                    // Crescent moon: a bright disc with the sky colour cut from one side.
                    val moon = Offset(w * .78f, h * .13f)
                    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFD48A).copy(alpha = .25f), Color.Transparent),
                        center = moon, radius = unit * .26f), unit * .26f, moon)
                    drawCircle(Color(0xFFFFE6B5).copy(alpha = .85f), unit * .06f, moon)
                    drawCircle(colors.first(), unit * .052f, Offset(moon.x + unit * .03f, moon.y - unit * .012f))
                    listOf(
                        Triple(.50f, Color(0xFF4A2E18), .55f), Triple(.60f, Color(0xFF3A2413), .75f),
                        Triple(.72f, Color(0xFF2A1A0E), .90f),
                    ).forEachIndexed { i, (top, color, alpha) ->
                        val dune = Path().apply {
                            moveTo(0f, h * (top + .06f))
                            cubicTo(w * .25f, h * (top - .04f), w * .45f, h * (top + .08f), w * (.70f - i * .1f), h * top)
                            cubicTo(w * .85f, h * (top - .03f), w * .95f, h * (top + .02f), w, h * (top + .01f))
                            lineTo(w, h); lineTo(0f, h); close()
                        }
                        drawPath(dune, color.copy(alpha = alpha))
                    }
                }
                else -> {
                    val accents=listOf(Color(0xFFFF9D88),Color(0xFF9D8FFF),Color(0xFF7BDBCF),Color(0xFFF5D893))
                    for(i in 0..11) {
                        val x=((i*37+13)%101)/100f*w
                        val y=((i*29+4)%101)/100f*h
                        val c=accents[i%4].copy(alpha=.12f)
                        when(i%3) {
                            0 -> drawCircle(c,unit*.12f,Offset(x,y),style=Stroke(unit*.018f))
                            1 -> drawPath(Path().apply { moveTo(x,y);lineTo(x+unit*.19f,y+unit*.03f);lineTo(x+unit*.08f,y+unit*.19f);close() },c)
                            else -> drawRoundRect(c,Offset(x,y),Size(unit*.18f,unit*.07f),androidx.compose.ui.geometry.CornerRadius(unit*.018f))
                        }
                    }
                }
            }
        }
    }
}

internal fun DrawScope.drawStars(w: Float, h: Float, unit: Float, count: Int, color: Color, twinkle: Float = 0f) {
    for (i in 0 until count) {
        val x = ((i * 73 + 19) % 101) / 101f * w
        val y = ((i * 41 + 7) % 103) / 103f * h
        val bright = i % 5 == 0
        val flicker = if (twinkle == 0f) 1f else (0.55f + 0.45f * kotlin.math.sin(twinkle + i * 1.7f).toFloat())
        drawCircle(color.copy(alpha = (if (bright) .55f else .22f) * flicker), unit * if (bright) .0028f else .0016f, Offset(x, y))
    }
}

/** Three soft curtains of green and violet light; [phase] sways them for the ambient layer. */
internal fun DrawScope.drawAuroraRibbons(w: Float, h: Float, phase: Float) {
    val ribbons = listOf(
        Triple(Color(0xFF6CF2B8), .10f, 0f),
        Triple(Color(0xFF52D9E8), .17f, 2.1f),
        Triple(Color(0xFFB39DFF), .06f, 4.2f),
    )
    ribbons.forEach { (color, top, offset) ->
        val sway = kotlin.math.sin(phase + offset).toFloat()
        val path = Path().apply {
            moveTo(-w * .1f, h * (top + .08f))
            cubicTo(w * (.25f + .05f * sway), h * (top - .04f), w * (.55f - .06f * sway), h * (top + .16f), w * 1.1f, h * (top + .02f))
            lineTo(w * 1.1f, h * (top + .12f))
            cubicTo(w * (.55f - .06f * sway), h * (top + .26f), w * (.25f + .05f * sway), h * (top + .06f), -w * .1f, h * (top + .18f))
            close()
        }
        drawPath(path, Brush.verticalGradient(
            listOf(Color.Transparent, color.copy(alpha = .20f + .05f * sway), color.copy(alpha = .05f), Color.Transparent),
            startY = h * (top - .04f), endY = h * (top + .28f),
        ))
    }
}

private fun DrawScope.drawBlossom(center: Offset, radius: Float) {
    for (p in 0 until 5) {
        val angle = Math.toRadians(p * 72.0 - 90.0)
        val petal = Offset(center.x + (radius * .9f * kotlin.math.cos(angle)).toFloat(),
            center.y + (radius * .9f * kotlin.math.sin(angle)).toFloat())
        drawCircle(Color(0xFFFFB7CF).copy(alpha = .85f), radius * .62f, petal)
    }
    drawCircle(Color(0xFFFFE4A8), radius * .32f, center)
}

/** Loose petals; [phase] 0..1 moves them down with a gentle sway for the ambient layer. */
internal fun DrawScope.drawPetals(w: Float, h: Float, unit: Float, phase: Float) {
    for (i in 0 until 14) {
        val baseX = ((i * 53 + 11) % 97) / 97f
        val speed = .6f + (i % 4) * .15f
        val y = (((i * 29 + 5) % 89) / 89f + phase * speed) % 1f
        val x = baseX + .03f * kotlin.math.sin((y * 6f + i).toDouble()).toFloat()
        val size = unit * (.010f + (i % 3) * .003f)
        rotate(degrees = (y * 360f + i * 40f), pivot = Offset(x * w, y * h)) {
            drawOval(Color(0xFFFFB7CF).copy(alpha = .30f + (i % 3) * .08f), Offset(x * w - size, y * h - size * .55f),
                Size(size * 2f, size * 1.1f))
        }
    }
}

/** Slanted beams from the surface; [shimmer] breathes their brightness for the ambient layer. */
internal fun DrawScope.drawLightRays(w: Float, h: Float, shimmer: Float) {
    listOf(.18f to .9f, .42f to 1.2f, .66f to .8f, .86f to 1.0f).forEachIndexed { i, (x, spread) ->
        val glow = .10f + .04f * kotlin.math.sin(shimmer + i * 1.3f).toFloat()
        val ray = Path().apply {
            moveTo(w * (x - .03f), 0f); lineTo(w * (x + .03f), 0f)
            lineTo(w * (x + .12f * spread), h * .75f); lineTo(w * (x - .06f * spread), h * .75f); close()
        }
        drawPath(ray, Brush.verticalGradient(listOf(Color(0xFF9BEAFF).copy(alpha = glow), Color.Transparent), 0f, h * .75f))
    }
}

/** Small rising bubbles; [phase] 0..1 lifts them for the ambient layer. */
internal fun DrawScope.drawBubbles(w: Float, h: Float, unit: Float, phase: Float) {
    for (i in 0 until 16) {
        val x = ((i * 47 + 23) % 101) / 101f
        val speed = .5f + (i % 5) * .12f
        val y = 1f - ((((i * 37 + 3) % 97) / 97f + phase * speed) % 1f)
        val r = unit * (.005f + (i % 4) * .0025f)
        val wobble = .01f * kotlin.math.sin((y * 9f + i).toDouble()).toFloat()
        drawCircle(Color(0xFFBDF3FF).copy(alpha = .22f), r, Offset((x + wobble) * w, y * h), style = Stroke(unit * .0014f))
    }
}
