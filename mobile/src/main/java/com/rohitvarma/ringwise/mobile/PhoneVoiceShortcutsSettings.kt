package com.rohitvarma.ringwise.mobile

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun VoiceShortcutsSettingsCard() {
    val context = LocalContext.current
    var shortcutPinned by remember { mutableStateOf(PhoneVoiceShortcutManager.isPinned(context)) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PhoneRingingVoiceSettingsCard()
        Column(
            modifier = Modifier.fillMaxWidth().settingsCard(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingCardHeader(
                glyph = "🎙",
                tint = Palette.Sky,
                title = "Speak Ringwise",
                subtitle = "Set alarms by talking, with the same parser as your watch",
            )
            SettingsHint(
                "Monthly dates, several times, repeats, end dates, countdowns and rotating instructions.",
            )
            Button(
                onClick = {
                    context.startActivity(PhoneVoiceCaptureActivity.intent(context))
                },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Sky,
                    contentColor = Palette.OnAccent,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_voice_alarm),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text("Speak now", fontWeight = FontWeight.Bold)
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().settingsCard(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsSubheading("Start Speak Ringwise faster")
            VoiceShortcutOptionRow(
                glyph = "⌂",
                title = "Home-screen shortcut",
                summary = if (shortcutPinned) "Pinned · also in the icon’s long-press menu" else "Also in the icon’s long-press menu",
                buttonLabel = if (shortcutPinned) "Added" else "Add",
                buttonEnabled = !shortcutPinned,
                onClick = {
                    when (PhoneVoiceShortcutManager.requestPin(context)) {
                        PinShortcutResult.Requested -> {
                            statusMessage = "Confirm Add to Home screen in the system dialog."
                            shortcutPinned = PhoneVoiceShortcutManager.isPinned(context)
                        }
                        PinShortcutResult.AlreadyPinned -> {
                            shortcutPinned = true
                            statusMessage = "Speak Alarm is already on the Home screen."
                        }
                        PinShortcutResult.Unsupported -> {
                            statusMessage = "Hold the Ringwise icon, then drag Speak alarm to the Home screen."
                        }
                    }
                },
            )
            VoiceShortcutOptionRow(
                glyph = "▦",
                title = "Quick Settings tile",
                summary = "Swipe down from any app",
                buttonLabel = "Add",
                onClick = {
                    PhoneVoiceQuickTileManager.requestAdd(context) { result ->
                        statusMessage = result.userMessage(context)
                    }
                },
            )
            statusMessage?.let { message -> SettingsHint(message, color = Palette.AmberSoft) }
        }
    }
}

@Composable
private fun VoiceShortcutOptionRow(
    glyph: String,
    title: String,
    summary: String,
    buttonLabel: String,
    buttonEnabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SettingsGlyphTile(glyph = glyph, tint = Palette.Sky, size = 38.dp)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 8.dp),
        ) {
            Text(title, color = Palette.TextPrimary, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
            Text(summary, color = Palette.TextSecondary, fontSize = 12.sp, lineHeight = 16.sp)
        }
        OutlinedButton(
            onClick = onClick,
            enabled = buttonEnabled,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        ) {
            Text(buttonLabel, fontWeight = FontWeight.Bold)
        }
    }
}

private fun QuickTileAddResult.userMessage(context: Context): String = when (this) {
    QuickTileAddResult.Added -> "Speak Ringwise was added to Quick Settings."
    QuickTileAddResult.AlreadyAdded -> "Speak Ringwise is already in Quick Settings."
    QuickTileAddResult.NotAdded -> "The Quick Settings tile was not added."
    QuickTileAddResult.OpenQuickSettingsManually ->
        "Open Quick Settings editing and drag Speak Ringwise into your active tiles."
    QuickTileAddResult.Unavailable -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        "This phone could not open the tile-add dialog. Add Speak Ringwise from Quick Settings editing."
    } else {
        context.getString(R.string.voice_tile_label) +
            " can be added from Quick Settings editing."
    }
}
