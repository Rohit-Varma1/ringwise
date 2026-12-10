package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManifestTest {
    private val sha = "634f953c68200712323c9b004401a1361b5a015e5a3d924c94d21335b1c6bb71"

    private fun manifest(
        versionCode: String = "100134",
        versionName: String = "\"0.2.31-dev\"",
        downloadUrl: String = "\"https://pub-example.r2.dev/releases/ringwise/v0.2.31-dev.abc1234/Ringwise-v0.2.31-dev.abc1234-PHONE.apk\"",
        sha256: String = "\"$sha\"",
    ) = """
        {
          "versionCode": $versionCode,
          "versionName": $versionName,
          "commit": "abc1234",
          "downloadUrl": $downloadUrl,
          "sha256": $sha256
        }
    """.trimIndent()

    @Test
    fun parsesNewerPhoneBuild() {
        val result = AppUpdateManifest.parse(manifest(), installedVersionCode = 100_133)
        assertEquals(
            AppUpdateCheckResult.Available(
                AppUpdateInfo(
                    versionCode = 100_134,
                    versionName = "0.2.31-dev",
                    commit = "abc1234",
                    downloadUrl = "https://pub-example.r2.dev/releases/ringwise/v0.2.31-dev.abc1234/" +
                        "Ringwise-v0.2.31-dev.abc1234-PHONE.apk",
                    sha256 = sha,
                ),
            ),
            result,
        )
    }

    @Test
    fun sameOrOlderBuildIsUpToDate() {
        assertEquals(
            AppUpdateCheckResult.UpToDate("0.2.31-dev"),
            AppUpdateManifest.parse(manifest(), installedVersionCode = 100_134),
        )
        // A local development build ahead of the website is not offered a downgrade.
        assertEquals(
            AppUpdateCheckResult.UpToDate("0.2.31-dev"),
            AppUpdateManifest.parse(manifest(), installedVersionCode = 100_200),
        )
    }

    @Test
    fun watchBandCodeIsNeverAnUpdate() {
        // Watch builds use codes below the phone band, e.g. 20058 for Watch 0.1.57-dev.
        assertFalse(AppUpdateManifest.isNewer(publishedVersionCode = 20_058, installedVersionCode = 0))
        assertTrue(
            AppUpdateManifest.parse(manifest(versionCode = "20058"), installedVersionCode = 100_133)
                is AppUpdateCheckResult.Failed,
        )
    }

    @Test
    fun comparesPhoneCodesNumerically() {
        assertTrue(AppUpdateManifest.isNewer(publishedVersionCode = 100_134, installedVersionCode = 100_133))
        assertTrue(AppUpdateManifest.isNewer(publishedVersionCode = 1_000_000, installedVersionCode = 999_999))
        assertFalse(AppUpdateManifest.isNewer(publishedVersionCode = 100_133, installedVersionCode = 100_133))
        assertFalse(AppUpdateManifest.isNewer(publishedVersionCode = 100_110, installedVersionCode = 100_133))
    }

    @Test
    fun rejectsIncompleteOrUnsafeManifests() {
        listOf(
            manifest(versionCode = "\"100134\""),
            manifest(versionCode = "100134.5"),
            manifest(versionName = "\"  \""),
            manifest(downloadUrl = "\"http://pub-example.r2.dev/Ringwise.apk\""),
            manifest(sha256 = "\"abc123\""),
            "not json",
            "[1, 2]",
        ).forEach { json ->
            assertTrue(json, AppUpdateManifest.parse(json, installedVersionCode = 100_133) is AppUpdateCheckResult.Failed)
        }
    }

    @Test
    fun acceptsUppercaseChecksumAndExtraFields() {
        val json = manifest(sha256 = "\"${sha.uppercase()}\"").replace("{", "{\n  \"notes\": \"ignored\",")
        val result = AppUpdateManifest.parse(json, installedVersionCode = 100_133)
        assertEquals(sha, (result as AppUpdateCheckResult.Available).update.sha256)
    }

    @Test
    fun missingManifestIsNotPublishedRatherThanAnError() {
        assertEquals(
            AppUpdateCheckResult.NotPublished,
            AppUpdateManifest.classifyResponse(404, "text/html", null, installedVersionCode = 100_133),
        )
        // Cloudflare Pages answers a missing file with the homepage and HTTP 200.
        assertEquals(
            AppUpdateCheckResult.NotPublished,
            AppUpdateManifest.classifyResponse(
                200,
                "text/html; charset=utf-8",
                "<!DOCTYPE html><html></html>",
                installedVersionCode = 100_133,
            ),
        )
        assertEquals(
            AppUpdateCheckResult.NotPublished,
            AppUpdateManifest.classifyResponse(200, null, "\n <!DOCTYPE html>", installedVersionCode = 100_133),
        )
    }

    @Test
    fun serverErrorsFailAndJsonResponsesAreParsed() {
        assertTrue(
            AppUpdateManifest.classifyResponse(503, null, null, installedVersionCode = 100_133)
                is AppUpdateCheckResult.Failed,
        )
        assertTrue(
            AppUpdateManifest.classifyResponse(200, "application/json", manifest(), installedVersionCode = 100_133)
                is AppUpdateCheckResult.Available,
        )
    }

    @Test
    fun notifiesOncePerNewerVersion() {
        assertTrue(AppUpdatePolicy.shouldNotify(100_134, installedVersionCode = 100_133, lastNotifiedVersionCode = 0))
        // Already notified for this version: stay quiet on later daily checks.
        assertFalse(AppUpdatePolicy.shouldNotify(100_134, installedVersionCode = 100_133, lastNotifiedVersionCode = 100_134))
        // A later build notifies again.
        assertTrue(AppUpdatePolicy.shouldNotify(100_135, installedVersionCode = 100_133, lastNotifiedVersionCode = 100_134))
        // Installed, or a Watch-band code: never.
        assertFalse(AppUpdatePolicy.shouldNotify(100_134, installedVersionCode = 100_134, lastNotifiedVersionCode = 0))
        assertFalse(AppUpdatePolicy.shouldNotify(20_058, installedVersionCode = 0, lastNotifiedVersionCode = 0))
    }

    @Test
    fun silentCheckRunsDailyAndRetriesFailuresHourly() {
        val hour = 60L * 60 * 1_000
        val now = 1_000L * hour
        assertTrue(AppUpdatePolicy.silentCheckDue(lastCheckedAtMillis = 0, lastAttemptAtMillis = 0, nowMillis = now))
        assertFalse(AppUpdatePolicy.silentCheckDue(now - 23 * hour, now - 23 * hour, now))
        assertTrue(AppUpdatePolicy.silentCheckDue(now - 24 * hour, now - 24 * hour, now))
        // The last success was long ago, but a failed attempt just happened.
        assertFalse(AppUpdatePolicy.silentCheckDue(now - 48 * hour, now - hour / 2, now))
        assertTrue(AppUpdatePolicy.silentCheckDue(now - 48 * hour, now - hour, now))
        // A clock set backwards does not postpone checks.
        assertTrue(AppUpdatePolicy.silentCheckDue(now + hour, now + hour, now))
    }
}
