package com.rohitvarma.ringwise.mobile.sync

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.rohitvarma.ringwise.mobile.MainActivity
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal fun activeOtherRingingDevices(
    currentDeviceId: String,
    devices: List<CloudDeviceRecord>,
): List<CloudDeviceRecord> = devices
    .filter { it.deviceId != currentDeviceId && it.active && it.ringEnabled }
    .sortedWith(compareBy(CloudDeviceRecord::name, CloudDeviceRecord::deviceId))

internal fun ringingDeviceWarningSignature(
    accountId: String,
    devices: List<CloudDeviceRecord>,
): String = buildString {
    append(accountId)
    devices.sortedBy(CloudDeviceRecord::deviceId).forEach { device ->
        append('|')
        append(device.deviceId)
        append(':')
        append(device.lastSeenAt.toEpochMilli())
    }
}

private class FirestoreRingingDeviceGateway(
    firestore: FirebaseFirestore,
    userId: String,
) {
    private val devices = firestore
        .collection("users")
        .document(userId)
        .collection("devices")

    suspend fun fetchFromServer(): List<CloudDeviceRecord> =
        devices.get(Source.SERVER).awaitResult().documents.mapNotNull { document ->
            runCatching {
                FirestoreDeviceCodec.decode(document.id, document.data.orEmpty())
            }.getOrNull()
        }
}

internal object RingingDeviceWarningCoordinator {
    suspend fun check(
        context: Context,
        userId: String,
        firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    ) {
        val applicationContext = context.applicationContext
        val syncDao = AlarmRuntime.database(applicationContext).syncDao()
        val store = RingingDeviceWarningStore(applicationContext)
        if (
            syncDao.automaticSyncAccountId() != userId ||
            !syncDao.isRingEnabledOnThisDevice()
        ) {
            store.clear()
            RingingDeviceWarningStatus.update(applicationContext, emptyList())
            RingingDeviceWarningNotifier.cancel(applicationContext)
            return
        }

        val currentDeviceId = InstallIdentity(applicationContext).id()
        val otherDevices = activeOtherRingingDevices(
            currentDeviceId = currentDeviceId,
            devices = FirestoreRingingDeviceGateway(firestore, userId).fetchFromServer(),
        )
        if (otherDevices.isEmpty()) {
            store.clear()
            RingingDeviceWarningStatus.update(applicationContext, emptyList())
            RingingDeviceWarningNotifier.cancel(applicationContext)
            return
        }

        RingingDeviceWarningStatus.update(
            applicationContext,
            otherDevices.map(CloudDeviceRecord::name),
        )
        val signature = ringingDeviceWarningSignature(userId, otherDevices)
        if (store.lastNotifiedSignature() == signature) return
        if (RingingDeviceWarningNotifier.show(applicationContext, otherDevices)) {
            store.markNotified(signature)
        }
    }
}

internal object RingingDeviceWarningStatus {
    private val mutableOtherDeviceNames = MutableStateFlow<List<String>>(emptyList())
    val otherDeviceNames = mutableOtherDeviceNames.asStateFlow()
    private var initialized = false

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        val encoded = context.applicationContext
            .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .getString(KEY_OTHER_DEVICE_NAMES, null)
        mutableOtherDeviceNames.value = encoded
            ?.split(NAME_SEPARATOR)
            ?.filter(String::isNotBlank)
            .orEmpty()
        initialized = true
    }

    @Synchronized
    fun update(context: Context, names: List<String>) {
        initialize(context)
        val cleaned = names.filter(String::isNotBlank).distinct().sorted()
        context.applicationContext
            .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            .edit()
            .apply {
                if (cleaned.isEmpty()) remove(KEY_OTHER_DEVICE_NAMES)
                else putString(KEY_OTHER_DEVICE_NAMES, cleaned.joinToString(NAME_SEPARATOR))
            }
            .apply()
        mutableOtherDeviceNames.value = cleaned
    }

    private const val PREFERENCES_NAME = "ringing_device_warning_status"
    private const val KEY_OTHER_DEVICE_NAMES = "other_device_names"
    private const val NAME_SEPARATOR = "\u001F"
}

private class RingingDeviceWarningStore(context: Context) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    fun lastNotifiedSignature(): String? =
        preferences.getString(KEY_LAST_NOTIFIED_SIGNATURE, null)?.takeIf(String::isNotBlank)

    fun markNotified(signature: String) {
        preferences.edit().putString(KEY_LAST_NOTIFIED_SIGNATURE, signature).apply()
    }

    fun clear() {
        preferences.edit().remove(KEY_LAST_NOTIFIED_SIGNATURE).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "ringing_device_warning"
        const val KEY_LAST_NOTIFIED_SIGNATURE = "last_notified_signature"
    }
}

internal object RingingDeviceWarningNotifier {
    fun show(context: Context, devices: List<CloudDeviceRecord>): Boolean {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        createChannel(context)
        val names = devices.map(CloudDeviceRecord::name)
        val title = if (names.size == 1) {
            "${names.first()} is also set to ring"
        } else {
            "${names.size} other phones are also set to ring"
        }
        val body = if (names.size == 1) {
            "This phone and ${names.first()} will both ring for synced alarms. " +
                "Keep Ring on this device enabled only on the phone you want active."
        } else {
            "This phone and ${names.size} other phones will ring for synced alarms. " +
                "Keep Ring on this device enabled only on the phone you want active."
        }
        val openSettings = PendingIntent.getActivity(
            context,
            OPEN_SETTINGS_REQUEST_CODE,
            MainActivity.deviceRingingSettingsIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_alarm_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openSettings)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(R.drawable.ic_alarm_notification, "Choose ringing phone", openSettings)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
        return true
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Ringing on multiple phones",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Warns when synced alarms are enabled to ring on more than one phone"
            },
        )
    }

    private const val CHANNEL_ID = "ringwise_multiple_ringing_devices"
    private const val NOTIFICATION_ID = 7301
    private const val OPEN_SETTINGS_REQUEST_CODE = 7302
}
