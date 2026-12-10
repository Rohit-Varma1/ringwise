package com.rohitvarma.ringwise.wear

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Text
import com.rohitvarma.ringwise.core.suggestAlarmCategory

/** Calm blue used when the alarm's title doesn't suggest a category. */
internal val DefaultRingAccent = Color(0xFF9BD7FF)

internal val RingInk = Color(0xFF081018)

/**
 * The ringing screen's accent: the same category colour the phone's alarm cards use for this
 * title, so a medicine alarm glows mint on both devices.
 */
internal fun ringAccentFor(title: String): Color =
    suggestAlarmCategory(title)?.accentArgb?.let { Color(it) } ?: DefaultRingAccent

/** True when the user turned animations off (Remove animations / animator scale 0). */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember(resolver) {
        runCatching {
            Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Accent-tinted night backdrop with a glowing ring hugging the round face. While [ringing], the
 * ring slowly turns and breathes; otherwise (snooze picker, delete confirm) it settles to a calm
 * dim outline. [snoozePosition] (0..1) draws a short arc on the right edge showing where the
 * crown is in the snooze list.
 */
@Composable
internal fun RingingBackdrop(
    accent: Color,
    ringing: Boolean,
    reduceMotion: Boolean,
    snoozePosition: Float?,
    modifier: Modifier = Modifier,
    // Read while drawing, so the countdown redraws without recomposing the screen.
    countdownProgress: () -> Float? = { null },
    content: @Composable BoxScope.() -> Unit,
) {
    val animate = ringing && !reduceMotion
    val transition = rememberInfiniteTransition(label = "ringBackdrop")
    val spin by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(9_000, easing = LinearEasing)),
        label = "ringSpin",
    )
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_150), RepeatMode.Reverse),
        label = "ringBreath",
    )
    val intensity by animateFloatAsState(
        targetValue = if (ringing) 1f else 0.35f,
        animationSpec = tween(450),
        label = "ringIntensity",
    )
    val pulse = if (animate) breath else 0.5f
    val rotation = if (animate) spin else 0f
    val arcPosition by animateFloatAsState(
        targetValue = snoozePosition ?: 0f,
        animationSpec = tween(220),
        label = "snoozeArc",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF06080C)),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            // Soft accent bloom from the middle, a touch brighter on each pulse.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = (0.16f + 0.10f * pulse) * intensity),
                        lerp(Color(0xFF0A131D), accent, 0.06f),
                        Color(0xFF06080C),
                    ),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
            )

            val stroke = 3.dp.toPx()
            val inset = stroke / 2f + 1.5.dp.toPx()
            val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
            val topLeft = Offset(inset, inset)
            // Wide faint glow under the ring.
            drawCircle(
                color = accent.copy(alpha = (0.10f + 0.12f * pulse) * intensity),
                radius = radius - inset,
                style = Stroke(width = stroke * 4f),
            )
            // Comet-style ring: bright head fading to nothing around the face.
            rotate(rotation) {
                drawArc(
                    brush = Brush.sweepGradient(
                        0f to accent.copy(alpha = 0f),
                        0.55f to accent.copy(alpha = 0.25f * intensity),
                        1f to accent.copy(alpha = (0.65f + 0.35f * pulse) * intensity),
                        center = center,
                    ),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }

            if (snoozePosition != null) {
                // Track on the right edge (like a scrollbar), with the thumb at the current choice.
                val trackSweep = 60f
                val trackStart = -trackSweep / 2f
                drawArc(
                    color = Color.White.copy(alpha = 0.14f),
                    startAngle = trackStart,
                    sweepAngle = trackSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                val thumbSweep = 12f
                drawArc(
                    color = accent,
                    startAngle = trackStart + (trackSweep - thumbSweep) * arcPosition,
                    sweepAngle = thumbSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke * 1.4f, cap = StrokeCap.Round),
                )
            }
            val countdown = countdownProgress()
            if (countdown != null && countdown > 0f) {
                // Crown auto-snooze: fills clockwise from 12 o'clock; full = snoozed.
                drawArc(
                    color = lerp(accent, Color.White, 0.25f),
                    startAngle = -90f,
                    sweepAngle = 360f * countdown.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke * 1.4f, cap = StrokeCap.Round),
                )
            }
        }
        content()
    }
}

/** Small chip with a breathing mic dot, shown while voice commands are live. */
@Composable
internal fun ListeningChip(status: String, accent: Color, reduceMotion: Boolean) {
    val transition = rememberInfiniteTransition(label = "listening")
    val glow by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "listeningDot",
    )
    Row(
        modifier = Modifier
            .background(accent.copy(alpha = 0.14f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(6.dp)
                .alpha(if (reduceMotion) 1f else glow)
                .background(accent, CircleShape),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            status,
            color = accent,
            fontSize = 9.sp,
            maxLines = 2,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Compact pill for small facts such as "3 alarms due now". */
@Composable
internal fun RingInfoChip(text: String, accent: Color) {
    Text(
        text,
        modifier = Modifier
            .background(accent.copy(alpha = 0.16f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        color = accent,
        fontSize = 9.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
