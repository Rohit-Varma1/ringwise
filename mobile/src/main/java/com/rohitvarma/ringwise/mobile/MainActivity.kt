package com.rohitvarma.ringwise.mobile

import com.rohitvarma.ringwise.mobile.widget.RingwiseWidgetUpdater

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.app.VoiceInteractor
import android.content.Context
import android.media.RingtoneManager
import android.provider.AlarmClock
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.rohitvarma.ringwise.mobile.data.AlarmBackup
import com.rohitvarma.ringwise.mobile.data.AlarmBackupCodec
import com.rohitvarma.ringwise.mobile.data.AlarmImportMode
import com.rohitvarma.ringwise.mobile.data.AlarmImportPlanner
import com.rohitvarma.ringwise.mobile.data.AlarmImportSummary
import com.rohitvarma.ringwise.mobile.data.AlarmSoundConfiguration
import com.rohitvarma.ringwise.mobile.data.AlarmSoundPreferences
import com.rohitvarma.ringwise.mobile.data.AlarmSoundType
import com.rohitvarma.ringwise.mobile.data.AlarmVibrationConfiguration
import com.rohitvarma.ringwise.mobile.data.AlarmVibrationPreferences
import com.rohitvarma.ringwise.mobile.data.AmdroidArchiveReader
import com.rohitvarma.ringwise.mobile.data.AmdroidLegacyConverter
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.data.AppUpdateCheckResult
import com.rohitvarma.ringwise.mobile.data.AppUpdateChecker
import com.rohitvarma.ringwise.mobile.data.AppUpdateInfo
import com.rohitvarma.ringwise.mobile.data.AppUpdatePolicy
import com.rohitvarma.ringwise.mobile.data.AppUpdatePreferences
import com.rohitvarma.ringwise.mobile.data.AutomaticAlarmBackup
import com.rohitvarma.ringwise.mobile.data.BackupSettings
import com.rohitvarma.ringwise.mobile.data.CloudSyncFeature
import com.rohitvarma.ringwise.mobile.data.GradualVolumeConfiguration
import com.rohitvarma.ringwise.mobile.data.GradualVolumePreferences
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.RingingTimeoutConfiguration
import com.rohitvarma.ringwise.mobile.data.RingingTimeoutPreferences
import com.rohitvarma.ringwise.mobile.data.SyncConflictEntity
import com.rohitvarma.ringwise.mobile.data.SnoozeConfiguration
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.data.UpcomingAdjustmentPreferences
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentPreferences
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationConfiguration
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationPreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.CoalescedReconcile
import com.rohitvarma.ringwise.mobile.runtime.AndroidExactAlarmScheduler
import com.rohitvarma.ringwise.mobile.runtime.MissedAlarmFollowUpController
import com.rohitvarma.ringwise.mobile.sync.GoogleFirebaseAuthController
import com.rohitvarma.ringwise.mobile.sync.GoogleSyncAccount
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncResult
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncRuntime
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncScheduler
import com.rohitvarma.ringwise.mobile.sync.AlarmSyncMutationGate
import com.rohitvarma.ringwise.mobile.sync.FirestoreAlarmCloudGateway
import com.rohitvarma.ringwise.mobile.sync.FirestoreDeviceCloudGateway
import com.rohitvarma.ringwise.mobile.sync.FirstSyncExecutor
import com.rohitvarma.ringwise.mobile.sync.FirstSyncConflictFactory
import com.rohitvarma.ringwise.mobile.sync.FirstSyncConflictResolution
import com.rohitvarma.ringwise.mobile.sync.FirstSyncExecutionResult
import com.rohitvarma.ringwise.mobile.sync.FirstSyncLocalApplier
import com.rohitvarma.ringwise.mobile.sync.FirstSyncPreparation
import com.rohitvarma.ringwise.mobile.sync.LocalSyncSnapshotBuilder
import com.rohitvarma.ringwise.mobile.sync.PreparedFirstSync
import com.rohitvarma.ringwise.mobile.sync.RingingDeviceWarningNotifier
import com.rohitvarma.ringwise.mobile.sync.RingingDeviceWarningStatus
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksAlarmLinker
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksAuthorization
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksAuthorizationController
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksPreferences
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksRestGateway
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksRefreshScheduler
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {
    private val alarmRepository by lazy { AlarmRuntime.repository(this) }
    private val occurrenceRepository by lazy { AlarmRuntime.occurrenceRepository(this) }
    private val snoozePreferences by lazy { SnoozePreferences(this) }
    private val upcomingAdjustmentPreferences by lazy { UpcomingAdjustmentPreferences(this) }
    private val widgetAdjustmentPreferences by lazy { WidgetAdjustmentPreferences(this) }
    private val gradualVolumePreferences by lazy { GradualVolumePreferences(this) }
    private val alarmSoundPreferences by lazy { AlarmSoundPreferences(this) }
    private val alarmVibrationPreferences by lazy { AlarmVibrationPreferences(this) }
    private val appThemePreferences by lazy { AppThemePreferences(this) }
    private val wakeConfirmationPreferences by lazy { WakeConfirmationPreferences(this) }
    private val ringingTimeoutPreferences by lazy { RingingTimeoutPreferences(this) }
    private val syncDao by lazy { AlarmRuntime.database(this).syncDao() }
    private val googleAuthController by lazy {
        GoogleFirebaseAuthController(FirebaseAuth.getInstance())
    }
    private val googleTasksPreferences by lazy { GoogleTasksPreferences(this) }
    private val googleTasksAuthorizationController by lazy {
        GoogleTasksAuthorizationController()
    }
    private val googleTasksAlarmLinker by lazy {
        GoogleTasksAlarmLinker(GoogleTasksRestGateway())
    }
    private var permissionRefresh by mutableIntStateOf(0)
    private var requestedVoiceAlarmDraft by mutableStateOf<AlarmDraft?>(null)
    private var requestedDeviceRingingSettings by mutableStateOf(false)
    private val appUpdatePreferences by lazy { AppUpdatePreferences(this) }
    private var appUpdateState by mutableStateOf(
        AppUpdateUiState(installedVersionName = BuildConfig.VERSION_NAME),
    )
    private var requestedEditAlarmId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(this).record("Phone app opened")
        if (savedInstanceState == null) handleVoiceAlarmIntent(intent)
        if (savedInstanceState == null) handleDeviceRingingSettingsIntent(intent)
        if (savedInstanceState == null) handleOpenAlarmIntent(intent)
        Palette.applyTheme(appThemePreferences.load())
        loadCachedAppUpdate()
        setContent {
            val alarms by alarmRepository.alarms.collectAsState(initial = emptyList())
            val activeOccurrence by occurrenceRepository.activeOccurrence.collectAsState(initial = null)
            val activeOccurrences by occurrenceRepository.activeOccurrences.collectAsState(
                initial = emptyList(),
            )
            val occurrenceAdjustments by occurrenceRepository.occurrenceAdjustments.collectAsState(
                initial = emptyList(),
            )
            val skippedOccurrences by occurrenceRepository.skippedOccurrences.collectAsState(
                initial = emptyList(),
            )
            val missedOccurrences by occurrenceRepository.missedOccurrences.collectAsState(
                initial = emptyList(),
            )
            val pendingSyncChanges by syncDao.observeOutbox().collectAsState(initial = emptyList())
            val pendingSyncConflicts by syncDao.observePendingConflicts().collectAsState(
                initial = emptyList(),
            )
            val automaticSyncAccountId by syncDao.observeAutomaticSyncAccountId().collectAsState(
                initial = null,
            )
            val automaticSyncStatus by syncDao.observeAutomaticSyncStatus().collectAsState(
                initial = null,
            )
            val ringEnabledOnThisDevice by syncDao.observeRingEnabledOnThisDevice()
                .collectAsState(initial = true)
            val otherRingingDeviceNames by RingingDeviceWarningStatus.otherDeviceNames
                .collectAsState()
            val lastChangeSyncStatus by syncDao.observeAutomaticSyncLastChangeStatus()
                .collectAsState(initial = null)
            val lastSuccessfulCloudSyncAtEpochMilli by
                syncDao.observeAutomaticSyncLastSuccessAtEpochMilli()
                    .collectAsState(initial = null)
            val scope = rememberCoroutineScope()
            var transferBusy by rememberSaveable { mutableStateOf(false) }
            var transferMessage by rememberSaveable { mutableStateOf<String?>(null) }
            var pendingImport by remember { mutableStateOf<PendingAlarmImport?>(null) }
            var syncAuthBusy by rememberSaveable { mutableStateOf(false) }
            var syncAuthMessage by rememberSaveable { mutableStateOf<String?>(null) }
            var firstSyncPreview by remember { mutableStateOf<FirstSyncPreviewUiState?>(null) }
            var preparedFirstSync by remember { mutableStateOf<PreparedFirstSync?>(null) }
            var pendingSoundType by rememberSaveable { mutableStateOf<AlarmSoundType?>(null) }
            var googleTasksBusy by rememberSaveable { mutableStateOf(false) }
            var googleTasksMessage by rememberSaveable { mutableStateOf<String?>(null) }
            var googleTasksAccessToken by remember { mutableStateOf<String?>(null) }
            var syncAccount by remember { mutableStateOf<GoogleSyncAccount?>(null) }
            var accountStateKnown by remember { mutableStateOf(false) }
            DisposableEffect(googleAuthController) {
                val stopObserving = googleAuthController.observeAccount { account ->
                    syncAccount = account
                    accountStateKnown = true
                }
                onDispose { stopObserving() }
            }
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission(),
            ) {
                permissionRefresh += 1
                reconcile()
            }
            val exportLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.CreateDocument(AlarmBackupCodec.MIME_TYPE),
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        transferBusy = true
                        transferMessage = null
                        runCatching { exportBackup(uri) }
                            .onSuccess { count ->
                                transferMessage = "$count alarms exported successfully."
                            }
                            .onFailure { error ->
                                transferMessage = "Export failed: ${error.userMessage()}"
                            }
                        transferBusy = false
                    }
                }
            }
            val importLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        transferBusy = true
                        transferMessage = null
                        runCatching { prepareImport(uri) }
                            .onSuccess { pendingImport = it }
                            .onFailure { error ->
                                transferMessage = "Import failed: ${error.userMessage()}"
                            }
                        transferBusy = false
                    }
                }
            }
            val legacyImportLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument(),
            ) { uri ->
                if (uri != null) {
                    scope.launch {
                        transferBusy = true
                        transferMessage = null
                        runCatching { prepareLegacyImport(uri) }
                            .onSuccess { pendingImport = it }
                            .onFailure { error ->
                                transferMessage =
                                    "Heavy Sleeper import failed: ${error.userMessage()}"
                            }
                        transferBusy = false
                    }
                }
            }
            val soundPickerLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                val selectedType = pendingSoundType
                if (result.resultCode == Activity.RESULT_OK && selectedType != null) {
                    result.data?.pickedRingtoneUri()?.let { uri ->
                        alarmSoundPreferences.save(
                            alarmSoundPreferences.load().copy(
                                type = selectedType,
                                uriString = uri.toString(),
                            ),
                        )
                        permissionRefresh += 1
                    }
                }
                pendingSoundType = null
            }
            val googleTasksConsentLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartIntentSenderForResult(),
            ) { result ->
                // Google also returns error details in canceled activity results.
                // Parse the response before deciding that permission was declined.
                if (result.data != null) {
                    runCatching {
                        googleTasksAuthorizationController.completeConsent(
                            context = this@MainActivity,
                            data = requireNotNull(result.data),
                        )
                    }.onSuccess { granted ->
                        val email = googleAuthController.currentAccount()?.email
                        if (email == null) {
                            googleTasksMessage = "Connect Google alarm sync first, then try again."
                        } else {
                            googleTasksAccessToken = granted.accessToken
                            googleTasksPreferences.markConnected(email)
                            googleTasksMessage = "Google Tasks connected."
                            permissionRefresh += 1
                        }
                    }.onFailure { error ->
                        googleTasksMessage = error.googleTasksConnectionMessage()
                    }
                } else {
                    Log.w(
                        "RingwiseGoogleTasks",
                        "Consent returned no response (resultCode=${result.resultCode})",
                    )
                    googleTasksMessage = if (result.resultCode == Activity.RESULT_CANCELED) {
                        "Google Tasks connection was canceled. Try connecting again."
                    } else {
                        "Google Tasks returned no permission response. Try connecting again."
                    }
                }
                googleTasksBusy = false
            }
            val setupState = remember(permissionRefresh) { readSetupState() }
            val snoozeConfiguration = remember(permissionRefresh) { snoozePreferences.load() }
            val upcomingAdjustmentMinutes = remember(permissionRefresh) {
                upcomingAdjustmentPreferences.load()
            }
            val widgetAdjustmentConfiguration = remember(permissionRefresh) {
                widgetAdjustmentPreferences.load()
            }
            val gradualVolumeConfiguration = remember(permissionRefresh) {
                gradualVolumePreferences.load()
            }
            val alarmVibrationConfiguration = remember(permissionRefresh) {
                alarmVibrationPreferences.load()
            }
            val alarmSoundConfiguration = remember(permissionRefresh) {
                alarmSoundPreferences.load()
            }
            val alarmSoundTitle = remember(permissionRefresh) {
                alarmSoundPreferences.displayTitle(alarmSoundConfiguration)
            }
            val appThemeConfiguration = remember(permissionRefresh) {
                appThemePreferences.load().also(Palette::applyTheme)
            }
            val wakeConfirmationConfiguration = remember(permissionRefresh) {
                wakeConfirmationPreferences.load()
            }
            val ringingTimeoutConfiguration = remember(permissionRefresh) {
                ringingTimeoutPreferences.load()
            }
            val googleTasksAccountEmail = remember(permissionRefresh, syncAccount?.email) {
                googleTasksPreferences.connectedAccountEmail()
                    ?.takeIf { it == syncAccount?.email }
            }

            suspend fun googleTasksToken(): String {
                googleTasksAccessToken?.let { return it }
                val email = requireNotNull(googleTasksAccountEmail) {
                    "Connect Google Tasks before saving this alarm"
                }
                return when (
                    val authorization = googleTasksAuthorizationController.authorize(
                        context = this@MainActivity,
                        accountEmail = email,
                    )
                ) {
                    is GoogleTasksAuthorization.Granted -> authorization.accessToken.also {
                        googleTasksAccessToken = it
                    }
                    is GoogleTasksAuthorization.ConsentRequired ->
                        error("Google Tasks permission needs to be reconnected")
                }
            }

            suspend fun prepareAlarmGoogleTask(
                intended: com.rohitvarma.ringwise.core.AlarmDefinition,
                previous: com.rohitvarma.ringwise.core.AlarmDefinition? = null,
            ): com.rohitvarma.ringwise.core.AlarmDefinition {
                if (intended.googleTaskLink != null) {
                    return googleTasksAlarmLinker.synchronize(
                        alarm = intended,
                        accessToken = googleTasksToken(),
                    )
                }
                if (previous?.googleTaskLink != null) {
                    googleTasksAlarmLinker.unlink(previous, googleTasksToken())
                }
                return intended
            }
            val acceptCloudSetupOutcome: (CloudSetupOutcome) -> Unit = { outcome ->
                val restored = outcome.automaticRestore
                if (restored != null) {
                    preparedFirstSync = null
                    firstSyncPreview = null
                    syncAuthMessage =
                        "${restored.local.downloadedAlarmCount} alarms added from your cloud. " +
                        "This phone is view-only until you turn on Ring on this device."
                    AutomaticSyncScheduler.enqueueNow(this@MainActivity)
                    reconcile()
                } else {
                    preparedFirstSync = outcome.check.prepared
                    firstSyncPreview = outcome.check.prepared.toUiState(outcome.check.conflicts)
                    syncAuthMessage = when {
                        outcome.check.conflicts.isNotEmpty() ->
                            if (syncAccount?.userId == automaticSyncAccountId) {
                                "Choose which copy to keep for each isolated conflict."
                            } else {
                                "A rare conflict needs your choice before setup."
                            }
                        outcome.check.prepared.rejectedCloudRecords.isNotEmpty() ->
                            "Setup paused because a cloud record could not be validated."
                        else -> "Cloud alarms found. Set up this phone when ready."
                    }
                }
                permissionRefresh += 1
            }

            RingwiseApp(
                alarms = alarms,
                activeOccurrence = activeOccurrence,
                activeOccurrences = activeOccurrences,
                occurrenceAdjustments = occurrenceAdjustments,
                skippedOccurrences = skippedOccurrences,
                missedOccurrences = missedOccurrences,
                setupState = setupState,
                snoozeConfiguration = snoozeConfiguration,
                upcomingAdjustmentMinutes = upcomingAdjustmentMinutes,
                widgetAdjustmentConfiguration = widgetAdjustmentConfiguration,
                gradualVolumeConfiguration = gradualVolumeConfiguration,
                alarmVibrationConfiguration = alarmVibrationConfiguration,
                alarmSoundConfiguration = alarmSoundConfiguration,
                alarmSoundTitle = alarmSoundTitle,
                appThemeConfiguration = appThemeConfiguration,
                wakeConfirmationConfiguration = wakeConfirmationConfiguration,
                ringingTimeoutConfiguration = ringingTimeoutConfiguration,
                syncSetupState = SyncSetupUiState(
                    accountStateKnown = accountStateKnown,
                    authenticationEnabled = CloudSyncFeature.AUTHENTICATION_ENABLED,
                    transportEnabled = CloudSyncFeature.TRANSPORT_ENABLED,
                    automaticSyncEnabled = isAutomaticCloudSyncActive(
                        featureEnabled = CloudSyncFeature.AUTOMATIC_SYNC_ENABLED,
                        currentAccountId = syncAccount?.userId,
                        configuredAccountId = automaticSyncAccountId,
                    ),
                    ringOnThisDevice = ringEnabledOnThisDevice,
                    otherRingingDeviceNames = otherRingingDeviceNames,
                    deviceName = deviceDisplayName(),
                    pendingChangeCount = pendingSyncChanges.size,
                    pendingConflictCount = pendingSyncConflicts.size,
                    accountEmail = syncAccount?.email,
                    busy = syncAuthBusy,
                    message = syncAuthMessage,
                    automaticStatus = automaticSyncStatus,
                    lastChangeSyncStatus = lastChangeSyncStatus,
                    lastSuccessfulCloudSyncAtEpochMilli =
                        lastSuccessfulCloudSyncAtEpochMilli,
                    preview = firstSyncPreview,
                ),
                googleTasksAccountEmail = googleTasksAccountEmail,
                googleTasksBusy = googleTasksBusy,
                googleTasksMessage = googleTasksMessage,
                requestedAlarmDraft = requestedVoiceAlarmDraft,
                onRequestedAlarmDraftConsumed = { requestedVoiceAlarmDraft = null },
                requestedDeviceRingingSettings = requestedDeviceRingingSettings,
                onRequestedDeviceRingingSettingsConsumed = {
                    requestedDeviceRingingSettings = false
                },
                requestedEditAlarmId = requestedEditAlarmId,
                onRequestedEditAlarmConsumed = { requestedEditAlarmId = null },
                onRequestSetup = { requirement ->
                    when (requirement) {
                        SetupRequirement.NOTIFICATIONS -> {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                        SetupRequirement.EXACT_ALARMS -> openExactAlarmSettings()
                        SetupRequirement.FULL_SCREEN -> openFullScreenSettings()
                        SetupRequirement.APPEAR_ON_TOP -> openAppearOnTopSettings()
                    }
                },
                onCreateAlarm = { draft ->
                    scope.launch {
                        val intended = draft.toAlarmDefinition()
                        val prepared = runCatching {
                            prepareAlarmGoogleTask(intended)
                        }.getOrElse { error ->
                            if (intended.googleTaskLink != null) {
                                Toast.makeText(
                                    this@MainActivity,
                                    "Alarm saved; Google Task is pending: ${error.userMessage()}",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                            intended
                        }
                        alarmRepository.save(prepared)
                        AlarmRuntime.reconciler(this@MainActivity).reconcile()
                        if (prepared.googleTaskLink != null) {
                            GoogleTasksRefreshScheduler.enqueue(this@MainActivity, prepared.id)
                        }
                    }
                },
                onUpdateAlarm = { alarm, draft ->
                    scope.launch {
                        val pendingRotationStepId = occurrenceRepository
                            .activeOccurrenceForAlarm(alarm.id)
                            ?.rotationStep
                            ?.id
                        val intended = draft.toUpdatedAlarmDefinition(
                            existing = alarm,
                            pendingRotationStepId = pendingRotationStepId,
                        )
                        val prepared = runCatching {
                            prepareAlarmGoogleTask(intended, previous = alarm)
                        }.getOrElse { error ->
                            Toast.makeText(
                                this@MainActivity,
                                "Alarm updated; Google Tasks needs attention: ${error.userMessage()}",
                                Toast.LENGTH_LONG,
                            ).show()
                            if (intended.googleTaskLink == null && alarm.googleTaskLink != null) {
                                intended.copy(googleTaskLink = alarm.googleTaskLink)
                            } else {
                                intended
                            }
                        }
                        alarmRepository.save(prepared)
                        AlarmRuntime.reconciler(this@MainActivity).reconcile()
                        if (prepared.googleTaskLink != null) {
                            GoogleTasksRefreshScheduler.enqueue(this@MainActivity, prepared.id)
                        }
                    }
                },
                onSetEnabled = { alarmId, enabled ->
                    scope.launch {
                        alarmRepository.setEnabled(alarmId, enabled)
                        AlarmRuntime.reconciler(this@MainActivity).reconcile()
                        GoogleTasksRefreshScheduler.enqueue(this@MainActivity, alarmId)
                    }
                },
                onSkipNext = { alarmId ->
                    scope.launch {
                        val skipped = AlarmRuntime.skipController(this@MainActivity)
                            .skipNext(alarmId)
                        if (skipped == null) {
                            Toast.makeText(
                                this@MainActivity,
                                "No upcoming occurrence to skip.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            Toast.makeText(
                                this@MainActivity,
                                "Next occurrence skipped. You can undo it from the alarm card.",
                                Toast.LENGTH_LONG,
                            ).show()
                            GoogleTasksRefreshScheduler.enqueue(
                                this@MainActivity,
                                alarmId,
                                skipped.scheduledAt,
                            )
                        }
                    }
                },
                onUndoSkip = { alarmId ->
                    scope.launch {
                        val restored = AlarmRuntime.skipController(this@MainActivity)
                            .undoNextSkip(alarmId)
                        Toast.makeText(
                            this@MainActivity,
                            if (restored == null) {
                                "That skipped occurrence can no longer be restored."
                            } else {
                                "Skipped occurrence restored."
                            },
                            Toast.LENGTH_SHORT,
                        ).show()
                        GoogleTasksRefreshScheduler.enqueue(this@MainActivity, alarmId)
                    }
                },
                onRestoreAdjustment = { alarmId, scheduledAtEpochMilli ->
                    scope.launch {
                        val result = AlarmRuntime.upcomingAlarmController(this@MainActivity)
                            .restore(alarmId, scheduledAtEpochMilli)
                        Toast.makeText(
                            this@MainActivity,
                            result.message,
                            Toast.LENGTH_SHORT,
                        ).show()
                        AlarmRuntime.reconciler(this@MainActivity).reconcile()
                        RingwiseWidgetUpdater.updateAllWidgets(this@MainActivity)
                    }
                },
                onMissedDone = { occurrence ->
                    scope.launch {
                        val handled = MissedAlarmFollowUpController(this@MainActivity).markDone(
                            occurrenceId = occurrence.id,
                            expectedUpdatedAtEpochMilli = occurrence.updatedAt.toEpochMilli(),
                            source = ReliabilityEventSource.APP,
                        )
                        if (!handled) {
                            Toast.makeText(
                                this@MainActivity,
                                "This follow-up was already handled.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
                onMissedRemind = { occurrence ->
                    scope.launch {
                        val handled = MissedAlarmFollowUpController(this@MainActivity)
                            .remindInTenMinutes(
                                occurrenceId = occurrence.id,
                                expectedUpdatedAtEpochMilli = occurrence.updatedAt.toEpochMilli(),
                                source = ReliabilityEventSource.APP,
                            )
                        if (!handled) {
                            Toast.makeText(
                                this@MainActivity,
                                "This follow-up was already handled.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                },
                onBulkSetEnabled = { alarmIds, enabled ->
                    scope.launch {
                        alarmRepository.setEnabled(alarmIds, enabled)
                        AlarmRuntime.reconciler(this@MainActivity).reconcile()
                        alarmIds.forEach { alarmId ->
                            GoogleTasksRefreshScheduler.enqueue(this@MainActivity, alarmId)
                        }
                    }
                },
                onDelete = { alarmId, onDeleted ->
                    scope.launch {
                        try {
                            val linkedAlarm = alarmRepository.alarm(alarmId)?.takeIf {
                                it.googleTaskLink != null
                            }
                            val unlinkError = linkedAlarm?.let { alarm ->
                                runCatching {
                                    googleTasksAlarmLinker.unlink(alarm, googleTasksToken())
                                }.exceptionOrNull()
                            }
                            alarmRepository.delete(alarmId)
                            // Deleting many alarms at once reconciles once for the whole batch.
                            CoalescedReconcile.request(this@MainActivity)
                            if (unlinkError != null) {
                                Toast.makeText(
                                    this@MainActivity,
                                    "Alarm deleted, but Google Task cleanup failed: ${unlinkError.userMessage()}",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        } catch (error: Exception) {
                            Toast.makeText(
                                this@MainActivity,
                                "Alarm could not be deleted: ${error.userMessage()}",
                                Toast.LENGTH_LONG,
                            ).show()
                        } finally {
                            onDeleted()
                        }
                    }
                },
                onSaveSnoozeConfiguration = { configuration ->
                    snoozePreferences.save(configuration)
                    permissionRefresh += 1
                    scope.launch { AutomaticAlarmBackup.writeSafely(this@MainActivity) }
                },
                onSaveWidgetAdjustments = { configuration ->
                    widgetAdjustmentPreferences.save(configuration)
                    permissionRefresh += 1
                    com.rohitvarma.ringwise.mobile.widget.RingwiseWidgetUpdater.updateAllWidgets(this@MainActivity)
                    scope.launch { AutomaticAlarmBackup.writeSafely(this@MainActivity) }
                },
                onSaveUpcomingAdjustment = { minutes ->
                    upcomingAdjustmentPreferences.save(minutes)
                    permissionRefresh += 1
                    reconcile()
                },
                onSaveGradualVolume = { configuration ->
                    gradualVolumePreferences.save(configuration)
                    permissionRefresh += 1
                },
                onSaveAlarmVibration = { configuration ->
                    alarmVibrationPreferences.save(configuration)
                    permissionRefresh += 1
                },
                onChooseAlarmSound = { type ->
                    pendingSoundType = type
                    val existingUri = alarmSoundConfiguration
                        .takeIf { it.type == type }
                        ?.selectedUri
                        ?: RingtoneManager.getDefaultUri(type.androidType)
                    val pickerIntent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, type.androidType)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existingUri)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Choose ${type.displayName.lowercase()}")
                    }
                    runCatching { soundPickerLauncher.launch(pickerIntent) }
                        .onFailure {
                            pendingSoundType = null
                            Toast.makeText(
                                this@MainActivity,
                                "This phone could not open its sound picker.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                },
                onSaveAlarmSound = { configuration ->
                    alarmSoundPreferences.save(configuration)
                    permissionRefresh += 1
                },
                onSaveAppTheme = { configuration ->
                    val normalized = AppThemeConfiguration.create(
                        preset = configuration.preset,
                        primaryArgb = configuration.primaryArgb,
                        accentArgb = configuration.accentArgb,
                    )
                    appThemePreferences.save(normalized)
                    Palette.applyTheme(normalized)
                    permissionRefresh += 1
                    RingwiseWidgetUpdater.updateAllWidgets(this@MainActivity)
                    lifecycleScope.launch {
                        AutomaticAlarmBackup.writeSafely(this@MainActivity)
                    }
                },
                onSaveWakeConfirmation = { configuration ->
                    val normalized = WakeConfirmationConfiguration.create(
                        enabled = configuration.enabled,
                        delayMinutes = configuration.delayMinutes,
                        maxReringAttempts = configuration.maxReringAttempts,
                    )
                    wakeConfirmationPreferences.save(normalized)
                    permissionRefresh += 1
                    lifecycleScope.launch {
                        AutomaticAlarmBackup.writeSafely(this@MainActivity)
                    }
                },
                onSaveRingingTimeout = { configuration ->
                    ringingTimeoutPreferences.save(
                        RingingTimeoutConfiguration.create(configuration.minutes),
                    )
                    permissionRefresh += 1
                    lifecycleScope.launch {
                        AutomaticAlarmBackup.writeSafely(this@MainActivity)
                    }
                },
                onConnectGoogle = {
                    scope.launch {
                        syncAuthBusy = true
                        syncAuthMessage = null
                        runCatching {
                            val account = googleAuthController.signIn(
                                activity = this@MainActivity,
                                webClientId = getString(R.string.default_web_client_id),
                            )
                            firstSyncPreview = null
                            preparedFirstSync = null
                            val outcome = if (CloudSyncFeature.TRANSPORT_ENABLED) {
                                com.rohitvarma.ringwise.mobile.sync.CloudConnectionDiagnostics.trace(
                                    com.rohitvarma.ringwise.mobile.sync.CloudConnectionStep.CLOUD_SETUP,
                                ) { checkCloudAndAutoRestore(account.userId) }
                            } else {
                                null
                            }
                            account to outcome
                        }.onSuccess { (account, outcome) ->
                            if (outcome != null) {
                                acceptCloudSetupOutcome(outcome)
                            } else {
                                syncAuthMessage =
                                    "Connected as ${account.email}. Cloud alarm traffic is unavailable in this build."
                                permissionRefresh += 1
                            }
                        }.onFailure { error ->
                            syncAuthMessage = if (googleAuthController.currentAccount() != null) {
                                "Google is connected, but cloud setup did not finish: ${error.userMessage()}"
                            } else {
                                "Google sign-in did not finish: ${error.userMessage()}"
                            }
                        }
                        syncAuthBusy = false
                    }
                },
                onConnectGoogleTasks = {
                    val email = syncAccount?.email
                    if (email == null) {
                        googleTasksMessage = "Connect Google alarm sync first, then connect Tasks."
                    } else {
                        scope.launch {
                            googleTasksBusy = true
                            googleTasksMessage = null
                            runCatching {
                                googleTasksAuthorizationController.authorize(
                                    context = this@MainActivity,
                                    accountEmail = email,
                                )
                            }.onSuccess { authorization ->
                                when (authorization) {
                                    is GoogleTasksAuthorization.Granted -> {
                                        googleTasksAccessToken = authorization.accessToken
                                        googleTasksPreferences.markConnected(email)
                                        googleTasksMessage = "Google Tasks connected."
                                        googleTasksBusy = false
                                        permissionRefresh += 1
                                    }
                                    is GoogleTasksAuthorization.ConsentRequired -> {
                                        runCatching {
                                            googleTasksConsentLauncher.launch(
                                                IntentSenderRequest.Builder(
                                                    authorization.pendingIntent.intentSender,
                                                ).build(),
                                            )
                                        }.onFailure { error ->
                                            googleTasksMessage =
                                                "Could not open Google permission: ${error.userMessage()}"
                                            googleTasksBusy = false
                                        }
                                    }
                                }
                            }.onFailure { error ->
                                googleTasksMessage = error.googleTasksConnectionMessage()
                                googleTasksBusy = false
                            }
                        }
                    }
                },
                onDisconnectGoogleTasks = {
                    val email = googleTasksPreferences.connectedAccountEmail()
                    if (email == null) {
                        googleTasksMessage = "Google Tasks is already disconnected."
                    } else {
                        scope.launch {
                            googleTasksBusy = true
                            googleTasksMessage = null
                            runCatching {
                                googleTasksAuthorizationController.revoke(
                                    context = this@MainActivity,
                                    accountEmail = email,
                                )
                            }.onSuccess {
                                googleTasksPreferences.clearConnection()
                                googleTasksAccessToken = null
                                googleTasksMessage = "Google Tasks disconnected. Linked alarms were kept."
                                permissionRefresh += 1
                            }.onFailure { error ->
                                googleTasksMessage =
                                    "Google Tasks disconnect failed: ${error.userMessage()}"
                            }
                            googleTasksBusy = false
                        }
                    }
                },
                onDisconnectGoogle = {
                    scope.launch {
                        syncAuthBusy = true
                        syncAuthMessage = null
                        runCatching {
                            googleAuthController.signOut(this@MainActivity)
                        }.onSuccess {
                            syncAuthMessage = "Google account disconnected. Local alarms were not changed."
                            firstSyncPreview = null
                            preparedFirstSync = null
                            permissionRefresh += 1
                        }.onFailure { error ->
                            syncAuthMessage = "Disconnect failed: ${error.userMessage()}"
                        }
                        syncAuthBusy = false
                    }
                },
                onPreviewFirstSync = {
                    scope.launch {
                        syncAuthBusy = true
                        syncAuthMessage = null
                        firstSyncPreview = null
                        preparedFirstSync = null
                        runCatching {
                            val account = requireNotNull(googleAuthController.currentAccount()) {
                                "Sign in with Google before checking cloud alarms"
                            }
                            com.rohitvarma.ringwise.mobile.sync.CloudConnectionDiagnostics.trace(
                                com.rohitvarma.ringwise.mobile.sync.CloudConnectionStep.CLOUD_SETUP,
                            ) { checkCloudAndAutoRestore(account.userId) }
                        }.onSuccess { outcome ->
                            acceptCloudSetupOutcome(outcome)
                        }.onFailure { error ->
                            syncAuthMessage =
                                "Cloud check stopped safely: ${error.userMessage()}"
                        }
                        syncAuthBusy = false
                    }
                },
                onRunAutomaticSync = {
                    scope.launch {
                        syncAuthBusy = true
                        syncAuthMessage = null
                        firstSyncPreview = null
                        preparedFirstSync = null
                        runCatching {
                            AutomaticSyncRuntime.syncNow(this@MainActivity)
                        }.onSuccess { result ->
                            syncAuthMessage = when (result) {
                                AutomaticSyncResult.NotActivated ->
                                    "Review phone and cloud, then activate automatic sync first."
                                is AutomaticSyncResult.Blocked -> if (
                                    result.uploadedCount > 0 ||
                                    result.downloadedAlarmCount > 0 ||
                                    result.downloadedDeletionCount > 0
                                ) {
                                    "Safe changes synced: ${result.uploadedCount} uploaded, " +
                                        "${result.downloadedAlarmCount} downloaded. " +
                                        "Review ${result.conflictCount} remaining conflict(s)."
                                } else {
                                    "Sync paused safely. Review the reported conflict or invalid record."
                                }
                                is AutomaticSyncResult.Applied ->
                                    "Sync completed safely: ${result.uploadedCount} uploaded, " +
                                        "${result.downloadedAlarmCount} downloaded."
                            }
                            permissionRefresh += 1
                        }.onFailure { error ->
                            syncAuthMessage =
                                "Sync stopped safely. Local changes remain queued: ${error.userMessage()}"
                        }
                        syncAuthBusy = false
                    }
                },
                onSetRingOnThisDevice = { enabled ->
                    scope.launch {
                        syncAuthBusy = true
                        syncAuthMessage = null
                        if (!enabled) {
                            syncDao.setRingEnabledOnThisDevice(false)
                            RingingDeviceWarningStatus.update(this@MainActivity, emptyList())
                            RingingDeviceWarningNotifier.cancel(this@MainActivity)
                            reconcile()
                        }
                        runCatching {
                            val account = requireNotNull(googleAuthController.currentAccount()) {
                                "Connect Google before changing device ringing"
                            }
                            check(syncDao.automaticSyncAccountId() == account.userId) {
                                "Finish cloud setup before changing device ringing"
                            }
                            val device = FirestoreDeviceCloudGateway(
                                firestore = FirebaseFirestore.getInstance(),
                                userId = account.userId,
                                deviceId = InstallIdentity(this@MainActivity).id(),
                            ).setRingEnabledAfterConfirmation(enabled)
                            check(device.ringEnabled == enabled) {
                                "Firebase did not confirm the ringing choice"
                            }
                            if (enabled) syncDao.setRingEnabledOnThisDevice(true)
                        }.onSuccess {
                            syncAuthMessage = if (enabled) {
                                "This phone will now ring for synced alarms."
                            } else {
                                "This phone is now view-only and will stay silent."
                            }
                            permissionRefresh += 1
                            reconcile()
                            AutomaticSyncScheduler.enqueueNow(this@MainActivity)
                        }.onFailure { error ->
                            syncAuthMessage = if (enabled) {
                                "Ringing stayed off: ${error.userMessage()}"
                            } else {
                                "Ringing is off locally; cloud confirmation failed: ${error.userMessage()}"
                            }
                        }
                        syncAuthBusy = false
                    }
                },
                onApplyFirstSync = { ringOnThisDevice, conflictResolutions ->
                    scope.launch {
                        syncAuthBusy = true
                        syncAuthMessage = null
                        var resolvingExistingSync = false
                        runCatching {
                            val reviewed = requireNotNull(preparedFirstSync) {
                                "Preview first sync again before applying"
                            }
                            val account = requireNotNull(googleAuthController.currentAccount()) {
                                "Connect Google before applying first sync"
                            }
                            resolvingExistingSync =
                                syncDao.automaticSyncAccountId() == account.userId
                            applyPreparedFirstSync(
                                userId = account.userId,
                                reviewed = reviewed,
                                ringOnThisDevice = ringOnThisDevice,
                                conflictResolutions = conflictResolutions,
                            )
                        }.onSuccess { result ->
                            preparedFirstSync = null
                            firstSyncPreview = null
                            syncAuthMessage = if (resolvingExistingSync) {
                                "Sync choices applied. ${result.local.downloadedAlarmCount} downloaded, " +
                                    "${result.local.acknowledgedUploadCount} uploaded."
                            } else {
                                "Phone setup complete. ${result.local.downloadedAlarmCount} added, " +
                                    "${result.local.acknowledgedUploadCount} saved to cloud. " +
                                    if (result.local.ringEnabledOnThisDevice) {
                                        "This phone will ring."
                                    } else {
                                        "This phone is view-only."
                                    }
                            }
                            AutomaticSyncScheduler.enqueueNow(this@MainActivity)
                            permissionRefresh += 1
                            reconcile()
                        }.onFailure { error ->
                            syncAuthMessage = "Phone setup stopped safely: ${error.userMessage()}"
                        }
                        syncAuthBusy = false
                    }
                },
                transferBusy = transferBusy,
                transferMessage = transferMessage,
                importPreview = pendingImport?.toUiState(),
                onExport = {
                    exportLauncher.launch(defaultBackupFileName())
                },
                onChooseImport = {
                    importLauncher.launch(
                        arrayOf(AlarmBackupCodec.MIME_TYPE, "text/plain", "application/octet-stream"),
                    )
                },
                onChooseLegacyImport = {
                    legacyImportLauncher.launch(
                        arrayOf("application/zip", "application/octet-stream"),
                    )
                },
                onDismissImport = { pendingImport = null },
                onConfirmImport = { mode, restoreSnoozeSettings ->
                    val selectedImport = pendingImport
                    if (selectedImport != null) {
                        scope.launch {
                            transferBusy = true
                            pendingImport = null
                            runCatching {
                                applyImport(selectedImport, mode, restoreSnoozeSettings)
                            }.onSuccess { result ->
                                transferMessage = when (mode) {
                                    AlarmImportMode.UPDATE_MATCHING ->
                                        "Imported ${result.newAlarmCount} new and updated ${result.updatedAlarmCount} alarms."
                                    AlarmImportMode.KEEP_BOTH ->
                                        "Imported ${result.copiedAlarmCount} alarms as independent copies."
                                }
                                permissionRefresh += 1
                                reconcile()
                            }.onFailure { error ->
                                transferMessage = "Import failed: ${error.userMessage()}"
                            }
                            transferBusy = false
                        }
                    }
                },
                onOpenVoiceAlarm = {
                    startActivity(PhoneVoiceCaptureActivity.intent(this@MainActivity))
                },
                onOpenReliabilityHistory = {
                    startActivity(
                        Intent(this@MainActivity, ReliabilityHistoryActivity::class.java),
                    )
                },
                appUpdateState = appUpdateState,
                onCheckForUpdates = { checkForUpdates(silent = false) },
                onGetUpdate = ::openUpdateDownload,
                onDismissUpdateBanner = { update ->
                    appUpdatePreferences.dismissBanner(update.versionCode)
                    appUpdateState = appUpdateState.copy(bannerDismissed = true)
                },
                onSetUpdateNotifications = { enabled ->
                    appUpdatePreferences.setNotificationsEnabled(enabled)
                    AppUpdateScheduler.sync(this@MainActivity, enabled)
                    if (!enabled) AppUpdateNotifier.cancel(this@MainActivity)
                    appUpdateState = appUpdateState.copy(notificationsEnabled = enabled)
                },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        // Web remote control: answer anything waiting and keep the push address current.
        com.rohitvarma.ringwise.mobile.remote.RemoteControl.onAppOpened(this)
        alarmRepository.refreshOrdering()
        AutomaticSyncScheduler.enqueueNow(this)
        lifecycleScope.launch {
            alarmRepository.snapshot()
                .filter { it.googleTaskLink != null }
                .forEach { alarm ->
                    GoogleTasksRefreshScheduler.enqueue(this@MainActivity, alarm.id)
                }
        }
        permissionRefresh += 1
        reconcile()
        checkForUpdatesIfDue()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleVoiceAlarmIntent(intent)
        handleDeviceRingingSettingsIntent(intent)
        handleOpenAlarmIntent(intent)
    }

    private fun handleDeviceRingingSettingsIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_DEVICE_RINGING_SETTINGS, false) == true) {
            requestedDeviceRingingSettings = true
            intent.removeExtra(EXTRA_OPEN_DEVICE_RINGING_SETTINGS)
        }
    }

    private fun handleOpenAlarmIntent(intent: Intent?) {
        val alarmId = intent?.getStringExtra(EXTRA_OPEN_ALARM_ID) ?: return
        intent.removeExtra(EXTRA_OPEN_ALARM_ID)
        lifecycleScope.launch {
            // The widget can lag behind a delete; a missing alarm simply leaves the list showing.
            if (alarmRepository.snapshot().any { it.id == alarmId }) {
                requestedEditAlarmId = alarmId
            } else {
                android.util.Log.d("RingwiseWidget", "open alarm ignored, missing alarm=$alarmId")
            }
        }
    }

    private fun handleVoiceAlarmIntent(intent: Intent?) {
        if (intent?.action != AlarmClock.ACTION_SET_ALARM) return
        val draft = VoiceAlarmDraftFactory.create(
            hour = intent.getIntExtra(AlarmClock.EXTRA_HOUR, -1),
            minute = intent.getIntExtra(AlarmClock.EXTRA_MINUTES, 0),
            message = intent.getStringExtra(AlarmClock.EXTRA_MESSAGE),
            calendarDays = intent.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS).orEmpty(),
            zoneId = ZoneId.systemDefault(),
        ) ?: return
        if (intent.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false)) {
            lifecycleScope.launch {
                alarmRepository.save(draft.toAlarmDefinition())
                AlarmRuntime.reconciler(this@MainActivity).reconcile()
                reportVoiceCompletion(
                    "${draft.label} set for ${draft.hour.clockText()}:${draft.minute.clockText()}",
                )
                Toast.makeText(
                    this@MainActivity,
                    "${draft.label} set for ${draft.hour.clockText()}:${draft.minute.clockText()}",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        } else {
            requestedVoiceAlarmDraft = draft
        }
    }

    companion object {
        private const val EXTRA_OPEN_DEVICE_RINGING_SETTINGS =
            "com.rohitvarma.ringwise.extra.OPEN_DEVICE_RINGING_SETTINGS"
        private const val EXTRA_OPEN_ALARM_ID = "com.rohitvarma.ringwise.extra.OPEN_ALARM_ID"

        fun deviceRingingSettingsIntent(context: Context): Intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_DEVICE_RINGING_SETTINGS, true)
            }

        /** Opens the editor for [alarmId], falling back to the alarm list if it no longer exists. */
        fun openAlarmIntent(context: Context, alarmId: String): Intent =
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_OPEN_ALARM_ID, alarmId)
            }
    }

    private fun loadCachedAppUpdate() {
        val cached = appUpdatePreferences.cachedUpdate(BuildConfig.VERSION_CODE.toLong())
        if (cached == null) {
            // Installed build has caught up: forget the offer and its notification.
            appUpdatePreferences.saveUpdate(null)
            AppUpdateNotifier.cancel(this)
        }
        appUpdateState = appUpdateState.copy(
            available = cached,
            bannerDismissed = cached != null &&
                appUpdatePreferences.bannerDismissedVersionCode() >= cached.versionCode,
            notificationsEnabled = appUpdatePreferences.notificationsEnabled(),
        )
        // KEEP policy: re-enqueueing an existing daily job leaves its schedule alone.
        AppUpdateScheduler.sync(this)
    }

    // Website update checks run only from this normal app screen, on the IO dispatcher, after the
    // resume work above. Alarm receivers, services and ringing screens never call them.
    private fun checkForUpdatesIfDue() {
        if (isVoiceInteraction) return
        if (
            AppUpdatePolicy.silentCheckDue(
                lastCheckedAtMillis = appUpdatePreferences.lastCheckedAt(),
                lastAttemptAtMillis = appUpdatePreferences.lastAttemptAt(),
                nowMillis = System.currentTimeMillis(),
            )
        ) {
            checkForUpdates(silent = true)
        }
    }

    private fun checkForUpdates(silent: Boolean) {
        if (appUpdateState.checking) return
        appUpdateState = appUpdateState.copy(
            checking = true,
            status = if (silent) appUpdateState.status else null,
        )
        appUpdatePreferences.markAttempted()
        lifecycleScope.launch {
            val installedCode = BuildConfig.VERSION_CODE.toLong()
            val result = withContext(Dispatchers.IO) {
                AppUpdateChecker(BuildConfig.UPDATE_MANIFEST_URL).check(installedCode)
            }
            if (result !is AppUpdateCheckResult.Failed) appUpdatePreferences.markChecked()
            val available = when (result) {
                is AppUpdateCheckResult.Available -> result.update
                is AppUpdateCheckResult.UpToDate -> null
                // Nothing published, or unreachable: keep whatever was already known.
                AppUpdateCheckResult.NotPublished, is AppUpdateCheckResult.Failed ->
                    appUpdateState.available
            }
            if (result is AppUpdateCheckResult.Available || result is AppUpdateCheckResult.UpToDate) {
                appUpdatePreferences.saveUpdate(available)
            }
            if (result is AppUpdateCheckResult.UpToDate) AppUpdateNotifier.cancel(this@MainActivity)
            appUpdateState = appUpdateState.copy(
                available = available,
                bannerDismissed = available != null &&
                    appUpdatePreferences.bannerDismissedVersionCode() >= available.versionCode,
                checking = false,
                status = when {
                    silent -> appUpdateState.status
                    else -> when (result) {
                        is AppUpdateCheckResult.Available ->
                            "Ringwise ${result.update.versionName} is ready"
                        is AppUpdateCheckResult.UpToDate ->
                            "Up to date · latest release is ${result.latestVersionName}"
                        AppUpdateCheckResult.NotPublished ->
                            "No Ringwise release is on Rohit Downloads yet"
                        is AppUpdateCheckResult.Failed -> "Couldn’t check: ${result.reason}"
                    }
                },
            )
        }
    }

    private fun openUpdateDownload(update: AppUpdateInfo) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl)))
        }.onFailure {
            Toast.makeText(this, "No browser could open the download.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun reportVoiceCompletion(message: String) {
        if (!isVoiceInteraction) return
        voiceInteractor.submitRequest(
            VoiceInteractor.CompleteVoiceRequest(VoiceInteractor.Prompt(message), null),
        )
    }

    private fun reconcile() {
        lifecycleScope.launch {
            AlarmRuntime.reconciler(this@MainActivity).reconcile()
        }
    }

    private suspend fun checkCloudAndAutoRestore(userId: String): CloudSetupOutcome {
        val localAlarms = alarmRepository.snapshot()
        val localTombstones = syncDao.tombstones()
        val localOutbox = syncDao.getOutbox()
        val localSnapshot = LocalSyncSnapshotBuilder.build(
            alarms = localAlarms,
            tombstones = localTombstones,
            outbox = localOutbox,
        )
        val cloudSnapshot = FirestoreAlarmCloudGateway(
            firestore = FirebaseFirestore.getInstance(),
            userId = userId,
        ).fetchServerSnapshot()
        val prepared = FirstSyncPreparation.prepare(localSnapshot, cloudSnapshot)
        val check = PreparedFirstSyncCheck(
            prepared = prepared,
            conflicts = FirstSyncConflictFactory.create(
                reviewed = prepared,
                localAlarms = localAlarms,
                localTombstones = localTombstones,
                localOutbox = localOutbox,
                cloudSnapshot = cloudSnapshot,
                detectedAt = Clock.systemUTC().instant(),
            ),
            localRecordCount = localSnapshot.size,
        )
        syncDao.replacePendingConflicts(check.conflicts)
        val automaticRestore = if (check.canAutoRestoreViewOnly) {
            applyPreparedFirstSync(
                userId = userId,
                reviewed = check.prepared,
                ringOnThisDevice = false,
                conflictResolutions = emptyMap(),
            )
        } else {
            null
        }
        return CloudSetupOutcome(check = check, automaticRestore = automaticRestore)
    }

    private suspend fun applyPreparedFirstSync(
        userId: String,
        reviewed: PreparedFirstSync,
        ringOnThisDevice: Boolean,
        conflictResolutions: Map<String, FirstSyncConflictResolution>,
    ): FirstSyncExecutionResult {
        val firestore = FirebaseFirestore.getInstance()
        val deviceId = InstallIdentity(this).id()
        val result = AlarmSyncMutationGate.withLock {
            FirstSyncExecutor(
                alarmCloud = FirestoreAlarmCloudGateway(
                    firestore = firestore,
                    userId = userId,
                ),
                deviceCloud = FirestoreDeviceCloudGateway(
                    firestore = firestore,
                    userId = userId,
                    deviceId = deviceId,
                ),
                localStore = FirstSyncLocalApplier(AlarmRuntime.database(this)),
                deviceId = deviceId,
                deviceName = deviceDisplayName(),
            ).execute(
                reviewed = reviewed,
                ringOnThisDevice = ringOnThisDevice,
                conflictResolutions = conflictResolutions,
            )
        }
        syncDao.activateAutomaticSync(userId)
        syncDao.markAutomaticSyncSuccessful(Clock.systemUTC().millis())
        syncDao.setAutomaticSyncStatus("Cloud sync is active.")
        return result
    }

    private fun readSetupState(): AlarmSetupState = AlarmSetupState(
        notificationsReady = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED,
        exactAlarmsReady = AndroidExactAlarmScheduler(this).canScheduleExactAlarms(),
        fullScreenReady = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            getSystemService(NotificationManager::class.java).canUseFullScreenIntent(),
        appearOnTopReady = Settings.canDrawOverlays(this),
    )

    private fun openExactAlarmSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).setData(
                Uri.parse("package:$packageName"),
            )
        } else {
            appDetailsIntent()
        }
        openSettingsSafely(intent)
    }

    private fun openFullScreenSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).setData(
                Uri.parse("package:$packageName"),
            )
        } else {
            appDetailsIntent()
        }
        openSettingsSafely(intent)
    }

    private fun openAppearOnTopSettings() {
        openSettingsSafely(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).setData(
                Uri.parse("package:$packageName"),
            ),
        )
    }

    private fun openSettingsSafely(intent: Intent) {
        runCatching { startActivity(intent) }
            .onFailure { startActivity(appDetailsIntent()) }
    }

    private fun appDetailsIntent(): Intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:$packageName"),
    )

    private suspend fun exportBackup(uri: Uri): Int = withContext(Dispatchers.IO) {
        val alarms = alarmRepository.snapshot()
        val snooze = snoozePreferences.load()
        val gradualVolume = gradualVolumePreferences.load()
        val alarmVibration = alarmVibrationPreferences.load()
        val alarmSound = alarmSoundPreferences.load()
        val appTheme = appThemePreferences.load()
        val wakeConfirmation = wakeConfirmationPreferences.load()
        val ringingTimeout = ringingTimeoutPreferences.load()
        val backup = AlarmBackup(
            exportedAt = Clock.systemUTC().instant(),
            appVersion = appVersionName(),
            alarms = alarms,
            settings = BackupSettings(
                snoozeChoices = snooze.choices,
                lastUsedSnoozeMinutes = snooze.lastUsedMinutes,
                maxSnoozesPerOccurrence = snooze.maxSnoozes,
                upcomingAdjustmentMinutes = upcomingAdjustmentPreferences.load(),
                widgetAdjustments = widgetAdjustmentPreferences.load(),
                gradualVolumeEnabled = gradualVolume.enabled,
                gradualVolumeSeconds = gradualVolume.durationSeconds,
                alarmVibrationEnabled = alarmVibration.enabled,
                alarmVibrationPulseMillis = alarmVibration.pulseMillis,
                alarmVibrationPauseMillis = alarmVibration.pauseMillis,
                alarmVibrationDelayed = alarmVibration.delayUntilFullVolume,
                alarmSoundEnabled = alarmSound.enabled,
                alarmSoundType = alarmSound.type,
                alarmSoundUri = alarmSound.uriString,
                useSystemAlarmVolume = alarmSound.useSystemVolume,
                alarmVolumePercent = alarmSound.volumePercent,
                appThemePreset = appTheme.preset,
                appThemePrimaryArgb = appTheme.primaryArgb,
                appThemeAccentArgb = appTheme.accentArgb,
                wakeConfirmationEnabled = wakeConfirmation.enabled,
                wakeConfirmationDelayMinutes = wakeConfirmation.delayMinutes,
                wakeConfirmationMaxReringAttempts = wakeConfirmation.maxReringAttempts,
                ringingTimeoutMinutes = ringingTimeout.minutes,
            ),
        )
        val encoded = AlarmBackupCodec.encode(backup)
        require(encoded.toByteArray(Charsets.UTF_8).size <= AlarmBackupCodec.MAX_BACKUP_BYTES) {
            "Backup exceeds the supported size"
        }
        val stream = requireNotNull(contentResolver.openOutputStream(uri, "wt")) {
            "The selected file could not be opened"
        }
        stream.bufferedWriter(Charsets.UTF_8).use { it.write(encoded) }
        alarms.size
    }

    private suspend fun prepareImport(uri: Uri): PendingAlarmImport = withContext(Dispatchers.IO) {
        val stream = requireNotNull(contentResolver.openInputStream(uri)) {
            "The selected file could not be opened"
        }
        val encoded = stream.use {
            it.readUtf8WithLimit(AlarmBackupCodec.MAX_BACKUP_BYTES)
        }
        val backup = AlarmBackupCodec.decode(encoded)
        val summary = AlarmImportPlanner.summarize(backup.alarms, alarmRepository.snapshot())
        PendingAlarmImport(backup, summary)
    }

    private suspend fun prepareLegacyImport(uri: Uri): PendingAlarmImport =
        withContext(Dispatchers.IO) {
            val stream = requireNotNull(contentResolver.openInputStream(uri)) {
                "The selected file could not be opened"
            }
            val snapshot = stream.use { AmdroidArchiveReader(this@MainActivity).read(it) }
            val preparedAt = Clock.systemUTC().instant()
            val converted = AmdroidLegacyConverter.convert(
                snapshot = snapshot,
                now = preparedAt,
                zoneId = ZoneId.systemDefault(),
            )
            require(converted.alarms.isNotEmpty()) {
                "No supported future or recurring alarms were found"
            }
            val backup = AlarmBackup(
                exportedAt = preparedAt,
                appVersion = "Alarm Clock for Heavy Sleepers migration",
                alarms = converted.alarms,
                settings = converted.settings,
            )
            val report = converted.report
            PendingAlarmImport(
                backup = backup,
                summary = AlarmImportPlanner.summarize(
                    imported = backup.alarms,
                    existing = alarmRepository.snapshot(),
                ),
                sourceName = "Heavy Sleeper migration",
                dateLabel = "Migration prepared",
                details = buildList {
                    add(
                        "Read ${report.sourceRowCount} current alarms; " +
                            "prepared ${report.importedAlarmCount} supported alarms.",
                    )
                    if (report.mergedRotatingPairCount > 0) {
                        add(
                            "Combined ${report.mergedRotatingPairCount} complementary " +
                                "alternate-day pair into one rotating alarm.",
                        )
                    }
                    if (report.disabledAlarmCount > 0) {
                        add("${report.disabledAlarmCount} imported alarms will remain disabled.")
                    }
                    val skipped = report.skippedExpiredCount + report.skippedUnsupportedCount
                    if (skipped > 0) {
                        add(
                            "Skipped $skipped expired or unsupported entries " +
                                "(${report.skippedExpiredCount} expired, " +
                                "${report.skippedUnsupportedCount} unsupported).",
                        )
                    }
                },
            )
        }

    private suspend fun applyImport(
        pending: PendingAlarmImport,
        mode: AlarmImportMode,
        restoreSnoozeSettings: Boolean,
    ) = withContext(Dispatchers.IO) {
        val plan = AlarmImportPlanner.plan(
            imported = pending.backup.alarms,
            existing = alarmRepository.snapshot(),
            mode = mode,
            now = Clock.systemUTC().instant(),
        )
        alarmRepository.saveAll(plan.alarmsToSave)
        if (restoreSnoozeSettings) {
            snoozePreferences.save(
                SnoozeConfiguration.create(
                    pending.backup.settings.snoozeChoices,
                    pending.backup.settings.lastUsedSnoozeMinutes,
                    pending.backup.settings.maxSnoozesPerOccurrence,
                ),
            )
            upcomingAdjustmentPreferences.save(
                pending.backup.settings.upcomingAdjustmentMinutes,
            )
            widgetAdjustmentPreferences.save(pending.backup.settings.widgetAdjustments)
            gradualVolumePreferences.save(
                GradualVolumeConfiguration.create(
                    enabled = pending.backup.settings.gradualVolumeEnabled,
                    durationSeconds = pending.backup.settings.gradualVolumeSeconds,
                ),
            )
            alarmVibrationPreferences.save(
                AlarmVibrationConfiguration.create(
                    enabled = pending.backup.settings.alarmVibrationEnabled,
                    pulseMillis = pending.backup.settings.alarmVibrationPulseMillis,
                    pauseMillis = pending.backup.settings.alarmVibrationPauseMillis,
                    delayUntilFullVolume = pending.backup.settings.alarmVibrationDelayed,
                ),
            )
            alarmSoundPreferences.save(
                AlarmSoundConfiguration.create(
                    enabled = pending.backup.settings.alarmSoundEnabled,
                    type = pending.backup.settings.alarmSoundType,
                    uriString = pending.backup.settings.alarmSoundUri,
                    useSystemVolume = pending.backup.settings.useSystemAlarmVolume,
                    volumePercent = pending.backup.settings.alarmVolumePercent,
                ),
            )
            appThemePreferences.save(
                AppThemeConfiguration.create(
                    preset = pending.backup.settings.appThemePreset,
                    primaryArgb = pending.backup.settings.appThemePrimaryArgb,
                    accentArgb = pending.backup.settings.appThemeAccentArgb,
                ),
            )
            wakeConfirmationPreferences.save(
                WakeConfirmationConfiguration.create(
                    enabled = pending.backup.settings.wakeConfirmationEnabled,
                    delayMinutes = pending.backup.settings.wakeConfirmationDelayMinutes,
                    maxReringAttempts =
                        pending.backup.settings.wakeConfirmationMaxReringAttempts,
                ),
            )
            ringingTimeoutPreferences.save(
                RingingTimeoutConfiguration.create(
                    pending.backup.settings.ringingTimeoutMinutes,
                ),
            )
        }
        plan
    }

    @Suppress("DEPRECATION")
    private fun appVersionName(): String =
        packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown"

    private fun defaultBackupFileName(): String =
        "ringwise-backup-${LocalDateTime.now().format(BACKUP_FILE_TIME_FORMAT)}${AlarmBackupCodec.FILE_EXTENSION}"

    private fun deviceDisplayName(): String = listOf(Build.MANUFACTURER, Build.MODEL)
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinctBy(String::lowercase)
        .joinToString(" ")
        .ifBlank { "This Android phone" }

    private fun Throwable.googleTasksConnectionMessage(): String = when {
        this is ApiException && statusCode == CommonStatusCodes.CANCELED ->
            "Google Tasks connection was canceled. Try connecting again."
        this is ApiException && statusCode == CommonStatusCodes.INTERNAL_ERROR &&
            status.statusMessage?.contains("[28405]") == true ->
            "Google could not authorize Tasks. Google Account restrictions, such as " +
                "Advanced Protection, may be blocking access. (Google error 8: [28405])"
        else -> "Google Tasks connection failed: ${userMessage()}"
    }

    private fun Throwable.userMessage(): String =
        message?.takeIf(String::isNotBlank) ?: "Unknown error"
}

private fun Int.clockText(): String = toString().padStart(2, '0')

private fun PreparedFirstSync.toUiState(
    conflicts: List<SyncConflictEntity>,
): FirstSyncPreviewUiState = FirstSyncPreviewUiState(
    alarmUploadCount = preview.alarmUploadCount,
    tombstoneUploadCount = preview.tombstoneUploadCount,
    downloadCount = preview.downloadCount,
    phoneDeletionCount = preview.deleteFromPhoneCount,
    identicalCount = preview.identicalCount,
    conflictCount = preview.conflictCount,
    rejectedCount = rejectedCloudRecords.size,
    safeAfterReview = canApplyAfterReview,
    conflicts = conflicts.map(SyncConflictEntity::toUiState),
)

private fun SyncConflictEntity.toUiState(): FirstSyncConflictUiState =
    FirstSyncConflictUiState(
        recordId = recordId,
        phoneLabel = conflictLabel(localPayload, localDeleted, recordId),
        cloudLabel = conflictLabel(remotePayload, remoteDeleted, recordId),
        phoneDeleted = localDeleted,
        cloudDeleted = remoteDeleted,
        phoneRevision = localRevision,
        cloudRevision = remoteRevision,
    )

private fun conflictLabel(payload: String?, deleted: Boolean, recordId: String): String =
    if (deleted) {
        "Deleted alarm"
    } else {
        payload?.let { encoded ->
            runCatching { AlarmBackupCodec.decodeAlarmPayload(encoded).label }.getOrNull()
        }?.takeIf(String::isNotBlank) ?: "Alarm ${recordId.take(8)}"
    }

private data class PreparedFirstSyncCheck(
    val prepared: PreparedFirstSync,
    val conflicts: List<SyncConflictEntity>,
    val localRecordCount: Int,
) {
    val canAutoRestoreViewOnly: Boolean
        get() = conflicts.isEmpty() && prepared.canAutoRestoreViewOnly(localRecordCount)
}

private data class CloudSetupOutcome(
    val check: PreparedFirstSyncCheck,
    val automaticRestore: FirstSyncExecutionResult?,
)

private data class PendingAlarmImport(
    val backup: AlarmBackup,
    val summary: AlarmImportSummary,
    val sourceName: String = "Ringwise backup",
    val dateLabel: String = "Backup created",
    val details: List<String> = emptyList(),
) {
    fun toUiState(): AlarmImportUiState = AlarmImportUiState(
        alarmCount = backup.alarms.size,
        newAlarmCount = summary.newAlarmCount,
        matchingAlarmCount = summary.matchingAlarmCount,
        exportedAt = backup.exportedAt,
        snoozeChoiceCount = backup.settings.snoozeChoices.size,
        sourceName = sourceName,
        dateLabel = dateLabel,
        details = details,
    )
}

private fun InputStream.readUtf8WithLimit(maxBytes: Int): String {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0
    while (true) {
        val count = read(buffer)
        if (count < 0) break
        total += count
        if (total > maxBytes) error("Backup is larger than 8 MB")
        output.write(buffer, 0, count)
    }
    return output.toString(Charsets.UTF_8.name())
}

@Suppress("DEPRECATION")
private fun Intent.pickedRingtoneUri(): Uri? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
    } else {
        getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
    }

private val BACKUP_FILE_TIME_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")
