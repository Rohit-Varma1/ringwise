package com.rohitvarma.ringwise.mobile.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.mobile.Palette
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentPreferences
import kotlin.math.abs
import kotlin.math.roundToInt

/** Smallest card height that still fits the clock and the action row. */
private const val MIN_CARD_HEIGHT_DP = 96f

/** Upper end of the manual card-height slider. */
private const val MAX_CARD_HEIGHT_DP = 220f

/** Card height the live preview and the slider thumb fall back to while in Auto mode. */
private const val AUTO_PREVIEW_CARD_HEIGHT_DP = 130f

/**
 * Reference geometry for the live preview only: a typical phone gives a compact widget about 96dp
 * for its first launcher row and about 202dp for two rows.
 */
private const val PREVIEW_SINGLE_ROW_DP = 96f
private const val PREVIEW_TWO_ROW_DP = 202f

private data class GrowthPreset(
    val label: String,
    val fraction: Float,
    val guide: String,
)

private val RESIZE_GROWTH_PRESETS = listOf(
    GrowthPreset("Compact", 0.15f, "Snug card with lots of empty space below"),
    GrowthPreset("Balanced", WidgetHeightPolicy.DEFAULT_GROWTH_FRACTION, "Recommended middle ground"),
    GrowthPreset("Airy", 0.55f, "Roomier card, about half of each extra row"),
    GrowthPreset("Fill Row", 1.00f, "Card uses every pixel you drag out"),
)

class WidgetConfigureActivity : ComponentActivity() {

    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val prefs = WidgetPreferences(this)
        WidgetCardSessions.end(this, appWidgetId)
        val upNext = RingwiseWidgetKinds.isUpNext(this, appWidgetId)
        // A new widget starts from the look of an Ringwise widget already on the home screen, so it
        // pairs without setting everything again. A panel's widget (GestureControl) is never the
        // source: its look is chosen for the panel. With none to copy, the defaults apply.
        val initialConfig = if (!prefs.hasSaved(appWidgetId)) {
            val source = RingwiseWidgetKinds.collectionWidgetIds(this).firstOrNull {
                it != appWidgetId && prefs.hasSaved(it) && RingwiseWidgetKinds.isOnHomeScreen(this, it)
            }
            val base = source?.let { prefs.load(it) } ?: WidgetConfiguration.DEFAULT
            if (upNext) base.copy(navigationMode = WidgetNavigationMode.TAP_FLIP, cardHeightDp = 0f) else base
        } else prefs.load(appWidgetId)
        val appTheme = AppThemePreferences(this).load()
        Palette.applyTheme(appTheme)

        setContent {
            WidgetConfigureScreen(
                appWidgetId = appWidgetId,
                initialConfig = initialConfig,
                upNext = upNext,
                embeddedHost = AppWidgetManager.getInstance(this).getAppWidgetOptions(appWidgetId)
                    .getBoolean(WidgetHeightPolicy.FREEFORM_HOST_OPTION, false) ||
                    getSharedPreferences(WidgetCardSessions.HOST_SESSION_PREFS, MODE_PRIVATE).contains("widget_$appWidgetId"),
                appTheme = appTheme,
                onSave = { updatedConfig ->
                    prefs.save(appWidgetId, updatedConfig)
                    val appWidgetManager = AppWidgetManager.getInstance(this)
                    // Only refresh the provider that actually owns this id. Updating both made the
                    // hero and compact layouts race and could leave the widget on the wrong layout.
                    val isHero = appWidgetId in appWidgetManager.getAppWidgetIds(
                        android.content.ComponentName(this, RingwiseHeroWidgetProvider::class.java),
                    )
                    // Keep the activity foreground until the new RemoteViews are delivered.
                    // Closing immediately can leave the launcher showing the old configuration
                    // if Android freezes the provider while its asynchronous update is queued.
                    RingwiseWidgetUpdater.updateWidget(
                        this,
                        appWidgetManager,
                        appWidgetId,
                        isCompact = !isHero,
                    ).invokeOnCompletion { failure ->
                        runOnUiThread {
                            if (!isDestroyed && !isFinishing) {
                                if (failure != null) android.widget.Toast.makeText(this,
                                    "Settings saved; widget refresh will retry on its next update.", android.widget.Toast.LENGTH_LONG).show()
                                val resultValue = Intent().apply {
                                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                                }
                                setResult(Activity.RESULT_OK, resultValue)
                                finish()
                            }
                        }
                    }
                },
                onCancel = { finish() },
            )
        }
    }
}

private enum class SampleWallpaper(
    val label: String,
    val brush: Brush,
    val harmony: WidgetWallpaperHarmony,
) {
    OBSIDIAN(
        "Dark Starfield",
        Brush.radialGradient(
            colors = listOf(Color(0xFF1E2838), Color(0xFF070B12)),
        ),
        WidgetWallpaperHarmony(accentArgb = 0xFF1E2838, isLight = false),
    ),
    NEON_SUNSET(
        "Neon Sunset",
        Brush.linearGradient(
            colors = listOf(Color(0xFF5A134F), Color(0xFF15193B), Color(0xFF0F324D)),
        ),
        WidgetWallpaperHarmony(accentArgb = 0xFF5A134F, isLight = false),
    ),
    CYBER_GRID(
        "Cyber Grid",
        Brush.linearGradient(
            colors = listOf(Color(0xFF0A2B36), Color(0xFF13172E)),
        ),
        WidgetWallpaperHarmony(accentArgb = 0xFF0A2B36, isLight = false),
    ),
    LIGHT_AURA(
        "Light Aurora",
        Brush.linearGradient(
            colors = listOf(Color(0xFFD6E9FA), Color(0xFFB1CDEC)),
        ),
        WidgetWallpaperHarmony(accentArgb = 0xFFB1CDEC, isLight = true),
    ),
}

@Composable
private fun WidgetConfigureScreen(
    appWidgetId: Int,
    initialConfig: WidgetConfiguration,
    embeddedHost: Boolean,
    upNext: Boolean,
    appTheme: AppThemeConfiguration,
    onSave: (WidgetConfiguration) -> Unit,
    onCancel: () -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    var opacity by remember { mutableFloatStateOf(initialConfig.opacity) }
    var tintMode by remember { mutableStateOf(initialConfig.tintMode) }
    var timeAware by remember { mutableStateOf(initialConfig.timeAware) }
    var timeAwareScope by remember { mutableStateOf(initialConfig.timeAwareScope) }
    var urgencyPalette by remember { mutableStateOf(initialConfig.urgencyPalette) }
    var customTintArgb by remember { mutableLongStateOf(initialConfig.customTintArgb) }
    var specularHighlight by remember { mutableStateOf(initialConfig.specularHighlight) }
    var borderGlow by remember { mutableStateOf(initialConfig.borderGlow) }
    var rimMode by remember { mutableStateOf(initialConfig.rimMode) }
    var rimColorArgb by remember { mutableLongStateOf(initialConfig.rimColorArgb) }
    var rimWidthDp by remember { mutableFloatStateOf(initialConfig.rimWidthDp) }
    var borderWidthDp by remember { mutableFloatStateOf(initialConfig.borderWidthDp) }
    var cornerRadiusDp by remember { mutableFloatStateOf(initialConfig.cornerRadiusDp) }
    var showCountdown by remember { mutableStateOf(initialConfig.showCountdown) }
    var showQuickToggle by remember { mutableStateOf(initialConfig.showQuickToggle) }
    var cardHeightDp by remember { mutableFloatStateOf(initialConfig.cardHeightDp) }
    var resizeGrowth by remember { mutableFloatStateOf(initialConfig.resizeGrowth) }
    var navigationMode by remember { mutableStateOf(initialConfig.navigationMode) }
    var timeTap by remember { mutableStateOf(initialConfig.timeTap) }
    var undoSeconds by remember { mutableIntStateOf(initialConfig.undoSeconds) }
    var undoStyle by remember { mutableStateOf(initialConfig.undoStyle) }
    var timeFont by remember { mutableStateOf(initialConfig.timeFont) }
    var peekReturnSeconds by remember { mutableIntStateOf(initialConfig.peekReturnSeconds) }
    var upNextDesign by remember { mutableStateOf(initialConfig.upNextDesign) }
    var artStyles by remember { mutableStateOf(initialConfig.artStyles) }

    var previewMinutesUntil by remember { mutableLongStateOf(34L) }
    var designOpen by remember { mutableStateOf(true) }
    var glassOpen by remember { mutableStateOf(false) }
    var urgencyOpen by remember { mutableStateOf(false) }
    var buttonsOpen by remember { mutableStateOf(false) }
    var selectedWallpaper by remember { mutableStateOf(SampleWallpaper.OBSIDIAN) }

    val currentConfig = WidgetConfiguration(
        opacity = opacity,
        tintMode = tintMode,
        timeAware = timeAware,
        timeAwareScope = timeAwareScope,
        urgencyPalette = urgencyPalette,
        customTintArgb = customTintArgb,
        specularHighlight = specularHighlight,
        borderGlow = borderGlow,
        borderWidthDp = borderWidthDp,
        rimMode = rimMode,
        rimColorArgb = rimColorArgb,
        rimWidthDp = rimWidthDp,
        cornerRadiusDp = cornerRadiusDp,
        showCountdown = showCountdown,
        showQuickToggle = showQuickToggle,
        cardHeightDp = cardHeightDp,
        resizeGrowth = resizeGrowth,
        navigationMode = navigationMode,
        timeTap = timeTap,
        peekReturnSeconds = peekReturnSeconds,
        undoSeconds = undoSeconds,
        undoStyle = undoStyle,
        timeFont = timeFont,
        upNextDesign = upNextDesign,
        artStyles = artStyles,
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0F18))
            // The screen draws edge to edge, so keep the header off the status bar and the Save
            // button off the navigation bar, where a tap on it pressed Home instead.
            .systemBarsPadding()
            .padding(16.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onCancel) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_arrow_back),
                    contentDescription = "Cancel",
                    tint = Color.White,
                )
            }
            Text(
                text = stringResource(R.string.widget_configure_title),
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.width(48.dp))
        }

        Spacer(modifier = Modifier.height(12.dp))

        // The widget as it will look, drawn by the widget's own code; it stays in view while the
        // settings below scroll.
        if (upNext && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            WidgetRealPreview(appWidgetId, currentConfig, appTheme, selectedWallpaper.harmony, previewMinutesUntil,
                selectedWallpaper.brush, Modifier.fillMaxWidth().height(160.dp))
            Spacer(modifier = Modifier.height(6.dp))
            // How far away the sample alarm is, to see the colours change as it gets close.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(390L to "6h 30m", 130L to "2h 10m", 34L to "34m", 8L to "8m").forEach { (minutes, label) ->
                    val chosen = previewMinutesUntil == minutes
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (chosen) Color(0xFF1E2D44) else Color(0xFF121927))
                            .border(1.dp, if (chosen) Color(0xFF7CC6FF) else Color(0xFF223147), RoundedCornerShape(10.dp))
                            .clickable { previewMinutesUntil = minutes },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, color = if (chosen) Color.White else Color(0xFF90A4AE), fontSize = 12.sp)
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            if (!upNext) {
                // Live Preview Container
                Text(
                    text = "LIVE HOME SCREEN PREVIEW",
                    color = Color(0xFF7CC6FF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.2.sp,
                )
                Spacer(modifier = Modifier.height(8.dp))

                // Simulated Wallpaper Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(selectedWallpaper.brush)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    WidgetLivePreviewCard(
                        config = currentConfig,
                        previewMinutesUntil = previewMinutesUntil,
                        appTheme = appTheme,
                        wallpaperHarmony = selectedWallpaper.harmony,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(150.dp),
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (timeAware) {
                    Text("Preview countdown", color = Color(0xFF8899A6), fontSize = 11.sp)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(390L to "6h 30m", 130L to "2h 10m", 34L to "34m", 8L to "8m").forEach { (minutes, label) ->
                            FilterChip(selected = previewMinutesUntil == minutes, onClick = { previewMinutesUntil = minutes },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color(0xFF1E2D44),
                                    selectedLabelColor = Color.White, containerColor = Color(0xFF121927), labelColor = Color(0xFF90A4AE)),
                                label = { Text(label) })
                        }
                    }
                }

                // Wallpaper Switcher Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SampleWallpaper.entries.forEach { wallpaper ->
                        FilterChip(
                            selected = selectedWallpaper == wallpaper,
                            onClick = { selectedWallpaper = wallpaper },
                            label = { Text(wallpaper.label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF1E2D44),
                                selectedLabelColor = Color.White,
                                containerColor = Color(0xFF121927),
                                labelColor = Color(0xFF90A4AE),
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selectedWallpaper == wallpaper,
                                borderColor = Color(0xFF263854),
                                selectedBorderColor = Color(0xFF7CC6FF),
                            ),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Wallpaper harmony is automatic · reflections follow your home-screen palette",
                    color = Color(0xFF8899A6),
                    fontSize = 11.sp,
                )

                Spacer(modifier = Modifier.height(20.dp))

            }

            if (upNext) {
                SettingsSection("Design", upNextDesignGroups.flatMap { it.second }.firstOrNull { it.first == upNextDesign }?.second ?: "",
                    designOpen, { designOpen = !designOpen }) {
                    // Up Next's page design. Every design keeps the same actions; only the layout changes.
                    // The chosen one's name and description come first, then its colours, then every design.
                    SettingCard {
                        Text(upNextDesignGroups.flatMap { it.second }.firstOrNull { it.first == upNextDesign }?.second ?: "",
                            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = when (upNextDesign) {
                                UpNextDesign.AGENDA -> "Your next alarm as a card, with the ones after it as rows."
                                UpNextDesign.FOCUS -> "How long until your next alarm, big. Tap a time below to look ahead."
                                UpNextDesign.NEXT_12_HOURS -> "A strip of the next 12 hours above the card. Tap the strip to jump to an alarm."
                                UpNextDesign.TIMELINE -> "A line from now down through your next alarm and the ones after it. Tap a row to bring it up."
                                UpNextDesign.DECK -> "Your next alarm as a card, with the next two stacked behind it. Tap a card behind to bring it forward."
                                UpNextDesign.TODAY -> "How many of today's alarms are done, the latest ones as chips, then your next alarm. A skip counts as done."
                                UpNextDesign.SWIPE_DECK -> "Deck as Android's own card stack: flick a card up or down to go through your alarms."
                                UpNextDesign.AURORA -> "Light rises from the bottom of the glass as your next alarm gets close, in the colour of how close it is."
                                UpNextDesign.TIDE -> "The glass fills like water over the hours before your next alarm. Full means it's about to ring."
                                UpNextDesign.TICKET -> "Your next alarm as a boarding pass, with the buttons on the tear-off stub."
                                UpNextDesign.POSTER -> "The time as big as the glass allows. The colon carries the colour."
                                UpNextDesign.NEON -> "The time as a lit glass tube. Brightest on a dark wallpaper."
                                UpNextDesign.SPLIT_FLAP -> "A departure board: flaps for your next alarm and a line for each of the two after. Tap a line to bring it up."
                                UpNextDesign.CASCADE -> "Your next three times, each smaller and fainter than the one before. Tap a time below to bring it up."
                                UpNextDesign.FUSE -> "A spark burns along a cord toward your next alarm. The lit piece on the right is the time left."
                                UpNextDesign.BOKEH -> "Each coming alarm is a light. The next one is close and sharp with its time inside; later ones sit further back. Tap a light's time to bring it up."
                                UpNextDesign.METRO -> "Your alarms as stops on a line. You're the train, and the next stop is the big one. Tap a stop's time to bring it up."
                                UpNextDesign.PILLARS -> "A column of light for each coming alarm. The sooner it is, the taller it stands. Tap a column's time to bring it up."
                                UpNextDesign.BLOCK -> "The alarm's colour takes over the glass from the left as it gets close, and the time changes colour where the two halves meet."
                                UpNextDesign.STAINED_GLASS -> "A leaded window with a pane per alarm. The next one is the big pane, lit in its colour; later ones run down the side. Tap a pane's time to bring it up."
                                UpNextDesign.CAPSULE -> "A glass capsule that fills with the alarm's colour as it gets close. The time changes colour under the surface, and the small capsules are the alarms after it."
                                UpNextDesign.CAPSULE_NOIR -> "Capsule in smoked glass: a deep liquid lit from within fills it as the alarm gets close, the time stays white, and the colour glows along the bottom of the glass."
                                UpNextDesign.CAPSULE_CHAMPAGNE -> "Capsule in a fine gold frame, with a sparkling liquid that rises as the alarm gets close and the time in champagne gold above it."
                                UpNextDesign.CAPSULE_FROST -> "Capsule in satin frosted glass: the alarm's colour glows softly through the frost as it fills, under a white time."
                                UpNextDesign.CHROME -> "The time in polished metal, mirrored in the floor. The alarm's colour climbs the metal as it gets close."
                                UpNextDesign.RIM_LIGHT -> "Tall dark digits between two lights, on a wet floor. The warm light grows and the cool one fades as the alarm gets close."
                                UpNextDesign.HALO_GLASS -> "A soft inner halo grows brighter as the alarm approaches. The countdown carries the same urgency colour."
                                UpNextDesign.COLOR_TIDE -> "A luminous wave rises behind the time as the alarm approaches, leaving the controls clear."
                                UpNextDesign.SIGNAL_TILES -> "A bold coloured countdown beneath the time makes approaching alarms easy to spot."
                                UpNextDesign.ECLIPSE -> "A dark eclipse protects the clock while its corona fills with the alarm's urgency colour."
                                UpNextDesign.SILK_CURRENT -> "Fine ribbons of light gather behind the clock as the alarm approaches."
                                UpNextDesign.COLOUR_TILES -> "The next alarm is a big tile in its colour; the next three are smaller tiles in theirs. Tap a small tile to bring that alarm up."
                                UpNextDesign.FILL_COLUMN -> "A glass column fills with the alarm's colour as it gets close, past marks where the colour changes."
                                UpNextDesign.BATTERY -> "A battery of the hours before the alarm. It fills cell by cell, in the alarm's colour, as the alarm comes."
                                UpNextDesign.HOURGLASS -> "An hourglass of the last five hours, its sand in the alarm's colour. The sand runs into the bottom bulb as the alarm comes."
                                UpNextDesign.CANDLE -> "A candle in the alarm's colour burns down as the alarm comes, past marks where the colour changes. Its flame grows near the end."
                                UpNextDesign.LAVA_LAMP -> "The whole card is a lava lamp in the alarm's colour. The lava rises and fills the card as the alarm comes."
                                UpNextDesign.SOLID_TIME -> "The time itself as giant solid digits in the alarm's colour."
                                UpNextDesign.COMET -> "The time inside a ring, with a comet in the alarm's colour circling it once a minute. The ring fills behind the comet as the alarm comes."
                                UpNextDesign.LANTERN -> "A lamp swings over the time, and its light, in the alarm's colour, sweeps across the digits. Brighter as the alarm comes."
                                UpNextDesign.WATERFALL -> "Hours over minutes, and beside them a channel where light falls into a pool that rises as the alarm comes. The buttons stand in a rail down the right edge."
                                UpNextDesign.DROPLET -> "A drop of clear water runs down the glass over the last five hours. The light it gathers is the alarm's colour; beads slide down its trail and join it, and it reaches the pool at the bottom when the alarm is due."
                                UpNextDesign.BRIM -> "The time is blown from clear glass, and the alarm's colour is a glowing liquid inside it: nearly empty four hours away, to the brim when it is due. The surface rocks and bubbles rise on the first alarm's card; later pages are still."
                                UpNextDesign.FOGGED_GLASS -> "The card is fogged glass lit from behind in the alarm's colour. The time is wiped clear in the fog, and a drop runs down the edge clearing a streak; the fog breathes and beads slip down."
                                UpNextDesign.STORM -> "A towering storm cloud in the alarm's colour under the stars. Lightning grows down from it and strikes the digits, every five seconds with hours to go and faster as the alarm comes; between strikes the far towers flicker."
                                UpNextDesign.WISP -> "Smoke in the alarm's colour rises slowly from the corner in ribbons that curl past the digits and thin away."
                            },
                            color = Color(0xFF8899A6),
                            fontSize = 11.sp,
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // An art design's own colours; the glass, corners and rim below apply to it too.
                    if (upNextDesign.art) {
                        WidgetArtSettings(upNextDesign, currentConfig.artStyle()) { style ->
                            artStyles = artStyles + (upNextDesign to style)
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    // The big time's font, on the designs that draw their time as a picture (2026-10-31).
                    // Brim's digits are its glass, drawn in the face its draft was approved in.
                    if (upNextDesign in WidgetColourDesigns.designs && upNextDesign != UpNextDesign.BRIM) {
                        SettingCard {
                            TimeFontPicker(timeFont) { timeFont = it }
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    // Every design, after the chosen one's description and colours, so those stay near
                    // the preview however long the list grows.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SettingCard {
                            UpNextDesignPicker(appWidgetId, upNextDesign, initialConfig, appTheme, selectedWallpaper.harmony) {
                                upNextDesign = it
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            SettingsSection("Glass", "${(opacity * 100).roundToInt()}% glass · ${cornerRadiusDp.roundToInt()} dp corners",
                glassOpen, { glassOpen = !glassOpen }) {
                // Control 1: Translucency Opacity
                SettingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Glass Translucency", color = Color.White, fontWeight = FontWeight.Medium)
                        Text(
                            "${(opacity * 100).roundToInt()}%",
                            color = Color(0xFF7CC6FF),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Slider(
                        value = opacity,
                        onValueChange = { opacity = it },
                        valueRange = 0.15f..0.90f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF7CC6FF),
                            activeTrackColor = Color(0xFF7CC6FF),
                            inactiveTrackColor = Color(0xFF223147),
                        ),
                    )
                }


                Spacer(modifier = Modifier.height(12.dp))

                // Control 2: Tint Mode
                SettingCard {
                    Text("Glass Tint", color = Color.White, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TintChip(
                            label = "App Theme",
                            selected = tintMode == WidgetTintMode.MATCH_APP_THEME,
                            accentColor = Color(appTheme.primaryArgb),
                            onClick = { tintMode = WidgetTintMode.MATCH_APP_THEME },
                            modifier = Modifier.weight(1f),
                        )
                        TintChip(
                            label = "Frosted Ice",
                            selected = tintMode == WidgetTintMode.FROST_WHITE,
                            accentColor = Color.White,
                            onClick = { tintMode = WidgetTintMode.FROST_WHITE },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    // Two to a row: four side by side broke "Obsidian" over two lines on a phone.
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TintChip(
                            label = "Obsidian",
                            selected = tintMode == WidgetTintMode.SMOKED_OBSIDIAN,
                            accentColor = Color(0xFF141824),
                            onClick = { tintMode = WidgetTintMode.SMOKED_OBSIDIAN },
                            modifier = Modifier.weight(1f),
                        )
                        TintChip(
                            label = "Custom",
                            selected = tintMode == WidgetTintMode.CUSTOM,
                            accentColor = Color(customTintArgb),
                            onClick = { tintMode = WidgetTintMode.CUSTOM },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (tintMode == WidgetTintMode.CUSTOM) {
                        Spacer(modifier = Modifier.height(12.dp))
                        val customColors = listOf(
                            0xFF7CC6FFL, 0xFF50E3C2L, 0xFFB388FFL,
                            0xFFFFD166L, 0xFFFF6B8BL, 0xFF4AE290L,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            customColors.forEach { colorVal ->
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(Color(colorVal))
                                        .border(
                                            width = if (customTintArgb == colorVal) 3.dp else 1.dp,
                                            color = if (customTintArgb == colorVal) Color.White else Color.Transparent,
                                            shape = CircleShape,
                                        )
                                        .clickable { customTintArgb = colorVal },
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Control 3: Specular Highlight & Glow Border
                SettingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Specular Rim Light", color = Color.White, fontWeight = FontWeight.Medium)
                            Text("Glossy reflection bevel catching overhead light", color = Color(0xFF8899A6), fontSize = 12.sp)
                        }
                        Switch(
                            checked = specularHighlight,
                            onCheckedChange = { specularHighlight = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF7CC6FF),
                                checkedTrackColor = Color(0xFF26496B),
                            ),
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Luminous Perimeter Glow", color = Color.White, fontWeight = FontWeight.Medium)
                            Text("Soft neon gradient along the widget border", color = Color(0xFF8899A6), fontSize = 12.sp)
                        }
                        Switch(
                            checked = borderGlow,
                            onCheckedChange = { borderGlow = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF7CC6FF),
                                checkedTrackColor = Color(0xFF26496B),
                            ),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                SettingCard {
                    Text("Accent rim", color = Color.White, fontWeight = FontWeight.Medium)
                    Text("Control the coloured edge and progress glow separately from the alarm colours.",
                        color = Color(0xFF8899A6), fontSize = 12.sp)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WidgetRimMode.entries.forEach { mode ->
                            FilterChip(
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = Color.Transparent, labelColor = Color(0xFFB7C6D4),
                                    selectedContainerColor = Color(0x337CC6FF), selectedLabelColor = Color.White),
                                selected = rimMode == mode,
                                onClick = { rimMode = mode },
                                label = { Text(when (mode) {
                                    WidgetRimMode.AUTO -> "Auto"
                                    WidgetRimMode.FIXED -> "Fixed"
                                    WidgetRimMode.OFF -> "Off"
                                }) },
                            )
                        }
                    }
                    Text(when (rimMode) {
                        WidgetRimMode.AUTO -> "Follows alarm urgency when Time-aware is on; otherwise follows the glass."
                        WidgetRimMode.FIXED -> "Keeps your chosen rim colour, even when an alarm is near."
                        WidgetRimMode.OFF -> "Hides the coloured rim. Glass reflections and countdown colours stay as set."
                    }, color = Color(0xFF8899A6), fontSize = 11.sp)
                    if (rimMode == WidgetRimMode.FIXED) {
                        listOf(
                            listOf("Ice" to 0xFF7CC6FFL, "Mint" to 0xFF76E6D2L, "Lilac" to 0xFFB7A2FFL),
                            listOf("Pearl" to 0xFFE7EDF5L, "Gold" to 0xFFFFC46BL, "Rose" to 0xFFFF91B8L),
                        ).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { (name, argb) ->
                                    FilterChip(
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = Color.Transparent, labelColor = Color(0xFFB7C6D4),
                                    selectedContainerColor = Color(0x337CC6FF), selectedLabelColor = Color.White),
                                        selected = rimColorArgb == argb,
                                        onClick = { rimColorArgb = argb },
                                        label = { Text(name, color = Color(argb)) },
                                    )
                                }
                            }
                        }
                    }
                    if (rimMode != WidgetRimMode.OFF) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Rim thickness", color = Color.White)
                            Text(String.format(java.util.Locale.US, "%.1f dp", rimWidthDp), color = Color(0xFF7CC6FF))
                        }
                        Slider(value = rimWidthDp, onValueChange = { rimWidthDp = it }, valueRange = 0.5f..3f,
                            colors = SliderDefaults.colors(thumbColor = Color(0xFF7CC6FF),
                                activeTrackColor = Color(0xFF7CC6FF), inactiveTrackColor = Color(0xFF223147)))
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                // Control 4: Corner Radius
                SettingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Corner Curvature", color = Color.White, fontWeight = FontWeight.Medium)
                        Text("${cornerRadiusDp.roundToInt()} dp", color = Color(0xFF7CC6FF), fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = cornerRadiusDp,
                        onValueChange = { cornerRadiusDp = it },
                        valueRange = 14f..36f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF7CC6FF),
                            activeTrackColor = Color(0xFF7CC6FF),
                            inactiveTrackColor = Color(0xFF223147),
                        ),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (upNext) {
                    // Wallpaper Switcher Chips
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SampleWallpaper.entries.forEach { wallpaper ->
                            FilterChip(
                                selected = selectedWallpaper == wallpaper,
                                onClick = { selectedWallpaper = wallpaper },
                                label = { Text(wallpaper.label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF1E2D44),
                                    selectedLabelColor = Color.White,
                                    containerColor = Color(0xFF121927),
                                    labelColor = Color(0xFF90A4AE),
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selectedWallpaper == wallpaper,
                                    borderColor = Color(0xFF263854),
                                    selectedBorderColor = Color(0xFF7CC6FF),
                                ),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Wallpaper harmony is automatic · reflections follow your home-screen palette",
                        color = Color(0xFF8899A6),
                        fontSize = 11.sp,
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                }
            }
            Spacer(modifier = Modifier.height(12.dp))

            SettingsSection("Urgency colours", if (timeAware) "Colours follow how close the alarm is" else "Off",
                urgencyOpen, { urgencyOpen = !urgencyOpen }) {
                // Time-aware behavior is independent from the selected glass style.
                SettingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Time-aware accents", color = Color.White, fontWeight = FontWeight.Medium)
                            Text(
                                "Keep this glass style while urgency accents warm as the alarm nears",
                                color = Color(0xFF8899A6),
                                fontSize = 12.sp,
                            )
                        }
                        Switch(
                            checked = timeAware,
                            onCheckedChange = { timeAware = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFFFFB45C),
                                checkedTrackColor = Color(0xFF6B4426),
                            ),
                        )
                    }
                    if (timeAware) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Colour", color = Color.White, fontSize = 13.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WidgetTimeAwareScope.entries.forEach { scope ->
                                FilterChip(
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = Color.Transparent, labelColor = Color(0xFFB7C6D4),
                                        selectedContainerColor = Color(0x33FFB45C), selectedLabelColor = Color.White),
                                    selected = timeAwareScope == scope,
                                    onClick = { timeAwareScope = scope },
                                    label = { Text(when (scope) {
                                        WidgetTimeAwareScope.FULL -> "Full"
                                        WidgetTimeAwareScope.COUNTDOWN_ONLY -> "Countdown"
                                        WidgetTimeAwareScope.CIRCLE_ONLY -> "Circle"
                                    }) },
                                )
                            }
                        }
                        Text(
                            text = when (timeAwareScope) {
                                WidgetTimeAwareScope.FULL -> "Rim, countdown, buttons and icon circle all follow the alarm's distance."
                                WidgetTimeAwareScope.COUNTDOWN_ONLY -> "Only the countdown pill takes a soft colour, once an alarm is within 4 hours."
                                WidgetTimeAwareScope.CIRCLE_ONLY -> "Only the icon's ring changes colour, once an alarm is within 4 hours."
                            },
                            color = Color(0xFF8899A6),
                            fontSize = 11.sp,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Choose the colours for each countdown band below. " +
                                "The rim follows these colours in Auto; choose Fixed below for a calm edge.",
                            color = Color(0xFF8899A6),
                            fontSize = 11.sp,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (timeAware) {
                    WidgetPaletteSettings(urgencyPalette) { urgencyPalette = it }
                    Spacer(modifier = Modifier.height(12.dp))
                }

            }
            Spacer(modifier = Modifier.height(12.dp))

            SettingsSection("Buttons & timing", "Undo ${undoSeconds}s · peek return " +
                (if (peekReturnSeconds > 0) "${peekReturnSeconds}s" else "off"), buttonsOpen, { buttonsOpen = !buttonsOpen }) {
                // Control 5: Widget Elements
                SettingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Show Live Countdown Badge", color = Color.White, fontWeight = FontWeight.Medium)
                        Switch(
                            checked = showCountdown,
                            onCheckedChange = { showCountdown = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF7CC6FF),
                                checkedTrackColor = Color(0xFF26496B),
                            ),
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Show Quick Adjust", color = Color.White, fontWeight = FontWeight.Medium)
                        Switch(
                            checked = showQuickToggle,
                            onCheckedChange = { showQuickToggle = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF7CC6FF),
                                checkedTrackColor = Color(0xFF26496B),
                            ),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Up Next always flips one alarm at a time, so it has no navigation choice.
                if (!upNext) {
                    // Control 6: How you move between upcoming alarms
                    SettingCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Navigation", color = Color.White, fontWeight = FontWeight.Medium)
                                Text(
                                    "How you move between upcoming alarms",
                                    color = Color(0xFF8899A6),
                                    fontSize = 12.sp,
                                )
                            }
                            Text(
                                text = if (navigationMode == WidgetNavigationMode.TAP_FLIP) "Tap to flip" else "Swipe",
                                color = Color(0xFF7CC6FF),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = navigationMode == WidgetNavigationMode.SWIPE_SCROLL,
                                onClick = { navigationMode = WidgetNavigationMode.SWIPE_SCROLL },
                                label = { Text("Swipe scroll", fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF7CC6FF),
                                    selectedLabelColor = Color(0xFF070B12),
                                    containerColor = Color(0xFF141C2A),
                                    labelColor = Color.White,
                                ),
                            )
                            FilterChip(
                                selected = navigationMode == WidgetNavigationMode.TAP_FLIP,
                                onClick = { navigationMode = WidgetNavigationMode.TAP_FLIP },
                                label = { Text("Tap to flip", fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF7CC6FF),
                                    selectedLabelColor = Color(0xFF070B12),
                                    containerColor = Color(0xFF141C2A),
                                    labelColor = Color.White,
                                ),
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = "• Want to flick through alarms with your thumb → Swipe scroll\n" +
                                "• Hate seeing two half alarms at once → Tap to flip\n" +
                                "• More height reveals more complete alarms when they fit comfortably\n" +
                                "• In Tap to flip, the card body advances to the next page of alarms\n" +
                                "• In Tap to flip, tap the alarm's name to open it (or the clock: see Tap on time)\n" +
                                "• Skipping turns the Skip pill into Undo for a few seconds",
                            color = Color(0xFF8899A6),
                            fontSize = 11.sp,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                SettingCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Undo duration", color = Color.White, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text(if (embeddedHost) "Until panel closes" else "$undoSeconds sec", color = Color(0xFF7CC6FF), fontSize = 13.sp)
                    }
                    Text(if (embeddedHost) "This panel keeps Undo available until you close it, so alarm rows stay in place. " +
                        "Home-screen widgets have their own adjustable timer." else
                        "How long Undo stays after a skip before the home-screen list moves on.",
                        color = Color(0xFF8899A6), fontSize = 12.sp)
                    if (!embeddedHost) {
                        Slider(value = undoSeconds.toFloat(), onValueChange = { undoSeconds = it.roundToInt() },
                            valueRange = WidgetUndoTiming.MIN_SECONDS.toFloat()..WidgetUndoTiming.MAX_SECONDS.toFloat(),
                            steps = WidgetUndoTiming.MAX_SECONDS - WidgetUndoTiming.MIN_SECONDS - 1,
                            colors = SliderDefaults.colors(thumbColor = Color(0xFF7CC6FF), activeTrackColor = Color(0xFF7CC6FF)))
                        // Four chips don't fit one line beside each other on a phone, so they wrap.
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(3, 5, 8, 12).forEach { seconds ->
                                FilterChip(selected = undoSeconds == seconds, onClick = { undoSeconds = seconds },
                                    label = { Text("$seconds s", fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color(0xFF7CC6FF),
                                        selectedLabelColor = Color(0xFF070B12), containerColor = Color(0xFF141C2A), labelColor = Color.White))
                            }
                        }
                        Text("2 seconds is the default. Shorter feels quicker; longer gives you more time to change your mind.",
                            color = Color(0xFF8899A6), fontSize = 11.sp)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                SettingCard {
                    Text("Undo style", color = Color.White, fontWeight = FontWeight.Medium)
                    Text("How the button stands out while Undo is on offer. It always takes the alarm's colour.",
                        color = Color(0xFF8899A6), fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        listOf(
                            WidgetUndoStyle.BEAT to "Beat",
                            WidgetUndoStyle.RIPPLE to "Ripple",
                            WidgetUndoStyle.ORBIT to "Orbit",
                            WidgetUndoStyle.GLOW to "Glow",
                            WidgetUndoStyle.SHIMMER to "Shimmer",
                            WidgetUndoStyle.HEARTBEAT to "Heartbeat",
                            WidgetUndoStyle.TIMER to "Timer",
                            WidgetUndoStyle.SECONDS to "Seconds",
                            WidgetUndoStyle.STILL to "Still",
                        // A style this phone or this host cannot draw is left out rather than quietly
                        // swapped: a panel's Undo has no deadline for Timer or Seconds to count.
                        ).filter { (style, _) -> WidgetUndoCue.supported(style, timed = !embeddedHost) == style }.forEach { (style, label) ->
                            FilterChip(selected = undoStyle == style, onClick = { undoStyle = style },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Color(0xFF7CC6FF),
                                    selectedLabelColor = Color(0xFF070B12), containerColor = Color(0xFF141C2A), labelColor = Color.White))
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = when (undoStyle) {
                            WidgetUndoStyle.BEAT -> "A sheen spreads across the button about once a second."
                            WidgetUndoStyle.RIPPLE -> "Rings leave the button like sonar."
                            WidgetUndoStyle.ORBIT -> "A bright arc circles the rim. The button is tinted, not filled."
                            WidgetUndoStyle.GLOW -> "A soft halo behind the button swells and fades."
                            WidgetUndoStyle.SHIMMER -> "A band of light sweeps across the button."
                            WidgetUndoStyle.HEARTBEAT -> "The whole button thumps twice, then rests."
                            WidgetUndoStyle.TIMER -> "A ring round the button drains as the time to undo runs out."
                            WidgetUndoStyle.SECONDS -> "A small number on the button counts down the seconds left to undo."
                            WidgetUndoStyle.STILL -> "Colour only. Nothing moves."
                        },
                        color = Color(0xFF8899A6), fontSize = 11.sp)
                }
                Spacer(modifier = Modifier.height(12.dp))

                // What the big time does on a tap: flip like the rest of the card, or open the alarm.
                if (navigationMode == WidgetNavigationMode.TAP_FLIP) {
                    SettingCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Tap on time", color = Color.White, fontWeight = FontWeight.Medium)
                                Text(
                                    if (timeTap == WidgetTimeTap.NEXT_ALARM)
                                        "The time shows the next alarm, like the rest of the card. Tap the alarm's name to open it."
                                    else "The time opens the alarm. Tap anywhere else for the next alarm.",
                                    color = Color(0xFF8899A6),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((choice, name) in listOf(WidgetTimeTap.NEXT_ALARM to "Next alarm", WidgetTimeTap.EDIT_ALARM to "Open alarm")) {
                                FilterChip(
                                    selected = timeTap == choice,
                                    onClick = { timeTap = choice },
                                    label = { Text(name, fontSize = 12.sp) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = Color(0xFF7CC6FF),
                                        selectedLabelColor = Color(0xFF070B12),
                                        containerColor = Color(0xFF141C2A),
                                        labelColor = Color.White,
                                    ),
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // Control 7: Peek return, only relevant while tapping to flip
                if (navigationMode == WidgetNavigationMode.TAP_FLIP) {
                    SettingCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Peek Return", color = Color.White, fontWeight = FontWeight.Medium)
                                Text(
                                    "After peeking ahead, slide back to your next alarm",
                                    color = Color(0xFF8899A6),
                                    fontSize = 12.sp,
                                )
                            }
                            Text(
                                text = if (peekReturnSeconds <= 0) "Never" else "${peekReturnSeconds}s",
                                color = Color(0xFF7CC6FF),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = peekReturnSeconds in 1..8,
                                onClick = { peekReturnSeconds = 5 },
                                label = { Text("5s", fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF7CC6FF),
                                    selectedLabelColor = Color(0xFF070B12),
                                    containerColor = Color(0xFF141C2A),
                                    labelColor = Color.White,
                                ),
                            )
                            FilterChip(
                                selected = peekReturnSeconds in 9..30,
                                onClick = { peekReturnSeconds = 15 },
                                label = { Text("15s", fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF7CC6FF),
                                    selectedLabelColor = Color(0xFF070B12),
                                    containerColor = Color(0xFF141C2A),
                                    labelColor = Color.White,
                                ),
                            )
                            FilterChip(
                                selected = peekReturnSeconds <= 0,
                                onClick = { peekReturnSeconds = 0 },
                                label = { Text("Never", fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF7CC6FF),
                                    selectedLabelColor = Color(0xFF070B12),
                                    containerColor = Color(0xFF141C2A),
                                    labelColor = Color.White,
                                ),
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = "• Want it to snap back quickly → 5s\n" +
                                "• Want time to read the alarms ahead → 15s\n" +
                                "• Want to park on one alarm while you think → Never\n" +
                                "• Skipping or adjusting an alarm always returns to your next alarm",
                            color = Color(0xFF8899A6),
                            fontSize = 11.sp,
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                }

            }

            // Up Next sizes its card from the rows that fit, so card growth and height don't apply.
            if (!upNext) {
                // Control 8: Resize growth, i.e. how much taller the card gets per extra launcher row
                SettingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Resize Growth", color = Color.White, fontWeight = FontWeight.Medium)
                            Text(
                                "How much a single card grows before there is room for more alarms",
                                color = Color(0xFF8899A6),
                                fontSize = 12.sp,
                            )
                        }
                        Text(
                            text = "${(resizeGrowth * 100).roundToInt()}%",
                            color = Color(0xFF7CC6FF),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RESIZE_GROWTH_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = abs(resizeGrowth - preset.fraction) < 0.005f,
                                onClick = { resizeGrowth = preset.fraction },
                                label = { Text(preset.label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFF7CC6FF),
                                    selectedLabelColor = Color(0xFF070B12),
                                    containerColor = Color(0xFF141C2A),
                                    labelColor = Color.White,
                                ),
                            )
                        }
                    }

                    Slider(
                        value = resizeGrowth,
                        onValueChange = { resizeGrowth = it },
                        valueRange = WidgetHeightPolicy.MIN_GROWTH_FRACTION..WidgetHeightPolicy.MAX_GROWTH_FRACTION,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF7CC6FF),
                            activeTrackColor = Color(0xFF7CC6FF),
                            inactiveTrackColor = Color(0xFF223147),
                        ),
                    )

                    Text(
                        text = "Pick the look you want and the widget follows:",
                        color = Color(0xFF8899A6),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    RESIZE_GROWTH_PRESETS.forEach { preset ->
                        Text(
                            text = "• ${preset.guide} → tap ${preset.label}",
                            color = Color(0xFF8899A6),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }
                    Text(
                        text = "• One exact height no matter how many rows → set Card Height below",
                        color = Color(0xFF8899A6),
                        fontSize = 11.sp,
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Control 9: Exact card height (launchers only resize in whole rows, so Auto follows the
                // Resize Growth setting above and this control pins one exact height instead)
                SettingCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Card Height", color = Color.White, fontWeight = FontWeight.Medium)
                            Text(
                                "Leave on Auto to follow Resize Growth, or pin one exact height",
                                color = Color(0xFF8899A6),
                                fontSize = 12.sp,
                            )
                        }
                        Text(
                            text = if (cardHeightDp <= 0f) "Auto" else "${cardHeightDp.roundToInt()} dp",
                            color = Color(0xFF7CC6FF),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = cardHeightDp <= 0f,
                            onClick = { cardHeightDp = 0f },
                            label = { Text("Auto (Ideal)", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF7CC6FF),
                                selectedLabelColor = Color(0xFF070B12),
                                containerColor = Color(0xFF141C2A),
                                labelColor = Color.White,
                            ),
                        )
                        FilterChip(
                            selected = cardHeightDp in 108f..132f,
                            onClick = { cardHeightDp = 120f },
                            label = { Text("120 dp", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF7CC6FF),
                                selectedLabelColor = Color(0xFF070B12),
                                containerColor = Color(0xFF141C2A),
                                labelColor = Color.White,
                            ),
                        )
                        FilterChip(
                            selected = cardHeightDp in 138f..162f,
                            onClick = { cardHeightDp = 150f },
                            label = { Text("150 dp", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = Color(0xFF7CC6FF),
                                selectedLabelColor = Color(0xFF070B12),
                                containerColor = Color(0xFF141C2A),
                                labelColor = Color.White,
                            ),
                        )
                    }

                    Slider(
                        value = if (cardHeightDp <= 0f) AUTO_PREVIEW_CARD_HEIGHT_DP else cardHeightDp,
                        onValueChange = { cardHeightDp = it.coerceAtLeast(MIN_CARD_HEIGHT_DP) },
                        valueRange = MIN_CARD_HEIGHT_DP..MAX_CARD_HEIGHT_DP,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF7CC6FF),
                            activeTrackColor = Color(0xFF7CC6FF),
                            inactiveTrackColor = Color(0xFF223147),
                        ),
                    )

                    Text(
                        text = "• An exact height here wins over Resize Growth.\n" +
                            "• Moving this slider switches off Auto.\n" +
                            "• Leftover space stays transparent below the card, and extra card height always " +
                            "lands in the gap between the clock and the buttons.",
                        color = Color(0xFF8899A6),
                        fontSize = 11.sp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }

        // Apply Button
        Button(
            onClick = { saving = true; onSave(currentConfig) },
            enabled = !saving,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .height(46.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF7CC6FF),
                contentColor = Color(0xFF070B12),
            ),
            shape = RoundedCornerShape(16.dp),
        ) {
            Text(if (saving) "Applying…" else "Save & Apply Widget", fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun WidgetLivePreviewCard(
    config: WidgetConfiguration,
    appTheme: AppThemeConfiguration,
    wallpaperHarmony: WidgetWallpaperHarmony,
    previewMinutesUntil: Long = 34L,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current.density
    val quickLaterMinutes = WidgetAdjustmentPreferences(LocalContext.current).load().quickLaterMinutes
    // Preview the card as it would look one launcher row taller than the smallest size, so the
    // Resize Growth presets visibly change the card instead of only changing helper text.
    val autoPreviewHeightDp = WidgetHeightPolicy.cardHeightDp(
        rawHeightDp = PREVIEW_TWO_ROW_DP,
        singleRowDp = PREVIEW_SINGLE_ROW_DP,
        requestedHeightDp = 0f,
        growthFraction = config.resizeGrowth,
    )
    val previewHeightDp = (if (config.cardHeightDp > 0f) config.cardHeightDp else autoPreviewHeightDp)
        .coerceIn(96f, 186f)
    // Mirrors the real card, which shrinks its text instead of clipping when it gets shorter.
    val previewScale = (previewHeightDp / AUTO_PREVIEW_CARD_HEIGHT_DP).coerceIn(0.76f, 1.2f)

    val previewUrgency = config.timeAwareScope.targets(previewMinutesUntil)
    val previewTimeAware = config.timeAware && previewUrgency.glass
    val previewPillTimeAware = config.timeAware && previewUrgency.countdown
    val previewAccent = if (config.timeAware) WidgetProximityStyle.accentArgb(previewMinutesUntil,
        appTheme.primaryArgb, java.time.LocalTime.now().hour, config.urgencyPalette) else 0xFF7CC6FF
    val previewPillAccent = if (config.timeAwareScope == WidgetTimeAwareScope.COUNTDOWN_ONLY) {
        widgetMutedAccent(previewAccent)
    } else {
        previewAccent
    }

    val previewResting = if (config.timeAware && config.timeAwareScope != WidgetTimeAwareScope.FULL) 0xE6FFFFFF else 0xFF7CC6FF
    val previewActionAccent = widgetAccentOnGlass(
        if (config.timeAware && previewUrgency.actions) previewAccent else previewResting,
    )

    val glassBitmap = remember(config, appTheme, wallpaperHarmony, previewHeightDp, previewMinutesUntil) {
        WidgetGlassRenderer.renderGlassBitmap(
            widthPx = (290 * density).roundToInt(),
            heightPx = (previewHeightDp * density).roundToInt(),
            config = config,
            theme = appTheme,
            density = density,
            wallpaperHarmony = wallpaperHarmony,
            proximityAccentArgb = if (previewTimeAware) {
                WidgetProximityStyle.accentArgb(previewMinutesUntil, appTheme.primaryArgb, java.time.LocalTime.now().hour, config.urgencyPalette)
            } else {
                null
            },
            progressFraction = if (previewTimeAware) {
                WidgetProximityStyle.progress(previewMinutesUntil)
            } else {
                null
            },
        )
    }

    Box(
        modifier = modifier.height(previewHeightDp.dp),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = glassBitmap.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding((14f * previewScale).dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The icon circle carries urgency in Full and Circle scopes, as on the real card.
                val previewCircleAccent = if (config.timeAware && previewUrgency.circle) Color(previewAccent) else Color.White.copy(alpha = 0.25f)
                Box(
                    modifier = Modifier
                        .size((22f * previewScale).dp)
                        .border(1.5.dp, previewCircleAccent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_alarm_notification),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.8f),
                        modifier = Modifier.size((13f * previewScale).dp),
                    )
                }
                Spacer(modifier = Modifier.width((6f * previewScale).dp))
                Text(
                    text = "Morning Workout",
                    color = Color.White.copy(alpha = 0.9f),
                    fontSize = (13f * previewScale).sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (config.showCountdown) {
                    Box(
                        modifier = Modifier
                            .background(if (previewPillTimeAware) Color(previewPillAccent) else Color.White.copy(alpha = 0.15f), RoundedCornerShape(100.dp))
                            .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(100.dp))
                            .padding(horizontal = (8f * previewScale).dp, vertical = (3f * previewScale).dp),
                    ) {
                        Text(
                            if (previewMinutesUntil >= 60) "In ${previewMinutesUntil / 60}h ${previewMinutesUntil % 60}m" else "In ${previewMinutesUntil}m",
                            color = if (previewPillTimeAware) Color(widgetColorText(previewPillAccent)) else Color(previewResting),
                            fontSize = (11f * previewScale).sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(modifier = Modifier.width((8f * previewScale).dp))
                Icon(
                    painter = painterResource(id = R.drawable.ic_widget_settings),
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.7f),
                    modifier = Modifier.size((18f * previewScale).dp),
                )
            }

            // Big Clock Time
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "07:00",
                    color = Color.White,
                    fontSize = (36f * previewScale).sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.width((6f * previewScale).dp))
                Text(
                    text = "AM",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = (15f * previewScale).sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = (4f * previewScale).dp),
                )
            }

            // Bottom Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(100.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(100.dp))
                        .padding(horizontal = (8f * previewScale).dp, vertical = (3f * previewScale).dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_widget_skip),
                            contentDescription = null,
                            tint = Color(previewActionAccent),
                            modifier = Modifier.size((12f * previewScale).dp),
                        )
                        Spacer(modifier = Modifier.width((4f * previewScale).dp))
                        Text(
                            "Skip next",
                            color = Color(previewActionAccent),
                            fontSize = (10f * previewScale).sp,
                        )
                    }
                }

                if (config.showQuickToggle) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy((5f * previewScale).dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(100.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(100.dp))
                                .padding(horizontal = (8f * previewScale).dp, vertical = (3f * previewScale).dp),
                        ) {
                            Text(
                                widgetAdjustmentLabel(quickLaterMinutes),
                                color = Color(previewActionAccent),
                                fontSize = (10f * previewScale).sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Box(
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(100.dp))
                                .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(100.dp))
                                .padding(horizontal = (8f * previewScale).dp, vertical = (3f * previewScale).dp),
                        ) {
                            Text(
                                "Adjust ▾",
                                color = Color(previewActionAccent),
                                fontSize = (10f * previewScale).sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131A26)),
        border = CardDefaults.outlinedCardBorder().copy(brush = Brush.verticalGradient(listOf(Color(0xFF223147), Color(0xFF162030)))),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            content()
        }
    }
}

@Composable
private fun TintChip(
    label: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Color(0xFF1E2D44) else Color(0xFF0F1520))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) Color(0xFF7CC6FF) else Color(0xFF223147),
                shape = RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accentColor),
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFF8899A6),
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}
