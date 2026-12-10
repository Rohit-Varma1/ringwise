package com.rohitvarma.ringwise.wear

import android.Manifest
import android.app.VoiceInteractor
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.ViewConfigurationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStateAtLeast
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RepeatGap
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private var hasPresentedRingingScreen = false
    private var finishAfterVoiceConfirmation = false
    private var openedFromComplication by mutableStateOf(false)
    // Any visit to the upcoming list pins its cards, not only complication taps: watch faces can
    // also launch the app with a plain intent, and a tile or launcher tap needs the same safety.
    private var fixedListVisit by mutableStateOf(false)
    private var complicationSessionId by mutableIntStateOf(0)
    private var complicationSession by mutableStateOf<WearComplicationSession?>(null)
    private var speechRecognizer: SpeechRecognizer? = null
    private var voiceCaptureGeneration = 0L
    private var pendingVoiceFinishWhenComplete = false
    private var pendingVoiceLaunch: PendingVoiceLaunch? = null
    private var voiceStartRetryCount = 0
    // The request the phone asked a follow-up question about, while listening for its answer.
    private var askedVoiceRequest: WearVoiceAlarmStatus.Asked? = null
    private var voiceAnswerRetryUsed = false
    private var voiceListenStartedAt = 0L
    // When the last side-button hold asked for listening (WearGeminiHandoff's same-hold guard).
    private var voiceInputRequestedAt = 0L
    // The screen was left (stopped) since that hold, so a new hold starts Ringwise, not Gemini.
    private var stoppedSinceVoiceRequest = true
    // Crown pixels turned since that hold (WearGeminiHandoff), and when the crown first moved.
    private var voiceCrownTurnedPixels = 0f
    private var voiceCrownFirstMovedAt = 0L
    // Gemini was just opened over the listening screen: clear that screen once it is hidden.
    private var clearVoiceWhenStopped = false
    private var voiceReadyAt = 0L
    private var voiceFalseStartRetryUsed = false
    private var voiceReadyRetryUsed = false
    private val voiceDiagnostics by lazy { com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(this) }
    private var postResumeRefreshQueued = false
    private val microphonePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            startListening(pendingVoiceFinishWhenComplete)
        } else {
            WearVoiceAlarmStore.showFailure("Microphone permission is needed for voice alarms")
        }
    }
    private val isWatchDevice by lazy {
        packageManager.hasSystemFeature(PackageManager.FEATURE_WATCH)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(this)
            .record("Watch app opened; ${WearFullScreenAccess.describe(this)}")
        if (!isWatchDevice) {
            WearVoiceAlarmStore.clear()
            setContent {
                MaterialTheme { WrongDeviceScreen() }
            }
            return
        }
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        // From here the screen is on its way to the front and shows a ring by itself.
        WearAlarmNotifications.screenOpening(this)
        WearRingingStore.initialize(this)
        WearOfflineScheduleStore.initialize(this)
        WearPendingCheckStore.initialize(this)
        WearNextAlarmSurfaceUpdater.initialize(this)
        // Posted from here, the first listening session starts before the slow first draw.
        WearEarlyRingingVoice.startIfRinging(this)
        openedFromComplication = isComplicationIntent(intent)
        fixedListVisit = isFixedListIntent(intent)
        if (fixedListVisit) {
            // A recreated activity (screen off, memory pressure, configuration change) must keep
            // the same cards; rebuilding from the refreshed schedule would slide every card up
            // into the restored scroll position and put a different alarm under the next tap.
            val restored = WearComplicationSession.readFrom(savedInstanceState)
            if (restored != null) {
                complicationSession = restored
                complicationSessionId += 1
            } else {
                startComplicationSession()
            }
        }
        val launchVoiceFromTile = savedInstanceState == null && isVoiceCaptureIntent(intent)
        if (savedInstanceState == null) {
            if (intent.action == AlarmClock.ACTION_SET_ALARM) {
                handleVoiceAlarmIntent(intent)
            } else {
                WearVoiceAlarmStore.clear()
            }
        }
        setContent {
            val ringingState by WearRingingStore.state.collectAsState()
            val offlineScheduleStatus by WearOfflineScheduleStore.status.collectAsState()
            val phoneConnection by WearPhoneConnectionMonitor.state.collectAsState()
            val voiceAlarmStatus by WearVoiceAlarmStore.status.collectAsState()
            val upcomingActionStatus by WearUpcomingAlarmActionStore.status.collectAsState()
            val phoneChecks by WearPendingCheckStore.checks.collectAsState()
            val checkAnswerStatuses by WearCheckAnswerStore.statuses.collectAsState()
            val wristSilencedCount by WearWristGate.silencedCount.collectAsState()
            val silencedCountAtOpen = remember { wristSilencedCount }
            LaunchedEffect(wristSilencedCount) {
                // Taken off mid-ring: close the ringing screen (and its microphone and keep-awake).
                // It opens again when the watch is put back on.
                if (wristSilencedCount > silencedCountAtOpen && hasPresentedRingingScreen) {
                    finishAndRemoveTask()
                }
            }
            LaunchedEffect(ringingState) {
                if (ringingState == null) {
                    WearAlarmVibration.stop(this@MainActivity)
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    if (hasPresentedRingingScreen) finishAndRemoveTask()
                } else {
                    pendingVoiceLaunch = null
                    releaseSpeechRecognizer()
                    WearVoiceAlarmStore.clear()
                    WearAlarmVibration.start(this@MainActivity)
                    hasPresentedRingingScreen = true
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
            LaunchedEffect(voiceAlarmStatus) {
                when (val status = voiceAlarmStatus) {
                    is WearVoiceAlarmStatus.Saved -> {
                        reportVoiceResult(status.message, success = true)
                        if (finishAfterVoiceConfirmation) {
                            delay(1_500)
                            finishAndRemoveTask()
                        }
                    }
                    is WearVoiceAlarmStatus.Failed -> {
                        reportVoiceResult(status.message, success = false)
                    }
                    is WearVoiceAlarmStatus.Asked -> listenForVoiceAnswer(status)
                    else -> Unit
                }
            }
            LaunchedEffect(upcomingActionStatus) {
                when (val status = upcomingActionStatus) {
                    is WearUpcomingAlarmActionStatus.Succeeded -> {
                        delay(1_500)
                        WearUpcomingAlarmActionStore.clearTerminal(status.request.requestId)
                    }
                    is WearUpcomingAlarmActionStatus.Failed -> {
                        delay(5_000)
                        WearUpcomingAlarmActionStore.clearTerminal(status.request.requestId)
                    }
                    else -> Unit
                }
            }
            val upcomingBackupIds = remember(offlineScheduleStatus.upcomingAlarms) {
                offlineScheduleStatus.upcomingAlarms.mapTo(mutableSetOf(), WearOfflineOccurrence::backupId)
            }
            LaunchedEffect(upcomingBackupIds) {
                val current = upcomingActionStatus ?: return@LaunchedEffect
                if (current.request.action != WearUpcomingAlarmAction.DELETE &&
                    current.request.action != WearUpcomingAlarmAction.SKIP &&
                    current.request.occurrence.backupId !in upcomingBackupIds
                ) {
                    WearUpcomingAlarmActionStore.clear()
                }
            }
            var notificationPermissionReady by remember {
                mutableStateOf(hasNotificationPermission())
            }
            val permissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) { granted -> notificationPermissionReady = granted }

            MaterialTheme {
                val targetOccurrences = remember(
                    offlineScheduleStatus.upcomingAlarms,
                    offlineScheduleStatus.nextAlarm,
                ) {
                    offlineScheduleStatus.upcomingAlarms
                        .ifEmpty { listOfNotNull(offlineScheduleStatus.nextAlarm) }
                        .take(MAX_UPCOMING_ALARMS_DISPLAYED)
                }
                // A complication visit is a short action session. The activity pins the four alarm
                // cards and their order for that visit (surviving recreation) so phone snapshots
                // cannot move another alarm underneath the user's next tap. A new complication
                // intent starts a fresh session.
                val session = complicationSession.takeIf { fixedListVisit }
                LaunchedEffect(session, targetOccurrences) {
                    // Only adopt live data when the visit started before any schedule was cached.
                    if (session != null && session.occurrences.isEmpty() && session.marks.isEmpty()) {
                        if (targetOccurrences.isNotEmpty()) {
                            complicationSession = session.copy(occurrences = targetOccurrences)
                        }
                    }
                }
                LaunchedEffect(upcomingActionStatus) {
                    val failed = upcomingActionStatus as? WearUpcomingAlarmActionStatus.Failed
                        ?: return@LaunchedEffect
                    complicationSession = complicationSession?.withFailed(failed.request.requestId)
                }
                val displayedOccurrences = session?.occurrences ?: targetOccurrences
                val presentations = remember(
                    displayedOccurrences,
                    offlineScheduleStatus.upcomingAlarms,
                    phoneConnection,
                    offlineScheduleStatus.offlineBackupOccurrence,
                ) {
                    val exactReady = watchBackupExactAlarmReady(this@MainActivity)
                    val use24Hour = android.text.format.DateFormat.is24HourFormat(this@MainActivity)
                    val liveByBackupId = offlineScheduleStatus.upcomingAlarms
                        .associateBy(WearOfflineOccurrence::backupId)
                    displayedOccurrences.map { occurrence ->
                        val isOfflineBackup =
                            occurrence.backupId == offlineScheduleStatus.offlineBackupOccurrence?.backupId
                        // Cards keep their pinned occurrence (slot, actions, which pills exist) but
                        // show the phone's latest time, so a confirmed +15 updates the text in place.
                        val presentation = wearNextAlarmPresentation(
                            occurrence = liveByBackupId[occurrence.backupId] ?: occurrence,
                            connection = phoneConnection,
                            hasOfflineBackup = isOfflineBackup,
                            exactAlarmReady = exactReady,
                            use24HourTime = use24Hour,
                        )
                        occurrence to presentation
                    }
                }
                // The questions waiting on the phone ("Have you done it?", missed alarms) sit above
                // the alarms. A visit pins them like the alarm cards; one that arrives during the
                // visit is announced in the heading instead of pushing the cards down.
                val displayedChecks = session?.checks
                    ?: phoneChecks.filter { it.stillWaiting(System.currentTimeMillis()) }
                val listedCheckIds = remember(phoneChecks) {
                    phoneChecks.mapTo(mutableSetOf(), WearPendingCheck::checkId)
                }
                val unshownChecks = remember(phoneChecks, displayedChecks) {
                    val shown = displayedChecks.mapTo(mutableSetOf(), WearPendingCheck::checkId)
                    phoneChecks.count { it.checkId !in shown && it.stillWaiting(System.currentTimeMillis()) }
                }
                ringingState?.let { state ->
                    RotaryRingingScreen(state)
                } ?: key(complicationSessionId) {
                    ReadyScreen(
                        notificationPermissionReady = notificationPermissionReady,
                        checks = displayedChecks,
                        listedCheckIds = listedCheckIds,
                        checkAnswerStatuses = checkAnswerStatuses,
                        unshownChecks = unshownChecks,
                        onShowNewChecks = { if (fixedListVisit) startComplicationSession() },
                        onAnswerCheck = { check, answer ->
                            WearCheckAnswerSender.answer(this@MainActivity, check, answer)
                        },
                        upcomingAlarms = presentations,
                            adjustmentMinutes = offlineScheduleStatus.upcomingAdjustmentMinutes,
                        moveLaterMaxMinutes = offlineScheduleStatus.moveLaterMaxMinutes,
                        canUndoSkip = offlineScheduleStatus.canUndoSkip,
                        onUndoSkip = { occurrence ->
                            sendUpcomingAlarmAction(occurrence, WearUpcomingAlarmAction.UNDO_SKIP)
                        },
                        phoneConnected = phoneConnection.connected,
                        showVoiceAction = !openedFromComplication,
                        voiceAlarmStatus = voiceAlarmStatus,
                        upcomingActionStatus = if (fixedListVisit) {
                            null
                        } else {
                            upcomingActionStatus
                        },
                        sessionMarks = session?.marks.orEmpty(),
                        onRequestNotificationPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onStartVoiceInput = {
                            requestVoiceInput(finishWhenComplete = false)
                        },
                        onSkipNext = { occurrence ->
                            sendUpcomingAlarmAction(occurrence, WearUpcomingAlarmAction.SKIP)
                        },
                        onDeleteAlarm = { occurrence ->
                            sendUpcomingAlarmAction(occurrence, WearUpcomingAlarmAction.DELETE)
                        },
                        onMoveLater = { occurrence, minutes ->
                            sendUpcomingAlarmAction(
                                occurrence,
                                WearUpcomingAlarmAction.MOVE_LATER,
                                adjustmentMinutes = minutes,
                            )
                        },
                        onRestoreNormal = { occurrence ->
                            sendUpcomingAlarmAction(
                                occurrence,
                                WearUpcomingAlarmAction.RESTORE_NORMAL,
                            )
                        },
                    )
                }
            }
        }
        if (launchVoiceFromTile) {
            requestVoiceInput(finishWhenComplete = true)
        }
    }

    override fun onResume() {
        super.onResume()
        if (isWatchDevice) WearAlarmNotifications.screenResumed(this)
    }

    override fun onPause() {
        // Paused under another window: a ring has to bring this screen forward again.
        WearAlarmNotifications.screenLeft(this)
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        complicationSession?.writeTo(outState)
    }

    private fun startComplicationSession() {
        val status = WearOfflineScheduleStore.status.value
        complicationSession = WearComplicationSession(
            occurrences = status.upcomingAlarms
                .ifEmpty { listOfNotNull(status.nextAlarm) }
                .take(MAX_UPCOMING_ALARMS_DISPLAYED),
            checks = WearPendingCheckStore.waiting(this),
        )
        complicationSessionId += 1
        android.util.Log.i(
            "RingwiseWear",
            "fixed list visit: ${complicationSession?.occurrences?.size ?: 0} cards " +
                "(complication=$openedFromComplication action=${intent?.action})",
        )
    }

    override fun onPostResume() {
        super.onPostResume()
        if (!isWatchDevice) return
        consumePendingVoiceLaunch()
        queuePostResumeRefresh()
    }

    private fun queuePostResumeRefresh() {
        if (postResumeRefreshQueued) return
        postResumeRefreshQueued = true
        window.decorView.post {
            postResumeRefreshQueued = false
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@post
            WearAlarmNotifications.createChannel(this)
            WearRingingDataHandler.refresh(this)
            WearOfflineScheduleDataHandler.refresh(this)
            WearPendingCheckDataHandler.refresh(this)
            WearOfflineAlarmScheduler.reschedule(this)
            WearPhoneConnectionMonitor.refresh(this)
            WearScheduleRefreshRequester.request(this)
        }
    }

    /**
     * The crown is the way to Gemini from the moment a hold asks for listening, before the
     * screen has drawn or the mic has opened, so it is read here and not by the screen.
     */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (
            isWatchDevice &&
            event.action == MotionEvent.ACTION_SCROLL &&
            event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        ) {
            val voiceStatus = WearVoiceAlarmStore.status.value
            val waitingForVoice = !stoppedSinceVoiceRequest && (
                pendingVoiceLaunch != null ||
                    voiceStatus is WearVoiceAlarmStatus.Starting ||
                    voiceStatus is WearVoiceAlarmStatus.Listening
                )
            // Gemini is already opening over this screen: the rest of that turn does nothing.
            if (clearVoiceWhenStopped) return true
            if (waitingForVoice && WearRingingStore.state.value == null) {
                val now = SystemClock.elapsedRealtime()
                // When the crown moved, not when this screen got round to hearing of it.
                val movedAt = now - (SystemClock.uptimeMillis() - event.eventTime)
                if (voiceCrownFirstMovedAt == 0L) voiceCrownFirstMovedAt = movedAt
                voiceCrownTurnedPixels += event.getAxisValue(MotionEvent.AXIS_SCROLL) *
                    ViewConfigurationCompat.getScaledVerticalScrollFactor(ViewConfiguration.get(this), this)
                if (WearGeminiHandoff.crownTurnHandsOff(voiceCrownTurnedPixels)) {
                    handVoiceToGemini(
                        "crown turned ${voiceCrownFirstMovedAt - voiceInputRequestedAt}ms after the hold, " +
                            "enough after ${movedAt - voiceInputRequestedAt}ms, " +
                            "seen after ${now - voiceInputRequestedAt}ms; " +
                            "status=${voiceStatus?.javaClass?.simpleName ?: "opening"}",
                    )
                }
                return true
            }
            voiceCrownTurnedPixels = 0f
            voiceCrownFirstMovedAt = 0L
            // A ring's crown turns are read here too, so they never wait for the ringing
            // screen to hold Compose focus.
            if (WearRingingStore.state.value != null) {
                // Negated like Compose's own rotary pixels, so the list turns the way it always has.
                val pixels = -event.getAxisValue(MotionEvent.AXIS_SCROLL) *
                    ViewConfigurationCompat.getScaledVerticalScrollFactor(ViewConfiguration.get(this), this)
                if (WearRingCrown.turned(pixels, event.eventTime)) return true
            } else {
                WearRingCrown.clearHeld()
            }
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (
            isWatchDevice &&
            WearGeminiHandoff.shouldHandOff(
                intentAction = intent.action,
                voiceStatus = WearVoiceAlarmStore.status.value,
                screenVisible = !stoppedSinceVoiceRequest &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED),
                alarmRinging = WearRingingStore.state.value != null,
                millisSinceListeningRequested = SystemClock.elapsedRealtime() - voiceInputRequestedAt,
            )
        ) {
            handVoiceToGemini("side button held again while listening")
            return
        }
        setIntent(intent)
        if (!isWatchDevice) return
        openedFromComplication = isComplicationIntent(intent)
        fixedListVisit = isFixedListIntent(intent)
        if (fixedListVisit) startComplicationSession() else complicationSession = null
        if (isVoiceCaptureIntent(intent)) {
            requestVoiceInput(finishWhenComplete = true)
        } else if (intent.action == AlarmClock.ACTION_SET_ALARM) {
            handleVoiceAlarmIntent(intent)
        } else {
            WearVoiceAlarmStore.clear()
        }
    }

    private fun isVoiceCaptureIntent(intent: Intent?): Boolean =
        intent?.getBooleanExtra(EXTRA_START_VOICE_CAPTURE, false) == true ||
            intent?.action == Intent.ACTION_ASSIST ||
            intent?.action == Intent.ACTION_VOICE_COMMAND ||
            intent?.component?.className == VOICE_CAPTURE_ALIAS

    private fun isComplicationIntent(intent: Intent?): Boolean =
        intent?.action == ACTION_OPEN_FROM_COMPLICATION

    /** Complication, watch-face, tile and launcher visits; voice and set-alarm launches are not. */
    private fun isFixedListIntent(intent: Intent?): Boolean =
        isComplicationIntent(intent) || (
            !isVoiceCaptureIntent(intent) &&
                intent?.action.let { it == null || it == Intent.ACTION_MAIN }
            )

    private fun requestVoiceInput(finishWhenComplete: Boolean) {
        voiceInputRequestedAt = SystemClock.elapsedRealtime()
        stoppedSinceVoiceRequest = false
        voiceCrownTurnedPixels = 0f
        voiceCrownFirstMovedAt = 0L
        clearVoiceWhenStopped = false
        releaseSpeechRecognizer()
        askedVoiceRequest = null
        voiceFalseStartRetryUsed = false
        voiceReadyRetryUsed = false
        WearVoiceAlarmStore.clear()
        pendingVoiceLaunch = PendingVoiceLaunch(finishWhenComplete)
        voiceStartRetryCount = 0
        lifecycleScope.launch {
            lifecycle.withStateAtLeast(Lifecycle.State.RESUMED) {
                consumePendingVoiceLaunch()
            }
        }
    }

    private fun consumePendingVoiceLaunch() {
        val pending = pendingVoiceLaunch ?: return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (WearRingingStore.state.value != null) {
            pendingVoiceLaunch = null
            return
        }
        pendingVoiceLaunch = null
        releaseSpeechRecognizer()
        launchVoiceInput(pending.finishWhenComplete)
    }

    private fun launchVoiceInput(finishWhenComplete: Boolean) {
        if (WearRingingStore.state.value != null) return
        pendingVoiceFinishWhenComplete = finishWhenComplete
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startListening(finishWhenComplete)
    }

    /** The phone asked a question: keep the request and listen again for just the answer. */
    private fun listenForVoiceAnswer(asked: WearVoiceAlarmStatus.Asked) {
        if (WearRingingStore.state.value != null) return
        voiceDiagnostics.record("Voice alarm question: \"${asked.question}\"")
        askedVoiceRequest = asked
        voiceAnswerRetryUsed = false
        voiceFalseStartRetryUsed = false
        voiceReadyRetryUsed = false
        voiceStartRetryCount = 0
        startListening(finishAfterVoiceConfirmation)
    }

    private fun startListening(finishWhenComplete: Boolean) {
        finishAfterVoiceConfirmation = finishWhenComplete
        releaseSpeechRecognizer()
        // "Listening" waits for the recognizer to report ready: words spoken while it is still
        // starting are lost, which once turned "October 18th" into "Uber 18th".
        WearVoiceAlarmStore.starting(askedVoiceRequest?.question)
        voiceListenStartedAt = SystemClock.elapsedRealtime()
        voiceReadyAt = 0L
        watchForSilentVoiceStart(voiceCaptureGeneration)
        val recognitionIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            val ownWords = voiceBiasWords()
            if (ownWords.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Nudges the engine toward the wearer's own names ("Claude", not "cloud").
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(ownWords))
            }
        }
        try {
            val googleTts = ComponentName(
                "com.google.android.tts",
                "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService",
            )
            speechRecognizer = try {
                SpeechRecognizer.createSpeechRecognizer(this, googleTts)
            } catch (_: Throwable) {
                SpeechRecognizer.createSpeechRecognizer(this)
            }.also { recognizer ->
                recognizer.setRecognitionListener(RingwiseRecognitionListener(voiceCaptureGeneration))
                recognizer.startListening(recognitionIntent)
            }
        } catch (_: RuntimeException) {
            releaseSpeechRecognizer()
            retryVoiceStartOrShowFailure()
        }
    }

    /** Distinctive words from the alarms the Watch already knows about. */
    private fun voiceBiasWords(): List<String> =
        WearOfflineScheduleStore.status.value.upcomingAlarms
            .flatMap { it.title.lowercase().split(Regex("[^a-z0-9']+")) }
            .filter { it.length >= 4 && !it.all(Char::isDigit) }
            .distinct()
            .take(MAX_VOICE_BIAS_WORDS)

    /**
     * The speech service can be restarting (it is killed under memory pressure) and then accepts
     * a session without ever answering: no ready, no error. Start over once, then say so, rather
     * than leave the wearer talking to a mic that is not open.
     */
    private fun watchForSilentVoiceStart(generation: Long) {
        lifecycleScope.launch {
            delay(VOICE_READY_TIMEOUT_MILLIS)
            if (generation != voiceCaptureGeneration || voiceReadyAt != 0L) return@launch
            voiceDiagnostics.record(
                "Voice alarm mic not ready after ${VOICE_READY_TIMEOUT_MILLIS}ms; " +
                    if (voiceReadyRetryUsed) "giving up" else "starting again",
            )
            releaseSpeechRecognizer()
            if (!voiceReadyRetryUsed) {
                voiceReadyRetryUsed = true
                startListening(finishAfterVoiceConfirmation)
            } else {
                askedVoiceRequest = null
                WearVoiceAlarmStore.showFailure("The mic did not start. Tap to try again.")
            }
        }
    }

    /** Reopens the mic for the same request or answer once the recognizer has let go. */
    private fun restartListeningAfterPause() {
        WearVoiceAlarmStore.starting(askedVoiceRequest?.question)
        val retryGeneration = voiceCaptureGeneration
        lifecycleScope.launch {
            delay(VOICE_START_RETRY_DELAY_MILLIS)
            if (retryGeneration == voiceCaptureGeneration && WearRingingStore.state.value == null) {
                startListening(finishAfterVoiceConfirmation)
            }
        }
    }

    private fun retryVoiceStartOrShowFailure() {
        if (voiceStartRetryCount >= MAX_AUTOMATIC_VOICE_START_RETRIES) {
            WearVoiceAlarmStore.showFailure("Could not start voice input. Tap to try again.")
            return
        }
        voiceStartRetryCount += 1
        WearVoiceAlarmStore.clear()
        pendingVoiceLaunch = PendingVoiceLaunch(pendingVoiceFinishWhenComplete)
        lifecycleScope.launch {
            delay(VOICE_START_RETRY_DELAY_MILLIS)
            consumePendingVoiceLaunch()
        }
    }

    /** Side button held again, or crown turned, while listening: close Ringwise's mic first, then open Gemini. */
    private fun handVoiceToGemini(reason: String) {
        voiceDiagnostics.record("Voice alarm handed to Gemini: $reason")
        voiceCrownTurnedPixels = 0f
        voiceCrownFirstMovedAt = 0L
        pendingVoiceLaunch = null
        askedVoiceRequest = null
        releaseSpeechRecognizer()
        WearGeminiHandoff.markHandedOff(SystemClock.elapsedRealtime())
        if (!WearGeminiHandoff.open(this)) {
            WearVoiceAlarmStore.showFailure("Gemini could not be opened")
            return
        }
        // The listening screen stays as it is until Gemini covers it: redrawing it now (back to
        // the alarm list) kept this screen busy and held Gemini's start back by half a second.
        clearVoiceWhenStopped = true
        lifecycleScope.launch {
            // Gemini never covered the screen: do not leave it saying "Listening…".
            delay(GEMINI_COVER_WAIT_MILLIS)
            if (clearVoiceWhenStopped) {
                clearVoiceWhenStopped = false
                WearVoiceAlarmStore.clear()
            }
        }
        if (finishAfterVoiceConfirmation) finish()
    }

    private fun releaseSpeechRecognizer() {
        voiceCaptureGeneration++
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    private fun handleRecognizedTranscript(results: Bundle?) {
        val heard = results
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            .orEmpty()
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
        val transcript = heard.firstOrNull()
        val asked = askedVoiceRequest
        askedVoiceRequest = null
        voiceDiagnostics.record(
            "Voice alarm ${if (asked != null) "answer" else "request"} heard=\"${transcript.orEmpty()}\"; " +
                "sinceStart=${SystemClock.elapsedRealtime() - voiceListenStartedAt}ms",
        )
        if (transcript == null) {
            WearVoiceAlarmStore.showFailure(
                if (asked != null) "I did not hear an answer" else "I did not hear an alarm request",
            )
            return
        }
        val request = if (asked != null) {
            asked.request.copy(
                requestId = java.util.UUID.randomUUID().toString(),
                answers = asked.request.answers + transcript,
            )
        } else {
            WearVoiceTranscriptRequest(transcript = transcript, alternatives = heard.drop(1))
        }
        WearVoiceAlarmStore.begin(request)
        WearVoiceAlarmSender.send(this, request) { sent ->
            if (!sent) {
                WearVoiceAlarmStore.fail(
                    request.requestId,
                    "Phone is not connected. Open Ringwise on both devices and try again.",
                )
            } else {
                lifecycleScope.launch {
                    delay(8_000)
                    WearVoiceAlarmStore.fail(
                        request.requestId,
                        "Phone sent no confirmation. Open Ringwise on the phone and retry.",
                    )
                }
            }
        }
    }

    private inner class RingwiseRecognitionListener(private val generation: Long) : RecognitionListener {
        private fun isCurrent() = generation == voiceCaptureGeneration && WearRingingStore.state.value == null
        override fun onReadyForSpeech(params: Bundle?) {
            if (!isCurrent()) return
            voiceReadyAt = SystemClock.elapsedRealtime()
            val startMillis = voiceReadyAt - voiceListenStartedAt
            // A recognizer that has just cold-started often reports speech at once and gives up
            // a second later. Hold the "speak now" cue until that has had time to happen; the
            // mic is already open, so nothing said after the cue is lost.
            val holdCue = startMillis >= VOICE_COLD_START_MILLIS && !voiceFalseStartRetryUsed
            voiceDiagnostics.record(
                "Voice alarm mic ready after ${startMillis}ms${if (holdCue) "; cue held" else ""}",
            )
            if (!holdCue) {
                showVoiceListeningCue()
                return
            }
            lifecycleScope.launch {
                delay(VOICE_COLD_START_CUE_HOLD_MILLIS)
                if (isCurrent()) showVoiceListeningCue()
            }
        }

        private fun showVoiceListeningCue() {
            WearVoiceAlarmStore.listen(askedVoiceRequest?.question)
            WearAlarmVibration.tick(this@MainActivity)
        }

        override fun onBeginningOfSpeech() {
            if (!isCurrent()) return
            voiceDiagnostics.record(
                "Voice alarm speech began ${SystemClock.elapsedRealtime() - voiceListenStartedAt}ms after start",
            )
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            if (!isCurrent()) return
            releaseSpeechRecognizer()
            voiceDiagnostics.record(
                "Voice alarm listening ended with code $error; " +
                    "sinceStart=${SystemClock.elapsedRealtime() - voiceListenStartedAt}ms",
            )
            if (
                error in TRANSIENT_VOICE_START_ERRORS &&
                voiceStartRetryCount < MAX_AUTOMATIC_VOICE_START_RETRIES
            ) {
                retryVoiceStartOrShowFailure()
                return
            }
            val unheard = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            val sinceReady = SystemClock.elapsedRealtime() - voiceReadyAt
            if (
                error == SpeechRecognizer.ERROR_NO_MATCH && voiceReadyAt > 0L &&
                sinceReady < VOICE_FALSE_START_MILLIS && !voiceFalseStartRetryUsed
            ) {
                // Gone before anyone could have said a request: a noise (possibly the ready
                // buzz itself) was taken for speech. Open the mic again and buzz when it is live.
                voiceFalseStartRetryUsed = true
                restartListeningAfterPause()
                return
            }
            if (unheard && askedVoiceRequest != null && !voiceAnswerRetryUsed) {
                // One more chance to answer before the whole request has to be said again. The
                // recognizer needs a moment first: restarted at once it drops the connection.
                voiceAnswerRetryUsed = true
                restartListeningAfterPause()
                return
            }
            val wasAnswering = askedVoiceRequest != null
            askedVoiceRequest = null
            val message = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                -> if (wasAnswering) {
                    "I did not hear an answer. Tap to try again."
                } else {
                    "I did not hear an alarm request. Tap to try again."
                }
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                -> "Voice recognition needs a network connection."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    "Microphone permission is needed for voice alarms"
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    "Voice input is busy. Wait a moment and try again."
                else -> "Voice recognition failed. Tap to try again."
            }
            WearVoiceAlarmStore.showFailure(message)
        }

        override fun onResults(results: Bundle?) {
            if (!isCurrent()) return
            releaseSpeechRecognizer()
            handleRecognizedTranscript(results)
        }

        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    override fun onStop() {
        if (!isChangingConfigurations) stoppedSinceVoiceRequest = true
        if (clearVoiceWhenStopped) {
            clearVoiceWhenStopped = false
            WearVoiceAlarmStore.clear()
        }
        // A follow-up question nobody can see must not keep listening to the room for an answer.
        val status = WearVoiceAlarmStore.status.value
        val askedQuestion = askedVoiceRequest?.question ?: (status as? WearVoiceAlarmStatus.Asked)?.question
        if (askedQuestion != null && !isChangingConfigurations) {
            voiceDiagnostics.record("Voice alarm question dropped: Watch app left; question=\"$askedQuestion\"")
            askedVoiceRequest = null
            releaseSpeechRecognizer()
            WearVoiceAlarmStore.clear()
        }
        super.onStop()
    }

    override fun onDestroy() {
        WearAlarmNotifications.screenLeft(this)
        releaseSpeechRecognizer()
        super.onDestroy()
    }

    private fun handleVoiceAlarmIntent(intent: Intent?) {
        if (intent?.action != AlarmClock.ACTION_SET_ALARM) return
        val hour = intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1)
        val minute = intent.getIntExtra(AlarmClock.EXTRA_MINUTES, 0)
        if (hour !in 0..23 || minute !in 0..59) {
            WearVoiceAlarmStore.clear()
            return
        }
        val request = WearVoiceAlarmRequest(
            hour = hour,
            minute = minute,
            message = intent.getStringExtra(AlarmClock.EXTRA_MESSAGE).orEmpty(),
            calendarDays = intent.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS).orEmpty(),
        )
        finishAfterVoiceConfirmation = intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false)
        WearVoiceAlarmStore.begin(request)
        WearVoiceAlarmSender.send(this, request) { sent ->
            if (!sent) {
                WearVoiceAlarmStore.fail(
                    request.requestId,
                    "Phone is not connected. Open Ringwise on both devices and try again.",
                )
            } else {
                lifecycleScope.launch {
                    delay(8_000)
                    WearVoiceAlarmStore.fail(
                        request.requestId,
                        "Phone sent no confirmation. Open Ringwise on the phone and retry.",
                    )
                }
            }
        }
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun sendUpcomingAlarmAction(
        occurrence: WearOfflineOccurrence,
        action: WearUpcomingAlarmAction,
        adjustmentMinutes: Int = 0,
    ) {
        val request = WearUpcomingAlarmActionRequest(
            occurrence = occurrence,
            action = action,
            adjustmentMinutes = adjustmentMinutes,
        )
        WearUpcomingAlarmActionStore.begin(request)
        if (fixedListVisit) {
            complicationSession = complicationSession?.withSent(request)
        }
        WearUpcomingAlarmActionSender.send(this, request) { sent ->
            if (!sent) {
                WearUpcomingAlarmActionStore.fail(
                    request.requestId,
                    "Phone is not connected. No alarm was changed.",
                )
            } else {
                lifecycleScope.launch {
                    delay(UPCOMING_ACTION_ACKNOWLEDGEMENT_MILLIS)
                    WearUpcomingAlarmActionStore.awaitConfirmation(
                        request.requestId,
                        "Sent to phone. Waiting for updated schedule…",
                    )
                    delay(UPCOMING_ACTION_UNCONFIRMED_MILLIS)
                    WearUpcomingAlarmActionStore.markUnconfirmed(
                        request.requestId,
                        "Still waiting for phone sync. Check the phone before retrying.",
                    )
                }
            }
        }
    }

    private fun reportVoiceResult(message: String, success: Boolean) {
        if (!isVoiceInteraction) return
        val prompt = VoiceInteractor.Prompt(message)
        val request = if (success) {
            VoiceInteractor.CompleteVoiceRequest(prompt, null)
        } else {
            VoiceInteractor.AbortVoiceRequest(prompt, null)
        }
        voiceInteractor.submitRequest(request)
    }

    companion object {
        const val VOICE_CAPTURE_ALIAS = "com.rohitvarma.ringwise.wear.VoiceCaptureActivity"
        const val EXTRA_START_VOICE_CAPTURE =
            "com.rohitvarma.ringwise.wear.extra.START_VOICE_CAPTURE"
        const val ACTION_OPEN_FROM_COMPLICATION =
            "com.rohitvarma.ringwise.wear.action.OPEN_NEXT_ALARM_COMPLICATION"
        private const val MAX_UPCOMING_ALARMS_DISPLAYED = 4
        private const val MAX_AUTOMATIC_VOICE_START_RETRIES = 1
        private const val VOICE_START_RETRY_DELAY_MILLIS = 250L
        private const val GEMINI_COVER_WAIT_MILLIS = 3_000L
        private const val VOICE_FALSE_START_MILLIS = 2_500L
        private const val MAX_VOICE_BIAS_WORDS = 60
        // A cold start has taken up to 7.2 seconds on Pixel Watch 3.
        private const val VOICE_READY_TIMEOUT_MILLIS = 10_000L
        private const val VOICE_COLD_START_MILLIS = 3_000L
        private const val VOICE_COLD_START_CUE_HOLD_MILLIS = 1_300L
        private val TRANSIENT_VOICE_START_ERRORS = setOf(
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            // Starting again right after an open session was closed.
            SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
        )
    }

    private data class PendingVoiceLaunch(val finishWhenComplete: Boolean)

    private fun WearVoiceAlarmStatus?.isVoiceRequestActive(): Boolean = when (this) {
        is WearVoiceAlarmStatus.Starting,
        is WearVoiceAlarmStatus.Listening,
        is WearVoiceAlarmStatus.Asked,
        is WearVoiceAlarmStatus.Sending,
        is WearVoiceAlarmStatus.SendingTranscript,
        -> true
        else -> false
    }
}

@Composable
private fun WrongDeviceScreen() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    listOf(Color(0xFF6A2730), Color(0xFF231014), Color(0xFF0D090B)),
                ),
            )
            .padding(horizontal = 26.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Text(
                "WRONG APK",
                color = Color(0xFFFFD166),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
            )
            Text(
                "Do not uninstall",
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
            )
            Text(
                "This is the watch build. Install the Ringwise PHONE APK over this app to restore the phone interface and preserve your alarms.",
                color = Color(0xFFFFC3C8),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                "Never clear storage.",
                color = Color(0xFFFFD166),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
internal fun ReadyScreen(
    notificationPermissionReady: Boolean,
    upcomingAlarms: List<Pair<WearOfflineOccurrence, WearNextAlarmPresentation>>,
    adjustmentMinutes: Int,
    phoneConnected: Boolean,
    showVoiceAction: Boolean,
    moveLaterMaxMinutes: Int = WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES,
    canUndoSkip: Boolean = false,
    onUndoSkip: (WearOfflineOccurrence) -> Unit = {},
    voiceAlarmStatus: WearVoiceAlarmStatus?,
    upcomingActionStatus: WearUpcomingAlarmActionStatus?,
    sessionMarks: Map<String, WearComplicationSessionMark>,
    onRequestNotificationPermission: () -> Unit,
    onStartVoiceInput: () -> Unit,
    onSkipNext: (WearOfflineOccurrence) -> Unit,
    onDeleteAlarm: (WearOfflineOccurrence) -> Unit,
    onMoveLater: (WearOfflineOccurrence, Int) -> Unit,
    onRestoreNormal: (WearOfflineOccurrence) -> Unit,
    checks: List<WearPendingCheck> = emptyList(),
    listedCheckIds: Set<String> = emptySet(),
    checkAnswerStatuses: Map<String, WearCheckAnswerStatus> = emptyMap(),
    // Questions the phone listed after this visit's cards were fixed.
    unshownChecks: Int = 0,
    onShowNewChecks: () -> Unit = {},
    onAnswerCheck: (WearPendingCheck, String) -> Unit = { _, _ -> },
) {
    val scrollState = rememberScrollState()
    val crownFocusRequester = remember { FocusRequester() }
    val coroutineScope = rememberCoroutineScope()
    var confirmingDeleteBackupId by rememberSaveable { mutableStateOf<String?>(null) }
    // The move-later dial: which card's pill is open, and the amount it currently shows.
    var dialingBackupId by rememberSaveable { mutableStateOf<String?>(null) }
    var dialMinutes by rememberSaveable { mutableIntStateOf(adjustmentMinutes) }
    // Each alarm has its own stops: none past what the phone accepts, and none that would carry
    // it to or past its own next ring. Moves already sent this visit count toward that.
    val dialStepsFor = { occurrence: WearOfflineOccurrence ->
        moveLaterDialSteps(
            defaultMinutes = adjustmentMinutes,
            maxMinutes = moveLaterMaxMinutes,
            effectiveAtEpochMilli = occurrence.effectiveAtEpochMilli +
                (sessionMarks[occurrence.backupId]?.movedMinutes ?: 0) * 60_000L,
            nextScheduledAtEpochMilli = occurrence.nextScheduledAtEpochMilli,
        )
    }
    var dialRotaryAccumulator by remember { mutableFloatStateOf(0f) }
    var dialLastStepMillis by remember { mutableLongStateOf(0L) }
    // Turning past the dial's last stop briefly says why it stops there.
    var dialLimitTick by remember { mutableIntStateOf(0) }
    var showingDialLimit by remember { mutableStateOf(false) }
    LaunchedEffect(dialLimitTick) {
        if (dialLimitTick == 0) return@LaunchedEffect
        showingDialLimit = true
        delay(DIAL_LIMIT_NOTE_MILLIS)
        showingDialLimit = false
    }
    LaunchedEffect(dialingBackupId) { showingDialLimit = false }
    val use24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    val haptics = LocalHapticFeedback.current
    val stepDial = { direction: Int ->
        val dialSteps = upcomingAlarms.firstOrNull { it.first.backupId == dialingBackupId }
            ?.let { dialStepsFor(it.first) } ?: moveLaterDialSteps(adjustmentMinutes, moveLaterMaxMinutes)
        // A stop no longer offered (the phone's limit changed mid-visit) steps from the nearest below.
        val index = dialSteps.indexOfLast { it <= dialMinutes }.coerceAtLeast(0)
        val next = dialSteps[(index + direction).coerceIn(0, dialSteps.lastIndex)]
        if (next != dialMinutes) {
            dialMinutes = next
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        } else if (direction > 0) {
            dialLimitTick++
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    BackHandler(enabled = confirmingDeleteBackupId != null || dialingBackupId != null) {
        confirmingDeleteBackupId = null
        dialingBackupId = null
    }

    LaunchedEffect(Unit) {
        repeat(10) {
            if (runCatching { crownFocusRequester.requestFocus() }.isSuccess) {
                return@LaunchedEffect
            }
            withFrameNanos {}
        }
    }
    val backgroundColors = when (voiceAlarmStatus) {
        is WearVoiceAlarmStatus.Saved ->
            listOf(Color(0xFF174F3C), Color(0xFF0B1C18), Color(0xFF080C0C))
        is WearVoiceAlarmStatus.Failed ->
            listOf(Color(0xFF51242D), Color(0xFF1C1015), Color(0xFF0D090B))
        else -> listOf(Color(0xFF173E57), Color(0xFF0B1823), Color(0xFF090B10))
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    backgroundColors,
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .onRotaryScrollEvent { event ->
                    if (dialingBackupId != null) {
                        // While a dial is open the crown turns the amount, not the list.
                        dialRotaryAccumulator += event.verticalScrollPixels
                        val direction = when {
                            dialRotaryAccumulator >= ROTARY_STEP_THRESHOLD -> 1
                            dialRotaryAccumulator <= -ROTARY_STEP_THRESHOLD -> -1
                            else -> 0
                        }
                        if (direction != 0) {
                            dialRotaryAccumulator = 0f
                            val now = System.currentTimeMillis()
                            if (now - dialLastStepMillis >= ROTARY_STEP_MIN_INTERVAL_MS) {
                                dialLastStepMillis = now
                                stepDial(direction)
                            }
                        }
                        return@onRotaryScrollEvent true
                    }
                    coroutineScope.launch {
                        scrollState.scrollBy(event.verticalScrollPixels)
                    }
                    true
                }
                .focusRequester(crownFocusRequester)
                .focusable()
                .requestFocusOnHierarchyActive()
                .verticalScroll(scrollState)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            if (voiceAlarmStatus != null) {
                Text(
                    "VOICE ALARM",
                    color = Color(0xFF9BD7FF),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                Box {
                    Image(
                        painter = painterResource(R.drawable.app_icon_art),
                        contentDescription = "Ringwise",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(13.dp)),
                    )
                    if (voiceAlarmStatus is WearVoiceAlarmStatus.Saved) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(19.dp)
                                .background(Color(0xFF68D6AA), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "✓",
                                color = Color(0xFF092119),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Black,
                            )
                        }
                    }
                }
                val title = when (voiceAlarmStatus) {
                    is WearVoiceAlarmStatus.Starting -> voiceAlarmStatus.question ?: "Starting mic…"
                    is WearVoiceAlarmStatus.Listening -> voiceAlarmStatus.question ?: "Listening…"
                    is WearVoiceAlarmStatus.Asked -> voiceAlarmStatus.question
                    is WearVoiceAlarmStatus.Sending -> "Creating alarm…"
                    is WearVoiceAlarmStatus.SendingTranscript -> "Understanding…"
                    is WearVoiceAlarmStatus.Saved -> "Alarm created"
                    is WearVoiceAlarmStatus.Failed -> "Could not create"
                }
                val details = when (voiceAlarmStatus) {
                    is WearVoiceAlarmStatus.Starting, is WearVoiceAlarmStatus.Asked -> "Wait for the buzz"
                    is WearVoiceAlarmStatus.Listening -> if (voiceAlarmStatus.question != null) {
                        "Listening: just say the answer"
                    } else {
                        "Speak your full alarm request now"
                    }
                    is WearVoiceAlarmStatus.Sending -> voiceAlarmStatus.request.summary
                    is WearVoiceAlarmStatus.SendingTranscript -> voiceAlarmStatus.request.summary
                    is WearVoiceAlarmStatus.Saved -> voiceAlarmStatus.message
                    is WearVoiceAlarmStatus.Failed -> voiceAlarmStatus.message
                }
                Text(
                    title,
                    color = when (voiceAlarmStatus) {
                        is WearVoiceAlarmStatus.Saved -> Color(0xFF8DE4C1)
                        is WearVoiceAlarmStatus.Failed -> Color(0xFFFF9DA5)
                        else -> Color.White
                    },
                    fontSize = 21.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    details,
                    color = Color(0xFFAEB7C8),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                )
            } else {
                // One quiet line, so the first two alarms fit on the opening screen.
                if (unshownChecks > 0) {
                    // A question arrived after the cards were fixed. It takes this line's place
                    // (same height), and a tap lays the list out again with its card on top.
                    Text(
                        if (unshownChecks == 1) "NEW CHECK · TAP TO SHOW" else "$unshownChecks NEW CHECKS · TAP TO SHOW",
                        modifier = Modifier
                            .testTag("new_checks_hint")
                            .clickable(role = Role.Button, onClickLabel = "Show the waiting check", onClick = onShowNewChecks),
                        color = CHECK_TINT,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Text(
                        when {
                            checks.isNotEmpty() && upcomingAlarms.isEmpty() -> "RINGWISE"
                            checks.isNotEmpty() -> "WAITING · THEN NEXT"
                            upcomingAlarms.isEmpty() -> "RINGWISE"
                            upcomingAlarms.size == 1 -> "NEXT ALARM"
                            else -> "NEXT ${upcomingAlarms.size} ALARMS"
                        },
                        color = Color(0xFF7FA7C9),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                }

                checks.forEach { check ->
                    WearPendingCheckCard(
                        check = check,
                        status = checkAnswerStatuses[check.checkId],
                        listedByPhone = check.checkId in listedCheckIds,
                        phoneConnected = phoneConnected,
                        onAnswer = { answer ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onAnswerCheck(check, answer)
                        },
                    )
                }

                if (upcomingAlarms.isEmpty() && checks.isNotEmpty()) {
                    // The check cards are the screen; no "nothing to manage" beside them.
                } else if (upcomingAlarms.isEmpty()) {
                    Text(
                        "Ringwise ready",
                        color = Color.White,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "No upcoming alarm to manage.",
                        color = Color(0xFFAEB7C8),
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    upcomingAlarms.forEachIndexed { index, (occurrence, presentation) ->
                        WearUpcomingAlarmCard(
                            occurrence = occurrence,
                            presentation = presentation,
                            isNext = index == 0,
                            adjustmentMinutes = adjustmentMinutes,
                            phoneConnected = phoneConnected,
                            upcomingActionStatus = upcomingActionStatus,
                            sessionMark = sessionMarks[occurrence.backupId],
                            canUndoSkip = canUndoSkip,
                            onUndoSkip = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onUndoSkip(occurrence)
                            },
                            confirmingDelete = confirmingDeleteBackupId == occurrence.backupId,
                            dialMinutes = dialMinutes.takeIf { dialingBackupId == occurrence.backupId },
                            dialLimitNote = if (showingDialLimit && dialingBackupId == occurrence.backupId) {
                                moveLaterLimitNote(
                                    dialMinutes = dialMinutes,
                                    allStops = moveLaterDialSteps(adjustmentMinutes, moveLaterMaxMinutes),
                                    nextScheduledAtEpochMilli = occurrence.nextScheduledAtEpochMilli,
                                    use24HourTime = use24Hour,
                                )
                            } else {
                                null
                            },
                            onRequestDelete = {
                                dialingBackupId = null
                                confirmingDeleteBackupId = occurrence.backupId
                            },
                            onCancelDelete = { confirmingDeleteBackupId = null },
                            onConfirmDelete = {
                                confirmingDeleteBackupId = null
                                onDeleteAlarm(occurrence)
                            },
                            onSkip = {
                                dialingBackupId = null
                                onSkipNext(occurrence)
                            },
                            onOpenDial = {
                                confirmingDeleteBackupId = null
                                // Open on the usual amount, or the longest one this alarm allows.
                                dialMinutes = dialStepsFor(occurrence).let { steps ->
                                    steps.lastOrNull { it <= adjustmentMinutes } ?: steps.first()
                                }
                                dialRotaryAccumulator = 0f
                                dialingBackupId = occurrence.backupId
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onStepDial = stepDial,
                            onCancelDial = { dialingBackupId = null },
                            onMoveLater = { minutes ->
                                dialingBackupId = null
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onMoveLater(occurrence, minutes)
                            },
                            onRestoreNormal = {
                                dialingBackupId = null
                                onRestoreNormal(occurrence)
                            },
                        )
                    }
                }
            }

            if (
                showVoiceAction &&
                voiceAlarmStatus != null &&
                voiceAlarmStatus !is WearVoiceAlarmStatus.Sending &&
                voiceAlarmStatus !is WearVoiceAlarmStatus.SendingTranscript &&
                voiceAlarmStatus !is WearVoiceAlarmStatus.Starting &&
                voiceAlarmStatus !is WearVoiceAlarmStatus.Asked &&
                voiceAlarmStatus !is WearVoiceAlarmStatus.Listening
            ) {
                Button(
                    onClick = onStartVoiceInput,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_mic_24),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text("Speak another", fontSize = 12.sp)
                    }
                }
            }
            if (showVoiceAction && voiceAlarmStatus == null && !notificationPermissionReady) {
                Text(
                    "Allow alarm alerts",
                    modifier = Modifier.clickable(onClick = onRequestNotificationPermission),
                    color = Color(0xFFFFD166),
                    fontSize = 11.sp,
                )
            }
            if (showVoiceAction && voiceAlarmStatus == null) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val fullScreenAllowed = remember { WearFullScreenAccess.allowed(context) }
                if (!fullScreenAllowed) {
                    Text(
                        "Full-screen access is off: without the phone, alarms may only vibrate",
                        color = Color(0xFFFFD166),
                        fontSize = 9.sp,
                        textAlign = TextAlign.Center,
                    )
                }
                WatchRingingVoiceSettings()
                WatchOffWristSetting()
            }
        }
    }
}

internal val CHECK_TINT = Color(0xFFFFC857)
private val CHECK_DONE_TINT = Color(0xFF7FE0A8)

/**
 * One question waiting on the phone: "Have you done it?" after a dismiss, with the time it rings
 * again, or a missed alarm. It has the same rows and height as an alarm card in every state, so
 * answering it never moves the cards below.
 */
@Composable
internal fun WearPendingCheckCard(
    check: WearPendingCheck,
    status: WearCheckAnswerStatus?,
    listedByPhone: Boolean,
    phoneConnected: Boolean,
    onAnswer: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val use24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    // The card closes itself at the moment the check rings again, even with the screen left open.
    var now by remember(check.checkId) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(check.checkId) {
        if (check.isMissed) return@LaunchedEffect
        delay((check.dueAtEpochMilli - System.currentTimeMillis()).coerceAtLeast(0L) + 50L)
        now = System.currentTimeMillis()
    }
    val state = wearCheckCardState(check, status, listedByPhone, phoneConnected, now)
    val shape = RoundedCornerShape(22.dp)
    val rangAt = wearAlarmTimeText(check.effectiveAtEpochMilli, use24Hour)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("check_card_${check.checkId}")
            .clip(shape)
            .background(Color(0xFF241C0C))
            .border(1.dp, CHECK_TINT.copy(alpha = if (state.closedLine == null) 0.55f else 0.22f), shape)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(UPCOMING_CARD_TIME_ROW_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (check.isMissed) "Missed" else "Done?",
                color = CHECK_TINT,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            val pill = state.pill
            if (pill != null) {
                val color = if (state.pillIsProblem) Color(0xFFFF9DA5) else Color(0xFF8DE4C1)
                Text(
                    pill,
                    modifier = Modifier
                        .testTag("check_pill_${check.checkId}")
                        .background(color.copy(alpha = 0.16f), RoundedCornerShape(50))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                        .semantics {
                            contentDescription = when (status) {
                                is WearCheckAnswerStatus.Answered -> status.message
                                is WearCheckAnswerStatus.Failed -> status.message
                                is WearCheckAnswerStatus.Unconfirmed ->
                                    "No reply from the phone yet. Check the phone, or try again."
                                else -> pill
                            }
                        },
                    color = color,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            } else {
                Text(
                    if (check.isMissed) "rang $rangAt" else "asks ${wearAlarmTimeText(check.dueAtEpochMilli, use24Hour)}",
                    color = Color(0xFFB9A77C),
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
        Text(
            // The ring time tells two alarms with the same name apart.
            if (check.isMissed && state.pill == null) check.title else "$rangAt · ${check.title}",
            color = Color(0xFFE6DCC4),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(UPCOMING_CARD_ACTION_HEIGHT),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val closedLine = state.closedLine
            if (closedLine != null) {
                Text(
                    closedLine,
                    modifier = Modifier.weight(1f).testTag("check_closed_${check.checkId}"),
                    color = Color(0xFF9C927A),
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            } else if (check.isMissed) {
                UpcomingTextButton(
                    label = "Done",
                    tint = CHECK_DONE_TINT,
                    enabled = state.buttonsEnabled,
                    onClick = { onAnswer(WearAlarmProtocol.ANSWER_DONE) },
                    modifier = Modifier.weight(1f).testTag("check_done_${check.checkId}"),
                    filled = true,
                    clickLabel = "Mark ${check.title} done",
                )
                UpcomingTextButton(
                    label = "In 10 min",
                    tint = CHECK_TINT,
                    enabled = state.buttonsEnabled,
                    onClick = { onAnswer(WearAlarmProtocol.ANSWER_REMIND) },
                    modifier = Modifier.weight(1f).testTag("check_remind_${check.checkId}"),
                    clickLabel = "Ring ${check.title} again in 10 minutes",
                )
            } else {
                UpcomingTextButton(
                    label = "Yes, done",
                    tint = CHECK_DONE_TINT,
                    enabled = state.buttonsEnabled,
                    onClick = { onAnswer(WearAlarmProtocol.ANSWER_DONE) },
                    modifier = Modifier.weight(1f).testTag("check_done_${check.checkId}"),
                    filled = true,
                    clickLabel = "Yes, ${check.title} is done",
                )
            }
        }
    }
}

/**
 * One upcoming alarm: time, title and its actions. Every state (idle, sending, marked,
 * confirming delete, restore available) keeps the same height, so acting on one card never
 * shifts the cards below it under the finger.
 */
@Composable
internal fun WearUpcomingAlarmCard(
    occurrence: WearOfflineOccurrence,
    presentation: WearNextAlarmPresentation,
    isNext: Boolean,
    adjustmentMinutes: Int,
    phoneConnected: Boolean,
    upcomingActionStatus: WearUpcomingAlarmActionStatus?,
    sessionMark: WearComplicationSessionMark?,
    confirmingDelete: Boolean,
    onRequestDelete: () -> Unit,
    onCancelDelete: () -> Unit,
    onConfirmDelete: () -> Unit,
    onSkip: () -> Unit,
    onMoveLater: (Int) -> Unit,
    onRestoreNormal: () -> Unit,
    modifier: Modifier = Modifier,
    dialMinutes: Int? = null,
    // Shown in place of the title for a moment when the dial cannot go any later.
    dialLimitNote: String? = null,
    onOpenDial: () -> Unit = { onMoveLater(adjustmentMinutes) },
    onStepDial: (Int) -> Unit = {},
    onCancelDial: () -> Unit = {},
    canUndoSkip: Boolean = false,
    onUndoSkip: () -> Unit = {},
) {
    val relevantStatus = upcomingActionStatus?.takeIf { it.targets(occurrence) }
    val actionInFlight = relevantStatus is WearUpcomingAlarmActionStatus.Sending ||
        relevantStatus is WearUpcomingAlarmActionStatus.AwaitingConfirmation ||
        sessionMark?.locksCard == true
    val actionsEnabled = phoneConnected && !actionInFlight
    val accent = remember(presentation.title) { ringAccentFor(presentation.title) }
    val shape = RoundedCornerShape(22.dp)
    val dialing = dialMinutes != null && actionsEnabled
    val use24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    val previewTime = if (dialing) {
        presentation.effectiveAtEpochMilli?.let { wearAlarmTimeText(it + dialMinutes!! * 60_000L, use24Hour) }
    } else {
        null
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("upcoming_card_${occurrence.backupId}")
            .clip(shape)
            .background(if (isNext) Color(0xFF14202D) else Color(0xFF10171F))
            .border(
                1.dp,
                if (isNext) Color(0xFF9BD7FF).copy(alpha = 0.45f) else Color.White.copy(alpha = 0.10f),
                shape,
            )
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(UPCOMING_CARD_TIME_ROW_HEIGHT),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).background(accent, CircleShape))
            Spacer(Modifier.width(7.dp))
            Text(
                previewTime ?: presentation.time,
                color = if (previewTime != null) MOVE_LATER_TINT else Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            if (previewTime != null) {
                // While dialing, the day's spot shows where the alarm is moving from.
                Text(
                    "from ${presentation.time}",
                    color = Color(0xFF8A99AA),
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            } else {
                UpcomingCardStatus(
                    status = relevantStatus,
                    sessionMark = sessionMark,
                    date = presentation.date,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                dialLimitNote ?: presentation.title,
                modifier = Modifier
                    .weight(1f)
                    .then(if (dialLimitNote != null) Modifier.testTag("dial_limit_note") else Modifier),
                color = if (dialLimitNote != null) DIAL_LIMIT_TINT else Color(0xFFC9D3DE),
                fontSize = 12.sp,
                fontWeight = if (dialLimitNote != null) FontWeight.Bold else null,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // As on the phone widget: a repeating alarm shows how soon it rings again if this
            // one is skipped (↻1d, ↻7d).
            wearRepeatBadge(occurrence.nextScheduledAtEpochMilli, System.currentTimeMillis())?.let { (badge, spoken) ->
                Text(
                    badge,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        // The ↻ comes from a taller fallback font. Taking no height keeps the
                        // line, and so the card, exactly as tall as a one-time alarm's.
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
                            layout(placeable.width, 0) { placeable.place(0, -placeable.height / 2) }
                        }
                        .testTag("repeat_badge_${occurrence.backupId}")
                        .semantics { contentDescription = spoken },
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(UPCOMING_CARD_ACTION_HEIGHT),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dialing) {
                MoveLaterDial(
                    minutes = dialMinutes!!,
                    onStep = onStepDial,
                    onConfirm = { onMoveLater(dialMinutes) },
                    onCancel = onCancelDial,
                    modifier = Modifier.weight(1f),
                )
            } else if (canUndoSkip && sessionMark?.skipStands == true) {
                // A skipped card keeps its place for the visit, so the way back is right where
                // the skip was tapped. It fills the row the other buttons had; the card's height
                // is unchanged.
                UpcomingTextButton(
                    label = "Undo",
                    tint = Color(0xFF7FE0C8),
                    enabled = phoneConnected,
                    onClick = onUndoSkip,
                    modifier = Modifier.weight(1f).testTag("undo_skip_${occurrence.backupId}"),
                    clickLabel = "Undo skip",
                    filled = true,
                )
            } else if (confirmingDelete) {
                UpcomingTextButton(
                    label = "Cancel",
                    tint = Color(0xFFC9D3DE),
                    enabled = !actionInFlight,
                    onClick = onCancelDelete,
                    modifier = Modifier.weight(1f),
                )
                UpcomingTextButton(
                    label = "Delete",
                    tint = Color(0xFFFF8A95),
                    enabled = actionsEnabled,
                    onClick = onConfirmDelete,
                    modifier = Modifier.weight(1f),
                    filled = true,
                )
            } else {
                val canRestoreNormal =
                    occurrence.scheduledAtEpochMilli != occurrence.effectiveAtEpochMilli &&
                        occurrence.scheduledAtEpochMilli >
                        System.currentTimeMillis() + MINIMUM_RESTORE_LEAD_MILLIS
                UpcomingTextButton(
                    label = moveLaterLabel(adjustmentMinutes),
                    tint = MOVE_LATER_TINT,
                    enabled = actionsEnabled,
                    onClick = onOpenDial,
                    modifier = Modifier.weight(1f),
                    clickLabel = "Choose how much later",
                )
                UpcomingTextButton(
                    label = "Skip",
                    tint = Color(0xFF7FE0C8),
                    enabled = actionsEnabled,
                    onClick = onSkip,
                    modifier = Modifier.weight(1f),
                    clickLabel = "Skip once",
                )
                if (canRestoreNormal) {
                    UpcomingIconButton(
                        icon = R.drawable.ic_restore_24,
                        description = "Restore normal · ${presentation.normalTime ?: "original"}",
                        tint = Color(0xFFC9B6FF),
                        enabled = actionsEnabled,
                        onClick = onRestoreNormal,
                    )
                }
                UpcomingIconButton(
                    icon = R.drawable.ic_delete_24,
                    description = "Delete permanently",
                    tint = Color(0xFFFF9DA5),
                    enabled = actionsEnabled,
                    onClick = onRequestDelete,
                )
            }
        }
    }
}

/**
 * The open move-later pill: − and + flank a glowing amount the crown also turns. Tapping the
 * amount moves the alarm; ✕ (or back) closes it. It fills the same row as the idle actions,
 * so opening it never changes the card's height.
 */
@Composable
private fun MoveLaterDial(
    minutes: Int,
    onStep: (Int) -> Unit,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val glow by rememberInfiniteTransition(label = "moveLaterGlow").animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "moveLaterGlowAlpha",
    )
    UpcomingGlyphButton("−", "Less", MOVE_LATER_TINT, onClick = { onStep(-1) })
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(50))
            .background(MOVE_LATER_TINT.copy(alpha = 0.30f))
            .border(1.5.dp, MOVE_LATER_TINT.copy(alpha = glow), RoundedCornerShape(50))
            .clickable(
                role = Role.Button,
                onClickLabel = "Move ${moveLaterSpoken(minutes)} later",
                onClick = onConfirm,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "${moveLaterLabel(minutes)} ✓",
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
    UpcomingGlyphButton("+", "More", MOVE_LATER_TINT, onClick = { onStep(1) })
    UpcomingGlyphButton("✕", "Cancel", Color(0xFFC9D3DE), onClick = onCancel)
}

@Composable
private fun UpcomingGlyphButton(
    glyph: String,
    description: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(UPCOMING_CARD_ACTION_HEIGHT)
            .clip(CircleShape)
            .background(tint.copy(alpha = 0.13f))
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * The dial's stops: the shared move-later amounts, always including the phone's default, up to
 * [maxMinutes] (what the phone accepts). For a repeating alarm they also stop short of its next
 * ring, as the phone refuses a move that reaches it. When not even the shortest fits, that one
 * stays, so the card still has a button and the phone can say why it will not move.
 */
internal fun moveLaterDialSteps(
    defaultMinutes: Int,
    maxMinutes: Int = WearAlarmProtocol.MOVE_LATER_MINUTES.max(),
    effectiveAtEpochMilli: Long? = null,
    nextScheduledAtEpochMilli: Long? = null,
): List<Int> {
    val offered = (WearAlarmProtocol.MOVE_LATER_MINUTES + defaultMinutes).distinct().sorted()
        .filter { it <= maxOf(maxMinutes, defaultMinutes) }
    if (effectiveAtEpochMilli == null || nextScheduledAtEpochMilli == null) return offered
    return offered.filter { effectiveAtEpochMilli + it * 60_000L < nextScheduledAtEpochMilli }
        .ifEmpty { offered.take(1) }
}

/** The ↻ badge of a repeating alarm and what a screen reader says for it; null for a one-time alarm. */
internal fun wearRepeatBadge(nextScheduledAtEpochMilli: Long?, nowEpochMilli: Long): Pair<String, String>? =
    nextScheduledAtEpochMilli?.let { next ->
        val gap = next - nowEpochMilli
        (RepeatGap.GLYPH + RepeatGap.short(gap)) to "Repeats. If skipped, rings again in ${RepeatGap.spoken(gap)}"
    }


/**
 * Why the dial stops where it does: a repeating alarm cannot be moved to its own next ring, and
 * otherwise the phone's longest move has been reached.
 */
internal fun moveLaterLimitNote(
    dialMinutes: Int,
    allStops: List<Int>,
    nextScheduledAtEpochMilli: Long?,
    use24HourTime: Boolean,
): String =
    if (nextScheduledAtEpochMilli != null && allStops.any { it > dialMinutes }) {
        "Rings again ${wearAlarmTimeText(nextScheduledAtEpochMilli, use24HourTime)}"
    } else {
        "Longest move is ${moveLaterLabel(dialMinutes)}"
    }

internal fun moveLaterLabel(minutes: Int): String = when {
    minutes < 60 -> "+$minutes"
    minutes % 60 == 0 -> "+${minutes / 60}h"
    else -> "+${minutes / 60}h${minutes % 60}"
}

private fun moveLaterSpoken(minutes: Int): String = when {
    minutes < 60 -> "$minutes minutes"
    minutes == 60 -> "1 hour"
    minutes % 60 == 0 -> "${minutes / 60} hours"
    else -> "${minutes / 60} hour ${minutes % 60} minutes"
}

private val MOVE_LATER_TINT = Color(0xFF9BD7FF)

/** The single-line spot beside the time: the day, or what just happened to this alarm. */
@Composable
private fun UpcomingCardStatus(
    status: WearUpcomingAlarmActionStatus?,
    sessionMark: WearComplicationSessionMark?,
    date: String,
) {
    val (label, color) = when {
        sessionMark != null ->
            sessionMark.label to if (sessionMark.failed) Color(0xFFFF9DA5) else Color(0xFF8DE4C1)
        status is WearUpcomingAlarmActionStatus.Sending -> "Sending…" to Color(0xFF9BD7FF)
        status is WearUpcomingAlarmActionStatus.AwaitingConfirmation -> "Waiting…" to Color(0xFF9BD7FF)
        status is WearUpcomingAlarmActionStatus.Unconfirmed -> "Check phone" to Color(0xFFFFD166)
        status is WearUpcomingAlarmActionStatus.Succeeded -> "Done" to Color(0xFF8DE4C1)
        status is WearUpcomingAlarmActionStatus.Failed -> "Not sent" to Color(0xFFFF9DA5)
        else -> null to Color.Unspecified
    }
    if (label == null) {
        Text(
            date,
            color = Color(0xFF8A99AA),
            fontSize = 10.sp,
            maxLines = 1,
        )
    } else {
        Text(
            label,
            modifier = Modifier
                .background(color.copy(alpha = 0.16f), RoundedCornerShape(50))
                .padding(horizontal = 7.dp, vertical = 2.dp)
                .semantics {
                    // The short label keeps the card's height fixed; the full message is spoken.
                    contentDescription = status?.fullMessage() ?: label
                },
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

private fun WearUpcomingAlarmActionStatus.fullMessage(): String? = when (this) {
    is WearUpcomingAlarmActionStatus.Sending -> null
    is WearUpcomingAlarmActionStatus.AwaitingConfirmation -> message
    is WearUpcomingAlarmActionStatus.Unconfirmed -> message
    is WearUpcomingAlarmActionStatus.Succeeded -> message
    is WearUpcomingAlarmActionStatus.Failed -> message
}

@Composable
private fun UpcomingTextButton(
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    clickLabel: String? = null,
) {
    val color = if (enabled) tint else Color(0xFF6B7684)
    Box(
        modifier = modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = if (filled) 0.30f else 0.13f))
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = clickLabel, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun UpcomingIconButton(
    icon: Int,
    description: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val color = if (enabled) tint else Color(0xFF6B7684)
    Box(
        modifier = Modifier
            .size(UPCOMING_CARD_ACTION_HEIGHT)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.13f))
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            tint = color,
            modifier = Modifier.size(16.dp),
        )
    }
}

private val UPCOMING_CARD_TIME_ROW_HEIGHT = 24.dp
private val UPCOMING_CARD_ACTION_HEIGHT = 34.dp
private const val MINIMUM_RESTORE_LEAD_MILLIS = 30_000L
private const val UPCOMING_ACTION_ACKNOWLEDGEMENT_MILLIS = 8_000L
private const val UPCOMING_ACTION_UNCONFIRMED_MILLIS = 22_000L

@Composable
private fun RotaryRingingScreen(state: WearRingingState) {
    val actions = remember(state.occurrenceId, state.snoozeChoicesMinutes) {
        state.snoozeActions()
    }
    var choosingSnooze by rememberSaveable(state.occurrenceId) { mutableStateOf(false) }
    var confirmingDelete by rememberSaveable(state.occurrenceId) { mutableStateOf(false) }
    var snoozeAnchorMillis by remember(state.occurrenceId) {
        mutableLongStateOf(System.currentTimeMillis())
    }
    var commandStatus by remember(state.occurrenceId) { mutableStateOf<CommandStatus?>(null) }

    BackHandler(enabled = choosingSnooze || confirmingDelete) {
        choosingSnooze = false
        confirmingDelete = false
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(choosingSnooze, confirmingDelete, state.changedAtEpochMilli) {
        if (choosingSnooze || confirmingDelete) {
            WearAlarmVibration.stop(context)
        } else {
            WearAlarmVibration.start(context)
        }
    }
    // input: "TOUCH", "VOICE" or "CROWN" (crown auto-snooze), for the action journal.
    val sendRingAction: (RingAction, String) -> Boolean = send@ { action, input ->
        val current = WearRingingStore.state.value
        if (commandStatus == CommandStatus.SENDING || commandStatus == CommandStatus.SENT ||
            current?.occurrenceId != state.occurrenceId ||
            current.expectedUpdatedAtEpochMilli != state.expectedUpdatedAtEpochMilli ||
            (action is RingAction.Snooze && !current.snoozeAllowed)
        ) return@send false
        if (action == RingAction.Dismiss) {
            state.wakeConfirmationSummary()?.let { summary ->
                Toast.makeText(context, summary, Toast.LENGTH_LONG).show()
            }
        }
        commandStatus = CommandStatus.SENDING
        // Action source and timing only, matching the phone's journal line.
        val journal = com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(context)
        journal.record("Watch ${action.title} requested via $input; occurrence=${state.occurrenceId}")
        WearCommandSender.send(context, state, action) { success ->
            journal.record(
                "Watch ${action.title} ${if (success) "sent" else "failed"} via $input; " +
                    "occurrence=${state.occurrenceId}",
            )
            commandStatus = if (success) CommandStatus.SENT else CommandStatus.FAILED
        }
        true
    }
    val dismissImmediately: () -> Unit = { sendRingAction(RingAction.Dismiss, "TOUCH") }
    val deleteImmediately: () -> Unit = { sendRingAction(RingAction.Delete, "TOUCH") }
    val heldOffWrist by WearWristGate.quiet.collectAsState()
    val voiceStatus = rememberRingingVoiceStatus(
        state = state,
        canListen = !heldOffWrist && !confirmingDelete &&
            commandStatus != CommandStatus.SENDING && commandStatus != CommandStatus.SENT,
    ) { command ->
        when (command) {
            is RingingVoiceCommand.Snooze -> sendRingAction(RingAction.Snooze(command.minutes ?: 10), "VOICE")
            RingingVoiceCommand.Dismiss -> sendRingAction(RingAction.Dismiss, "VOICE")
        }
    }
    val accent = remember(state.title) { ringAccentFor(state.title) }
    val reduceMotion = rememberReduceMotion()
    var snoozeIndex by remember(state.occurrenceId) { mutableIntStateOf(0) }
    // Crown on the ringing screen opens the snooze list; the list then auto-snoozes
    // once the crown has been still for CROWN_AUTO_SNOOZE_MILLIS.
    var crownOpenedAtUptime by remember(state.occurrenceId) { mutableStateOf<Long?>(null) }
    var countdownProgress by remember(state.occurrenceId) { mutableStateOf<Float?>(null) }
    var overviewRotaryAccumulator by remember(state.occurrenceId) { mutableFloatStateOf(0f) }
    val overviewFocusRequester = remember { FocusRequester() }
    val crownCanOpenSnooze = !choosingSnooze && !confirmingDelete && state.snoozeAllowed &&
        commandStatus != CommandStatus.SENDING && commandStatus != CommandStatus.SENT
    LaunchedEffect(choosingSnooze, confirmingDelete) {
        if (choosingSnooze) return@LaunchedEffect
        countdownProgress = null
        crownOpenedAtUptime = null
        overviewRotaryAccumulator = 0f
        // Focus is only the second way in (the activity hands crown turns to WearRingCrown).
        // Retry across frames until the focusable node is attached and really takes focus.
        repeat(10) {
            if (runCatching { overviewFocusRequester.requestFocus() }.getOrNull() == true) return@LaunchedEffect
            withFrameNanos {}
        }
    }
    // For the journal: how long the crown took to open the list on this ring.
    val screenDrawnAtUptime = remember(state.occurrenceId) { SystemClock.uptimeMillis() }
    var overviewHasFocus by remember { mutableStateOf(false) }
    var crownFirstMovedAtUptime by remember(state.occurrenceId) { mutableLongStateOf(0L) }
    var crownFirstSeenLagMillis by remember(state.occurrenceId) { mutableLongStateOf(0L) }
    var crownFocusAtFirstTurn by remember(state.occurrenceId) { mutableStateOf(false) }
    val onOverviewCrown by rememberUpdatedState { pixels: Float, eventUptime: Long ->
        when {
            // The list is open and about to listen for itself: the turn that opened it ends here.
            choosingSnooze -> true
            !crownCanOpenSnooze -> false
            else -> {
                if (crownFirstMovedAtUptime == 0L) {
                    crownFirstMovedAtUptime = eventUptime
                    crownFirstSeenLagMillis = SystemClock.uptimeMillis() - eventUptime
                    crownFocusAtFirstTurn = overviewHasFocus
                }
                overviewRotaryAccumulator += pixels
                if (kotlin.math.abs(overviewRotaryAccumulator) >= ROTARY_STEP_THRESHOLD) {
                    overviewRotaryAccumulator = 0f
                    commandStatus = null
                    snoozeAnchorMillis = System.currentTimeMillis()
                    crownOpenedAtUptime = eventUptime
                    choosingSnooze = true
                }
                true
            }
        }
    }
    LaunchedEffect(state.occurrenceId) {
        // With "Phone ringing state received" above it, this line shows how long the wrist
        // buzzed before there was a screen for the crown to turn.
        withFrameNanos {}
        com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(context).record(
            "Watch ring screen drawn ${SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()}ms " +
                "after the app started; occurrence=${state.occurrenceId}",
        )
    }
    DisposableEffect(state.occurrenceId) {
        val listener = WearRingCrown.Listener { pixels, eventUptime -> onOverviewCrown(pixels, eventUptime) }
        WearRingCrown.add(listener)
        onDispose { WearRingCrown.remove(listener) }
    }
    LaunchedEffect(choosingSnooze) {
        val opened = crownOpenedAtUptime
        val firstMoved = crownFirstMovedAtUptime
        if (!choosingSnooze || opened == null || firstMoved == 0L) return@LaunchedEffect
        withFrameNanos {}
        val line = "Watch ring crown: first turn ${firstMoved - screenDrawnAtUptime}ms after the ring screen drew " +
            "(app started ${screenDrawnAtUptime - android.os.Process.getStartUptimeMillis()}ms before it), " +
            "reached Ringwise after ${crownFirstSeenLagMillis}ms, " +
            "turned enough after ${opened - firstMoved}ms, " +
            "list on screen ${SystemClock.uptimeMillis() - firstMoved}ms after the first turn; " +
            "screen focus=${if (crownFocusAtFirstTurn) "held" else "missing"}; occurrence=${state.occurrenceId}"
        android.util.Log.i("RingwiseWear", line)
        com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(context).record(line)
        crownFirstMovedAtUptime = 0L
    }
    RingingBackdrop(
        accent = accent,
        ringing = !choosingSnooze && !confirmingDelete,
        reduceMotion = reduceMotion,
        snoozePosition = if (choosingSnooze && actions.size > 1) {
            snoozeIndex.toFloat() / actions.lastIndex
        } else {
            null
        },
        countdownProgress = { if (choosingSnooze) countdownProgress else null },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("ringing_screen")
                // Reached only when the activity did not read the crown itself (tests, previews).
                .onRotaryScrollEvent { event ->
                    !choosingSnooze && onOverviewCrown(event.verticalScrollPixels, event.uptimeMillis)
                }
                .onFocusChanged { overviewHasFocus = it.hasFocus }
                .focusRequester(overviewFocusRequester)
                .focusable()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (confirmingDelete) {
                RingingDeleteConfirmation(
                    title = state.title,
                    busy = commandStatus == CommandStatus.SENDING,
                    onCancel = { confirmingDelete = false },
                    onDelete = deleteImmediately,
                )
            } else if (choosingSnooze) {
                SnoozeChoiceList(
                    actions = actions,
                    anchorMillis = snoozeAnchorMillis,
                    commandStatus = commandStatus,
                    dismissLabel = state.dismissLabel(),
                    onChoose = { index ->
                        sendRingAction(actions[index], "TOUCH")
                    },
                    onDismiss = dismissImmediately,
                    accent = accent,
                    onSelectedIndexChange = { snoozeIndex = it },
                    crownOpenedAtUptime = crownOpenedAtUptime,
                    onAutoChoose = { index -> sendRingAction(actions[index], "CROWN") },
                    onCountdownProgress = { countdownProgress = it },
                )
            } else {
                RingingOverview(
                    state = state,
                    accent = accent,
                    reduceMotion = reduceMotion,
                    commandStatus = commandStatus,
                    voiceStatus = voiceStatus,
                    onSnooze = {
                        commandStatus = null
                        snoozeAnchorMillis = System.currentTimeMillis()
                        crownOpenedAtUptime = null
                        choosingSnooze = true
                    },
                    onDismiss = dismissImmediately,
                    onDelete = {
                        commandStatus = null
                        confirmingDelete = true
                    },
                    // Only on a "Have you done it?" check that is ringing again.
                    onYesDone = if (state.offersYesDone) {
                        { sendRingAction(RingAction.DismissDone, "TOUCH") }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
internal fun RingingOverview(
    state: WearRingingState,
    accent: Color,
    reduceMotion: Boolean,
    commandStatus: CommandStatus?,
    voiceStatus: String?,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onYesDone: (() -> Unit)? = null,
) {
    val enabled = commandStatus != CommandStatus.SENDING
    val ringTime = Instant.ofEpochMilli(state.effectiveAtEpochMilli).atZone(ZoneId.systemDefault())
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                ringTime.format(RING_CLOCK_FORMAT),
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.width(3.dp))
            Text(
                ringTime.format(RING_MERIDIEM_FORMAT),
                modifier = Modifier.padding(bottom = 5.dp),
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            state.title,
            color = Color(0xFFE6EDF5),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        if (state.sameTimeTotal > 1) {
            Spacer(Modifier.height(3.dp))
            RingInfoChip(
                buildString {
                    append("${state.sameTimeTotal} due now")
                    state.sameTimeOtherTitles.firstOrNull()?.let { append(" · $it") }
                },
                accent,
            )
        }
        if (onYesDone != null) {
            // This ring is the question itself, so it is asked in place of the follow-up note.
            Spacer(Modifier.height(4.dp))
            Text(
                "HAVE YOU DONE IT?",
                modifier = Modifier.testTag("rering_question"),
                color = CHECK_TINT,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        } else {
            state.wakeConfirmationSummary()?.let { summary ->
                Spacer(Modifier.height(4.dp))
                Text(
                    summary,
                    color = Color(0xFFFFD166),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            }
        }
        voiceStatus?.let { status ->
            Spacer(Modifier.height(3.dp))
            ListeningChip(status, accent, reduceMotion)
        }
        Spacer(Modifier.height(if (voiceStatus != null) 5.dp else if (state.wakeConfirmationDelayMinutes == null) 10.dp else 7.dp))
        if (onYesDone != null) {
            // The answer is the main button; Snooze and Dismiss move to the row under it.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rering_yes_done")
                    .clip(RoundedCornerShape(50))
                    .background(Brush.horizontalGradient(listOf(Color(0xFF5FD39A), Color(0xFF9BEBC2))))
                    .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Yes, it is done", onClick = onYesDone)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("✓", color = RingInk, fontSize = 16.sp, fontWeight = FontWeight.Black)
                Spacer(Modifier.width(6.dp))
                Text("Yes, done", color = RingInk, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(5.dp))
            Row(
                // Inset further than the row above: this is the lowest row on a round face.
                modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.snoozeAllowed) {
                    RingSmallPill(
                        label = "Snooze",
                        tint = accent,
                        enabled = enabled,
                        onClick = onSnooze,
                        modifier = Modifier.weight(1f).testTag("rering_snooze"),
                    )
                }
                RingSmallPill(
                    label = RingAction.Dismiss.shortTitle,
                    tint = Color(0xFFFFB86B),
                    enabled = enabled,
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).testTag("rering_dismiss"),
                )
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color(0x334D1F2B))
                        .border(1.dp, Color(0x55FF9DA5), CircleShape)
                        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "Delete permanently", onClick = onDelete),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete_24),
                        contentDescription = "Delete permanently",
                        tint = if (enabled) Color(0xFFFF9DA5) else Color(0xFF7F8998),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
            commandStatus?.let { status ->
                Spacer(Modifier.height(4.dp))
                CommandStatusText(status)
            }
            return@Column
        }
        if (state.snoozeAllowed) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(listOf(accent, lerp(accent, Color.White, 0.35f))),
                    )
                    .clickable(enabled = enabled, onClick = onSnooze)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_snooze_24),
                    contentDescription = null,
                    tint = RingInk,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "Snooze…",
                    color = RingInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        } else {
            RingInfoChip("Snooze limit reached", Color(0xFFFFD166))
        }
        Spacer(Modifier.height(5.dp))
        // Inset so the lowest row stays inside the round face's curve.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuickDismissButton(
                enabled = enabled,
                // The follow-up check is spelled out above, so the pill can stay short.
                label = RingAction.Dismiss.shortTitle,
                onClick = onDismiss,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(0x334D1F2B))
                    .border(1.dp, Color(0x55FF9DA5), CircleShape)
                    .clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClickLabel = "Delete permanently",
                        onClick = onDelete,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_delete_24),
                    contentDescription = "Delete permanently",
                    tint = if (enabled) Color(0xFFFF9DA5) else Color(0xFF7F8998),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        commandStatus?.let { status ->
            Spacer(Modifier.height(4.dp))
            CommandStatusText(status)
        }
    }
}

@Composable
internal fun RingingDeleteConfirmation(
    title: String,
    busy: Boolean,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .background(Color(0x40FF7A90), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_delete_24),
                contentDescription = null,
                tint = Color(0xFFFF9DA5),
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            "Delete this alarm?",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center,
        )
        Text(
            "“$title” and every future occurrence will be removed.",
            color = Color(0xFFAEB7C8),
            fontSize = 10.sp,
            maxLines = 3,
            textAlign = TextAlign.Center,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                .background(Color(0xFF9E3A4E))
                .clickable(enabled = !busy, onClick = onDelete)
                .padding(vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Delete permanently",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            "Keep alarm",
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable(enabled = !busy, onClick = onCancel)
                .padding(horizontal = 16.dp, vertical = 7.dp),
            color = Color(0xFF9BD7FF),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun SnoozeChoiceList(
    actions: List<RingAction.Snooze>,
    anchorMillis: Long,
    commandStatus: CommandStatus?,
    dismissLabel: String,
    onChoose: (Int) -> Unit,
    onDismiss: () -> Unit,
    accent: Color = DefaultRingAccent,
    onSelectedIndexChange: (Int) -> Unit = {},
    // Set when a crown turn on the ringing screen opened this list (event uptime).
    crownOpenedAtUptime: Long? = null,
    onAutoChoose: ((Int) -> Unit)? = null,
    onCountdownProgress: (Float?) -> Unit = {},
) {
    var selectedIndex by remember(actions) { mutableIntStateOf(0) }
    LaunchedEffect(selectedIndex) { onSelectedIndexChange(selectedIndex) }
    var rotaryAccumulator by remember(actions) { mutableFloatStateOf(0f) }
    // Crown use arms the auto-snooze; touch adjustments disarm it (tap to confirm instead).
    var autoSnoozeArmed by remember(actions) { mutableStateOf(crownOpenedAtUptime != null) }
    var crownTick by remember(actions) { mutableIntStateOf(0) }
    // The turn that opened the list must not also move the choice.
    var inOpeningTurn by remember(actions) { mutableStateOf(crownOpenedAtUptime != null) }
    var lastRotaryUptime by remember(actions) { mutableLongStateOf(crownOpenedAtUptime ?: 0L) }
    var dragAccumulator by remember(actions) { mutableFloatStateOf(0f) }
    var lastStepMillis by remember(actions) { mutableLongStateOf(Long.MIN_VALUE / 2) }
    val busy = commandStatus == CommandStatus.SENDING
    val dragStepPixels = with(LocalDensity.current) { 28.dp.toPx() }
    val haptics = LocalHapticFeedback.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // Retry across frames until the focusable node is attached, otherwise the
        // crown (rotary) events are never delivered here.
        repeat(10) {
            if (runCatching { focusRequester.requestFocus() }.getOrNull() == true) return@LaunchedEffect
            withFrameNanos {}
        }
    }

    val lastIndex = actions.lastIndex
    val step = step@{ direction: Int ->
        if (busy) return@step
        val next = (selectedIndex + direction).coerceIn(0, lastIndex)
        if (next == selectedIndex) return@step
        selectedIndex = next
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val chooseSelected = {
        if (!busy) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            onChoose(selectedIndex)
        }
    }
    LaunchedEffect(autoSnoozeArmed, crownTick, commandStatus) {
        if (!autoSnoozeArmed || commandStatus == CommandStatus.SENDING ||
            commandStatus == CommandStatus.SENT
        ) {
            onCountdownProgress(null)
            return@LaunchedEffect
        }
        // Restarts on every crown event, so it only completes once the crown is still.
        val start = withFrameMillis { it }
        while (true) {
            val progress = (withFrameMillis { it } - start) / CROWN_AUTO_SNOOZE_MILLIS.toFloat()
            if (progress >= 1f) break
            onCountdownProgress(progress)
        }
        onCountdownProgress(1f)
        // Disarm first so a failed send never retries on its own.
        autoSnoozeArmed = false
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        (onAutoChoose ?: onChoose)(selectedIndex)
    }
    val disarmAutoSnooze = { autoSnoozeArmed = false }
    val dragState = rememberDraggableState { delta ->
        // Drag up to bring the next duration into the center. Consume each step
        // even at an endpoint so reversing direction never has an overscroll debt.
        dragAccumulator -= delta
        while (dragAccumulator >= dragStepPixels) {
            step(1)
            dragAccumulator -= dragStepPixels
        }
        while (dragAccumulator <= -dragStepPixels) {
            step(-1)
            dragAccumulator += dragStepPixels
        }
    }

    val onCrown by rememberUpdatedState onCrown@{ pixels: Float, eventUptime: Long ->
        if (busy) return@onCrown true
        autoSnoozeArmed = true
        crownTick++
        val opened = crownOpenedAtUptime
        if (inOpeningTurn && opened != null &&
            eventUptime - lastRotaryUptime < OPENING_TURN_GAP_MS &&
            eventUptime - opened < OPENING_TURN_MAX_MS
        ) {
            lastRotaryUptime = eventUptime
            rotaryAccumulator = 0f
            return@onCrown true
        }
        inOpeningTurn = false
        lastRotaryUptime = eventUptime
        rotaryAccumulator += pixels
        val direction = when {
            rotaryAccumulator >= ROTARY_STEP_THRESHOLD -> 1
            rotaryAccumulator <= -ROTARY_STEP_THRESHOLD -> -1
            else -> 0
        }
        if (direction != 0) {
            rotaryAccumulator = 0f
            // Rate-cap so no matter how fast the crown spins, choices advance
            // at most once per interval — deliberate and never skips ahead.
            if (eventUptime - lastStepMillis >= ROTARY_STEP_MIN_INTERVAL_MS) {
                lastStepMillis = eventUptime
                step(direction)
            }
        }
        true
    }
    // While an alarm rings the activity hands crown turns here, with or without focus.
    DisposableEffect(Unit) {
        val listener = WearRingCrown.Listener { pixels, eventUptime -> onCrown(pixels, eventUptime) }
        WearRingCrown.add(listener)
        onDispose { WearRingCrown.remove(listener) }
    }

    val targetTime = Instant.ofEpochMilli(anchorMillis)
        .plusSeconds(actions[selectedIndex].minutes * 60L)
        .atZone(ZoneId.systemDefault())
        .format(RING_TIME_FORMAT)
    val prevMinutes = actions.getOrNull(selectedIndex - 1)?.minutes
    val nextMinutes = actions.getOrNull(selectedIndex + 1)?.minutes

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // Reached only when the activity did not read the crown itself (tests, previews).
            .onRotaryScrollEvent { event -> onCrown(event.verticalScrollPixels, event.uptimeMillis) }
            .focusRequester(focusRequester)
            .focusable()
            .requestFocusOnHierarchyActive(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("snooze_duration_picker")
                // The standard drag recognizer cancels child clicks after touch
                // slop, so releasing a swipe cannot also confirm a snooze.
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    enabled = !busy,
                    onDragStarted = {
                        disarmAutoSnooze()
                        dragAccumulator = 0f
                        rotaryAccumulator = 0f
                        focusRequester.requestFocus()
                    },
                    onDragStopped = { dragAccumulator = 0f },
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                prevMinutes?.let { "$it min" } ?: " ",
                color = Color(0xFF6B7A8C),
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !busy && prevMinutes != null, role = Role.Button) {
                        rotaryAccumulator = 0f
                        disarmAutoSnooze()
                        step(-1)
                    }
                    .padding(vertical = 2.dp),
            )
            Text(
                "${actions[selectedIndex].minutes} min",
                color = Color.White,
                fontSize = 36.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        enabled = !busy,
                        role = Role.Button,
                        onClickLabel = "Snooze ${actions[selectedIndex].minutes} minutes",
                        onClick = chooseSelected,
                    ),
            )
            Text(
                nextMinutes?.let { "$it min" } ?: " ",
                color = Color(0xFF6B7A8C),
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !busy && nextMinutes != null, role = Role.Button) {
                        rotaryAccumulator = 0f
                        disarmAutoSnooze()
                        step(1)
                    }
                    .padding(vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "rings at $targetTime",
            color = accent.copy(alpha = 0.85f),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(50))
                .background(Brush.horizontalGradient(listOf(accent, lerp(accent, Color.White, 0.35f))))
                .clickable(enabled = !busy, onClick = chooseSelected)
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Snooze ${actions[selectedIndex].minutes} min",
                color = RingInk,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        commandStatus?.let { status ->
            Spacer(Modifier.height(2.dp))
            CommandStatusText(status)
        }
        Spacer(Modifier.height(6.dp))
        QuickDismissButton(enabled = !busy, label = dismissLabel, onClick = onDismiss, compact = true)
    }
}

@Composable
private fun QuickDismissButton(
    enabled: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val tint = if (enabled) Color(0xFFFFB86B) else Color(0xFF7F8998)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x2EFFB86B))
            .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(50))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 14.dp else 10.dp, vertical = if (compact) 6.dp else 7.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_close_24),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(if (compact) 12.dp else 14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            color = tint,
            fontSize = if (compact) 10.sp else 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** A short text pill for the row under "Yes, done" on a check that is ringing again. */
@Composable
private fun RingSmallPill(
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val color = if (enabled) tint else Color(0xFF7F8998)
    Box(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.18f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(50))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun CommandStatusText(status: CommandStatus) {
    Text(
        when (status) {
            CommandStatus.SENDING -> "Sending to phone…"
            CommandStatus.SENT -> "Sent to phone"
            CommandStatus.FAILED -> "Phone unavailable · tap to retry"
        },
        color = if (status == CommandStatus.FAILED) Color(0xFFFF9DA5) else Color(0xFFAEB7C8),
        fontSize = 9.sp,
        textAlign = TextAlign.Center,
    )
}

internal enum class CommandStatus {
    SENDING,
    SENT,
    FAILED,
}

private val RING_TIME_FORMAT = DateTimeFormatter.ofPattern("h:mm a")
private val RING_CLOCK_FORMAT = DateTimeFormatter.ofPattern("h:mm")
private val RING_MERIDIEM_FORMAT = DateTimeFormatter.ofPattern("a")

// Accumulated rotary pixels that equal one snooze step.
private const val ROTARY_STEP_THRESHOLD = 40f
// Hard cap on how often the crown can advance a choice (ms between steps).
// Higher = slower / more deliberate scrolling regardless of spin speed.
private const val ROTARY_STEP_MIN_INTERVAL_MS = 200L
// Crown still this long in the snooze list = snooze on the shown choice.
internal const val CROWN_AUTO_SNOOZE_MILLIS = 2_000L
// How long the "can't go later" note stays in place of the title.
internal const val DIAL_LIMIT_NOTE_MILLIS = 2_500L
private val DIAL_LIMIT_TINT = Color(0xFFFFC27A)
// The crown turn that opened the list ends at a pause this long (or this much time).
private const val OPENING_TURN_GAP_MS = 250L
private const val OPENING_TURN_MAX_MS = 700L

/** "Quiet off wrist": shown only on watches with the off-body sensor. */
@Composable
private fun WatchOffWristSetting() {
    val context = androidx.compose.ui.platform.LocalContext.current
    if (!remember { WearWristGate.hasSensor(context) }) return
    val preferences = remember { WearWristPreferences(context) }
    var quiet by remember { mutableStateOf(preferences.quietOffWrist) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Button(
            onClick = {
                quiet = !quiet
                preferences.quietOffWrist = quiet
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Off wrist: ${if (quiet) "Silent" else "Rings"}", fontSize = 11.sp)
        }
        Text(
            if (quiet) {
                "Off your wrist or on the charger, the watch never rings; the phone still does. " +
                    "Put it on and it rings."
            } else {
                "The watch rings even when it is not on your wrist."
            },
            color = Color(0xFFBAC8D5), fontSize = 9.sp, textAlign = TextAlign.Center,
        )
    }
}
