package com.rohitvarma.ringwise.mobile.sync

import java.time.Instant

data class CloudDeviceRecord(
    val deviceId: String,
    val name: String,
    val ringEnabled: Boolean,
    val active: Boolean,
    val createdAt: Instant,
    val lastSeenAt: Instant,
    val protocolVersion: Int = CURRENT_PROTOCOL_VERSION,
) {
    init {
        require(deviceId.isNotBlank() && deviceId.length <= MAX_DEVICE_ID_LENGTH)
        require(name.isNotBlank() && name.length <= MAX_NAME_LENGTH)
        require(protocolVersion == CURRENT_PROTOCOL_VERSION)
    }

    companion object {
        const val CURRENT_PROTOCOL_VERSION = 1
        const val MAX_DEVICE_ID_LENGTH = 128
        const val MAX_NAME_LENGTH = 80
    }
}

interface DeviceCloudGateway {
    /** Creates this installation as view-only. Existing records are never overwritten. */
    suspend fun registerViewOnly(name: String): CloudDeviceRecord

    suspend fun fetchCurrentFromServer(): CloudDeviceRecord?

    /** Must only be called after the user confirms the per-device ringing choice in UI. */
    suspend fun setRingEnabledAfterConfirmation(enabled: Boolean): CloudDeviceRecord
}
