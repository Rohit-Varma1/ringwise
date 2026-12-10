package com.rohitvarma.ringwise.mobile.announcement

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rohitvarma.ringwise.mobile.Palette
import com.rohitvarma.ringwise.mobile.SettingCardHeader
import com.rohitvarma.ringwise.mobile.SettingsHint
import com.rohitvarma.ringwise.mobile.SettingsSubheading
import com.rohitvarma.ringwise.mobile.ringwiseSliderColors
import com.rohitvarma.ringwise.mobile.ringwiseSwitchColors
import com.rohitvarma.ringwise.mobile.settingsCard
import kotlin.math.roundToInt

private const val TASKER_ACTION = "com.rohitvarma.ringwise.SET_ANNOUNCEMENT"
private const val TASKER_PACKAGE = "com.rohitvarma.ringwise"
private const val TASKER_CLASS = "com.rohitvarma.ringwise.mobile.announcement.AnnouncementControlReceiver"

@Composable
internal fun AnnouncementSettings() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val prefs = remember(context) { AnnouncementPreferences(context) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var allowed by remember { mutableStateOf(prefs.automationAllowed) }
    var volume by remember { mutableFloatStateOf(prefs.volume.toFloat()) }
    var playing by remember { mutableStateOf(false) }
    var taskerSetupVisible by rememberSaveable { mutableStateOf(false) }
    val preview = remember(context) {
        AlarmAnnouncement(context, onBusy = { playing = it }, onError = {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
        })
    }
    DisposableEffect(preview, owner, prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            enabled = prefs.enabled
            allowed = prefs.automationAllowed
            volume = prefs.volume.toFloat()
        }
        prefs.store.registerOnSharedPreferenceChangeListener(listener)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) preview.stop()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            prefs.store.unregisterOnSharedPreferenceChangeListener(listener)
            owner.lifecycle.removeObserver(observer)
            preview.close()
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsCard(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingCardHeader(
                glyph = "🗣️",
                tint = Palette.Sky,
                title = "Announce alarm name",
                subtitle = if (enabled) "Speaks the name once when an alarm rings" else "Off",
                trailing = {
                    Switch(
                        checked = enabled,
                        onCheckedChange = { prefs.enabled = it; enabled = it },
                        colors = ringwiseSwitchColors(),
                    )
                },
            )
            if (enabled) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Announcement volume",
                        color = Palette.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text("${volume.roundToInt()}%", color = Palette.SkyBright, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = volume,
                    onValueChange = { volume = it; preview.stop() },
                    onValueChangeFinished = { prefs.volume = volume.roundToInt() },
                    valueRange = 1f..100f,
                    steps = 98,
                    colors = ringwiseSliderColors(),
                )
                OutlinedButton(
                    onClick = {
                        if (playing) {
                            preview.stop()
                        } else {
                            preview.speak("Ringwise. This is your alarm announcement preview.", volume.roundToInt())
                        }
                    },
                    shape = RoundedCornerShape(50),
                ) { Text(if (playing) "Stop preview" else "Preview announcement") }
            }
            SettingsHint(
                "Works with alarm sound off; Snooze or Dismiss stops it. Uses an offline speech " +
                    "voice at its own volume, then restores media volume.",
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth().settingsCard(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingCardHeader(
                glyph = "▦",
                tint = Palette.Amber,
                title = "Automation (Tasker)",
                subtitle = if (allowed) "Other apps can turn announcements on or off" else "Off",
                trailing = {
                    Switch(
                        checked = allowed,
                        onCheckedChange = { prefs.automationAllowed = it; allowed = it },
                        colors = ringwiseSwitchColors(),
                    )
                },
            )
            Text(
                if (taskerSetupVisible) "Hide setup  ▴" else "Show Tasker setup  ▾",
                color = Palette.SkyBright,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clickable { taskerSetupVisible = !taskerSetupVisible }
                    .padding(vertical = 4.dp),
            )
            AnimatedVisibility(visible = taskerSetupVisible) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsSubheading("Send Intent")
                    TaskerField("Action", TASKER_ACTION)
                    TaskerField("Package", TASKER_PACKAGE)
                    TaskerField("Class", TASKER_CLASS)
                    TaskerField("Target", "Broadcast Receiver", copyable = false)
                    TaskerField("Extra", "state:off  or  state:on", copyable = false)
                    SettingsHint(
                        "Office profile: send state:off on entry and state:on on exit. Off stops a " +
                            "current announcement; on applies to the next alarm. Local to this phone.",
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskerField(label: String, value: String, copyable: Boolean = true) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Palette.TextMuted, fontSize = 11.sp, lineHeight = 14.sp)
            Text(
                value,
                color = Palette.TextPrimary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        if (copyable) {
            TextButton(onClick = {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
            }) {
                Text("Copy", color = Palette.SkyBright, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
