package com.rohitvarma.ringwise.mobile

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceController
import com.rohitvarma.ringwise.core.RingingVoiceDiagnostics
import com.rohitvarma.ringwise.core.RingingVoicePreferences
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationPreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmActionReceiver
import com.rohitvarma.ringwise.mobile.runtime.AlarmIntents
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.AlarmRingingService
import com.rohitvarma.ringwise.mobile.runtime.RingingSurfaceVisibility
import com.rohitvarma.ringwise.mobile.runtime.ActiveWakeConfirmation
import com.rohitvarma.ringwise.mobile.runtime.activeWakeConfirmation
import com.rohitvarma.ringwise.mobile.runtime.loadSameTimeAlarmQueue
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class RingingActivity : ComponentActivity() {
    private var occurrenceId: String? = null
    private var ringingPresentation by mutableStateOf(RingingPresentation())
    private var occurrenceObserver: Job? = null
    private var resumed = false
    private var ringingRevision: Long? = null
    private var actionInFlight = false
    private var pausedVoiceStop: Job? = null
    private val voiceDiagnostics by lazy { RingingVoiceDiagnostics(this) }
    private var voiceStatus by mutableStateOf<String?>(null)
    private val ringingVoice by lazy {
        // Use the phone's configured speech service. Pixel's separate on-device
        // service returned zero-confidence final commands in the physical test.
        RingingVoiceController(
            this,
            onStatus = { voiceStatus = it },
            preferOnDevice = false,
            quietAlarm = { leaseMillis ->
                val id = occurrenceId
                val revision = ringingRevision
                if (resumed && !actionInFlight && id != null && revision != null) {
                    AlarmRingingService.quietForSpeech(id, revision, leaseMillis)
                } else {
                    null
                }
            },
            // Record from the start of the ring so words said right after the alarm name,
            // before the speech service is ready, still reach it.
            micSource = { com.rohitvarma.ringwise.core.AudioRecordPcmSource(this) },
            audioNotBefore = { com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.audioNotBefore() },
        ) { command ->
            if (!resumed || ringingRevision == null || actionInFlight || com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.busy.value) {
                false
            } else when (command) {
                is RingingVoiceCommand.Snooze -> {
                    if (!SnoozePreferences(this).load().canSnooze(ringingPresentation.snoozeCount)) {
                        false
                    } else {
                        sendAction(AlarmActionReceiver.ACTION_SNOOZE, command.minutes ?: 10, fromVoice = true)
                        true
                    }
                }
                RingingVoiceCommand.Dismiss -> {
                    sendAction(AlarmActionReceiver.ACTION_DISMISS, fromVoice = true)
                    true
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.busy.collect { busy ->
                if (busy) {
                    // The mic keeps recording while the name is read; sessions wait for it to end.
                    if (voiceWanted()) {
                        ringingVoice.standby("alarm name announcement")
                        com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting = true
                    } else {
                        com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting = false
                        ringingVoice.stop()
                    }
                    voiceStatus = "Announcing alarm name…"
                } else {
                    voiceStatus = null
                    startRingingVoiceIfReady()
                }
            }
        }
        Palette.applyTheme(AppThemePreferences(this).load())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
            )
        }
        intent.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID)?.let(::showOccurrence)
        setContent {
            val snoozeConfiguration = remember { SnoozePreferences(this).load() }
            MaterialTheme(colorScheme = ringingColorScheme()) {
                RingingScreen(
                    presentation = ringingPresentation,
                    snoozeChoices = snoozeConfiguration.choices,
                    usualMinutes = snoozeConfiguration.lastUsedMinutes,
                    snoozeAllowed = snoozeConfiguration.canSnooze(
                        ringingPresentation.snoozeCount,
                    ),
                    onSnooze = { minutes -> sendAction(AlarmActionReceiver.ACTION_SNOOZE, minutes) },
                    onDismiss = { sendAction(AlarmActionReceiver.ACTION_DISMISS) },
                    onDelete = { sendAction(AlarmActionReceiver.ACTION_DELETE) },
                    voiceStatus = voiceStatus,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID)?.let(::showOccurrence)
    }

    override fun onStart() {
        super.onStart()
        RingingSurfaceVisibility.onSurfaceStarted()
    }

    override fun onStop() {
        RingingSurfaceVisibility.onSurfaceStopped()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        pausedVoiceStop?.cancel()
        pausedVoiceStop = null
        voiceDiagnostics.record("Phone ringing screen resumed; voiceEnabled=${RingingVoicePreferences(this).enabled}; occurrenceReady=${ringingRevision != null}")
        startRingingVoiceIfReady()
    }

    override fun onPause() {
        resumed = false
        com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting = false
        voiceDiagnostics.record("Phone ringing screen paused")
        // A repeated launch (the full-screen intent after our own start) pauses and resumes
        // within milliseconds; tearing the recognizer down then made its successor fail with
        // SERVER_DISCONNECTED. Commands are refused while paused, so a short grace is inert.
        pausedVoiceStop?.cancel()
        pausedVoiceStop = lifecycleScope.launch {
            delay(PAUSED_VOICE_STOP_GRACE_MILLIS)
            voiceDiagnostics.record("Phone voice stopped after pause grace")
            ringingVoice.stop()
        }
        super.onPause()
    }

    override fun onDestroy() {
        pausedVoiceStop?.cancel()
        ringingVoice.stop()
        super.onDestroy()
    }

    private fun voiceWanted(): Boolean =
        resumed && ringingRevision != null && !actionInFlight && RingingVoicePreferences(this).enabled

    private fun startRingingVoiceIfReady() {
        if (!voiceWanted()) return
        if (com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.busy.value) {
            ringingVoice.standby("alarm name announcement")
            com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting = true
        } else {
            com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting = false
            ringingVoice.start()
        }
    }

    private fun showOccurrence(id: String) {
        if (id == occurrenceId && occurrenceObserver?.isActive == true) {
            // The same ring launched again: our own start plus the notification's full-screen
            // intent. The observer below still follows every state and revision change.
            voiceDiagnostics.record("Phone ringing occurrence repeated; keeping current session: $id")
            return
        }
        voiceDiagnostics.record("Phone ringing occurrence: $id")
        ringingVoice.stop()
        ringingRevision = null
        actionInFlight = false
        occurrenceId = id
        loadRingingPresentation(id)
        occurrenceObserver?.cancel()
        occurrenceObserver = lifecycleScope.launch {
            AlarmRuntime.occurrenceRepository(this@RingingActivity)
                .ringingOccurrence
                .collect { ringingOccurrence ->
                    if (
                        ringingOccurrence?.id != id ||
                        ringingOccurrence.state != OccurrenceState.RINGING
                    ) {
                        ringingRevision = null
                        ringingVoice.stop()
                        finishAndRemoveTask()
                    } else {
                        val revision = ringingOccurrence.updatedAt.toEpochMilli()
                        if (ringingRevision != null && ringingRevision != revision) ringingVoice.stop()
                        ringingRevision = revision
                        ringingPresentation = ringingPresentation.copy(snoozeCount = ringingOccurrence.snoozeCount)
                        startRingingVoiceIfReady()
                    }
                }
        }
    }

    private fun loadRingingPresentation(id: String) {
        lifecycleScope.launch {
            val occurrenceEntity = AlarmRuntime.database(this@RingingActivity)
                .occurrenceDao()
                .getById(id)
                ?: return@launch
            val occurrence = OccurrenceEntityMapper.toDomain(occurrenceEntity)
            val alarm = AlarmRuntime.repository(this@RingingActivity).alarm(occurrence.alarmId)
            val sameTimeQueue = loadSameTimeAlarmQueue(
                AlarmRuntime.database(this@RingingActivity),
                occurrence,
            )
            if (occurrenceId != id) return@launch
            ringingPresentation = RingingPresentation(
                time = occurrence.effectiveAt
                    .atZone(ZoneId.systemDefault())
                    .format(RING_TIME_FORMAT),
                title = occurrence.rotationStep?.title ?: alarm?.label ?: "Alarm",
                sameTimeTotal = sameTimeQueue.total,
                otherTitles = sameTimeQueue.otherTitles,
                snoozeCount = occurrence.snoozeCount,
                wakeConfirmation = activeWakeConfirmation(
                    alarm = alarm,
                    configuration = WakeConfirmationPreferences(this@RingingActivity).load(),
                ),
            )
        }
    }

    private fun sendAction(action: String, minutes: Int = 0, fromVoice: Boolean = false) {
        val id = occurrenceId ?: return
        val revision = ringingRevision ?: return
        if (actionInFlight) return
        actionInFlight = true
        // Acting now: no voice hand-off, so the alarm need not dip when the name stops.
        com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting = false
        AlarmRingingService.stopAnnouncement()
        // Action source and timing only; never record microphone audio or ambient words.
        val actionName = action.substringAfterLast('.') +
            if (action == AlarmActionReceiver.ACTION_SNOOZE) "(${minutes} min)" else ""
        val input = if (fromVoice) "VOICE" else "TOUCH"
        voiceDiagnostics.record("Phone $actionName requested via $input; occurrence=$id")
        ringingVoice.stop()
        val database = com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime.database(this)
        lifecycleScope.launch {
            val entity = database.occurrenceDao().getById(id)
            if (occurrenceId != id) {
                voiceDiagnostics.record("Phone $actionName cancelled: occurrence changed")
                return@launch
            }
            if (entity == null || entity.state != OccurrenceState.RINGING.name || entity.updatedAtEpochMilli != revision) {
                voiceDiagnostics.record("Phone $actionName rejected: ringing state changed")
                actionInFlight = false
                startRingingVoiceIfReady()
                return@launch
            }
            sendBroadcast(Intent(this@RingingActivity, AlarmActionReceiver::class.java).apply {
                this.action = action
                putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, id)
                putExtra(AlarmIntents.EXTRA_MINUTES, minutes)
                putExtra(AlarmIntents.EXTRA_EXPECTED_UPDATED_AT, revision)
                putExtra(AlarmIntents.EXTRA_ACTION_SOURCE, ReliabilityEventSource.PHONE.name)
            })
            voiceDiagnostics.record("Phone $actionName sent via $input; occurrence=$id")
            finishAndRemoveTask()
        }
    }
}

@Composable
private fun RingingScreen(
    presentation: RingingPresentation,
    snoozeChoices: List<Int>,
    usualMinutes: Int?,
    snoozeAllowed: Boolean,
    onSnooze: (Int) -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    voiceStatus: String?,
) {
    var choosingSnooze by rememberSaveable { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }
    var snoozeAnchorMillis by rememberSaveable { mutableLongStateOf(System.currentTimeMillis()) }
    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = {
                Text(
                    "Delete this alarm permanently?",
                    color = Palette.TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    buildString {
                        append("“${presentation.title}” and every future occurrence will be deleted. ")
                        append("The alarm ringing now will stop.")
                        if (presentation.sameTimeTotal > 1) {
                            append(" Other alarms due now will still ring.")
                        }
                    },
                    color = Palette.TextSecondary,
                )
            },
            confirmButton = {
                Button(
                    onClick = onDelete,
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Coral,
                        contentColor = Palette.OnSecondary,
                    ),
                ) {
                    Text(
                        "Delete permanently",
                        fontWeight = FontWeight.Bold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text("Keep alarm", color = Palette.TextSecondary)
                }
            },
            containerColor = Palette.Surface,
            titleContentColor = Palette.TextPrimary,
            textContentColor = Palette.TextSecondary,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Palette.InkTop, Palette.Base, Palette.InkBottom),
                ),
            )
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (choosingSnooze) {
            Text("SNOOZE", color = Palette.SkyBright, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                "When should I ring again?",
                color = Palette.TextPrimary,
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
            )
            Text(
                "Your usual choice is highlighted",
                color = Palette.TextSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                snoozeChoices.forEach { minutes ->
                    val isUsual = minutes == usualMinutes
                    val targetTime = Instant.ofEpochMilli(snoozeAnchorMillis)
                        .plusSeconds(minutes * 60L)
                        .atZone(ZoneId.systemDefault())
                        .format(SNOOZE_TIME_FORMAT)
                    Button(
                        onClick = { onSnooze(minutes) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isUsual) Palette.SkyBright else Palette.HairlineStrong,
                        ),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isUsual) {
                                Palette.Sky
                            } else {
                                Palette.SurfaceHigh
                            },
                            contentColor = if (isUsual) Palette.OnAccent else Palette.TextPrimary,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (isUsual) "$minutes min  ·  usual" else "$minutes min",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                targetTime,
                                color = if (isUsual) Palette.OnAccent else Palette.TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            TextButton(onClick = { choosingSnooze = false }) { Text("Back") }
        } else {
            Spacer(Modifier.weight(1f))
            Text(
                "ALARM RINGING",
                color = Palette.SkyBright,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                modifier = Modifier
                    .background(Palette.Sky.copy(alpha = 0.18f), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(
                presentation.time,
                color = Palette.TextPrimary,
                fontSize = 56.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-1).sp,
            )
            Text(
                presentation.title,
                color = Palette.Amber,
                fontSize = 27.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 3,
                textAlign = TextAlign.Center,
            )
            voiceStatus?.let { status ->
                Spacer(Modifier.height(12.dp))
                Text(status, color = Palette.SkyBright, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            if (presentation.sameTimeTotal > 1) {
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Palette.Sky.copy(alpha = 0.13f),
                            RoundedCornerShape(18.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "${presentation.sameTimeTotal} ALARMS DUE NOW",
                        color = Palette.SkyBright,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp,
                    )
                    Text(
                        "Also due: ${presentation.otherTitles.take(3).joinToString(" · ")}",
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            presentation.wakeConfirmation?.let { wakeCheck ->
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Palette.Amber.copy(alpha = 0.13f),
                            RoundedCornerShape(18.dp),
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "FOLLOW-UP CHECK ON · ${wakeCheck.delayMinutes} MIN",
                        color = Palette.AmberSoft,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp,
                    )
                    Text(
                        wakeCheck.explanation,
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (snoozeAllowed) {
                Button(
                    onClick = {
                        snoozeAnchorMillis = System.currentTimeMillis()
                        choosingSnooze = true
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp),
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Palette.Sky,
                        contentColor = Palette.OnAccent,
                    ),
                ) {
                    Text("Snooze…", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    "Snooze limit reached · dismiss this alarm",
                    color = Palette.AmberSoft,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = RoundedCornerShape(28.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Palette.Amber,
                contentColor = Palette.OnSecondary,
            ),
        ) {
            Text(
                presentation.wakeConfirmation?.dismissLabel ?: "Dismiss",
                fontSize = if (presentation.wakeConfirmation == null) 18.sp else 15.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        }
        if (!choosingSnooze) {
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = { confirmingDelete = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Palette.Coral.copy(alpha = 0.72f)),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Coral.copy(alpha = 0.16f),
                    contentColor = Palette.Coral,
                ),
            ) {
                Text(
                    "Delete alarm permanently",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

private data class RingingPresentation(
    val time: String = "Alarm ringing",
    val title: String = "Alarm",
    val sameTimeTotal: Int = 1,
    val otherTitles: List<String> = emptyList(),
    val snoozeCount: Int = 0,
    val wakeConfirmation: ActiveWakeConfirmation? = null,
)

private fun ringingColorScheme() = darkColorScheme(
    primary = Palette.Sky,
    onPrimary = Palette.OnAccent,
    secondary = Palette.Amber,
    onSecondary = Palette.OnSecondary,
    background = Palette.Base,
    onBackground = Palette.TextPrimary,
    surface = Palette.Surface,
    onSurface = Palette.TextPrimary,
)

private val RING_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
private val SNOOZE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
private const val PAUSED_VOICE_STOP_GRACE_MILLIS = 500L
