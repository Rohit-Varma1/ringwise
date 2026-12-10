package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.mobile.data.CloudSyncFeature

data class FirstSyncExecutionResult(
    val local: FirstSyncLocalApplyResult,
    val device: CloudDeviceRecord,
)

class FirstSyncExecutor(
    private val alarmCloud: AlarmCloudGateway,
    private val deviceCloud: DeviceCloudGateway,
    private val localStore: FirstSyncLocalStore,
    private val deviceId: String,
    private val deviceName: String,
    private val transportEnabled: Boolean = CloudSyncFeature.TRANSPORT_ENABLED,
) {
    /**
     * Executes only an explicitly reviewed first sync. Ringing is committed locally as disabled
     * with the downloaded data, then enabled only after Firebase confirms the per-device choice.
     */
    suspend fun execute(
        reviewed: PreparedFirstSync,
        ringOnThisDevice: Boolean,
        conflictResolutions: Map<String, FirstSyncConflictResolution> = emptyMap(),
    ): FirstSyncExecutionResult {
        check(transportEnabled) { "Cloud alarm transport is disabled in this build" }
        require(deviceId.isNotBlank())
        require(deviceName.isNotBlank())

        localStore.bindInstallation(deviceId)
        var device = deviceCloud.registerViewOnly(deviceName)
        val local = localStore.snapshot()
        val cloud = alarmCloud.fetchServerSnapshot()
        val plan = FirstSyncApplyPlanner.create(
            reviewed = reviewed,
            localAlarms = local.alarms,
            localTombstones = local.tombstones,
            localOutbox = local.outbox,
            freshCloudSnapshot = cloud,
            deviceId = deviceId,
            conflictResolutions = conflictResolutions,
        )

        alarmCloud.writeAllAtomically(plan.uploads.map(FirstSyncUpload::record))
        var localResult = localStore.apply(plan, ringEnabledOnThisDevice = false)

        if (device.ringEnabled != ringOnThisDevice) {
            device = deviceCloud.setRingEnabledAfterConfirmation(ringOnThisDevice)
        }
        check(device.ringEnabled == ringOnThisDevice) {
            "Firebase did not confirm the selected ringing mode"
        }
        if (ringOnThisDevice) {
            localStore.setRingEnabledOnThisDevice(true)
            localResult = localResult.copy(ringEnabledOnThisDevice = true)
        }

        return FirstSyncExecutionResult(local = localResult, device = device)
    }
}
