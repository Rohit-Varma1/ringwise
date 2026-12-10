package com.rohitvarma.ringwise.mobile

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun isAutomaticCloudSyncActive(
    featureEnabled: Boolean,
    currentAccountId: String?,
    configuredAccountId: String?,
): Boolean = featureEnabled && !currentAccountId.isNullOrBlank() &&
    currentAccountId == configuredAccountId

internal enum class HomeCloudNotice { SIGNED_OUT, SETUP_REQUIRED }

internal fun homeCloudNotice(
    accountConnected: Boolean,
    automaticSyncEnabled: Boolean,
    accountStateKnown: Boolean = true,
): HomeCloudNotice? = when {
    !accountStateKnown -> null
    !accountConnected -> HomeCloudNotice.SIGNED_OUT
    !automaticSyncEnabled -> HomeCloudNotice.SETUP_REQUIRED
    else -> null
}

internal fun syncBadgeLabel(
    automaticSyncEnabled: Boolean,
    accountConnected: Boolean,
    busy: Boolean,
    pendingChangeCount: Int,
    pendingConflictCount: Int,
    lastSuccessfulSyncAtEpochMilli: Long?,
    accountStateKnown: Boolean = true,
): String = when {
    !accountStateKnown -> "CHECKING"
    busy && !accountConnected -> "CONNECTING"
    busy -> "SYNCING"
    !accountConnected -> "SIGNED OUT"
    pendingConflictCount > 0 -> "ATTENTION"
    pendingChangeCount > 0 -> "WAITING"
    automaticSyncEnabled && lastSuccessfulSyncAtEpochMilli != null -> "UP TO DATE"
    automaticSyncEnabled -> "CONNECTED"
    else -> "SETUP"
}

internal fun formatLastSuccessfulCloudSync(
    syncedAtEpochMilli: Long,
    now: Instant = Instant.now(),
    zoneId: ZoneId = ZoneId.systemDefault(),
): String {
    val syncedAt = Instant.ofEpochMilli(syncedAtEpochMilli).atZone(zoneId)
    val today = now.atZone(zoneId).toLocalDate()
    val dateLabel = when (syncedAt.toLocalDate()) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> syncedAt.format(
            if (syncedAt.year == today.year) SYNC_DATE_FORMAT else SYNC_DATE_WITH_YEAR_FORMAT,
        )
    }
    return "Last successful cloud sync: $dateLabel at ${syncedAt.format(SYNC_TIME_FORMAT)}"
}

private val SYNC_TIME_FORMAT = DateTimeFormatter.ofPattern("h:mm:ss a")
private val SYNC_DATE_FORMAT = DateTimeFormatter.ofPattern("MMM d")
private val SYNC_DATE_WITH_YEAR_FORMAT = DateTimeFormatter.ofPattern("MMM d, yyyy")
