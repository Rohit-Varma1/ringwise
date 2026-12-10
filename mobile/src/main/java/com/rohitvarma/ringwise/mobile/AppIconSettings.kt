package com.rohitvarma.ringwise.mobile

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val AppIconCardShape = RoundedCornerShape(22.dp)
private val AppIconOptionShape = RoundedCornerShape(20.dp)

@Composable
internal fun AppIconPickerCard(
    selected: LauncherIcon,
    onSelect: (LauncherIcon) -> Unit,
) {
    var message by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Palette.Surface, AppIconCardShape)
                .border(1.dp, Palette.Hairline, AppIconCardShape)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "Home-screen icon",
                color = Palette.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                "Alarms, widgets and the Speak alarm shortcut keep working with every icon.",
                color = Palette.TextSecondary,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            LauncherIcon.entries.chunked(3).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    row.forEach { icon ->
                        AppIconOption(
                            icon = icon,
                            selected = icon == selected,
                            modifier = Modifier.weight(1f),
                            // Re-applying the current icon is harmless and also repairs a
                            // launcher that shows two (e.g. after the default icon changed).
                            onClick = {
                                onSelect(icon)
                                message = "Switched to ${icon.displayName}. Your launcher can take a " +
                                    "few seconds to update. If Ringwise leaves your Home screen, add it " +
                                    "back from the app drawer."
                            },
                        )
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        message?.let {
            Text(
                it,
                color = Palette.AmberSoft,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }
}

@Composable
private fun AppIconOption(
    icon: LauncherIcon,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(AppIconOptionShape)
            .background(if (selected) Palette.Sky.copy(alpha = 0.14f) else Palette.SurfaceLow)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) Palette.Sky else Palette.Hairline,
                shape = AppIconOptionShape,
            )
            .clickable(role = Role.RadioButton, onClickLabel = "Use ${icon.displayName}", onClick = onClick)
            .padding(vertical = 14.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LauncherIconPreview(icon, size = 58.dp)
        Text(
            icon.displayName,
            color = if (selected) Palette.SkyBright else Palette.TextPrimary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** The icon as a round launcher mask shows it: the 108dp adaptive canvas cropped to its middle 72dp. */
@Composable
internal fun LauncherIconPreview(icon: LauncherIcon, size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(colorResource(icon.backgroundColor)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(icon.foreground),
            contentDescription = null,
            modifier = Modifier.requiredSize(size * 1.5f),
        )
    }
}

/**
 * Ringwise's in-app logo: the application icon (what notifications and App info show) as a rounded
 * tile, zoomed slightly so the symbol fills it like the launcher does.
 */
@Composable
internal fun RingwiseLogo(size: Dp, cornerRadius: Dp) {
    val icon = LauncherIcon.DEFAULT
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(colorResource(icon.backgroundColor))
            .semantics { contentDescription = "Ringwise" },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(icon.foreground),
            contentDescription = null,
            modifier = Modifier.requiredSize(size * 1.25f),
        )
    }
}
