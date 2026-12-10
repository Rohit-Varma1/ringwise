package com.rohitvarma.ringwise.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Text
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceController
import com.rohitvarma.ringwise.core.RingingVoiceDiagnostics
import com.rohitvarma.ringwise.core.RingingVoicePreferences

@Composable
internal fun WatchRingingVoiceSettings() {
    val context = LocalContext.current
    val preferences = remember { RingingVoicePreferences(context) }
    var enabled by remember { mutableStateOf(preferences.enabled) }
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        preferences.enabled = granted
        enabled = granted
        denied = !granted
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Button(
            onClick = {
                denied = false
                if (!enabled && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    permission.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    enabled = !enabled
                    preferences.enabled = enabled
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Voice while ringing: ${if (enabled) "On" else "Off"}", fontSize = 11.sp)
        }
        Text(
            if (denied) "Allow Ringwise’s microphone permission, then try again." else
                "Watch listens on the ringing screen. Say snooze (10 min), snooze for 5 minutes, or dismiss. May need internet.",
            color = Color(0xFFBAC8D5), fontSize = 9.sp, textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun rememberRingingVoiceStatus(
    state: WearRingingState,
    canListen: Boolean,
    onCommand: (RingingVoiceCommand) -> Boolean,
): String? {
    val context = LocalContext.current
    val enabled = remember(state.occurrenceId) { RingingVoicePreferences(context).enabled }
    return rememberWatchVoiceSession(state, enabled, canListen, onCommand) { onStatus, deliver ->
        // Adopt the session MainActivity started before this screen's first draw, if any.
        WearEarlyRingingVoice.adopt(state.occurrenceId, onStatus, deliver)?.let { return@rememberWatchVoiceSession it }
        val controller = RingingVoiceController(
            context,
            onStatus = onStatus,
            quietAlarm = { leaseMillis -> WearAlarmVibration.quietForSpeech(context, state.occurrenceId, leaseMillis) },
            onCommand = deliver,
        )
        object : WatchVoiceSession {
            override fun start(reason: String) = controller.start(reason)
            override fun stop(reason: String) = controller.stop(reason)
        }
    }
}

/** Kept separate so lifecycle/recomposition can be tested without microphone or alarm actions. */
internal interface WatchVoiceSession {
    fun start(reason: String)
    fun stop(reason: String)
}

@Composable
internal fun rememberWatchVoiceSession(
    state: WearRingingState,
    enabled: Boolean,
    canListen: Boolean,
    onCommand: (RingingVoiceCommand) -> Boolean,
    createSession: ((String?) -> Unit, (RingingVoiceCommand) -> Boolean) -> WatchVoiceSession,
): String? {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val diagnostics = remember(context) { RingingVoiceDiagnostics(context) }
    val currentOnCommand by rememberUpdatedState(onCommand)
    val currentLifecycle by rememberUpdatedState(lifecycle)
    var status by remember(state.occurrenceId) { mutableStateOf<String?>(null) }
    LaunchedEffect(state.occurrenceId, state.expectedUpdatedAtEpochMilli, state.alarmRevision, state.effectiveAtEpochMilli) {
        diagnostics.record(
            "Watch ringing occurrence: ${state.occurrenceId}; revision=${state.expectedUpdatedAtEpochMilli}; " +
                "alarmRevision=${state.alarmRevision}; effectiveAt=${state.effectiveAtEpochMilli}; voiceEnabled=$enabled",
        )
    }
    // A phone acknowledgement refreshes expectedUpdatedAt without changing what is
    // ringing. Keep the microphone session; deliver through the latest callback,
    // which still checks the current store revision and action-in-flight state.
    // A different alarm revision or snoozed/rerung time does invalidate the owner.
    val controller = remember(state.occurrenceId, state.alarmRevision, state.effectiveAtEpochMilli) {
        createSession({ status = it }) { command ->
            // The session can outlive a brief pause (below); only a resumed screen may act.
            currentLifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && currentOnCommand(command)
        }
    }
    DisposableEffect(controller, lifecycle, enabled, canListen) {
        diagnostics.record("Watch voice owner attached; occurrence=${state.occurrenceId}; " +
            "enabled=$enabled; canListen=$canListen; lifecycle=${lifecycle.currentState}")
        // A repeated full-screen launch pauses and resumes within milliseconds. Stopping at once
        // threw away a warming recognizer and cost 1.2–3 s of deafness at the start of a ring.
        val handler = Handler(Looper.getMainLooper())
        val stopAfterPause = Runnable { controller.stop("Watch paused longer than ${WATCH_PAUSE_GRACE_MILLIS}ms") }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    handler.removeCallbacks(stopAfterPause)
                    if (enabled && canListen) controller.start("Watch lifecycle $event")
                }
                Lifecycle.Event.ON_PAUSE -> {
                    diagnostics.record("Watch lifecycle ON_PAUSE; voice kept for ${WATCH_PAUSE_GRACE_MILLIS}ms grace")
                    handler.removeCallbacks(stopAfterPause)
                    handler.postDelayed(stopAfterPause, WATCH_PAUSE_GRACE_MILLIS)
                }
                Lifecycle.Event.ON_DESTROY -> {
                    handler.removeCallbacks(stopAfterPause)
                    controller.stop("Watch lifecycle $event")
                }
                else -> Unit
            }
        }
        // An adopted early session may already be listening; honour a screen that must not listen.
        if (!enabled || !canListen) controller.stop("Watch screen cannot listen")
        // addObserver catches up through ON_RESUME when already resumed as well.
        lifecycle.addObserver(observer)
        onDispose {
            handler.removeCallbacks(stopAfterPause)
            lifecycle.removeObserver(observer)
            controller.stop("Watch owner detached; occurrence=${state.occurrenceId}; enabled=$enabled; canListen=$canListen")
        }
    }
    return status
}

/** Matches the phone ringing screen's grace; commands are refused while paused. */
private const val WATCH_PAUSE_GRACE_MILLIS = 500L
