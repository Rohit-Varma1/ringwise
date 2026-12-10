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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** The colours and amounts of one art design, as its [ArtStyleSpec] names them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WidgetArtSettings(design: UpNextDesign, style: WidgetArtStyle, onChange: (WidgetArtStyle) -> Unit) {
    val spec = design.artSpec ?: return
    // Which colour is being edited: 0 main, 1 second, 2 third.
    var editing by remember(design) { mutableStateOf<Int?>(null) }
    val blue = Color(0xFF7CC6FF)
    val grey = Color(0xFF8899A6)
    val sliderColors = SliderDefaults.colors(thumbColor = blue, activeTrackColor = blue,
        inactiveTrackColor = Color(0xFF223147))

    @Composable
    fun colourRow(label: String, argb: Long, slot: Int) {
        Row(Modifier.fillMaxWidth().clickable { editing = slot }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).background(Color(argb or 0xFF000000), CircleShape))
            Spacer(Modifier.width(12.dp))
            Text(label, Modifier.weight(1f), color = Color.White, fontSize = 13.sp)
            Text("#%06X".format(argb and 0xFFFFFF), color = grey, fontSize = 12.sp)
        }
    }

    Column(Modifier.fillMaxWidth().background(Color(0xFF151D29), RoundedCornerShape(16.dp)).padding(16.dp)) {
        Text("${spec.name} colours", color = Color.White, fontWeight = FontWeight.Medium)
        Text("${spec.colorLabel} follows", color = grey, fontSize = 12.sp)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                ArtColorSource.URGENCY to "How close it is",
                ArtColorSource.ALARM to "The alarm's colour",
                ArtColorSource.CUSTOM to "My colour",
            ).forEach { (source, label) ->
                FilterChip(
                    selected = style.source == source,
                    onClick = { onChange(style.copy(source = source)) },
                    label = { Text(label, fontSize = 12.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = blue,
                        selectedLabelColor = Color(0xFF070B12),
                        containerColor = Color(0xFF141C2A),
                        labelColor = Color.White,
                    ),
                )
            }
        }
        Text(
            when (style.source) {
                ArtColorSource.URGENCY -> "Uses Your alarm colours below: one for each band of time left."
                ArtColorSource.ALARM -> "Uses the colour of each alarm's icon."
                ArtColorSource.CUSTOM -> "One colour for every alarm."
            },
            color = grey, fontSize = 11.sp,
        )
        if (style.source == ArtColorSource.CUSTOM) colourRow(spec.colorLabel, style.color, 0)
        spec.secondLabel?.let { colourRow(it, style.second, 1) }
        spec.thirdLabel?.let { colourRow(it, style.third, 2) }
        if (spec.seeThrough) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("See-through", color = Color.White, fontSize = 13.sp)
                Text("${(style.seeThrough * 100).roundToInt()}%", color = blue, fontSize = 13.sp)
            }
            Slider(value = style.seeThrough, onValueChange = { onChange(style.copy(seeThrough = it)) },
                valueRange = 0f..1f, colors = sliderColors)
            Text("0% is solid colour. Higher lets the glass show through it; the colour itself stays the same.",
                color = grey, fontSize = 11.sp)
        }
        spec.strengthLabel?.let { label ->
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, color = Color.White, fontSize = 13.sp)
                Text("${(style.strength * 100).roundToInt()}%", color = blue, fontSize = 13.sp)
            }
            Slider(value = style.strength, onValueChange = { onChange(style.copy(strength = it)) },
                valueRange = 0f..1f, colors = sliderColors)
            spec.strengthHint?.let { Text(it, color = grey, fontSize = 11.sp) }
        }
        spec.hoursLabel?.let { label ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, color = Color.White, fontSize = 13.sp)
                Text("${style.hours} h", color = blue, fontSize = 13.sp)
            }
            Slider(value = style.hours.toFloat(), onValueChange = { onChange(style.copy(hours = it.roundToInt())) },
                valueRange = 1f..12f, steps = 10, colors = sliderColors)
        }
        spec.flagLabel?.let { label ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), color = Color.White, fontSize = 13.sp)
                Switch(checked = style.flag, onCheckedChange = { onChange(style.copy(flag = it)) },
                    colors = SwitchDefaults.colors(checkedTrackColor = blue))
            }
        }
        TextButton(onClick = { onChange(spec.default) },
            colors = ButtonDefaults.textButtonColors(contentColor = blue)) { Text("Reset ${spec.name}") }
    }
    editing?.let { slot ->
        val (title, initial) = when (slot) {
            0 -> spec.colorLabel to style.color
            1 -> spec.secondLabel.orEmpty() to style.second
            else -> spec.thirdLabel.orEmpty() to style.third
        }
        WidgetColorDialog(title, initial, allowAuto = false, onDismiss = { editing = null }, onSave = { color ->
            if (color != null) onChange(when (slot) {
                0 -> style.copy(color = color)
                1 -> style.copy(second = color)
                else -> style.copy(third = color)
            })
            editing = null
        })
    }
}
