package com.rohitvarma.ringwise.mobile.runtime

import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.ServiceCompat
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RingingVoiceDiagnostics
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.AlarmSoundConfiguration
import com.rohitvarma.ringwise.mobile.data.AlarmSoundPreferences
import com.rohitvarma.ringwise.mobile.data.AlarmVibrationConfiguration
import com.rohitvarma.ringwise.mobile.data.AlarmVibrationPreferences
import com.rohitvarma.ringwise.mobile.data.GradualVolumePreferences
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.RingingTimeoutPreferences
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import java.time.Duration
import java.time.Instant
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AlarmRingingService : Service() {
    private var announcementBusy = false
    private val announcement by lazy {
        com.rohitvarma.ringwise.mobile.announcement.AlarmAnnouncement(this, onBusy = {
            if (it != announcementBusy) {
                // A nearby Watch microphone hears this speech too; keep its timing in the journal.
                RingingVoiceDiagnostics(this).record("Alarm name announcement ${if (it) "started" else "ended"}")
            }
            announcementBusy = it
            if (!it) holdQuietForVoiceHandoff()
            applyPlayerVolume()
        }, onError = { RingingVoiceDiagnostics(this).record(it) }, onSpeechDone = {
            // The microphone audio handed to voice starts a moment after this.
            RingingVoiceDiagnostics(this).record("Alarm name finished speaking; echo margin " +
                "${com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.echoMarginMillis}ms")
        })
    }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var mediaPlayer: MediaPlayer? = null
    private var volumeRampJob: Job? = null
    private var vibrationStartJob: Job? = null
    private var ringingTimeoutJob: Job? = null
    private var vibrationStarted = false
    private var playbackStarting = false
    private var originalAlarmStreamVolume: Int? = null
    private var appliedAlarmStreamVolume: Int? = null
    private var customPlayerGain = 1f
    private val speechVolume = RingingSpeechVolume()
    private val speechHandler = Handler(Looper.getMainLooper())
    private val restoreSpeechVolume = Runnable {
        applyPlayerVolume()
        RingingVoiceDiagnostics(this).record("Phone listening window ended; restored current ramp volume")
    }
    private var stateWatchdog: kotlinx.coroutines.Job? = null
    private var surfaceGuard: Job? = null
    @Volatile
    private var wearOccurrenceId: String? = null
    @Volatile
    private var wearExpectedUpdatedAtEpochMilli: Long? = null

    override fun onCreate() {
        super.onCreate()
        activeService = WeakReference(this)
        AlarmNotifications.createChannels(this)
        ServiceCompat.startForeground(
            this,
            AlarmNotifications.RINGING_NOTIFICATION_ID,
            AlarmNotifications.startingNotification(this),
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val occurrenceId = intent?.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID)
            ?: return START_NOT_STICKY.also { stopSelf() }
        serviceScope.launch {
            val database = AlarmRuntime.database(this@AlarmRingingService)
            val occurrenceEntity = database.occurrenceDao().getById(occurrenceId)
                ?: return@launch stopSelf()
            val occurrence = OccurrenceEntityMapper.toDomain(occurrenceEntity)
            wearOccurrenceId = occurrence.id
            wearExpectedUpdatedAtEpochMilli = occurrence.updatedAt.toEpochMilli()
            startStateWatchdog(occurrence.id)
            val alarmValue = database.alarmDao().getById(occurrence.alarmId)
                ?: return@launch stopSelf()
            val alarm = AlarmEntityMapper.toDomain(alarmValue)
            val snoozeAllowed = SnoozePreferences(this@AlarmRingingService)
                .load()
                .canSnooze(occurrence.snoozeCount)
            val sameTimeQueue = loadSameTimeAlarmQueue(database, occurrence)
            val reringCheck = WakeConfirmationController(this@AlarmRingingService).hasRungAgain(occurrence.id)
            val publishedToWear = WearRingingTransitionGate.withLock {
                val current = database.occurrenceDao().getById(occurrence.id)
                if (!canPublishWearRinging(
                        expectedOccurrenceId = occurrence.id,
                        expectedUpdatedAtEpochMilli = occurrence.updatedAt.toEpochMilli(),
                        currentOccurrenceId = current?.id,
                        currentUpdatedAtEpochMilli = current?.updatedAtEpochMilli,
                        currentState = current?.state,
                    )
                ) {
                    false
                } else {
                    WearAlarmPublisher(this@AlarmRingingService).publishRinging(
                        occurrence,
                        alarm,
                        snoozeAllowed,
                        sameTimeQueue,
                        reringCheck,
                    )
                    true
                }
            }
            if (!publishedToWear || !isActive) return@launch stopSelf()
            val notification = AlarmNotifications.ringingNotification(
                this@AlarmRingingService,
                occurrence,
                alarm,
                snoozeAllowed,
            )
            AlarmNotifications.showRinging(this@AlarmRingingService, notification)
            startSurfaceGuard(occurrence, alarm, snoozeAllowed)
            // Player volume, the ramp and quiet-window restoration share the main thread.
            withContext(Dispatchers.Main.immediate) {
                startRingtone()
                startVibration()
                val announcementPreferences = com.rohitvarma.ringwise.mobile.announcement.AnnouncementPreferences(this@AlarmRingingService)
                if (announcementPreferences.claim(occurrence.id, occurrence.updatedAt.toEpochMilli())) {
                    announcement.speak(occurrence.rotationStep?.title ?: alarm.label, announcementPreferences.volume)
                }
                startRingingTimeout(
                    occurrenceId = occurrence.id,
                    expectedUpdatedAtEpochMilli = occurrence.updatedAt.toEpochMilli(),
                    ringingStartedAt = occurrence.updatedAt,
                )
            }
            // Send browser alerts after sound starts, without waiting; repeat each minute.
            com.rohitvarma.ringwise.mobile.remote.RemoteAlerts.ringStarted(this@AlarmRingingService, occurrence.id)
        }
        return START_NOT_STICKY
    }

    private suspend fun startRingtone() {
        if (mediaPlayer?.isPlaying == true || playbackStarting) return
        val sound = AlarmSoundPreferences(this).load()
        if (!sound.enabled) {
            RingingVoiceDiagnostics(this).record("Alarm sound off; skipping playback and volume override")
            return
        }
        val gradualVolume = GradualVolumePreferences(this).load()
        playbackStarting = true
        applyVolumeOverride(sound)
        soundCandidates(sound).forEach { uri ->
            val player = MediaPlayer()
            try {
                player.apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    isLooping = true
                    setOnErrorListener { failedPlayer, _, _ ->
                        volumeRampJob?.cancel()
                        volumeRampJob = null
                        failedPlayer.release()
                        if (mediaPlayer === failedPlayer) mediaPlayer = null
                        true
                    }
                }
                // Keep storage/provider access off the UI/recognizer callback thread.
                withContext(Dispatchers.IO) {
                    player.setDataSource(this@AlarmRingingService, uri)
                    player.prepare()
                }
                val startingVolume = if (gradualVolume.enabled) {
                    GradualVolumeRamp.START_VOLUME
                } else {
                    1f
                }
                speechVolume.baseVolume = startingVolume
                val initialGain = startingVolume * customPlayerGain
                player.setVolume(initialGain, initialGain)
                mediaPlayer = player
                player.start()
                playbackStarting = false
                if (gradualVolume.enabled) {
                    startVolumeRamp(
                        player = player,
                        durationMillis = gradualVolume.durationSeconds * 1_000L,
                    )
                }
                return
            } catch (error: Exception) {
                if (mediaPlayer === player) mediaPlayer = null
                runCatching { player.release() }
                if (error is CancellationException) throw error
            }
        }
        playbackStarting = false
        restoreVolumeOverride()
    }

    private fun soundCandidates(configuration: AlarmSoundConfiguration): List<Uri> = listOfNotNull(
        configuration.selectedUri,
        RingtoneManager.getDefaultUri(configuration.type.androidType),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
        RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
    ).distinct()

    private fun applyVolumeOverride(configuration: AlarmSoundConfiguration) {
        if (configuration.useSystemVolume || originalAlarmStreamVolume != null) return
        runCatching {
            val audioManager = getSystemService(AudioManager::class.java)
            val maximum = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (maximum <= 0) return
            customPlayerGain = AlarmStreamVolume.playerGainForPercent(maximum, configuration.volumePercent)
            val current = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
            val target = AlarmStreamVolume.indexForPercent(maximum, configuration.volumePercent)
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
            originalAlarmStreamVolume = current
            appliedAlarmStreamVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        }
    }

    private fun restoreVolumeOverride() {
        val original = originalAlarmStreamVolume ?: return
        val applied = appliedAlarmStreamVolume
        runCatching {
            val audioManager = getSystemService(AudioManager::class.java)
            if (
                applied != null &&
                audioManager.getStreamVolume(AudioManager.STREAM_ALARM) == applied
            ) {
                audioManager.setStreamVolume(AudioManager.STREAM_ALARM, original, 0)
            }
        }
        originalAlarmStreamVolume = null
        appliedAlarmStreamVolume = null
    }

    private fun startVolumeRamp(player: MediaPlayer, durationMillis: Long) {
        volumeRampJob?.cancel()
        volumeRampJob = serviceScope.launch(Dispatchers.Main.immediate) {
            val startedAt = SystemClock.elapsedRealtime()
            while (isActive && mediaPlayer === player) {
                val elapsed = SystemClock.elapsedRealtime() - startedAt
                val volume = GradualVolumeRamp.volumeAt(elapsed, durationMillis)
                speechVolume.baseVolume = volume
                if (!applyPlayerVolume()) break
                if (elapsed >= durationMillis) break
                delay(GradualVolumeRamp.STEP_MILLIS)
            }
        }
    }

    private fun applyPlayerVolume(): Boolean {
        val player = mediaPlayer ?: return false
        val volume = speechVolume.volumeAt(SystemClock.elapsedRealtime()) * customPlayerGain * if (announcementBusy) 0.1f else 1f
        return runCatching { player.setVolume(volume, volume) }.isSuccess
    }

    private fun requestSpeechQuietWindow(occurrenceId: String, revision: Long, leaseMillis: Long): Long? {
        check(Looper.myLooper() == Looper.getMainLooper())
        if (wearOccurrenceId != occurrenceId || wearExpectedUpdatedAtEpochMilli != revision ||
            mediaPlayer == null) return null
        val now = SystemClock.elapsedRealtime()
        val wasQuiet = speechVolume.isQuietAt(now)
        val until = speechVolume.request(wearOccurrenceId, occurrenceId, now, leaseMillis) ?: return null
        if (!applyPlayerVolume()) return null
        // Each request while speech continues pushes the restore back; it runs once speech stops.
        speechHandler.removeCallbacks(restoreSpeechVolume)
        speechHandler.postDelayed(restoreSpeechVolume, until - now)
        if (!wasQuiet) RingingVoiceDiagnostics(this).record("Phone alarm player reduced to 20% for ${until - now}ms")
        return until
    }

    /**
     * The microphone records from the end of the name, but listening starts about half a
     * second later. Keep the alarm at its listening level across that gap, so the first words
     * are not drowned by the alarm jumping back to full volume; the voice session's own
     * "talk now" pause then takes over.
     */
    private fun holdQuietForVoiceHandoff() {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        if (!com.rohitvarma.ringwise.core.RingingVoicePreferences(this).enabled) return
        // Only when a ringing screen is actually recording and waiting to listen.
        if (!com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting) return
        val id = wearOccurrenceId ?: return
        val revision = wearExpectedUpdatedAtEpochMilli ?: return
        val until = requestSpeechQuietWindow(id, revision, com.rohitvarma.ringwise.core.RingingQuietReason.TALK_NOW.leaseMillis)
        RingingVoiceDiagnostics(this).record(
            if (until != null) "Alarm kept quiet across the voice hand-off for ${until - SystemClock.elapsedRealtime()}ms"
            else "Alarm quiet for the voice hand-off refused",
        )
    }

    private fun startVibration() {
        val configuration = AlarmVibrationPreferences(this).load()
        if (!configuration.enabled || vibrationStarted || vibrationStartJob?.isActive == true) {
            return
        }
        val activeRamp = volumeRampJob?.takeIf(Job::isActive)
        if (configuration.delayUntilFullVolume && activeRamp != null) {
            vibrationStartJob = serviceScope.launch {
                activeRamp.join()
                if (isActive) vibrate(configuration)
            }
        } else {
            vibrate(configuration)
        }
    }

    private fun vibrate(configuration: AlarmVibrationConfiguration) {
        val vibrator = getSystemService(Vibrator::class.java)
        if (!vibrator.hasVibrator()) return
        runCatching {
            vibrator.vibrate(
                VibrationEffect.createWaveform(configuration.waveformTimings(), 0),
            )
        }.onSuccess {
            vibrationStarted = true
        }
    }

    private fun startRingingTimeout(
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        ringingStartedAt: Instant,
    ) {
        ringingTimeoutJob?.cancel()
        val timeout = RingingTimeoutPreferences(this).load()
        val remainingMillis = Duration.between(
            Instant.now(),
            ringingStartedAt.plus(timeout.duration),
        ).toMillis().coerceAtLeast(0L)
        ringingTimeoutJob = serviceScope.launch {
            delay(remainingMillis + RINGING_TIMEOUT_CLOCK_GUARD_MILLIS)
            MissedAlarmFollowUpController(this@AlarmRingingService).markMissedIfOverdue(
                occurrenceId = occurrenceId,
                expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
            )
        }
    }

    /**
     * The sound must never outlive its occurrence. Only dismiss, snooze and delete stop this
     * service explicitly - skip, delete-from-elsewhere, sync and external edits move the occurrence
     * out of RINGING without telling us, which used to leave the ringtone playing with every button
     * already rejected. So verify the state ourselves and shut down when it is no longer ringing.
     */
    private fun startStateWatchdog(occurrenceId: String) {
        stateWatchdog?.cancel()
        stateWatchdog = serviceScope.launch {
            var consecutiveMisses = 0
            while (isActive) {
                delay(STATE_WATCHDOG_INTERVAL_MILLIS)
                val state = runCatching {
                    AlarmRuntime.database(this@AlarmRingingService)
                        .occurrenceDao()
                        .getById(occurrenceId)
                        ?.state
                }.getOrNull()
                if (state == OccurrenceState.RINGING.name) {
                    consecutiveMisses = 0
                } else if (++consecutiveMisses >= STATE_WATCHDOG_MISSES_BEFORE_STOP) {
                    android.util.Log.d(
                        "RingwiseRinging",
                        "Ringing stopped: occurrence $occurrenceId is ${state ?: "gone"}",
                    )
                    AlarmNotifications.cancelRinging(this@AlarmRingingService)
                    stopSelf()
                    return@launch
                }
            }
        }
    }

    /**
     * Keeps the sleek banner (or, on a locked phone, its full-screen ring) on screen for as long as
     * the alarm rings. Another app can take focus while the banner is still opening and bury it
     * behind itself; the sound carried on with no way to stop it. See [RingingSurfaceVisibility].
     */
    private fun startSurfaceGuard(
        occurrence: com.rohitvarma.ringwise.core.AlarmOccurrence,
        alarm: com.rohitvarma.ringwise.core.AlarmDefinition,
        snoozeAllowed: Boolean,
    ) {
        surfaceGuard?.cancel()
        if (!AlarmNotifications.bannerStyleSelected(this)) return
        val guardStartedAt = SystemClock.elapsedRealtime()
        val power = getSystemService(PowerManager::class.java)
        surfaceGuard = serviceScope.launch {
            var lastResurfaceAt: Long? = null
            var resurfaces = 0
            var escalated = false
            var screenOnSince: Long? = guardStartedAt
            while (isActive) {
                delay(SURFACE_GUARD_INTERVAL_MILLIS)
                screenOnSince = if (power?.isInteractive != false) {
                    screenOnSince ?: SystemClock.elapsedRealtime()
                } else {
                    null
                }
                val hiddenSince = RingingSurfaceVisibility.hiddenSince(notBefore = guardStartedAt)
                    ?: continue
                val now = SystemClock.elapsedRealtime()
                // Read the state fresh: a tapped Snooze or Dismiss closes the banner a moment
                // before the occurrence leaves RINGING, and must not bring it back.
                val stillRinging = runCatching {
                    AlarmRuntime.database(this@AlarmRingingService)
                        .occurrenceDao()
                        .getById(occurrence.id)
                        ?.state == OccurrenceState.RINGING.name
                }.getOrDefault(false)
                val action = RingingSurfaceGuard.decide(
                    stillRinging = stillRinging,
                    screenOnSinceElapsed = screenOnSince,
                    nowElapsed = now,
                    hiddenSinceElapsed = hiddenSince,
                    lastResurfaceElapsed = lastResurfaceAt,
                    resurfacesSoFar = resurfaces,
                )
                if (action == RingingSurfaceAction.NONE) continue
                lastResurfaceAt = now
                resurfaces++
                android.util.Log.w(
                    "RingwiseRinging",
                    "Ringing surface hidden for ${now - hiddenSince} ms; action=$action occurrence=${occurrence.id}",
                )
                RingingVoiceDiagnostics(this@AlarmRingingService).record(
                    "Ringing surface hidden ${now - hiddenSince} ms; $action",
                )
                // Once promoted it stays promoted for this ring: something keeps covering the
                // banner, so the buttons in the shade must stay easy to reach.
                if (action == RingingSurfaceAction.RESURFACE_AND_ESCALATE && !escalated) {
                    escalated = true
                    AlarmNotifications.showRinging(
                        this@AlarmRingingService,
                        AlarmNotifications.ringingNotification(
                            this@AlarmRingingService,
                            occurrence,
                            alarm,
                            snoozeAllowed,
                            bannerBuried = true,
                        ),
                    )
                }
                AlarmNotifications.openRingingScreen(this@AlarmRingingService, occurrence.id)
            }
        }
    }

    override fun onDestroy() {
        stateWatchdog?.cancel()
        stateWatchdog = null
        surfaceGuard?.cancel()
        surfaceGuard = null
        announcement.close()
        if (activeService?.get() === this) activeService = null
        speechHandler.removeCallbacks(restoreSpeechVolume)
        volumeRampJob?.cancel()
        volumeRampJob = null
        vibrationStartJob?.cancel()
        vibrationStartJob = null
        ringingTimeoutJob?.cancel()
        ringingTimeoutJob = null
        mediaPlayer?.run {
            if (isPlaying) stop()
            release()
        }
        mediaPlayer = null
        playbackStarting = false
        vibrationStarted = false
        restoreVolumeOverride()
        getSystemService(Vibrator::class.java).cancel()
        WearAlarmPublisher(this).clearRinging(
            occurrenceId = wearOccurrenceId,
            expectedUpdatedAtEpochMilli = wearExpectedUpdatedAtEpochMilli,
        )
        wearOccurrenceId?.let { com.rohitvarma.ringwise.mobile.remote.RemoteAlerts.ringStopped(this, it) }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private var activeService: WeakReference<AlarmRingingService>? = null
        fun stopAnnouncement() { activeService?.get()?.announcement?.stop() }
        private const val RINGING_TIMEOUT_CLOCK_GUARD_MILLIS = 250L

        /** How often the ringing service re-checks that its occurrence is still ringing. */
        private const val STATE_WATCHDOG_INTERVAL_MILLIS = 1_500L

        /** Misses tolerated before the ring is torn down, so a transient read cannot cut it short. */
        private const val STATE_WATCHDOG_MISSES_BEFORE_STOP = 2

        /** How often the surface guard checks that the banner is still on screen. */
        private const val SURFACE_GUARD_INTERVAL_MILLIS = 400L

        /**
         * Never starts a service or playback; only the currently ringing player can be quieted.
         * Returns the elapsedRealtime when the player is restored, or null when refused.
         */
        fun quietForSpeech(occurrenceId: String, revision: Long, leaseMillis: Long): Long? =
            activeService?.get()?.requestSpeechQuietWindow(occurrenceId, revision, leaseMillis)

        fun intent(context: Context, occurrenceId: String): Intent =
            Intent(context, AlarmRingingService::class.java).putExtra(
                AlarmIntents.EXTRA_OCCURRENCE_ID,
                occurrenceId,
            )
    }
}
