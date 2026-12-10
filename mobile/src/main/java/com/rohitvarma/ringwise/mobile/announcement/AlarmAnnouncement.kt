package com.rohitvarma.ringwise.mobile.announcement

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFocusRequest
import android.media.AudioManager
import com.rohitvarma.ringwise.mobile.AlarmPreviewVolume
import com.rohitvarma.ringwise.mobile.runtime.AlarmStreamVolume
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Main-thread ownership shared by previews and ringing. Commands are rejected while held. */
internal object AnnouncementVoiceGate {
    private val owners = mutableSetOf<Any>()
    private val mutable = MutableStateFlow(false)
    val busy = mutable.asStateFlow()
    /** elapsedRealtime when the latest announcement finished speaking; null while one is speaking. */
    @Volatile var speechDoneAt: Long? = null
        private set
    /** elapsedRealtime when the gate last opened. */
    @Volatile var releasedAt: Long? = null
        private set
    /** Echo margin for the latest finished announcement (longer on Bluetooth output). */
    @Volatile var echoMarginMillis: Long = ECHO_MARGIN_MILLIS
        private set
    /** A ringing screen is recording and waits for the name to end (set by the screens). */
    @Volatile var voiceWaiting = false
    /** elapsedRealtime; replaceable in unit tests. */
    internal var clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }
    fun hold(owner: Any) {
        owners.add(owner)
        speechDoneAt = null
        mutable.value = true
    }
    fun release(owner: Any) {
        owners.remove(owner)
        if (owners.isEmpty()) releasedAt = clock()
        mutable.value = owners.isNotEmpty()
    }
    fun speechDone(marginMillis: Long = ECHO_MARGIN_MILLIS) {
        echoMarginMillis = marginMillis
        speechDoneAt = clock()
    }

    /**
     * The earliest microphone audio a ringing voice session may hear: just after the name
     * finished, once its echo has faded, or when the gate opened if it never finished.
     */
    fun audioNotBefore(): Long? = speechDoneAt?.plus(echoMarginMillis) ?: releasedAt?.plus(ECHO_MARGIN_MILLIS)

    /**
     * Speaker latency plus room echo after TTS reports done. On the Pixel's own speaker the
     * room noise floor returned within 50–100 ms of done (2026-10-24 probe).
     */
    const val ECHO_MARGIN_MILLIS = 100L
    /** Bluetooth output adds 150–300 ms of latency after done. */
    const val BLUETOOTH_ECHO_MARGIN_MILLIS = 450L
}

/** Bounded TTS session. Every delayed callback is generation-checked and returns to main. */
internal class AlarmAnnouncement(
    context: Context,
    private val onBusy: (Boolean) -> Unit = {},
    private val onError: (String) -> Unit = {},
    /** Called on a speech-engine thread the moment the name finishes playing. */
    private val onSpeechDone: () -> Unit = {},
) {
    private val context = context.applicationContext
    private val preferences = AnnouncementPreferences(this.context)
    private val handler = Handler(Looper.getMainLooper())
    private val audio = this.context.getSystemService(AudioManager::class.java)
    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val mediaVolume = AlarmPreviewVolume(
        read = { audio.getStreamVolume(AudioManager.STREAM_MUSIC) },
        write = { audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0) },
    )
    private var focus: AudioFocusRequest? = null
    private var engine: TextToSpeech? = null
    @Volatile private var generation = 0
    private var held = false
    private var closed = false
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "enabled" && !preferences.enabled) stop()
    }
    init { preferences.store.registerOnSharedPreferenceChangeListener(preferenceListener) }

    fun speak(title: String, volume: Int) {
        stop()
        if (closed || !preferences.enabled || title.isBlank()) return
        val session = generation
        held = true
        AnnouncementVoiceGate.hold(this)
        onBusy(true)
        // Bounds initialization, synthesis and playback together. Ringing never waits for TTS.
        handler.postDelayed({ if (generation == session) fail("Announcement timed out") }, 10_000)
        try {
            engine = TextToSpeech(context) { status ->
                handler.post {
                    if (generation != session || closed) return@post
                    val tts = engine ?: return@post
                    if (status != TextToSpeech.SUCCESS) {
                        fail("Speech engine unavailable")
                        return@post
                    }
                    // Use an installed offline voice; do not send alarm names for network synthesis.
                    val language = Locale.getDefault().language
                    val voice = tts.defaultVoice?.takeIf { !it.isNetworkConnectionRequired && it.locale.language == language }
                        ?: tts.voices?.firstOrNull { !it.isNetworkConnectionRequired && it.locale.language == language }
                    if (voice == null || tts.setVoice(voice) == TextToSpeech.ERROR) {
                        fail("Install an offline speech voice for your phone language")
                        return@post
                    }
                    tts.setAudioAttributes(speechAttributes)
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(id: String?) = Unit
                        override fun onDone(id: String?) {
                            // A late callback from a stopped announcement must not mark a newer one done.
                            if (generation == session) {
                                AnnouncementVoiceGate.speechDone(echoMarginForCurrentOutput())
                                onSpeechDone()
                            }
                            finishLater()
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) {
                            handler.post { if (generation == session) fail("Couldn’t speak the alarm name") }
                        }
                        private fun finishLater() {
                            // Let speaker echo drain before the microphone starts again.
                            handler.postDelayed({ if (generation == session) stop() }, 400)
                        }
                    })
                    // Give the ringing activity time to close its recognizer before speech starts.
                    handler.postDelayed({
                        if (generation == session && preferences.enabled && !closed) {
                            runCatching {
                                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                                    .setAudioAttributes(speechAttributes)
                                    .setOnAudioFocusChangeListener({ change ->
                                        if (change < 0 && generation == session) stop()
                                    }, handler).build()
                                focus = request
                                if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                                    fail("Audio is busy; announcement skipped")
                                    return@runCatching
                                }
                                val maximum = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                                mediaVolume.apply(AlarmStreamVolume.indexForPercent(maximum, volume))
                                val params = Bundle().apply {
                                    putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,
                                        AlarmStreamVolume.playerGainForPercent(maximum, volume))
                                }
                                if (tts.speak(title.take(200), TextToSpeech.QUEUE_FLUSH, params, "alarm-$session") == TextToSpeech.ERROR) {
                                    fail("Couldn’t speak the alarm name")
                                }
                            }.onFailure { fail("Couldn’t set the announcement volume") }
                        }
                    }, 250)
                }
            }
        } catch (_: Exception) { fail("Speech engine unavailable") }
    }

    private fun fail(message: String) { stop(); onError(message) }

    /** Longer when the name played through a Bluetooth device, whose audio arrives later. */
    private fun echoMarginForCurrentOutput(): Long {
        val bluetooth = setOf(
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
            android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER,
            android.media.AudioDeviceInfo.TYPE_BLE_BROADCAST,
            android.media.AudioDeviceInfo.TYPE_HEARING_AID,
        )
        val routed = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) audio.getAudioDevicesForAttributes(speechAttributes).map { it.type }
            else null
        }.getOrNull()
        return if (routed?.any { it in bluetooth } == true) AnnouncementVoiceGate.BLUETOOTH_ECHO_MARGIN_MILLIS
        else AnnouncementVoiceGate.ECHO_MARGIN_MILLIS
    }

    fun stop() {
        generation++
        handler.removeCallbacksAndMessages(null)
        val previous = engine
        engine = null
        runCatching { previous?.stop() }
        runCatching { previous?.shutdown() }
        runCatching { mediaVolume.restore() }
        val oldFocus = focus
        focus = null
        runCatching { oldFocus?.let { audio.abandonAudioFocusRequest(it) } }
        if (held) {
            held = false
            // onBusy first: the ringing service must see that a screen is waiting to listen
            // before the gate opens and that screen starts listening (and clears the flag).
            onBusy(false)
            AnnouncementVoiceGate.release(this)
        }
    }

    fun close() {
        closed = true
        stop()
        preferences.store.unregisterOnSharedPreferenceChangeListener(preferenceListener)
    }
}
