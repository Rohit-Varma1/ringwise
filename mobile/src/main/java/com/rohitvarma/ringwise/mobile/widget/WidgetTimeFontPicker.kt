package com.rohitvarma.ringwise.mobile.widget

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.mobile.R

/**
 * The Time font choice (2026-10-31): every font as a tile showing a time in it, four to a row, all on screen
 * (no sideways scrolling). The widget preview above shows the choice on the real card.
 */
@OptIn(ExperimentalTextApi::class)
@Composable
internal fun TimeFontPicker(selected: WidgetTimeFont, onSelect: (WidgetTimeFont) -> Unit) {
    Text("Time font", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    Spacer(modifier = Modifier.height(4.dp))
    Text(
        "The face of the big time on this design. The new ones are lighter and a touch softer than pure white; " +
            "\"Design's own\" keeps the design's bold digits.",
        color = Color(0xFF8899A6), fontSize = 11.sp,
    )
    Spacer(modifier = Modifier.height(10.dp))
    val families = remember {
        WidgetTimeFont.entries.associateWith { font ->
            font.font?.let { FontFamily(Font(it)) }
                ?: FontFamily(Font(R.font.big_shoulders_variable, FontWeight.Black,
                    variationSettings = FontVariation.Settings(FontVariation.weight(900))))
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WidgetTimeFont.entries.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { font ->
                    val on = font == selected
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (on) Color(0xFF1E2A3A) else Color(0xFF111824))
                            .border(if (on) 2.dp else 1.dp, if (on) Color(0xFF7CC6FF) else Color(0xFF233042), RoundedCornerShape(12.dp))
                            .clickable { onSelect(font) }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                    ) {
                        Box(modifier = Modifier.height(40.dp), contentAlignment = Alignment.Center) {
                            Text("9:41", fontFamily = families[font], fontSize = 30.sp,
                                color = Color.White.copy(alpha = font.whiteAlpha), maxLines = 1)
                        }
                        Text(font.label, color = if (on) Color.White else Color(0xFF8899A6), fontSize = 9.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, lineHeight = 11.sp)
                    }
                }
                repeat(4 - row.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}
