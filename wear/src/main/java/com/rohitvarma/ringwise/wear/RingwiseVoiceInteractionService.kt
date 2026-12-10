package com.rohitvarma.ringwise.wear

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.util.Log

class RingwiseVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        ready = true
        Log.i("RingwiseVoice", "RingwiseVoiceInteractionService onReady")
    }

    override fun onShutdown() {
        ready = false
        super.onShutdown()
    }

    /**
     * The Watch journal for adb, now that the release build has no `run-as`:
     * `adb shell dumpsys activity service com.rohitvarma.ringwise/.wear.RingwiseVoiceInteractionService`.
     * With the argument `restart-process` it ends this process instead (never during a ring).
     * Only the shell and the system may ask a service to dump.
     */
    override fun dump(fd: java.io.FileDescriptor?, writer: java.io.PrintWriter, args: Array<out String>?) {
        if (args?.firstOrNull() == "restart-process") {
            // After `cmd package compile`: a running process keeps its old code until it starts
            // again. The system brings this service (the assistant binding) straight back.
            WearRingingStore.initialize(this)
            if (WearRingingStore.state.value != null) {
                writer.println("RINGWISE: an alarm is ringing, not restarting")
                return
            }
            writer.println("RINGWISE: restarting process ${android.os.Process.myPid()}")
            writer.flush()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                { android.os.Process.killProcess(android.os.Process.myPid()) },
                300,
            )
            return
        }
        val directory = java.io.File(noBackupFilesDir, "ringing-voice-diagnostics")
        val logs = directory.listFiles { file -> file.name.endsWith(".log") }.orEmpty().sortedBy { it.name }
        writer.println("RINGWISE WATCH JOURNAL: ${logs.size} files")
        for (log in logs) {
            runCatching { log.forEachLine { writer.println(it) } }
                .onFailure { writer.println("(could not read ${log.name}: ${it.message})") }
        }
        writer.println("RINGWISE WATCH JOURNAL END")
    }

    companion object {
        /**
         * True while the system holds the default-assistant binding in this process. That binding
         * also lets a backup alarm open the ringing screen; diagnostics only, never a requirement.
         */
        @Volatile
        var ready = false
            private set
    }
}

class RingwiseVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        Log.i("RingwiseVoice", "RingwiseVoiceSessionService onNewSession: $args")
        return RingwiseVoiceSession(this)
    }
}

class RingwiseVoiceSession(context: Context) : VoiceInteractionSession(context) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (WearGeminiHandoff.isHandOffEcho(SystemClock.elapsedRealtime())) {
            // The rest of the hold that just opened Gemini: do not reopen Ringwise over it.
            Log.i("RingwiseVoice", "RingwiseVoiceSession onShow ignored: same hold as the Gemini hand-off")
            hide()
            return
        }
        Log.i("RingwiseVoice", "RingwiseVoiceSession onShow showFlags=$showFlags, launching MainActivity voice capture")
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_ASSIST
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(MainActivity.EXTRA_START_VOICE_CAPTURE, true)
        }
        context.startActivity(intent)
        hide()
    }
}

class RingwiseRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        Log.i("RingwiseVoice", "RingwiseRecognitionService onStartListening")
    }

    override fun onCancel(listener: Callback?) {
        Log.i("RingwiseVoice", "RingwiseRecognitionService onCancel")
    }

    override fun onStopListening(listener: Callback?) {
        Log.i("RingwiseVoice", "RingwiseRecognitionService onStopListening")
    }
}

