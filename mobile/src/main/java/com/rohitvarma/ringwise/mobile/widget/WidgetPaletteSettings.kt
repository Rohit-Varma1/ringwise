package com.rohitvarma.ringwise.mobile.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun WidgetPaletteSettings(palette: WidgetUrgencyPalette, onChange: (WidgetUrgencyPalette) -> Unit) {
    var editing by remember { mutableStateOf<Int?>(null) }
    val names = listOf("More than 4 hours", "1–4 hours", "15–60 minutes", "Within 15 minutes")
    val colors = listOf(palette.far, palette.later, palette.soon, palette.imminent)
    Column(Modifier.fillMaxWidth().background(Color(0xFF151D29), RoundedCornerShape(16.dp)).padding(16.dp)) {
        Text("Your alarm colours", color = Color.White)
        Text("Tap a band to change its colour. Auto rim follows these too.", color = Color(0xFFACB8C8), fontSize = 12.sp)
        names.forEachIndexed { index, name ->
            val color = colors[index]
            Row(Modifier.fillMaxWidth().clickable { editing = index }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(28.dp).background(Color(color ?: 0xFF7CC6FF), CircleShape))
                Spacer(Modifier.width(12.dp))
                Text(name, Modifier.weight(1f), color = Color.White, fontSize = 13.sp)
                Text(color?.let { "#%06X".format(it and 0xFFFFFF) } ?: "Auto", color = Color(0xFFACB8C8), fontSize = 12.sp)
            }
        }
        TextButton(onClick = { onChange(WidgetUrgencyPalette()) }, colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF7CC6FF))) { Text("Reset colour defaults") }
    }
    editing?.let { index ->
        WidgetColorDialog(names[index], colors[index], index == 0,
            onDismiss = { editing = null }, onSave = { color ->
                onChange(when (index) {
                    0 -> palette.copy(far = color)
                    1 -> palette.copy(later = color!!)
                    2 -> palette.copy(soon = color!!)
                    else -> palette.copy(imminent = color!!)
                })
                editing = null
            })
    }
}

@Composable
internal fun WidgetColorDialog(title: String, initial: Long?, allowAuto: Boolean, onDismiss: () -> Unit, onSave: (Long?) -> Unit) {
    var hex by remember { mutableStateOf("%06X".format((initial ?: 0xFF7CC6FF) and 0xFFFFFF)) }
    val color = parseWidgetColor(hex)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Preview", fontSize = 12.sp)
            Box(Modifier.fillMaxWidth().background(Color(color ?: 0xFF7CC6FF), RoundedCornerShape(50)).padding(12.dp), contentAlignment = Alignment.Center) {
                Text(when (title) { "More than 4 hours" -> "In 6h 30m"; "1–4 hours" -> "In 2h 10m"; "Within 15 minutes" -> "08:00"; else -> "In 34m" }, color = Color(widgetColorText(color ?: 0xFF7CC6FF)))
            }
            listOf(0xFF7CC6FF, 0xFF76E6D2, 0xFFA8A0FF, 0xFFFFB45C, 0xFFFF6F61, 0xFFFF8FBA).chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { option ->
                        TextButton(modifier = Modifier.semantics { contentDescription = "Colour #%06X".format(option and 0xFFFFFF) }, onClick = { hex = "%06X".format(option and 0xFFFFFF) },
                            colors = ButtonDefaults.textButtonColors(containerColor = Color(option), contentColor = Color(widgetColorText(option)))) {
                            Text(if (color == option) "✓" else "●")
                        }
                    }
                }
            }
            OutlinedTextField(value = hex, onValueChange = { hex = it }, label = { Text("Hex colour · RRGGBB") }, singleLine = true, isError = color == null)
            if (color == null) Text("Use six hex digits, for example 76E6D2.", fontSize = 12.sp)
            if (allowAuto) TextButton(onClick = { onSave(null) }) { Text("Use automatic time-of-day colour") }
        }
    }, confirmButton = { TextButton(enabled = color != null, onClick = { onSave(color) }) { Text("Use colour") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}
