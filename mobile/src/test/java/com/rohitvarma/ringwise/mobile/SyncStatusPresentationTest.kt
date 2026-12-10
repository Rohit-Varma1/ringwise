package com.rohitvarma.ringwise.mobile

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncStatusPresentationTest {
    @Test
    fun startupWaitsForAuthenticationBeforeDeclaringTheUserSignedOut() {
        assertNull(homeCloudNotice(false, false, accountStateKnown = false))
        assertEquals("CHECKING", syncBadgeLabel(false, false, false, 0, 0, null,
            accountStateKnown = false))
        assertEquals(HomeCloudNotice.SIGNED_OUT,
            homeCloudNotice(false, false, accountStateKnown = true))
        assertNull(homeCloudNotice(true, true, accountStateKnown = true))
    }

    @Test
    fun missingAccountsNeverActivateSyncEvenWhenBothIdsAreNull() {
        assertFalse(isAutomaticCloudSyncActive(true, null, null))
        assertFalse(isAutomaticCloudSyncActive(true, null, "previous-account"))
        assertFalse(isAutomaticCloudSyncActive(true, "", ""))
    }

    @Test
    fun syncRequiresTheCurrentAccountToMatchCompletedSetup() {
        assertFalse(isAutomaticCloudSyncActive(true, "current", null))
        assertFalse(isAutomaticCloudSyncActive(true, "current", "previous"))
        assertFalse(isAutomaticCloudSyncActive(false, "current", "current"))
        assertTrue(isAutomaticCloudSyncActive(true, "current", "current"))
    }

    @Test
    fun homeNoticeFollowsSignInSetupAndSignOutTransitions() {
        assertEquals(HomeCloudNotice.SIGNED_OUT, homeCloudNotice(false, false))
        assertEquals(HomeCloudNotice.SETUP_REQUIRED, homeCloudNotice(true, false))
        assertNull(homeCloudNotice(true, true))
        // Stale sync metadata cannot hide a lost login.
        assertEquals(HomeCloudNotice.SIGNED_OUT, homeCloudNotice(false, true))
    }

    @Test
    fun signedOutBadgeOverridesStoredSuccessOutboxAndConflicts() {
        assertEquals("SIGNED OUT", syncBadgeLabel(true, false, false, 1, 2, 1L))
        assertEquals("SIGNED OUT", syncBadgeLabel(false, false, false, 0, 0, null))
        assertEquals("CONNECTING", syncBadgeLabel(false, false, true, 1, 2, 1L))
    }

    @Test
    fun badgeOnlyClaimsUpToDateAfterSuccessfulSync() {
        assertEquals(
            "CONNECTED",
            syncBadgeLabel(
                automaticSyncEnabled = true,
                accountConnected = true,
                busy = false,
                pendingChangeCount = 0,
                pendingConflictCount = 0,
                lastSuccessfulSyncAtEpochMilli = null,
            ),
        )
        assertEquals(
            "UP TO DATE",
            syncBadgeLabel(
                automaticSyncEnabled = true,
                accountConnected = true,
                busy = false,
                pendingChangeCount = 0,
                pendingConflictCount = 0,
                lastSuccessfulSyncAtEpochMilli = 1L,
            ),
        )
    }

    @Test
    fun conflictAndOutboxStatesOverrideSuccessBadge() {
        assertEquals(
            "ATTENTION",
            syncBadgeLabel(true, true, false, 0, 2, 1L),
        )
        assertEquals(
            "WAITING",
            syncBadgeLabel(true, true, false, 1, 0, 1L),
        )
        assertEquals(
            "SYNCING",
            syncBadgeLabel(true, true, true, 1, 2, 1L),
        )
    }

    @Test
    fun successfulSyncTimeUsesDeviceDayAndIncludesSeconds() {
        val zone = ZoneId.of("America/New_York")
        assertEquals(
            "Last successful cloud sync: Today at 9:52:17 PM",
            formatLastSuccessfulCloudSync(
                syncedAtEpochMilli = Instant.parse("2026-08-13T01:52:17Z").toEpochMilli(),
                now = Instant.parse("2026-08-13T02:00:00Z"),
                zoneId = zone,
            ),
        )
        assertEquals(
            "Last successful cloud sync: Yesterday at 9:52:17 PM",
            formatLastSuccessfulCloudSync(
                syncedAtEpochMilli = Instant.parse("2026-08-13T01:52:17Z").toEpochMilli(),
                now = Instant.parse("2026-08-14T02:00:00Z"),
                zoneId = zone,
            ),
        )
    }
}
