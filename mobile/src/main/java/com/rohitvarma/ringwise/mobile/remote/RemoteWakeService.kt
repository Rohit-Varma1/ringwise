package com.rohitvarma.ringwise.mobile.remote

import android.os.SystemClock
import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking

/**
 * Receives the relay's wake push. The push carries no command: it only tells the phone to read
 * its pending commands from Firestore and answer them, which keeps Firestore's owner-only rules
 * the single gate for what may change an alarm.
 */
class RemoteWakeService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] != WAKE_TYPE) return
        val started = SystemClock.elapsedRealtime()
        Log.i(TAG, "wake push (priority ${message.priority}/${message.originalPriority}, sent ${message.sentTime})")
        // Android gives a high-priority push about 20 seconds. No new command starts after 12 s;
        // one already started is always finished and answered (see RemoteControl.processPending).
        val handled = runBlocking {
            runCatching { RemoteControl.processPending(applicationContext, "wake", started + START_WITHIN_MILLIS) }
                .onFailure { Log.w(TAG, "wake processing failed", it) }
                .getOrDefault(0)
        }
        Log.i(TAG, "wake handled $handled in ${SystemClock.elapsedRealtime() - started}ms")
    }

    override fun onNewToken(token: String) {
        runBlocking {
            runCatching {
                val account = RemoteControl.activeAccount(applicationContext) ?: return@runCatching
                RemoteControl.ensurePushToken(applicationContext, account, freshToken = token, force = true)
            }.onFailure { Log.w(TAG, "Storing the new push address failed", it) }
        }
    }

    private companion object {
        const val TAG = "RingwiseRemote"
        const val WAKE_TYPE = "wake"
        const val START_WITHIN_MILLIS = 12_000L
    }
}
