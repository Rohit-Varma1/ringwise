package com.rohitvarma.ringwise.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.wear.tiles.TileService

/** Replaces any cached pre-update Voice Tile click action after an APK update. */
class WearVoiceTileUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        TileService.getUpdater(context.applicationContext)
            .requestUpdate(VoiceAlarmTileService::class.java)
    }
}
