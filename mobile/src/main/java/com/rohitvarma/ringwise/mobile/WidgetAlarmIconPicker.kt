package com.rohitvarma.ringwise.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.mobile.widget.RingwiseWidgetUpdater
import com.rohitvarma.ringwise.mobile.widget.WidgetAlarmIcon
import com.rohitvarma.ringwise.mobile.widget.WidgetAlarmIcons
import com.rohitvarma.ringwise.mobile.widget.suggestWidgetAlarmIcon

@Composable
internal fun WidgetAlarmIconPickerButton(alarmId: String, label: String, accent: Color) {
    val context = LocalContext.current
    val preferences = remember(context) { WidgetAlarmIcons(context) }
    var expanded by remember(alarmId) { mutableStateOf(false) }
    // null means Auto: the icon follows the alarm's label.
    var choice by remember(alarmId) { mutableStateOf(preferences.choice(alarmId)) }
    val autoIcon = remember(label) { suggestWidgetAlarmIcon(label) ?: WidgetAlarmIcon.ALARM }
    val shown = choice ?: autoIcon
    val options: List<WidgetAlarmIcon?> = listOf(null) + WidgetAlarmIcon.entries
    TextButton(onClick = { choice = preferences.choice(alarmId); expanded = true },
        contentPadding = PaddingValues(0.dp)) {
        Icon(painterResource(shown.drawable), contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text("Icon", color = accent, fontSize = 12.sp)
    }
    if (expanded) AlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text("Widget icon") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Choose a symbol for this alarm’s widgets on this phone. Auto picks one from the alarm’s name.")
                options.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { icon ->
                            val isSelected = choice == icon
                            OutlinedButton(onClick = {
                                preferences.save(alarmId, icon)
                                choice = icon
                                expanded = false
                                RingwiseWidgetUpdater.updateAllWidgets(context)
                            }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 12.dp, horizontal = 2.dp),
                                border = BorderStroke(if (isSelected) 2.dp else 1.dp,
                                    if (isSelected) accent else accent.copy(alpha = .3f))) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(painterResource((icon ?: autoIcon).drawable), contentDescription = null,
                                        tint = accent, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.height(6.dp))
                                    Text(icon?.title ?: "Auto", fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text("Close") } },
    )
}
