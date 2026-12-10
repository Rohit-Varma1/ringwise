package com.rohitvarma.ringwise.mobile

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceController
import com.rohitvarma.ringwise.core.RingingVoicePreferences
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.data.BannerAppearance
import com.rohitvarma.ringwise.mobile.data.BannerAppearancePreferences
import com.rohitvarma.ringwise.mobile.data.OccurrenceEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmActionReceiver
import com.rohitvarma.ringwise.mobile.runtime.AlarmIntents
import com.rohitvarma.ringwise.mobile.runtime.AlarmRingingService
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.RingingSurfaceVisibility
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Sleek top banner used when the "Sleek banner" alarm style is picked: a small black island under
 * the camera that stays out of the way, replacing both the full-screen takeover and Android's
 * heads-up card. The look and the snooze slides live in [RingingIsland].
 *
 * It does not duplicate ringing logic. The alarm keeps ringing in
 * [com.rohitvarma.ringwise.mobile.runtime.AlarmRingingService] and snooze and dismiss are the same
 * broadcasts the full-screen ring uses.
 */
class RingingPopupActivity : ComponentActivity() {

    private var occurrenceId: String? = null
    private var revision: Long? = null
    private var actionInFlight = false
    private var occurrenceObserver: Job? = null

    private var alarmId: String? = null
    private var title by mutableStateOf("Alarm")
    private var time by mutableStateOf("")
    private var snoozeChoice by mutableIntStateOf(0)
    private var snoozeCount by mutableIntStateOf(0)
    private var voiceStatus by mutableStateOf<String?>(null)

    /** What the island says once our own action has gone through ("Snoozed 30 min"). */
    private var confirmation by mutableStateOf<String?>(null)
    private var pendingConfirmation: String? = null
    private var leaveFallback: Job? = null
    private var resumed = false

    /**
     * The same controller the full-screen ring uses, so voice commands and the bounded
     * alarm-quieting window behave identically in the banner.
     */
    private val ringingVoice by lazy {
        RingingVoiceController(
            this,
            onStatus = { voiceStatus = it },
            preferOnDevice = false,
            quietAlarm = { leaseMillis ->
                val id = occurrenceId
                val expected = revision
                if (resumed && !actionInFlight && id != null && expected != null) {
                    AlarmRingingService.quietForSpeech(id, expected, leaseMillis)
                } else {
                    null
                }
            },
            // Record from the start of the ring so words said right after the alarm name,
            // before the speech service is ready, still reach it.
            micSource = { com.rohitvarma.ringwise.core.AudioRecordPcmSource(this) },
            audioNotBefore = { com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.audioNotBefore() },
        ) { command ->
            if (!resumed || revision == null || actionInFlight ||
                com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.busy.value
            ) {
                false
            } else when (command) {
                is RingingVoiceCommand.Snooze -> {
                    if (!SnoozePreferences(this).load().canSnooze(snoozeCount)) {
                        false
                    } else {
                        sendAction(
                            AlarmActionReceiver.ACTION_SNOOZE,
                            command.minutes ?: 10,
                            fromVoice = true,
                        )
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
        Palette.applyTheme(AppThemePreferences(this).load())
        // A small capsule pinned to the top, with no scrim so the screen behind stays readable.
        window.setGravity(android.view.Gravity.TOP)
        window.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // No blur behind: the platform frosts everything behind the window, not just the capsule
        // strip, which leaves the whole screen unreadable. The translucent fill already reads as
        // glass.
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
        intent.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID)?.let(::observeOccurrence)

        setContent {
            MaterialTheme(colorScheme = popupColorScheme()) {
                val configuration = remember { SnoozePreferences(this).load() }
                val appearance = remember { BannerAppearancePreferences(this).load() }
                snoozeChoice = configuration.lastUsedMinutes ?: configuration.choices.first()
                RingingIsland(
                    time = time,
                    title = title,
                    choices = configuration.choices,
                    lastMinutes = snoozeChoice,
                    snoozeAllowed = configuration.canSnooze(snoozeCount),
                    listening = voiceStatus != null,
                    appearance = appearance,
                    confirmation = confirmation,
                    // Must forward the picked value: every length in the slides carries its own
                    // duration, and dropping it made all of them snooze the last-used length.
                    onSnooze = { minutes -> sendAction(AlarmActionReceiver.ACTION_SNOOZE, minutes) },
                    onDismiss = { sendAction(AlarmActionReceiver.ACTION_DISMISS) },
                    onExpand = ::openFullRingingScreen,
                    onGone = ::leave,
                )
            }
        }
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
        startRingingVoiceIfReady()
    }

    override fun onPause() {
        resumed = false
        com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting = false
        ringingVoice.stop()
        super.onPause()
    }

    override fun onDestroy() {
        ringingVoice.stop()
        occurrenceObserver?.cancel()
        super.onDestroy()
    }

    private fun voiceWanted(): Boolean =
        resumed && revision != null && !actionInFlight && RingingVoicePreferences(this).enabled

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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(AlarmIntents.EXTRA_OCCURRENCE_ID)?.let(::observeOccurrence)
    }

    private fun observeOccurrence(id: String) {
        occurrenceId = id
        revision = null
        actionInFlight = false
        // A new ring replaces any "Snoozed" note still showing for the last one.
        pendingConfirmation = null
        confirmation = null
        leaveFallback?.cancel()
        lifecycleScope.launch {
            val entity = AlarmRuntime.database(this@RingingPopupActivity).occurrenceDao().getById(id)
            if (entity != null && occurrenceId == id) {
                val occurrence = OccurrenceEntityMapper.toDomain(entity)
                val alarm = AlarmRuntime.repository(this@RingingPopupActivity).alarm(occurrence.alarmId)
                alarmId = occurrence.alarmId
                snoozeCount = occurrence.snoozeCount
                title = occurrence.rotationStep?.title ?: alarm?.label ?: "Alarm"
                time = occurrence.effectiveAt.atZone(ZoneId.systemDefault()).format(BANNER_TIME_FORMAT)
            }
        }
        occurrenceObserver?.cancel()
        occurrenceObserver = lifecycleScope.launch {
            AlarmRuntime.occurrenceRepository(this@RingingPopupActivity)
                .ringingOccurrence
                .collect { ringingOccurrence ->
                    if (
                        ringingOccurrence?.id != id ||
                        ringingOccurrence.state != OccurrenceState.RINGING
                    ) {
                        revision = null
                        val note = pendingConfirmation
                        if (note != null && confirmation == null) {
                            // Our own snooze or dismiss went through: show it, the island then
                            // slides away and calls leave(). The fallback covers a stalled frame.
                            confirmation = note
                            leaveFallback?.cancel()
                            leaveFallback = lifecycleScope.launch {
                                kotlinx.coroutines.delay(3_000)
                                leave()
                            }
                        } else if (confirmation == null) {
                            finishAndRemoveTask()
                        }
                    } else {
                        revision = ringingOccurrence.updatedAt.toEpochMilli()
                        snoozeCount = ringingOccurrence.snoozeCount
                        startRingingVoiceIfReady()
                    }
                }
        }
    }

    private fun sendAction(action: String, minutes: Int = 0, fromVoice: Boolean = false) {
        val id = occurrenceId ?: return
        val expected = revision ?: return
        if (actionInFlight) return
        actionInFlight = true
        pendingConfirmation = when (action) {
            AlarmActionReceiver.ACTION_SNOOZE -> BannerSnooze.confirmation(minutes)
            AlarmActionReceiver.ACTION_DISMISS -> "Dismissed"
            else -> null
        }
        // Acting now: no voice hand-off, so the alarm need not dip when the name stops.
        com.rohitvarma.ringwise.mobile.announcement.AnnouncementVoiceGate.voiceWaiting = false
        AlarmRingingService.stopAnnouncement()
        ringingVoice.stop()
        sendBroadcast(Intent(this, AlarmActionReceiver::class.java).apply {
            this.action = action
            putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, id)
            putExtra(AlarmIntents.EXTRA_MINUTES, minutes)
            putExtra(AlarmIntents.EXTRA_EXPECTED_UPDATED_AT, expected)
            putExtra(AlarmIntents.EXTRA_ACTION_SOURCE, ReliabilityEventSource.PHONE.name)
        })
    }

    /** Close after the confirmation, without the window's own exit animation on top of the slide. */
    private fun leave() {
        if (isFinishing) return
        leaveFallback?.cancel()
        finishAndRemoveTask()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun openFullRingingScreen() {
        startActivity(
            Intent(this, RingingActivity::class.java).apply {
                putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, occurrenceId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
        )
        finish()
    }

    private companion object {
        val BANNER_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
    }
}

private fun popupColorScheme() = darkColorScheme(
    primary = Palette.Sky,
    onPrimary = Palette.OnAccent,
    secondary = Palette.Amber,
    onSecondary = Palette.OnSecondary,
    background = Palette.Base,
    onBackground = Palette.TextPrimary,
    surface = Palette.Surface,
    onSurface = Palette.TextPrimary,
)
