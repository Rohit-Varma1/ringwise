package com.rohitvarma.ringwise.mobile.tasks

import android.content.Context

class GoogleTasksPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        FILE_NAME,
        Context.MODE_PRIVATE,
    )

    fun connectedAccountEmail(): String? = preferences.getString(KEY_ACCOUNT_EMAIL, null)
        ?.takeIf(String::isNotBlank)

    fun markConnected(accountEmail: String) {
        require(accountEmail.isNotBlank())
        preferences.edit().putString(KEY_ACCOUNT_EMAIL, accountEmail).apply()
    }

    fun clearConnection() {
        preferences.edit().remove(KEY_ACCOUNT_EMAIL).apply()
    }

    companion object {
        private const val FILE_NAME = "google_tasks"
        private const val KEY_ACCOUNT_EMAIL = "connected_account_email"
    }
}
