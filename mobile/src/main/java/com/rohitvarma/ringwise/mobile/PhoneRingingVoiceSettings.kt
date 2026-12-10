package com.rohitvarma.ringwise.mobile

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rohitvarma.ringwise.core.RingingVoicePreferences

@Composable
internal fun PhoneRingingVoiceSettingsCard() {
    val context = LocalContext.current
    val preferences = remember { RingingVoicePreferences(context) }
    var enabled by remember { mutableStateOf(preferences.enabled) }
    var permissionDenied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        preferences.enabled = granted
        enabled = granted
        permissionDenied = !granted
    }
    Column(
        modifier = Modifier.fillMaxWidth().settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "🎙",
            tint = Palette.SkyBright,
            title = "Voice while ringing",
            subtitle = if (enabled) "Say “snooze”, “snooze for 10 minutes” or “dismiss”" else "Off",
            trailing = {
                Switch(
                    checked = enabled,
                    onCheckedChange = { checked ->
                        permissionDenied = false
                        if (checked && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            permission.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            preferences.enabled = checked
                            enabled = checked
                        }
                    },
                    colors = ringwiseSwitchColors(),
                )
            },
        )
        SettingsHint(
            "Listens only while the ringing screen is open and may need internet. “Snooze” on " +
                "its own means 10 minutes. Turn on the watch separately in Ringwise on the watch.",
        )
        if (permissionDenied) SettingsHint(
            "Allow Microphone in Ringwise’s app permissions, then turn this on again.",
            color = Palette.AmberSoft,
        )
    }
}
