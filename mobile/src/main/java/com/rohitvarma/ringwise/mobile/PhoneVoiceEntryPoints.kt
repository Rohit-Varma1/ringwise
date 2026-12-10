package com.rohitvarma.ringwise.mobile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

internal object PhoneVoiceShortcutManager {
    fun isPinned(context: Context): Boolean = context
        .getSystemService(ShortcutManager::class.java)
        ?.pinnedShortcuts
        ?.any { it.id == SHORTCUT_ID }
        ?: false

    fun requestPin(context: Context): PinShortcutResult {
        val manager = context.getSystemService(ShortcutManager::class.java)
            ?: return PinShortcutResult.Unsupported
        if (manager.pinnedShortcuts.any { it.id == SHORTCUT_ID }) {
            return PinShortcutResult.AlreadyPinned
        }
        if (!manager.isRequestPinShortcutSupported) return PinShortcutResult.Unsupported
        val shortcut = ShortcutInfo.Builder(context, SHORTCUT_ID)
            .setShortLabel(context.getString(R.string.voice_shortcut_short_label))
            .setLongLabel(context.getString(R.string.voice_shortcut_long_label))
            .setIcon(Icon.createWithResource(context, R.drawable.ic_voice_alarm_shortcut))
            .setIntent(
                PhoneVoiceCaptureActivity.intent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            .build()
        return if (manager.requestPinShortcut(shortcut, null)) {
            PinShortcutResult.Requested
        } else {
            PinShortcutResult.Unsupported
        }
    }

    private const val SHORTCUT_ID = "speak_alarm"
}

internal enum class PinShortcutResult {
    Requested,
    AlreadyPinned,
    Unsupported,
}

internal object PhoneVoiceQuickTileManager {
    fun requestAdd(
        context: Context,
        onResult: (QuickTileAddResult) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onResult(QuickTileAddResult.OpenQuickSettingsManually)
            return
        }
        val manager = context.getSystemService(StatusBarManager::class.java)
        if (manager == null) {
            onResult(QuickTileAddResult.Unavailable)
            return
        }
        manager.requestAddTileService(
            ComponentName(context, PhoneVoiceTileService::class.java),
            context.getString(R.string.voice_tile_label),
            Icon.createWithResource(context, R.drawable.ic_voice_alarm),
            context.mainExecutor,
        ) { result ->
            onResult(
                when (result) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> QuickTileAddResult.Added
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED ->
                        QuickTileAddResult.AlreadyAdded
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED ->
                        QuickTileAddResult.NotAdded
                    else -> QuickTileAddResult.Unavailable
                },
            )
        }
    }
}

internal enum class QuickTileAddResult {
    Added,
    AlreadyAdded,
    NotAdded,
    OpenQuickSettingsManually,
    Unavailable,
}

class PhoneVoiceTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = getString(R.string.voice_tile_label)
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val voiceIntent = PhoneVoiceCaptureActivity.intent(this).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    TILE_LAUNCH_REQUEST_CODE,
                    voiceIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            startActivityAndCollapse(voiceIntent)
        }
    }

    private companion object {
        const val TILE_LAUNCH_REQUEST_CODE = 7401
    }
}
