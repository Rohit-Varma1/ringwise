package com.rohitvarma.ringwise.mobile

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * One consistent set of outline symbols for Settings, drawn in the same style as the widget's
 * alarm icons. Callers keep passing their short glyph keys; unknown keys fall back to the glyph.
 */
@DrawableRes
internal fun settingIconFor(glyph: String): Int? = when (glyph) {
    "🎨" -> R.drawable.ic_setting_palette
    "🎙" -> R.drawable.ic_setting_mic
    "🔔" -> R.drawable.ic_setting_bell
    "🔊" -> R.drawable.ic_setting_speaker
    "🗣️" -> R.drawable.ic_setting_announce
    "😴" -> R.drawable.ic_setting_snooze
    "📈" -> R.drawable.ic_setting_ramp
    "📳" -> R.drawable.ic_setting_vibrate
    "☀️" -> R.drawable.ic_widget_symbol_sun
    "⏹️" -> R.drawable.ic_setting_stop
    "⏱️" -> R.drawable.ic_setting_timer
    "☁️" -> R.drawable.ic_setting_cloud
    "✓" -> R.drawable.ic_setting_tasks
    "🕘" -> R.drawable.ic_setting_history
    "📦" -> R.drawable.ic_widget_symbol_package
    "⌂" -> R.drawable.ic_setting_home
    "▦" -> R.drawable.ic_setting_tile
    "✦" -> R.drawable.ic_setting_sparkle
    "⤓" -> R.drawable.ic_setting_update
    else -> null
}

/** A soft gradient tile in the row's colour holding its outline symbol. */
@Composable
internal fun SettingsGlyphTile(glyph: String, tint: Color, size: Dp = 44.dp) {
    val shape = RoundedCornerShape(size * 0.32f)
    Box(
        modifier = Modifier
            .size(size)
            .background(
                Brush.linearGradient(listOf(tint.copy(alpha = 0.26f), tint.copy(alpha = 0.10f))),
                shape,
            )
            .border(1.dp, tint.copy(alpha = 0.30f), shape)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        val icon = settingIconFor(glyph)
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = lerpColor(tint, Color.White, 0.25f),
                modifier = Modifier.size(size * 0.52f),
            )
        } else {
            Text(glyph, fontSize = (size.value * 0.47f).sp)
        }
    }
}

private fun lerpColor(from: Color, to: Color, fraction: Float) = Color(
    red = from.red + (to.red - from.red) * fraction,
    green = from.green + (to.green - from.green) * fraction,
    blue = from.blue + (to.blue - from.blue) * fraction,
    alpha = from.alpha,
)
