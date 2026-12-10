package com.rohitvarma.ringwise.mobile.data

import android.content.Context
import java.util.UUID

class InstallIdentity(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    @Synchronized
    fun id(): String {
        preferences.getString(KEY_DEVICE_ID, null)
            ?.takeIf(::isValid)
            ?.let { return it }
        return UUID.randomUUID().toString().also { generated ->
            check(preferences.edit().putString(KEY_DEVICE_ID, generated).commit()) {
                "Unable to persist this device's sync identity"
            }
        }
    }

    private fun isValid(value: String): Boolean = runCatching {
        UUID.fromString(value)
    }.isSuccess

    companion object {
        const val PREFERENCES_FILE_NAME = "sync_install_identity.xml"
        private const val PREFERENCES_NAME = "sync_install_identity"
        private const val KEY_DEVICE_ID = "device_id"
    }
}
