package com.rohitvarma.ringwise.mobile.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

data class DevicePowerReadiness(
    val batteryOptimizationExempt: Boolean,
    val backgroundRestricted: Boolean,
    val manufacturer: String,
    val guidance: String,
) {
    val ready: Boolean
        get() = batteryOptimizationExempt && !backgroundRestricted
}

object ReliabilityReadiness {
    fun read(context: Context): DevicePowerReadiness {
        val powerManager = context.getSystemService(PowerManager::class.java)
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val manufacturer = Build.MANUFACTURER.orEmpty().ifBlank { "Android" }
        return DevicePowerReadiness(
            batteryOptimizationExempt = runCatching {
                powerManager.isIgnoringBatteryOptimizations(context.packageName)
            }.getOrDefault(false),
            backgroundRestricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                activityManager.isBackgroundRestricted,
            manufacturer = manufacturer,
            guidance = manufacturerBatteryGuidance(manufacturer),
        )
    }
}

internal fun manufacturerBatteryGuidance(manufacturer: String): String = when (
    manufacturer.trim().lowercase()
) {
    "samsung" ->
        "Set Ringwise to Unrestricted and keep it out of Sleeping and Deep sleeping apps."
    "oppo", "oneplus", "realme" ->
        "Allow background activity and Auto launch, then set battery use to Unrestricted."
    "xiaomi", "redmi", "poco" ->
        "Enable Autostart, allow background activity, and choose No restrictions."
    "vivo", "iqoo" ->
        "Allow high background power use and enable Auto start for Ringwise."
    "huawei", "honor" ->
        "Allow Ringwise to run manually in App launch and disable automatic management."
    else ->
        "Open Ringwise's battery page and choose Unrestricted or Allow background activity."
}
