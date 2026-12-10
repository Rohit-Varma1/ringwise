package com.rohitvarma.ringwise.mobile.announcement

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Explicit, opt-in automation only. No arbitrary text or alarm actions are accepted. */
class AnnouncementControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.rohitvarma.ringwise.SET_ANNOUNCEMENT") return
        val preferences = AnnouncementPreferences(context)
        if (!preferences.automationAllowed) return
        val enabled = announcementEnabledCommand(intent.getStringExtra("state")) ?: return
        preferences.enabled = enabled
        resultCode = android.app.Activity.RESULT_OK
    }
}
