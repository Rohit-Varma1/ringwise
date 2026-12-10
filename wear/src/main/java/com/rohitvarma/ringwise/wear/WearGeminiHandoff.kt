package com.rohitvarma.ringwise.wear

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Ringwise is the watch's assistant, so holding the side button opens Ringwise listening and Gemini
 * has no button of its own. Holding the side button again while Ringwise is still listening hands
 * over to Gemini, already listening. (Pixel Watch lets only system apps take the double press.)
 * Turning the crown while Ringwise is listening does the same, without the second hold.
 */
object WearGeminiHandoff {
    const val GEMINI_PACKAGE = "com.google.android.wearable.assistant"
    private const val GEMINI_ACTIVITY = "com.google.android.wearable.assistant.MainActivity"
    // Hidden in the SDK (Intent.ACTION_VOICE_ASSIST). Gemini opens with its mic already on.
    private const val ACTION_VOICE_ASSIST = "android.intent.action.VOICE_ASSIST"

    /**
     * One hold can reach Ringwise as two assist requests a fraction of a second apart (seen with
     * an injected hold: two long-press events ~0.2 s apart). A real second hold needs a release
     * and a new hold, so anything sooner than this after the listening started is the same hold.
     */
    const val MIN_SECOND_HOLD_GAP_MILLIS = 1_000L

    /**
     * Assist requests this soon after a hand-off are the tail of the same hold. The duplicate has
     * reached Ringwise 2 s late while its screen was redrawing, so this is generous.
     */
    const val HANDOFF_ECHO_MILLIS = 4_000L

    @Volatile
    private var handedOffAt = 0L

    /**
     * True for a second side-button hold (an assist request) that arrives while the Ringwise
     * listening screen is on show and its mic is opening or open. [screenVisible] means on show
     * the whole time since that listening began: a screen left mid-listen keeps its status, and
     * the next hold must start Ringwise again, not Gemini. Never while an alarm rings: the ringing
     * screen needs the mic.
     */
    fun shouldHandOff(
        intentAction: String?,
        voiceStatus: WearVoiceAlarmStatus?,
        screenVisible: Boolean,
        alarmRinging: Boolean,
        millisSinceListeningRequested: Long,
    ): Boolean =
        intentAction == Intent.ACTION_ASSIST &&
            screenVisible &&
            !alarmRinging &&
            millisSinceListeningRequested >= MIN_SECOND_HOLD_GAP_MILLIS &&
            (voiceStatus is WearVoiceAlarmStatus.Starting || voiceStatus is WearVoiceAlarmStatus.Listening)

    /**
     * Crown turn (rotary pixels summed since the hold that asked for listening, either
     * direction) that hands over to Gemini. One snooze step's worth, so a brush of the crown
     * does nothing. MainActivity counts the turn from the hold itself, before the screen has
     * drawn or the mic has opened, and never while an alarm rings.
     */
    const val CROWN_TURN_PIXELS = 40f

    fun crownTurnHandsOff(turnedPixels: Float): Boolean =
        kotlin.math.abs(turnedPixels) >= CROWN_TURN_PIXELS

    fun isHandOffEcho(nowElapsed: Long, lastHandOffElapsed: Long = handedOffAt): Boolean =
        lastHandOffElapsed != 0L && nowElapsed - lastHandOffElapsed in 0 until HANDOFF_ECHO_MILLIS

    fun markHandedOff(nowElapsed: Long) {
        handedOffAt = nowElapsed
    }

    /** Opens Gemini listening, or its home screen if that fails. False if neither opened. */
    fun open(context: Context): Boolean {
        val listening = Intent(ACTION_VOICE_ASSIST)
            .setClassName(GEMINI_PACKAGE, GEMINI_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (tryStart(context, listening)) return true
        val home = context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?: return false
        return tryStart(context, home)
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (error: ActivityNotFoundException) {
        Log.w("RingwiseVoice", "Gemini hand-off failed: $intent", error)
        false
    } catch (error: SecurityException) {
        Log.w("RingwiseVoice", "Gemini hand-off failed: $intent", error)
        false
    }
}
