package com.rohitvarma.ringwise.mobile

import android.app.Application
import com.rohitvarma.ringwise.mobile.runtime.AlarmNotifications
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncScheduler
import com.rohitvarma.ringwise.mobile.sync.RingingDeviceWarningStatus
import kotlinx.coroutines.launch

class RingwiseApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        com.rohitvarma.ringwise.mobile.sync.CloudConnectionDiagnostics.initialize(this)
        com.rohitvarma.ringwise.mobile.widget.WidgetCardSessions.initialize(this)
        AlarmNotifications.createChannels(this)
        RingingDeviceWarningStatus.initialize(this)
        AutomaticSyncScheduler.initialize(this)
        // Another phone's skip or move applied before the app last stopped, before its alarm was
        // re-armed: re-arm it now, offline too (never throws).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            com.rohitvarma.ringwise.mobile.runtime.AlarmReceiver.recoverAfterStaleFire(this@RingwiseApplication)
        }
    }
}
