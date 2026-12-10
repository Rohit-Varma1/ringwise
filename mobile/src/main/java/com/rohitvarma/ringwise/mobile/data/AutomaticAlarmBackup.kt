package com.rohitvarma.ringwise.mobile.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * Keeps uninstall-resistant safety copies in the user's Downloads collection.
 *
 * These complement Android's cloud/device-transfer backup and the explicit Drive export. An empty
 * database is deliberately never written, so an accidental uninstall/reinstall cannot erase the
 * last useful automatic copy.
 */
object AutomaticAlarmBackup {
    private const val TAG = "AutomaticAlarmBackup"
    private const val LATEST_NAME = "Ringwise-Automatic-Backup-Latest.ringwise.json"
    private const val PREVIOUS_NAME = "Ringwise-Automatic-Backup-Previous.ringwise.json"
    private val lock = Mutex()

    suspend fun writeSafely(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val applicationContext = context.applicationContext
        runCatching {
            withContext(Dispatchers.IO) {
                lock.withLock { write(applicationContext) }
            }
        }.onFailure { error ->
            // Alarm operations must never fail just because a safety copy could not be written.
            Log.e(TAG, "Unable to write automatic alarm backup", error)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun write(context: Context) {
        val alarms = AlarmDatabase.getInstance(context)
            .alarmDao()
            .getAll()
            .map(AlarmEntityMapper::toDomain)
        if (alarms.isEmpty()) return

        val snooze = SnoozePreferences(context).load()
        val gradualVolume = GradualVolumePreferences(context).load()
        val alarmVibration = AlarmVibrationPreferences(context).load()
        val alarmSound = AlarmSoundPreferences(context).load()
        val appTheme = AppThemePreferences(context).load()
        val wakeConfirmation = WakeConfirmationPreferences(context).load()
        val ringingTimeout = RingingTimeoutPreferences(context).load()
        val backup = AlarmBackup(
            exportedAt = Instant.now(),
            appVersion = appVersionName(context),
            alarms = alarms,
            settings = BackupSettings(
                snoozeChoices = snooze.choices,
                lastUsedSnoozeMinutes = snooze.lastUsedMinutes,
                maxSnoozesPerOccurrence = snooze.maxSnoozes,
                upcomingAdjustmentMinutes = UpcomingAdjustmentPreferences(context).load(),
                widgetAdjustments = WidgetAdjustmentPreferences(context).load(),
                gradualVolumeEnabled = gradualVolume.enabled,
                gradualVolumeSeconds = gradualVolume.durationSeconds,
                alarmVibrationEnabled = alarmVibration.enabled,
                alarmVibrationPulseMillis = alarmVibration.pulseMillis,
                alarmVibrationPauseMillis = alarmVibration.pauseMillis,
                alarmVibrationDelayed = alarmVibration.delayUntilFullVolume,
                alarmSoundEnabled = alarmSound.enabled,
                alarmSoundType = alarmSound.type,
                alarmSoundUri = alarmSound.uriString,
                useSystemAlarmVolume = alarmSound.useSystemVolume,
                alarmVolumePercent = alarmSound.volumePercent,
                appThemePreset = appTheme.preset,
                appThemePrimaryArgb = appTheme.primaryArgb,
                appThemeAccentArgb = appTheme.accentArgb,
                wakeConfirmationEnabled = wakeConfirmation.enabled,
                wakeConfirmationDelayMinutes = wakeConfirmation.delayMinutes,
                wakeConfirmationMaxReringAttempts = wakeConfirmation.maxReringAttempts,
                ringingTimeoutMinutes = ringingTimeout.minutes,
            ),
        )
        val encoded = AlarmBackupCodec.encode(backup).toByteArray(Charsets.UTF_8)
        require(encoded.size <= AlarmBackupCodec.MAX_BACKUP_BYTES) {
            "Automatic backup exceeds the supported size"
        }

        val resolver = context.contentResolver
        readValidBackup(resolver, LATEST_NAME)?.let { previous ->
            writeRecord(resolver, PREVIOUS_NAME, previous)
        }
        writeRecord(resolver, LATEST_NAME, encoded)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun readValidBackup(resolver: ContentResolver, displayName: String): ByteArray? {
        val uri = findNewest(resolver, displayName) ?: return null
        val bytes = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > AlarmBackupCodec.MAX_BACKUP_BYTES) return null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        }.getOrNull() ?: return null
        val decoded = runCatching { AlarmBackupCodec.decode(bytes.toString(Charsets.UTF_8)) }
            .getOrNull()
        return bytes.takeIf { decoded?.alarms?.isNotEmpty() == true }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun writeRecord(
        resolver: ContentResolver,
        displayName: String,
        bytes: ByteArray,
    ) {
        val existing = findNewest(resolver, displayName)
        if (existing != null && runCatching { replaceRecord(resolver, existing, bytes) }.isSuccess) {
            return
        }

        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, AlarmBackupCodec.MIME_TYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, BACKUP_DIRECTORY)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(downloadsCollection(), values)) {
            "Android could not create the automatic backup"
        }
        try {
            writeBytes(resolver, uri, bytes)
            publishRecord(resolver, uri)
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    private fun replaceRecord(
        resolver: ContentResolver,
        uri: android.net.Uri,
        bytes: ByteArray,
    ) {
        val hidden = resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 1) },
            null,
            null,
        )
        check(hidden > 0) { "The existing automatic backup is not writable" }
        try {
            writeBytes(resolver, uri, bytes)
            publishRecord(resolver, uri)
        } catch (error: Throwable) {
            runCatching { publishRecord(resolver, uri) }
            throw error
        }
    }

    private fun writeBytes(resolver: ContentResolver, uri: android.net.Uri, bytes: ByteArray) {
        val stream = requireNotNull(resolver.openOutputStream(uri, "wt")) {
            "The automatic backup could not be opened"
        }
        stream.use { it.write(bytes) }
    }

    private fun publishRecord(resolver: ContentResolver, uri: android.net.Uri) {
        val updated = resolver.update(
            uri,
            ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
                put(MediaStore.Downloads.DATE_MODIFIED, Instant.now().epochSecond)
            },
            null,
            null,
        )
        check(updated > 0) { "The automatic backup could not be published" }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun findNewest(resolver: ContentResolver, displayName: String): android.net.Uri? =
        resolver.query(
            downloadsCollection(),
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.DISPLAY_NAME} = ? AND " +
                "${MediaStore.Downloads.RELATIVE_PATH} = ?",
            arrayOf(displayName, BACKUP_DIRECTORY),
            "${MediaStore.Downloads.DATE_MODIFIED} DESC",
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            ContentUris.withAppendedId(downloadsCollection(), cursor.getLong(0))
        }

    @Suppress("DEPRECATION")
    private fun appVersionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun downloadsCollection() = MediaStore.Downloads.getContentUri(
        MediaStore.VOLUME_EXTERNAL_PRIMARY,
    )
    private val BACKUP_DIRECTORY = Environment.DIRECTORY_DOWNLOADS + "/Ringwise/"
}
