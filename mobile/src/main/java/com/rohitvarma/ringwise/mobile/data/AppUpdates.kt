package com.rohitvarma.ringwise.mobile.data

import android.content.Context
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/** A newer phone build published on the Rohit Downloads website. */
data class AppUpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val commit: String,
    val downloadUrl: String,
    val sha256: String,
)

sealed interface AppUpdateCheckResult {
    data class Available(val update: AppUpdateInfo) : AppUpdateCheckResult

    /** The website's build is the installed one, or older (local development builds). */
    data class UpToDate(val latestVersionName: String) : AppUpdateCheckResult

    /** No manifest yet: HTTP 404, or Cloudflare Pages answering a missing file with the homepage. */
    data object NotPublished : AppUpdateCheckResult

    data class Failed(val reason: String) : AppUpdateCheckResult
}

/**
 * Reads `ringwise-latest.json` (`{versionCode, versionName, commit, downloadUrl, sha256}`).
 *
 * Only phone builds are published there. Phone version codes live in the protected band at or
 * above [PHONE_VERSION_CODE_FLOOR]; Watch codes sit below it, so a manifest carrying a Watch code
 * is rejected rather than compared against the phone's own code.
 */
object AppUpdateManifest {
    const val PHONE_VERSION_CODE_FLOOR = 100_000L

    private val json = Json { ignoreUnknownKeys = true }
    private val sha256Pattern = Regex("^[0-9a-f]{64}$")

    fun classifyResponse(
        httpStatus: Int,
        contentType: String?,
        body: String?,
        installedVersionCode: Long,
    ): AppUpdateCheckResult = when {
        httpStatus == HttpURLConnection.HTTP_NOT_FOUND -> AppUpdateCheckResult.NotPublished
        httpStatus !in 200..299 -> AppUpdateCheckResult.Failed("Rohit Downloads returned HTTP $httpStatus")
        looksLikeHtml(contentType, body) -> AppUpdateCheckResult.NotPublished
        else -> parse(body.orEmpty(), installedVersionCode)
    }

    fun parse(manifest: String, installedVersionCode: Long): AppUpdateCheckResult {
        val root = runCatching { json.parseToJsonElement(manifest).jsonObject }.getOrNull()
            ?: return AppUpdateCheckResult.Failed("The update manifest is not valid JSON")
        val versionCode = (root["versionCode"] as? JsonPrimitive)
            ?.takeUnless(JsonPrimitive::isString)
            ?.longOrNull
            ?: return invalid("versionCode")
        if (versionCode < PHONE_VERSION_CODE_FLOOR) {
            return AppUpdateCheckResult.Failed("The update manifest does not describe a phone build")
        }
        val versionName = root.text("versionName") ?: return invalid("versionName")
        if (!isNewer(versionCode, installedVersionCode)) {
            return AppUpdateCheckResult.UpToDate(versionName)
        }
        val downloadUrl = root.text("downloadUrl")
            ?.takeIf { it.startsWith("https://") }
            ?: return invalid("downloadUrl")
        val sha256 = root.text("sha256")
            ?.lowercase(Locale.ROOT)
            ?.takeIf(sha256Pattern::matches)
            ?: return invalid("sha256")
        return AppUpdateCheckResult.Available(
            AppUpdateInfo(
                versionCode = versionCode,
                versionName = versionName,
                commit = root.text("commit").orEmpty(),
                downloadUrl = downloadUrl,
                sha256 = sha256,
            ),
        )
    }

    /** Only a strictly higher phone code is an update; Watch-band codes never are. */
    fun isNewer(publishedVersionCode: Long, installedVersionCode: Long): Boolean =
        publishedVersionCode >= PHONE_VERSION_CODE_FLOOR && publishedVersionCode > installedVersionCode

    private fun looksLikeHtml(contentType: String?, body: String?): Boolean =
        contentType?.lowercase(Locale.ROOT)?.contains("html") == true ||
            body?.trimStart()?.startsWith("<") == true

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content?.trim()?.takeIf(String::isNotEmpty)

    private fun invalid(field: String) =
        AppUpdateCheckResult.Failed("The update manifest has no valid $field")
}

/** Fetches the manifest. Call off the main thread; never from a ringing or scheduling path. */
class AppUpdateChecker(private val manifestUrl: String) {
    fun check(installedVersionCode: Long): AppUpdateCheckResult = runCatching {
        val connection = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            requestMethod = "GET"
            useCaches = false
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "Ringwise update checker")
        }
        try {
            val status = connection.responseCode
            val body = if (status in 200..299) connection.inputStream.use(::readCapped) else null
            AppUpdateManifest.classifyResponse(status, connection.contentType, body, installedVersionCode)
        } finally {
            connection.disconnect()
        }
    }.getOrElse { error ->
        AppUpdateCheckResult.Failed(error.message?.take(140) ?: error.javaClass.simpleName)
    }

    private fun readCapped(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            check(total <= MAX_MANIFEST_BYTES) { "The update manifest is too large" }
            output.write(buffer, 0, read)
        }
        return output.toByteArray().decodeToString()
    }

    companion object {
        private const val TIMEOUT_MS = 8_000
        private const val MAX_MANIFEST_BYTES = 64 * 1024
    }
}

object AppUpdatePolicy {
    const val SILENT_CHECK_INTERVAL_MILLIS = 24L * 60 * 60 * 1_000
    const val SILENT_RETRY_INTERVAL_MILLIS = 60L * 60 * 1_000

    /** Due once a day; a clock moved backwards also makes it due instead of waiting days. */
    fun silentCheckDue(lastCheckedAtMillis: Long, lastAttemptAtMillis: Long, nowMillis: Long): Boolean =
        elapsedAtLeast(lastCheckedAtMillis, nowMillis, SILENT_CHECK_INTERVAL_MILLIS) &&
            elapsedAtLeast(lastAttemptAtMillis, nowMillis, SILENT_RETRY_INTERVAL_MILLIS)

    /** Notify once per newer version; a later, higher version notifies again. */
    fun shouldNotify(
        publishedVersionCode: Long,
        installedVersionCode: Long,
        lastNotifiedVersionCode: Long,
    ): Boolean =
        AppUpdateManifest.isNewer(publishedVersionCode, installedVersionCode) &&
            publishedVersionCode > lastNotifiedVersionCode

    private fun elapsedAtLeast(sinceMillis: Long, nowMillis: Long, intervalMillis: Long): Boolean =
        sinceMillis <= 0L || nowMillis < sinceMillis || nowMillis - sinceMillis >= intervalMillis
}

class AppUpdatePreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    fun lastCheckedAt(): Long = preferences.getLong(KEY_LAST_CHECKED_AT, 0L)

    fun lastAttemptAt(): Long = preferences.getLong(KEY_LAST_ATTEMPT_AT, 0L)

    fun markAttempted(now: Long = System.currentTimeMillis()) {
        preferences.edit().putLong(KEY_LAST_ATTEMPT_AT, now).apply()
    }

    fun markChecked(now: Long = System.currentTimeMillis()) {
        preferences.edit().putLong(KEY_LAST_CHECKED_AT, now).apply()
    }

    /** The saved update, dropped once the installed build has caught up with it. */
    fun cachedUpdate(installedVersionCode: Long): AppUpdateInfo? {
        val versionCode = preferences.getLong(KEY_VERSION_CODE, 0L)
        if (!AppUpdateManifest.isNewer(versionCode, installedVersionCode)) return null
        return AppUpdateInfo(
            versionCode = versionCode,
            versionName = preferences.getString(KEY_VERSION_NAME, null) ?: return null,
            commit = preferences.getString(KEY_COMMIT, null).orEmpty(),
            downloadUrl = preferences.getString(KEY_DOWNLOAD_URL, null) ?: return null,
            sha256 = preferences.getString(KEY_SHA256, null) ?: return null,
        )
    }

    fun saveUpdate(update: AppUpdateInfo?) {
        val editor = preferences.edit()
        if (update == null) {
            editor.remove(KEY_VERSION_CODE)
                .remove(KEY_VERSION_NAME)
                .remove(KEY_COMMIT)
                .remove(KEY_DOWNLOAD_URL)
                .remove(KEY_SHA256)
        } else {
            editor.putLong(KEY_VERSION_CODE, update.versionCode)
                .putString(KEY_VERSION_NAME, update.versionName)
                .putString(KEY_COMMIT, update.commit)
                .putString(KEY_DOWNLOAD_URL, update.downloadUrl)
                .putString(KEY_SHA256, update.sha256)
        }
        editor.apply()
    }

    /** "Not now" on the home banner hides that one version; Settings still offers it. */
    fun bannerDismissedVersionCode(): Long = preferences.getLong(KEY_BANNER_DISMISSED_CODE, 0L)

    fun dismissBanner(versionCode: Long) {
        preferences.edit().putLong(KEY_BANNER_DISMISSED_CODE, versionCode).apply()
    }

    fun notificationsEnabled(): Boolean = preferences.getBoolean(KEY_NOTIFICATIONS_ENABLED, true)

    fun setNotificationsEnabled(enabled: Boolean) {
        preferences.edit().putBoolean(KEY_NOTIFICATIONS_ENABLED, enabled).apply()
    }

    fun notifiedVersionCode(): Long = preferences.getLong(KEY_NOTIFIED_CODE, 0L)

    fun markNotified(versionCode: Long) {
        preferences.edit().putLong(KEY_NOTIFIED_CODE, versionCode).apply()
    }

    private companion object {
        const val PREFERENCES_NAME = "app_update_check"
        const val KEY_LAST_CHECKED_AT = "last_checked_at"
        const val KEY_LAST_ATTEMPT_AT = "last_attempt_at"
        const val KEY_VERSION_CODE = "update_version_code"
        const val KEY_VERSION_NAME = "update_version_name"
        const val KEY_COMMIT = "update_commit"
        const val KEY_DOWNLOAD_URL = "update_download_url"
        const val KEY_SHA256 = "update_sha256"
        const val KEY_BANNER_DISMISSED_CODE = "banner_dismissed_version_code"
        const val KEY_NOTIFICATIONS_ENABLED = "notifications_enabled"
        const val KEY_NOTIFIED_CODE = "notified_version_code"
    }
}
