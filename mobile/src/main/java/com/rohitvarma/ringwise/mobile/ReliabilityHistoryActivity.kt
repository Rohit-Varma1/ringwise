package com.rohitvarma.ringwise.mobile

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventEntity
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.AndroidExactAlarmScheduler
import com.rohitvarma.ringwise.mobile.runtime.ReliabilityReadiness
import com.rohitvarma.ringwise.mobile.runtime.ReliabilityHistoryRecorder
import com.rohitvarma.ringwise.mobile.runtime.ReliabilityTestPreferences
import com.rohitvarma.ringwise.mobile.runtime.ReliabilityTestStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.draw.scale
import androidx.compose.material3.Switch
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.absoluteValue

class ReliabilityHistoryActivity : ComponentActivity() {
    private var diagnostics by mutableStateOf(ReliabilityDiagnostics.loading())
    private var testStatus by mutableStateOf(
        ReliabilityTestStatus(scheduledAt = null, deliveredAt = null, dismissedAt = null),
    )
    private var pendingDiagnosticsExport: String? = null
    private val diagnosticsExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val payload = pendingDiagnosticsExport
        pendingDiagnosticsExport = null
        if (uri == null || payload == null) return@registerForActivityResult
        val saved = runCatching {
            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                writer.write(payload)
            } ?: error("Unable to open the selected file")
        }.isSuccess
        Toast.makeText(
            this,
            if (saved) "Diagnostics exported." else "Could not export diagnostics.",
            Toast.LENGTH_LONG,
        ).show()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Palette.applyTheme(AppThemePreferences(this).load())
        setContent {
            val events by AlarmRuntime.database(this).reliabilityEventDao()
                .observeRecent(ReliabilityHistoryRecorder.MAX_VISIBLE_EVENTS)
                .collectAsState(initial = emptyList())
            ReliabilityTheme {
                ReliabilityHistoryScreen(
                    events = events,
                    diagnostics = diagnostics,
                    onBack = ::finish,
                    onOpenSetting = ::openReliabilitySetting,
                    onExportDiagnostics = { exportDiagnostics(events) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        testStatus = ReliabilityTestPreferences(this).load()
        lifecycleScope.launch { diagnostics = readDiagnostics() }
    }

    private suspend fun readDiagnostics(): ReliabilityDiagnostics {
        val database = AlarmRuntime.database(this)
        val next = database.occurrenceDao().getActive()?.let(OccurrenceEntityMapper::toDomain)
        val nextLabel = next?.let { occurrence ->
            database.alarmDao().getById(occurrence.alarmId)
                ?.let(AlarmEntityMapper::toDomain)
                ?.label
        }
        val notificationsReady = NotificationManagerCompat.from(this).areNotificationsEnabled() &&
            (
                Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                )
        val power = ReliabilityReadiness.read(this)
        val packageInfo = packageManager.getPackageInfo(packageName, 0)
        return ReliabilityDiagnostics(
            loading = false,
            packageName = packageName,
            versionName = packageInfo.versionName.orEmpty(),
            versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                packageInfo.versionCode.toLong()
            },
            notificationsReady = notificationsReady,
            exactAlarmReady = AndroidExactAlarmScheduler(this).canScheduleExactAlarms(),
            fullScreenReady = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                getSystemService(NotificationManager::class.java).canUseFullScreenIntent(),
            overlayReady = Settings.canDrawOverlays(this),
            batteryOptimizationExempt = power.batteryOptimizationExempt,
            backgroundRestricted = power.backgroundRestricted,
            manufacturer = power.manufacturer,
            batteryGuidance = power.guidance,
            ringEnabledOnDevice = database.syncDao().isRingEnabledOnThisDevice(),
            nextOccurrence = next,
            nextAlarmLabel = nextLabel,
        )
    }

    private fun openReliabilitySetting(target: ReliabilitySettingTarget) {
        val packageUri = Uri.parse("package:$packageName")
        val intent = when (target) {
            ReliabilitySettingTarget.EXACT_ALARMS ->
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
            ReliabilitySettingTarget.NOTIFICATIONS ->
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(
                    Settings.EXTRA_APP_PACKAGE,
                    packageName,
                )
            ReliabilitySettingTarget.FULL_SCREEN ->
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri)
            ReliabilitySettingTarget.OVERLAY ->
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
            ReliabilitySettingTarget.BATTERY_OPTIMIZATION ->
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            ReliabilitySettingTarget.BACKGROUND_ACTIVITY ->
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)
            ReliabilitySettingTarget.RING_ON_DEVICE ->
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { startActivity(intent) }.getOrElse {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
        }
    }

    private fun exportDiagnostics(events: List<ReliabilityEventEntity>) {
        pendingDiagnosticsExport = encodeReliabilityDiagnostics(
            diagnostics = diagnostics,
            testStatus = testStatus,
            events = events,
            generatedAt = Instant.now(),
        )
        diagnosticsExportLauncher.launch(
            "Ringwise-diagnostics-${DIAGNOSTIC_FILE_TIME.format(LocalDateTime.now())}.json",
        )
    }
}

internal enum class ReliabilitySettingTarget {
    EXACT_ALARMS,
    NOTIFICATIONS,
    FULL_SCREEN,
    OVERLAY,
    BATTERY_OPTIMIZATION,
    BACKGROUND_ACTIVITY,
    RING_ON_DEVICE,
}

internal enum class ReliabilityHistoryFilter(val label: String) {
    ALL("All"),
    SCHEDULED("Scheduled"),
    RANG("Rang"),
    SNOOZED("Snoozed"),
    DISMISSED("Dismissed"),
    ADJUSTED("Adjusted"),
    SKIPPED("Skipped"),
    MISSED("Missed"),
}

internal data class ReliabilitySummary(
    val scheduled: Int,
    val rang: Int,
    val snoozed: Int,
    val missed: Int,
    val deliveryRatePercent: Int?,
)

internal fun summarizeReliability(
    events: List<ReliabilityEventEntity>,
    after: Instant,
): ReliabilitySummary {
    val recent = events.filter { it.eventAtEpochMilli >= after.toEpochMilli() }
    val scheduled = recent.asSequence()
        .filter { it.type == ReliabilityEventType.SCHEDULED.name }
        .map(ReliabilityEventEntity::occurrenceId)
        .distinct()
        .count()
    val rangIds = recent.asSequence()
        .filter { it.type == ReliabilityEventType.RANG.name }
        .map(ReliabilityEventEntity::occurrenceId)
        .toSet()
    val missedIds = recent.asSequence()
        .filter { it.type == ReliabilityEventType.MISSED.name }
        .map(ReliabilityEventEntity::occurrenceId)
        .toSet()
    val outcomes = rangIds + missedIds
    return ReliabilitySummary(
        scheduled = scheduled,
        rang = rangIds.size,
        snoozed = recent.count { it.type == ReliabilityEventType.SNOOZED.name },
        missed = missedIds.size,
        deliveryRatePercent = outcomes.takeIf { it.isNotEmpty() }?.let {
            ((rangIds.size * 100.0) / it.size).toInt()
        },
    )
}

/** Alarms named with the word "test" (e.g. "Test - ignore") can be hidden from the timeline. */
internal fun isTestAlarmLabel(label: String): Boolean =
    Regex("""\btest\b""", RegexOption.IGNORE_CASE).containsMatchIn(label)

internal fun filterReliabilityEvents(
    events: List<ReliabilityEventEntity>,
    filter: ReliabilityHistoryFilter,
    query: String = "",
    hideTests: Boolean = false,
): List<ReliabilityEventEntity> {
    val kept = if (hideTests) events.filterNot { isTestAlarmLabel(it.alarmLabel) } else events
    val typed = when (filter) {
        ReliabilityHistoryFilter.ALL -> kept
        ReliabilityHistoryFilter.SCHEDULED -> kept.filter {
            it.type == ReliabilityEventType.SCHEDULED.name
        }
        ReliabilityHistoryFilter.RANG -> kept.filter { it.type == ReliabilityEventType.RANG.name }
        ReliabilityHistoryFilter.SNOOZED -> kept.filter {
            it.type == ReliabilityEventType.SNOOZED.name
        }
        ReliabilityHistoryFilter.DISMISSED -> kept.filter {
            it.type == ReliabilityEventType.DISMISSED.name
        }
        ReliabilityHistoryFilter.ADJUSTED -> kept.filter {
            it.type == ReliabilityEventType.ADJUSTED.name ||
                it.type == ReliabilityEventType.RESTORED.name
        }
        ReliabilityHistoryFilter.SKIPPED -> kept.filter {
            it.type == ReliabilityEventType.SKIPPED.name
        }
        ReliabilityHistoryFilter.MISSED -> kept.filter {
            it.type == ReliabilityEventType.MISSED.name
        }
    }
    val term = query.trim()
    if (term.isEmpty()) return typed
    return typed.filter { event ->
        val type = runCatching { ReliabilityEventType.valueOf(event.type) }.getOrNull()
        val searchable = buildList {
            add(event.alarmLabel)
            add(type.historyTitle())
            add(event.type.replace('_', ' '))
            add(event.source.replace('_', ' '))
            event.detail?.let(::add)
            add(
                Instant.ofEpochMilli(event.scheduledAtEpochMilli)
                    .atZone(ZoneId.systemDefault())
                    .format(HISTORY_DATE_TIME),
            )
            add(
                Instant.ofEpochMilli(event.effectiveAtEpochMilli)
                    .atZone(ZoneId.systemDefault())
                    .format(HISTORY_DATE_TIME),
            )
            add(
                Instant.ofEpochMilli(event.eventAtEpochMilli)
                    .atZone(ZoneId.systemDefault())
                    .format(HISTORY_EVENT_TIME),
            )
        }.joinToString(" ")
        searchable.contains(term, ignoreCase = true)
    }
}

internal data class ReliabilityDiagnostics(
    val loading: Boolean,
    val packageName: String,
    val versionName: String,
    val versionCode: Long,
    val notificationsReady: Boolean,
    val exactAlarmReady: Boolean,
    val fullScreenReady: Boolean,
    val overlayReady: Boolean,
    val batteryOptimizationExempt: Boolean,
    val backgroundRestricted: Boolean,
    val manufacturer: String,
    val batteryGuidance: String,
    val ringEnabledOnDevice: Boolean,
    val nextOccurrence: AlarmOccurrence?,
    val nextAlarmLabel: String?,
) {
    val powerReady: Boolean
        get() = batteryOptimizationExempt && !backgroundRestricted

    val coreReady: Boolean
        get() = !loading && notificationsReady && exactAlarmReady && ringEnabledOnDevice

    val engineReady: Boolean
        get() = coreReady && powerReady

    companion object {
        fun loading() = ReliabilityDiagnostics(
            loading = true,
            packageName = "com.rohitvarma.ringwise",
            versionName = "",
            versionCode = 0,
            notificationsReady = false,
            exactAlarmReady = false,
            fullScreenReady = false,
            overlayReady = false,
            batteryOptimizationExempt = false,
            backgroundRestricted = false,
            manufacturer = "Android",
            batteryGuidance = "Checking battery and background settings…",
            ringEnabledOnDevice = false,
            nextOccurrence = null,
            nextAlarmLabel = null,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReliabilityHistoryScreen(
    events: List<ReliabilityEventEntity>,
    diagnostics: ReliabilityDiagnostics,
    onBack: () -> Unit,
    onOpenSetting: (ReliabilitySettingTarget) -> Unit,
    onExportDiagnostics: () -> Unit,
) {
    var filter by remember { mutableStateOf(ReliabilityHistoryFilter.ALL) }
    var findVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var hideTests by remember { mutableStateOf(false) }
    val summary = remember(events) {
        summarizeReliability(events, Instant.now().minus(Duration.ofDays(30)))
    }
    val filtered = remember(events, filter, searchQuery, hideTests) {
        filterReliabilityEvents(events, filter, searchQuery, hideTests)
    }
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text("History & reliability", fontWeight = FontWeight.Black)
                            Text(
                                "This phone · retained for 180 days",
                                fontSize = 11.sp,
                                color = HistoryText2,
                            )
                        }
                    },
                    navigationIcon = { HistoryBackButton(onBack) },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = HistorySurfaceLow,
                        titleContentColor = HistoryText1,
                    ),
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(HistoryBackground)
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { ReliabilityEngineCard(diagnostics, onOpenSetting) }
            item { ReliabilitySummaryCard(summary) }
            item { DiagnosticsExportCard(onExportDiagnostics) }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "TIMELINE",
                        color = HistorySky,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.4.sp,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${filtered.size} of ${events.size}",
                            color = HistoryText3,
                            fontSize = 11.sp,
                        )
                        TextButton(
                            onClick = { findVisible = !findVisible },
                            contentPadding = PaddingValues(horizontal = 10.dp),
                        ) {
                            Text(
                                if (findVisible) "Done" else if (
                                    searchQuery.isNotBlank() ||
                                    filter != ReliabilityHistoryFilter.ALL ||
                                    hideTests
                                ) {
                                    "Find · ${filtered.size}"
                                } else {
                                    "Find"
                                },
                                color = HistorySky,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
            if (findVisible) {
                item {
                    ReliabilityHistoryFindPanel(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        filter = filter,
                        onFilterChange = { filter = it },
                        hideTests = hideTests,
                        onHideTestsChange = { hideTests = it },
                        resultCount = filtered.size,
                        totalCount = events.size,
                        onClear = {
                            searchQuery = ""
                            filter = ReliabilityHistoryFilter.ALL
                            hideTests = false
                        },
                    )
                }
            }
            if (filtered.isEmpty()) {
                item { EmptyHistoryCard(events.isEmpty()) }
            } else {
                // Day headers break the long timeline into Today / Yesterday / dates.
                val zone = ZoneId.systemDefault()
                filtered
                    .groupBy { Instant.ofEpochMilli(it.eventAtEpochMilli).atZone(zone).toLocalDate() }
                    .forEach { (day, dayEvents) ->
                        item(key = "day-$day") { HistoryDayHeader(day, dayEvents.size) }
                        items(dayEvents, key = ReliabilityEventEntity::id) { event ->
                            ReliabilityEventCard(event)
                        }
                    }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun ReliabilityHistoryFindPanel(
    query: String,
    onQueryChange: (String) -> Unit,
    filter: ReliabilityHistoryFilter,
    onFilterChange: (ReliabilityHistoryFilter) -> Unit,
    hideTests: Boolean,
    onHideTestsChange: (Boolean) -> Unit,
    resultCount: Int,
    totalCount: Int,
    onClear: () -> Unit,
) {
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        searchFocusRequester.requestFocus()
        keyboardController?.show()
    }

    Surface(
        color = HistorySurfaceLow,
        border = BorderStroke(1.dp, HistoryHairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(searchFocusRequester),
                singleLine = true,
                label = { Text("Search timeline") },
                placeholder = { Text("Alarm, action, detail, or time") },
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReliabilityHistoryFilter.entries.forEach { choice ->
                    FilterChip(
                        selected = filter == choice,
                        onClick = { onFilterChange(choice) },
                        label = { Text(choice.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = HistorySurface,
                            labelColor = HistoryText2,
                            selectedContainerColor = HistorySky,
                            selectedLabelColor = HistoryBase,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = filter == choice,
                            borderColor = HistoryHairline,
                            selectedBorderColor = HistorySky,
                        ),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = hideTests,
                        onCheckedChange = onHideTestsChange,
                        modifier = Modifier.scale(0.75f),
                    )
                    Text("Hide test alarms", color = HistoryText2, fontSize = 12.sp)
                    Text("  ·  $resultCount of $totalCount", color = HistoryText3, fontSize = 11.sp)
                }
                if (query.isNotBlank() || filter != ReliabilityHistoryFilter.ALL || hideTests) {
                    TextButton(onClick = onClear) { Text("Clear", color = HistorySky) }
                }
            }
        }
    }
}

@Composable
private fun ReliabilityEngineCard(
    diagnostics: ReliabilityDiagnostics,
    onOpenSetting: (ReliabilitySettingTarget) -> Unit,
) {
    HistoryCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (diagnostics.engineReady) "✓" else "!",
                color = if (diagnostics.engineReady) HistoryMint else HistoryAmber,
                fontSize = 22.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier
                    .size(46.dp)
                    .background(
                        (if (diagnostics.engineReady) HistoryMint else HistoryAmber).copy(alpha = 0.14f),
                        RoundedCornerShape(15.dp),
                    )
                    .padding(10.dp),
            )
            Column(Modifier.padding(start = 14.dp)) {
                Text("Alarm engine", color = HistoryText1, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(
                    when {
                        diagnostics.loading -> "Checking this phone…"
                        diagnostics.engineReady -> "Alarm delivery settings are ready"
                        !diagnostics.ringEnabledOnDevice -> "This phone is configured view-only"
                        diagnostics.coreReady -> "Core permissions ready · battery needs attention"
                        else -> "One or more reliability permissions need attention"
                    },
                    color = if (diagnostics.engineReady) HistoryMint else HistoryAmber,
                    fontSize = 12.sp,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        DiagnosticRow(
            label = "Exact alarms",
            ready = diagnostics.exactAlarmReady,
            onFix = { onOpenSetting(ReliabilitySettingTarget.EXACT_ALARMS) },
        )
        DiagnosticRow(
            label = "Notifications",
            ready = diagnostics.notificationsReady,
            onFix = { onOpenSetting(ReliabilitySettingTarget.NOTIFICATIONS) },
        )
        DiagnosticRow(
            label = "Full-screen alarm",
            ready = diagnostics.fullScreenReady,
            onFix = { onOpenSetting(ReliabilitySettingTarget.FULL_SCREEN) },
        )
        DiagnosticRow(
            label = "Appear on top fallback",
            ready = diagnostics.overlayReady,
            onFix = { onOpenSetting(ReliabilitySettingTarget.OVERLAY) },
        )
        DiagnosticRow(
            label = "Battery optimization",
            ready = diagnostics.batteryOptimizationExempt,
            readyText = "Unrestricted",
            attentionText = "Optimized",
            onFix = { onOpenSetting(ReliabilitySettingTarget.BATTERY_OPTIMIZATION) },
        )
        DiagnosticRow(
            label = "Background activity",
            ready = !diagnostics.backgroundRestricted,
            onFix = { onOpenSetting(ReliabilitySettingTarget.BACKGROUND_ACTIVITY) },
        )
        DiagnosticRow(
            label = "Ring on this device",
            ready = diagnostics.ringEnabledOnDevice,
            onFix = { onOpenSetting(ReliabilitySettingTarget.RING_ON_DEVICE) },
        )
        if (!diagnostics.loading && !diagnostics.powerReady) {
            Spacer(Modifier.height(10.dp))
            Text(
                "${diagnostics.manufacturer}: ${diagnostics.batteryGuidance}",
                color = HistoryAmber,
                fontSize = 11.sp,
            )
        }
        diagnostics.nextOccurrence?.let { occurrence ->
            Spacer(Modifier.height(10.dp))
            Text("NEXT OS TARGET", color = HistoryText3, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            Text(
                "${diagnostics.nextAlarmLabel ?: "Alarm"} · " +
                    occurrence.effectiveAt.atZone(ZoneId.systemDefault()).format(HISTORY_DATE_TIME),
                color = HistorySky,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    ready: Boolean,
    readyText: String = "Ready",
    attentionText: String = "Needs attention",
    onFix: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = HistoryText2, fontSize = 12.sp)
        if (ready || onFix == null) {
            Text(
                if (ready) readyText else attentionText,
                color = if (ready) HistoryMint else HistoryAmber,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        } else {
            TextButton(onClick = onFix, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("$attentionText · Fix", color = HistoryAmber, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun DiagnosticsExportCard(onExport: () -> Unit) {
    HistoryCard {
        Text("Export diagnostics", color = HistoryText1, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(
            "Creates a readable JSON report with this phone's readiness, latest test result, and local reliability timeline.",
            color = HistoryText2,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        TextButton(onClick = onExport, modifier = Modifier.align(Alignment.End)) {
            Text("Save diagnostic report", color = HistorySky, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ReliabilitySummaryCard(summary: ReliabilitySummary) {
    HistoryCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("Last 30 days", color = HistoryText1, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text("Confirmed phone activity", color = HistoryText2, fontSize = 12.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    summary.deliveryRatePercent?.let { "$it%" } ?: "—",
                    color = if (summary.missed == 0) HistoryMint else HistoryAmber,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                )
                Text("delivery rate", color = HistoryText3, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SummaryMetric("Scheduled", summary.scheduled, HistorySky, Modifier.weight(1f))
            SummaryMetric("Rang", summary.rang, HistoryMint, Modifier.weight(1f))
            SummaryMetric("Snoozed", summary.snoozed, HistoryAmber, Modifier.weight(1f))
            SummaryMetric("Missed", summary.missed, HistoryCoral, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SummaryMetric(label: String, value: Int, color: Color, modifier: Modifier) {
    Column(
        modifier = modifier.background(HistorySurfaceHigh, RoundedCornerShape(16.dp)).padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value.toString(), color = color, fontSize = 21.sp, fontWeight = FontWeight.Black)
        Text(label, color = HistoryText2, fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun HistoryDayHeader(day: LocalDate, count: Int) {
    val today = LocalDate.now()
    val label = when (day) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> day.format(HISTORY_DAY)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = HistoryText1, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Text("  ·  $count event${if (count == 1) "" else "s"}", color = HistoryText3, fontSize = 12.sp)
    }
}

@Composable
private fun ReliabilityEventCard(event: ReliabilityEventEntity) {
    val type = runCatching { ReliabilityEventType.valueOf(event.type) }.getOrNull()
    val source = runCatching { ReliabilityEventSource.valueOf(event.source) }.getOrNull()
    val color = type.historyColor()
    val zone = ZoneId.systemDefault()
    val normalAt = Instant.ofEpochMilli(event.scheduledAtEpochMilli)
    val effectiveAt = Instant.ofEpochMilli(event.effectiveAtEpochMilli)
    val eventAt = Instant.ofEpochMilli(event.eventAtEpochMilli)
    val eventDay = eventAt.atZone(zone).toLocalDate()
    // Times on the event's own day need no weekday; the day header already gives it.
    fun Instant.historyTime(): String = atZone(zone).let {
        if (it.toLocalDate() == eventDay) it.format(HISTORY_TIME) else it.format(HISTORY_DATE_TIME)
    }
    val detail = event.displayDetail(type, eventAt, effectiveAt)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = HistorySurface),
        border = BorderStroke(1.dp, HistoryHairline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier.size(32.dp).background(color.copy(alpha = 0.15f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(type.historyGlyph(), color = color, fontWeight = FontWeight.Black, fontSize = 13.sp)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        event.alarmLabel,
                        modifier = Modifier.weight(1f),
                        color = HistoryText1,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        eventAt.atZone(zone).format(HISTORY_TIME),
                        color = HistoryText3,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) {
                            append(type.historyTitle())
                        }
                        withStyle(SpanStyle(color = HistoryText2)) {
                            append(" · for ${effectiveAt.historyTime()}")
                        }
                        if (normalAt != effectiveAt) {
                            withStyle(SpanStyle(color = HistoryAmber)) {
                                append(" · normally ${normalAt.historyTime()}")
                            }
                        }
                    },
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
                Text(
                    listOf(detail, source.historySource()).filter(String::isNotBlank).joinToString(" · "),
                    color = HistoryText3,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun ReliabilityEventEntity.displayDetail(
    type: ReliabilityEventType?,
    eventAt: Instant,
    effectiveAt: Instant,
): String {
    if (type != ReliabilityEventType.RANG) return detail.orEmpty()
    val seconds = Duration.between(effectiveAt, eventAt).seconds
    val timing = when {
        seconds.absoluteValue <= 5 -> "Delivered on time"
        seconds > 0 -> "Delivered ${formatDuration(seconds)} after target"
        else -> "Delivered ${formatDuration(seconds.absoluteValue)} before target"
    }
    return listOf(timing, detail).filterNotNull().filter(String::isNotBlank).joinToString(" · ")
}

private fun formatDuration(seconds: Long): String = when {
    seconds < 60 -> "$seconds sec"
    else -> "${seconds / 60} min"
}

@Composable
private fun EmptyHistoryCard(noHistoryYet: Boolean) {
    HistoryCard {
        Text(
            if (noHistoryYet) "History starts with this build" else "No events match this filter",
            color = HistoryText1,
            fontWeight = FontWeight.Bold,
        )
        Text(
            if (noHistoryYet) {
                "The next scheduled, ringing, snooze, dismiss, skip, adjustment, or missed event will appear here. Existing alarms are unchanged."
            } else {
                "Choose All to see the complete timeline."
            },
            color = HistoryText2,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun HistoryCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = HistorySurface),
        border = BorderStroke(1.dp, HistoryHairline),
    ) {
        Column(modifier = Modifier.padding(18.dp), content = content)
    }
}

@Composable
private fun HistoryBackButton(onBack: () -> Unit) {
    Surface(
        onClick = onBack,
        modifier = Modifier.padding(start = 8.dp).size(42.dp),
        shape = CircleShape,
        color = HistorySurfaceHigh,
        border = BorderStroke(1.dp, HistoryHairline),
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back),
                contentDescription = "Back",
                modifier = Modifier.size(22.dp),
                tint = HistorySky,
            )
        }
    }
}

private fun ReliabilityEventType?.historyTitle(): String = when (this) {
    ReliabilityEventType.SCHEDULED -> "Scheduled with Android"
    ReliabilityEventType.RANG -> "Rang"
    ReliabilityEventType.SNOOZED -> "Snoozed"
    ReliabilityEventType.DISMISSED -> "Dismissed"
    ReliabilityEventType.SKIPPED -> "Skipped"
    ReliabilityEventType.MISSED -> "Missed"
    ReliabilityEventType.ADJUSTED -> "Time adjusted"
    ReliabilityEventType.RESTORED -> "Time restored"
    ReliabilityEventType.FOLLOW_UP_DONE -> "Follow-up marked done"
    ReliabilityEventType.FOLLOW_UP_REMINDER -> "Reminder requested"
    ReliabilityEventType.WAKE_CONFIRMED -> "Task confirmed done"
    ReliabilityEventType.WAKE_RERING -> "Follow-up reminder"
    null -> "Event"
}

private fun ReliabilityEventType?.historyGlyph(): String = when (this) {
    ReliabilityEventType.SCHEDULED -> "○"
    ReliabilityEventType.RANG -> "♪"
    ReliabilityEventType.SNOOZED -> "Z"
    ReliabilityEventType.DISMISSED -> "✓"
    ReliabilityEventType.SKIPPED -> "›"
    ReliabilityEventType.MISSED -> "!"
    ReliabilityEventType.ADJUSTED -> "±"
    ReliabilityEventType.RESTORED -> "↺"
    ReliabilityEventType.FOLLOW_UP_DONE -> "✓"
    ReliabilityEventType.FOLLOW_UP_REMINDER -> "↻"
    ReliabilityEventType.WAKE_CONFIRMED -> "☀"
    ReliabilityEventType.WAKE_RERING -> "↻"
    null -> "·"
}

private fun ReliabilityEventType?.historyColor(): Color = when (this) {
    ReliabilityEventType.RANG, ReliabilityEventType.DISMISSED,
    ReliabilityEventType.FOLLOW_UP_DONE, ReliabilityEventType.WAKE_CONFIRMED -> HistoryMint
    ReliabilityEventType.SNOOZED, ReliabilityEventType.ADJUSTED,
    ReliabilityEventType.RESTORED, ReliabilityEventType.FOLLOW_UP_REMINDER,
    ReliabilityEventType.WAKE_RERING -> HistoryAmber
    ReliabilityEventType.MISSED -> HistoryCoral
    else -> HistorySky
}

private fun ReliabilityEventSource?.historySource(): String = when (this) {
    ReliabilityEventSource.WATCH -> "from watch"
    ReliabilityEventSource.NOTIFICATION -> "from notification"
    ReliabilityEventSource.APP, ReliabilityEventSource.PHONE -> "from phone app"
    ReliabilityEventSource.ANDROID -> "Android alarm engine"
    ReliabilityEventSource.REMOTE -> "from web page"
    null -> "Ringwise"
}

internal fun encodeReliabilityDiagnostics(
    diagnostics: ReliabilityDiagnostics,
    testStatus: ReliabilityTestStatus,
    events: List<ReliabilityEventEntity>,
    generatedAt: Instant,
): String {
    val root = buildJsonObject {
        put("schemaVersion", 1)
        put("generatedAt", generatedAt.toString())
        put("app", buildJsonObject {
            put("package", diagnostics.packageName)
            put("versionName", diagnostics.versionName)
            put("versionCode", diagnostics.versionCode)
        })
        put("device", buildJsonObject {
            put("manufacturer", Build.MANUFACTURER)
            put("brand", Build.BRAND)
            put("model", Build.MODEL)
            put("product", Build.PRODUCT)
            put("androidSdk", Build.VERSION.SDK_INT)
        })
        put("readiness", buildJsonObject {
            put("engineReady", diagnostics.engineReady)
            put("coreReady", diagnostics.coreReady)
            put("exactAlarms", diagnostics.exactAlarmReady)
            put("notifications", diagnostics.notificationsReady)
            put("fullScreenAlarm", diagnostics.fullScreenReady)
            put("appearOnTopFallback", diagnostics.overlayReady)
            put("batteryOptimizationExempt", diagnostics.batteryOptimizationExempt)
            put("backgroundRestricted", diagnostics.backgroundRestricted)
            put("ringOnThisDevice", diagnostics.ringEnabledOnDevice)
            put("batteryGuidance", diagnostics.batteryGuidance)
        })
        put("nextOsTarget", diagnostics.nextOccurrence?.let { occurrence ->
            buildJsonObject {
                put("alarmLabel", diagnostics.nextAlarmLabel.orEmpty())
                put("occurrenceId", occurrence.id)
                put("scheduledAt", occurrence.scheduledAt.toString())
                put("effectiveAt", occurrence.effectiveAt.toString())
                put("state", occurrence.state.name)
            }
        } ?: JsonNull)
        put("deliveryTest", buildJsonObject {
            putInstant("scheduledAt", testStatus.scheduledAt)
            putInstant("deliveredAt", testStatus.deliveredAt)
            putInstant("dismissedAt", testStatus.dismissedAt)
            val deliveryDelay = testStatus.deliveryDelay
            if (deliveryDelay == null) {
                put("deliveryDelayMillis", JsonNull)
            } else {
                put("deliveryDelayMillis", deliveryDelay.toMillis())
            }
        })
        put("timeline", buildJsonArray {
            events.forEach { event ->
                add(buildJsonObject {
                    put("id", event.id)
                    put("occurrenceId", event.occurrenceId)
                    put("alarmId", event.alarmId)
                    put("alarmLabel", event.alarmLabel)
                    put("type", event.type)
                    put("scheduledAt", Instant.ofEpochMilli(event.scheduledAtEpochMilli).toString())
                    put("effectiveAt", Instant.ofEpochMilli(event.effectiveAtEpochMilli).toString())
                    put("eventAt", Instant.ofEpochMilli(event.eventAtEpochMilli).toString())
                    if (event.detail == null) {
                        put("detail", JsonNull)
                    } else {
                        put("detail", event.detail)
                    }
                    put("source", event.source)
                })
            }
        })
    }
    return DIAGNOSTIC_JSON.encodeToString(JsonElement.serializer(), root)
}

private fun JsonObjectBuilder.putInstant(key: String, instant: Instant?) {
    if (instant == null) {
        put(key, JsonNull)
    } else {
        put(key, instant.toString())
    }
}

@Composable
private fun ReliabilityTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = HistorySky,
            background = HistoryBase,
            surface = HistorySurface,
            onSurface = HistoryText1,
        ),
        content = content,
    )
}

private val HistoryBase get() = Palette.Base
private val HistorySurfaceLow get() = Palette.SurfaceLow
private val HistorySurface get() = Palette.Surface
private val HistorySurfaceHigh get() = Palette.SurfaceHigh
private val HistoryHairline get() = Palette.Hairline
private val HistorySky get() = Palette.SkyBright
private val HistoryMint get() = Palette.Mint
private val HistoryAmber get() = Palette.AmberSoft
private val HistoryCoral get() = Palette.Coral
private val HistoryText1 get() = Palette.TextPrimary
private val HistoryText2 get() = Palette.TextSecondary
private val HistoryText3 get() = Palette.TextMuted
private val HistoryBackground get() = Palette.AppBackground
private val HISTORY_DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE h:mm a")
private val HISTORY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
private val HISTORY_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d")
private val HISTORY_EVENT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d · h:mm a")
private val DIAGNOSTIC_FILE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
private val DIAGNOSTIC_JSON = Json { prettyPrint = true }
