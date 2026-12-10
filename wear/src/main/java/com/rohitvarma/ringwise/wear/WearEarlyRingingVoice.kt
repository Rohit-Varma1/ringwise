package com.rohitvarma.ringwise.wear

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceController
import com.rohitvarma.ringwise.core.RingingVoicePreferences

/**
 * Holds a voice session started before the ringing screen exists and hands it to that screen.
 * Until the screen adopts it, statuses are remembered and every command is refused, so nothing
 * can act on an alarm the user cannot see yet.
 */
internal class EarlyVoiceHandoff {
    class Sink {
        var lastStatus: String? = null
            private set
        var onStatus: ((String?) -> Unit)? = null
        var onCommand: ((RingingVoiceCommand) -> Boolean)? = null

        fun status(status: String?) {
            lastStatus = status
            onStatus?.invoke(status)
        }

        fun command(command: RingingVoiceCommand): Boolean = onCommand?.invoke(command) ?: false
    }

    private class Pending(val occurrenceId: String, val session: WatchVoiceSession, val sink: Sink)

    private var pending: Pending? = null

    val waiting: Boolean get() = pending != null

    fun begin(occurrenceId: String, create: (Sink) -> WatchVoiceSession): WatchVoiceSession {
        abandon("Early voice replaced by a newer ring")
        val sink = Sink()
        val session = create(sink)
        pending = Pending(occurrenceId, session, sink)
        return session
    }

    /** Returns the running session for this ring, now reporting to the screen, or null. */
    fun adopt(
        occurrenceId: String,
        onStatus: (String?) -> Unit,
        onCommand: (RingingVoiceCommand) -> Boolean,
    ): WatchVoiceSession? {
        val adopted = pending?.takeIf { it.occurrenceId == occurrenceId } ?: return null
        pending = null
        adopted.sink.onStatus = onStatus
        adopted.sink.onCommand = onCommand
        onStatus(adopted.sink.lastStatus)
        return adopted.session
    }

    fun abandon(reason: String) {
        pending?.session?.stop(reason)
        pending = null
    }
}

/**
 * The first draw of the ringing screen takes about 2 s after the watch wakes, and the speech
 * service needs about 2.3 s before its first session is ready. Starting voice from
 * Activity.onCreate lets the two overlap instead of running back to back.
 */
internal object WearEarlyRingingVoice {
    private const val ADOPT_TIMEOUT_MILLIS = 8_000L
    private val handoff = EarlyVoiceHandoff()
    private val handler = Handler(Looper.getMainLooper())
    private val abandonUnadopted = Runnable { handoff.abandon("Early voice not adopted by the ringing screen") }

    fun startIfRinging(context: Context) {
        val state = WearRingingStore.state.value ?: return
        if (WearWristGate.quiet.value) return
        if (!RingingVoicePreferences(context).enabled) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        handler.removeCallbacks(abandonUnadopted)
        val session = handoff.begin(state.occurrenceId) { sink ->
            val controller = RingingVoiceController(
                context,
                onStatus = sink::status,
                quietAlarm = { leaseMillis -> WearAlarmVibration.quietForSpeech(context, state.occurrenceId, leaseMillis) },
                onCommand = sink::command,
            )
            object : WatchVoiceSession {
                override fun start(reason: String) = controller.start(reason)
                override fun stop(reason: String) = controller.stop(reason)
            }
        }
        session.start("Watch early start before the ringing screen draws")
        handler.postDelayed(abandonUnadopted, ADOPT_TIMEOUT_MILLIS)
    }

    fun adopt(
        occurrenceId: String,
        onStatus: (String?) -> Unit,
        onCommand: (RingingVoiceCommand) -> Boolean,
    ): WatchVoiceSession? = handoff.adopt(occurrenceId, onStatus, onCommand)
        ?.also { handler.removeCallbacks(abandonUnadopted) }
}
