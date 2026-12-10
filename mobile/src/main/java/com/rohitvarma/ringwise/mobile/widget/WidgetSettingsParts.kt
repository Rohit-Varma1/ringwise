package com.rohitvarma.ringwise.mobile.widget

import android.graphics.Bitmap
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** The Up Next designs by kind, in the order the picker shows them; a new design joins its row. */
internal val upNextDesignGroups: List<Pair<String, List<Pair<UpNextDesign, String>>>> = listOf(
    "Lists" to listOf(
        UpNextDesign.AGENDA to "Up Next", UpNextDesign.FOCUS to "Focus", UpNextDesign.NEXT_12_HOURS to "Next 12 hours",
        UpNextDesign.TIMELINE to "Timeline", UpNextDesign.DECK to "Deck", UpNextDesign.TODAY to "Today",
        UpNextDesign.SWIPE_DECK to "Swipe deck",
    ),
    "Art" to listOf(
        UpNextDesign.AURORA to "Aurora", UpNextDesign.TIDE to "Tide", UpNextDesign.TICKET to "Ticket",
        UpNextDesign.POSTER to "Poster", UpNextDesign.NEON to "Neon", UpNextDesign.SPLIT_FLAP to "Split-flap",
        UpNextDesign.CASCADE to "Cascade", UpNextDesign.FUSE to "Fuse", UpNextDesign.BOKEH to "Bokeh",
        UpNextDesign.METRO to "Metro", UpNextDesign.PILLARS to "Pillars", UpNextDesign.BLOCK to "Block",
        UpNextDesign.STAINED_GLASS to "Stained glass", UpNextDesign.CAPSULE to "Capsule",
        UpNextDesign.CAPSULE_NOIR to "Capsule Noir", UpNextDesign.CAPSULE_CHAMPAGNE to "Capsule Champagne",
        UpNextDesign.CAPSULE_FROST to "Capsule Frost",
        UpNextDesign.CHROME to "Chrome", UpNextDesign.RIM_LIGHT to "Rim light",
    ),
    "Glow" to listOf(
        UpNextDesign.HALO_GLASS to "Halo glass", UpNextDesign.COLOR_TIDE to "Colour tide",
        UpNextDesign.SIGNAL_TILES to "Signal tiles", UpNextDesign.ECLIPSE to "Eclipse",
        UpNextDesign.SILK_CURRENT to "Silk current",
    ),
    "Colour" to listOf(
        UpNextDesign.COLOUR_TILES to "Colour tiles", UpNextDesign.FILL_COLUMN to "Fill column",
        UpNextDesign.BATTERY to "Battery", UpNextDesign.HOURGLASS to "Hourglass", UpNextDesign.CANDLE to "Candle",
        UpNextDesign.LAVA_LAMP to "Lava lamp", UpNextDesign.SOLID_TIME to "Solid time",
    ),
    "Alive" to listOf(
        UpNextDesign.COMET to "Comet", UpNextDesign.LANTERN to "Lantern", UpNextDesign.WATERFALL to "Waterfall",
        UpNextDesign.DROPLET to "Clear water", UpNextDesign.FOGGED_GLASS to "Fogged glass", UpNextDesign.STORM to "Storm",
        UpNextDesign.WISP to "Wisp", UpNextDesign.BRIM to "Brim",
    ),
)

/**
 * The widget as it will look with [config], drawn by the widget's own code over [backdrop]. It
 * redraws a moment after the settings stop changing, and keeps the last picture meanwhile.
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
internal fun WidgetRealPreview(
    appWidgetId: Int,
    config: WidgetConfiguration,
    theme: AppThemeConfiguration,
    wallpaperHarmony: WidgetWallpaperHarmony?,
    minutesUntil: Long,
    backdrop: Brush,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var picture by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(config, minutesUntil, wallpaperHarmony) {
        // A slider sends many values a second; draw once it rests.
        delay(80)
        val parts = withContext(Dispatchers.Default) {
            WidgetPreviewRenderer.parts(context, appWidgetId, config, theme, wallpaperHarmony, minutesUntil)
        }
        picture = WidgetPreviewRenderer.draw(context, parts)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(20.dp))
            .background(backdrop)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        picture?.let {
            Image(bitmap = it.asImageBitmap(), contentDescription = "Widget preview", contentScale = ContentScale.Fit)
        }
    }
}

/**
 * The design picker: every design as a small real picture, in a grid under its kind's name (with how
 * many it holds), so all of them are on the page and a new one shows at the end of its kind. No row
 * scrolls sideways: a design past the screen's edge gave no sign it was there (Rohit, 2026-10-19).
 * The pictures use the settings the screen opened with; the preview above shows every change.
 */
@RequiresApi(Build.VERSION_CODES.S)
@Composable
internal fun UpNextDesignPicker(
    appWidgetId: Int,
    selected: UpNextDesign,
    baseConfig: WidgetConfiguration,
    theme: AppThemeConfiguration,
    wallpaperHarmony: WidgetWallpaperHarmony?,
    onSelect: (UpNextDesign) -> Unit,
) {
    val context = LocalContext.current
    val thumbnails = remember { mutableStateMapOf<UpNextDesign, Bitmap>() }
    // Every picture is on the page at once, so they are drawn one after another (the chosen one
    // first) and kept at the size they show: dozens at the widget's own size would hold a lot of memory.
    LaunchedEffect(Unit) {
        val widthPx = (THUMBNAIL_PICTURE_DP * context.resources.displayMetrics.density).roundToInt()
        val order = listOf(selected) + upNextDesignGroups.flatMap { group -> group.second.map { it.first } }
        for (design in order.distinct()) {
            if (design in thumbnails) continue
            val parts = withContext(Dispatchers.Default) {
                WidgetPreviewRenderer.parts(context, appWidgetId, baseConfig.copy(upNextDesign = design),
                    theme, wallpaperHarmony, minutesUntil = 34L)
            }
            val full = WidgetPreviewRenderer.draw(context, parts)
            thumbnails[design] = withContext(Dispatchers.Default) {
                val heightPx = (full.height.toFloat() * widthPx / full.width).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(full, widthPx, heightPx, true).also { if (it !== full) full.recycle() }
            }
        }
    }
    BoxWithConstraints {
        val columns = (maxWidth / THUMBNAIL_MIN_DP.dp).toInt().coerceAtLeast(2)
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            upNextDesignGroups.forEach { (group, designs) ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${group.uppercase()} · ${designs.size}", color = Color(0xFF7C8B9C), fontSize = 10.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    designs.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { (design, label) ->
                                DesignThumbnail(label, thumbnails[design], design == selected, Modifier.weight(1f)) {
                                    onSelect(design)
                                }
                            }
                            // A short last row keeps the grid's columns.
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/** The narrowest a thumbnail may be; the grid fits as many columns as this allows. */
private const val THUMBNAIL_MIN_DP = 96

/** The width a thumbnail's picture is kept at: a little over the widest it shows. */
private const val THUMBNAIL_PICTURE_DP = 140f

@Composable
private fun DesignThumbnail(label: String, picture: Bitmap?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(100f / 92f)
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.radialGradient(listOf(Color(0xFF1E2838), Color(0xFF070B12))))
                .border(if (selected) 2.dp else 1.dp, if (selected) Color(0xFF7CC6FF) else Color(0xFF223147),
                    RoundedCornerShape(14.dp))
                .padding(6.dp),
            contentAlignment = Alignment.Center,
        ) {
            picture?.let {
                Image(bitmap = it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(label, color = if (selected) Color(0xFF7CC6FF) else Color.White, fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A group of settings under a header that opens and closes it. */
@Composable
internal fun SettingsSection(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF0F1622))
            .border(1.dp, Color(0xFF1B2638), RoundedCornerShape(18.dp)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                if (!expanded) Text(summary, color = Color(0xFF8899A6), fontSize = 12.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Text(if (expanded) "▲" else "▼", color = Color(0xFF7CC6FF), fontSize = 12.sp)
        }
        if (expanded) {
            Column(modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 12.dp)) { content() }
        }
    }
}
