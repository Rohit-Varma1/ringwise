package com.rohitvarma.ringwise.wear

import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.os.Build
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.CapabilityInfo
import com.google.android.gms.wearable.Wearable
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine

object WearPhoneConnectionMonitor {
    private val mutableState = MutableStateFlow(WearPhoneConnectionState())
    val state: StateFlow<WearPhoneConnectionState> = mutableState.asStateFlow()

    fun refresh(context: Context) {
        WearNextAlarmSurfaceUpdater.initialize(context)
        Wearable.getCapabilityClient(context.applicationContext)
            .getCapability(PHONE_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener(::update)
    }

    suspend fun refreshNow(context: Context): WearPhoneConnectionState {
        WearNextAlarmSurfaceUpdater.initialize(context)
        val current = suspendCancellableCoroutine<WearPhoneConnectionState?> { continuation ->
            Wearable.getCapabilityClient(context.applicationContext)
                .getCapability(PHONE_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
                .addOnSuccessListener { capability ->
                    if (!continuation.isActive) return@addOnSuccessListener
                    continuation.resume(
                        WearPhoneConnectionState(
                            known = true,
                            connected = capability.nodes.isNotEmpty(),
                        ),
                    )
                }
                .addOnFailureListener {
                    if (continuation.isActive) continuation.resume(null)
                }
        }
        current?.let(::update)
        return current ?: mutableState.value
    }

    fun update(capability: CapabilityInfo) {
        update(
            WearPhoneConnectionState(
                known = true,
                connected = capability.nodes.isNotEmpty(),
            ),
        )
    }

    fun refreshAfterPeerChange(context: Context) {
        refresh(context)
    }

    private fun update(updated: WearPhoneConnectionState) {
        if (mutableState.value == updated) return
        mutableState.value = updated
        WearNextAlarmSurfaceUpdater.requestUpdates()
    }

    internal const val PHONE_CAPABILITY = "ringwise_phone"
}

object WearNextAlarmSurfaceUpdater {
    private var applicationContext: Context? = null

    fun initialize(context: Context) {
        applicationContext = context.applicationContext
    }

    fun requestUpdates(context: Context) {
        initialize(context)
        requestUpdates()
    }

    fun requestUpdates() {
        val context = applicationContext ?: return
        TileService.getUpdater(context).requestUpdate(NextAlarmTileService::class.java)
        ComplicationDataSourceUpdateRequester.create(
            context,
            ComponentName(context, NextAlarmComplicationDataSourceService::class.java),
        ).requestUpdateAll()
    }
}

internal fun watchBackupExactAlarmReady(context: Context): Boolean {
    val alarmManager = context.getSystemService(AlarmManager::class.java)
    return Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
}
