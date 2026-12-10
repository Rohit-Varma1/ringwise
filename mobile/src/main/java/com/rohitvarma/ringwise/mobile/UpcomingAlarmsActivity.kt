package com.rohitvarma.ringwise.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.data.UpcomingAdjustmentPreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmController
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmRow
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class UpcomingAlarmsActivity : ComponentActivity() {
    private val controller by lazy {
        UpcomingAlarmController(this, AlarmRuntime.database(this))
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Palette.applyTheme(AppThemePreferences(this).load())
        setContent {
            MaterialTheme(colorScheme = ringwiseColorScheme()) {
                var rows by remember { mutableStateOf<List<UpcomingAlarmRow>>(emptyList()) }
                var busy by remember { mutableStateOf(true) }
                var status by remember { mutableStateOf<String?>(null) }
                var deleteCandidate by remember { mutableStateOf<UpcomingAlarmRow?>(null) }
                val scope = rememberCoroutineScope()
                val step = UpcomingAdjustmentPreferences(this).load()

                suspend fun refresh() {
                    rows = controller.load()
                    busy = false
                }

                LaunchedEffect(Unit) { refresh() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .themeBackdrop(),
                ) {
                    Scaffold(
                        containerColor = Color.Transparent,
                        topBar = {
                            TopAppBar(
                                title = {
                                    Column {
                                        Text("Upcoming alarms", fontWeight = FontWeight.Bold)
                                        Text(
                                            "Move one occurrence without changing its schedule",
                                            color = TextSecondary,
                                            fontSize = 11.sp,
                                        )
                                    }
                                },
                                navigationIcon = {
                                    TextButton(onClick = ::finish) {
                                        Text("‹", fontSize = 34.sp, color = Sky)
                                    }
                                },
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = SurfaceLow,
                                    titleContentColor = TextPrimary,
                                ),
                            )
                        },
                    ) { padding ->
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                        item {
                            Spacer(Modifier.height(4.dp))
                            status?.let {
                                Text(
                                    text = it,
                                    color = Mint,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(bottom = 2.dp),
                                )
                            }
                        }
                        if (rows.isEmpty()) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        if (busy) "Loading upcoming alarms…" else "No upcoming alarms",
                                        color = TextSecondary,
                                    )
                                }
                            }
                        }
                        itemsIndexed(
                            items = rows,
                            key = { _, row ->
                                "${row.alarm.id}:${row.occurrence.scheduledAt.toEpochMilli()}"
                            },
                        ) { index, row ->
                            val canSkip =
                                row.alarm.rotationPlan?.advanceMode !=
                                    RotationAdvanceMode.EACH_OCCURRENCE ||
                                    rows.take(index).none { it.alarm.id == row.alarm.id }
                            UpcomingAlarmCard(
                                row = row,
                                isNext = index == 0,
                                stepMinutes = step,
                                enabled = !busy,
                                showSkip = canSkip,
                                onAdjust = { delta ->
                                    scope.launch {
                                        busy = true
                                        val result = controller.adjust(
                                            alarmId = row.alarm.id,
                                            scheduledAtEpochMilli =
                                                row.occurrence.scheduledAt.toEpochMilli(),
                                            deltaMinutes = delta,
                                        )
                                        status = result.message
                                        refresh()
                                    }
                                },
                                onRestore = {
                                    scope.launch {
                                        busy = true
                                        val result = controller.restore(
                                            alarmId = row.alarm.id,
                                            scheduledAtEpochMilli =
                                                row.occurrence.scheduledAt.toEpochMilli(),
                                        )
                                        status = result.message
                                        refresh()
                                    }
                                },
                                onSkip = {
                                    scope.launch {
                                        busy = true
                                        val result = controller.skip(
                                            alarmId = row.alarm.id,
                                            scheduledAtEpochMilli =
                                                row.occurrence.scheduledAt.toEpochMilli(),
                                        )
                                        status = result.message
                                        refresh()
                                    }
                                },
                                onDelete = { deleteCandidate = row },
                            )
                        }
                            item { Spacer(Modifier.height(20.dp)) }
                        }
                    }
                    deleteCandidate?.let { candidate ->
                        AlertDialog(
                            onDismissRequest = {
                                if (!busy) deleteCandidate = null
                            },
                            title = {
                                Text(
                                    "Delete alarm permanently?",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Bold,
                                )
                            },
                            text = {
                                Text(
                                    "“${candidate.alarm.label}” and all of its future " +
                                        "occurrences will be deleted. This cannot be undone here.",
                                    color = TextSecondary,
                                )
                            },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        deleteCandidate = null
                                        scope.launch {
                                            busy = true
                                            val result = controller.delete(candidate.alarm.id)
                                            status = result.message
                                            refresh()
                                        }
                                    },
                                    enabled = !busy,
                                ) {
                                    Text(
                                        "Delete permanently",
                                        color = Coral,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { deleteCandidate = null },
                                    enabled = !busy,
                                ) {
                                    Text("Cancel", color = TextSecondary)
                                }
                            },
                            containerColor = Surface,
                            titleContentColor = TextPrimary,
                            textContentColor = TextSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UpcomingAlarmCard(
    row: UpcomingAlarmRow,
    isNext: Boolean,
    stepMinutes: Int,
    enabled: Boolean,
    showSkip: Boolean,
    onAdjust: (Int) -> Unit,
    onRestore: () -> Unit,
    onSkip: () -> Unit,
    onDelete: () -> Unit,
) {
    val occurrence = row.occurrence
    val effectiveTime = occurrence.effectiveAt.atZone(ZoneId.systemDefault()).format(DATE_TIME)
    val normalTime = occurrence.scheduledAt.atZone(ZoneId.systemDefault()).format(DATE_TIME)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Surface),
        border = BorderStroke(1.dp, if (isNext) Sky.copy(alpha = 0.6f) else Hairline),
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = effectiveTime,
                    color = if (isNext) Sky else TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (isNext) {
                    Text(
                        "NEXT",
                        color = OnAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .background(Sky, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(row.alarm.label, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (occurrence.adjustedAt != null) {
                Text("Normally $normalTime", color = Amber, fontSize = 12.sp)
            }
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(-stepMinutes * 2, -stepMinutes, stepMinutes, stepMinutes * 2).forEach { delta ->
                    FilledTonalButton(
                        onClick = { onAdjust(delta) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                        contentPadding = ButtonDefaults.TextButtonContentPadding,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = SurfaceHigh,
                            contentColor = if (delta < 0) TextPrimary else Sky,
                        ),
                    ) {
                        Text(if (delta > 0) "+$delta" else "$delta", fontWeight = FontWeight.Bold)
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
                verticalArrangement = Arrangement.Center,
            ) {
                if (occurrence.adjustedAt != null) {
                    TextButton(
                        onClick = onRestore,
                        enabled = enabled,
                    ) {
                        Text("Restore normal time", color = Mint)
                    }
                }
                if (showSkip) {
                    TextButton(
                        onClick = onSkip,
                        enabled = enabled,
                    ) {
                        Text("Skip", color = Amber, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(
                    onClick = onDelete,
                    enabled = enabled,
                ) {
                    Text("Delete alarm", color = Coral, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private val SurfaceLow get() = Palette.SurfaceLow
private val Surface get() = Palette.Surface
private val SurfaceHigh get() = Palette.SurfaceHigh
private val Sky get() = Palette.Sky
private val OnAccent get() = Palette.OnAccent
private val Mint get() = Palette.Mint
private val Amber get() = Palette.AmberSoft
private val Coral get() = Palette.Coral
private val TextPrimary get() = Palette.TextPrimary
private val TextSecondary get() = Palette.TextSecondary
private val Hairline get() = Palette.Hairline
private val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE h:mm a")
