package com.rohitvarma.ringwise.mobile

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.mobile.data.AppUpdateInfo

/** What the home banner and the Settings row show about website updates. */
data class AppUpdateUiState(
    val installedVersionName: String,
    val available: AppUpdateInfo? = null,
    val bannerDismissed: Boolean = false,
    val checking: Boolean = false,
    val status: String? = null,
    val notificationsEnabled: Boolean = true,
) {
    val bannerUpdate: AppUpdateInfo? get() = available?.takeUnless { bannerDismissed }
}

/**
 * Home-screen card for a newer Ringwise build: a glass panel lit by the theme's primary and accent
 * colors, with a slow light sheen when Android animations are on.
 */
@Composable
internal fun AppUpdateBanner(
    update: AppUpdateInfo,
    installedVersionName: String,
    onGetUpdate: () -> Unit,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(26.dp)
    val primary = Palette.Sky
    val accent = Palette.Amber
    val animate = remember { ValueAnimator.areAnimatorsEnabled() }
    val sheen = if (animate) {
        val transition = rememberInfiniteTransition(label = "updateSheen")
        val progress by transition.animateFloat(
            initialValue = -0.6f,
            targetValue = 1.6f,
            animationSpec = infiniteRepeatable(tween(7_000, easing = LinearEasing), RepeatMode.Restart),
            label = "updateSheenProgress",
        )
        progress
    } else {
        null
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        lerp(Palette.SurfaceHigh, primary, 0.24f),
                        lerp(Palette.Surface, primary, 0.08f),
                        lerp(Palette.SurfaceLow, accent, 0.12f),
                    ),
                ),
            )
            .drawWithContent {
                drawContent()
                // A soft halo in the top-right corner, then a faint diagonal sheen gliding across.
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(accent.copy(alpha = 0.20f), Color.Transparent),
                        center = Offset(size.width * 0.92f, 0f),
                        radius = size.width * 0.45f,
                    ),
                    radius = size.width * 0.45f,
                    center = Offset(size.width * 0.92f, 0f),
                )
                sheen?.let { p ->
                    val x = size.width * p
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.07f), Color.Transparent),
                            start = Offset(x - size.width * 0.25f, 0f),
                            end = Offset(x + size.width * 0.05f, size.height),
                        ),
                    )
                }
            }
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(primary.copy(alpha = 0.70f), Palette.Hairline, accent.copy(alpha = 0.55f)),
                ),
                shape = shape,
            )
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(58.dp)
                        .background(
                            Brush.radialGradient(listOf(primary.copy(alpha = 0.35f), Color.Transparent)),
                            CircleShape,
                        ),
                )
                RingwiseLogo(size = 44.dp, cornerRadius = 14.dp)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    "NEW VERSION",
                    color = Palette.SkyBright,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 2.sp,
                )
                Text(
                    "Ringwise ${update.versionName} is ready",
                    color = Palette.TextPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    "You have $installedVersionName · from Rohit Downloads",
                    color = Palette.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onNotNow) {
                Text("Not now", color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(6.dp))
            Button(
                onClick = onGetUpdate,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = primary,
                    contentColor = Palette.OnAccent,
                ),
            ) {
                Text("Get update  ↓", fontWeight = FontWeight.Black, letterSpacing = 0.3.sp)
            }
        }
    }
}

/** Settings row: tap to check now; shows the last result, or a download button once found. */
@Composable
internal fun AppUpdateSettingsRow(
    state: AppUpdateUiState,
    onCheck: () -> Unit,
    onGetUpdate: (AppUpdateInfo) -> Unit,
) {
    val update = state.available
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !state.checking, onClick = onCheck)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsGlyphTile(glyph = "⤓", tint = Palette.SkyBright)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text("Check for updates", color = Palette.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp)
            Text(
                when {
                    state.checking -> "Checking Rohit Downloads…"
                    state.status != null -> state.status
                    update != null -> "Ringwise ${update.versionName} is ready"
                    else -> "Ringwise ${state.installedVersionName}"
                },
                color = if (update != null && !state.checking) Palette.Mint else Palette.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                maxLines = 2,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (update != null) {
            Button(
                onClick = { onGetUpdate(update) },
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Sky,
                    contentColor = Palette.OnAccent,
                ),
            ) {
                Text("Get", fontWeight = FontWeight.Bold)
            }
        } else {
            OutlinedButton(
                onClick = onCheck,
                enabled = !state.checking,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                border = BorderStroke(1.dp, Palette.Sky.copy(alpha = 0.55f)),
            ) {
                Text(
                    if (state.checking) "Checking…" else "Check",
                    color = if (state.checking) Palette.TextMuted else Palette.SkyBright,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** Settings switch for the background check and its "new version" notification. */
@Composable
internal fun AppUpdateNotificationsRow(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onEnabledChange(!enabled) }
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsGlyphTile(glyph = "🔔", tint = Palette.Amber)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text("Update notifications", color = Palette.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp)
            Text(
                if (enabled) "Checks twice a day, tells you once per version"
                else "Off · check here or watch for the home banner",
                color = Palette.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                maxLines = 2,
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = enabled, onCheckedChange = onEnabledChange, colors = ringwiseSwitchColors())
    }
}
