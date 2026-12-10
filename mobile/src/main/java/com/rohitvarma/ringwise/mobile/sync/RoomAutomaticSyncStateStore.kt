package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.SyncConflictEntity

class RoomAutomaticSyncStateStore(
    private val database: AlarmDatabase,
) : AutomaticSyncStateStore {
    override suspend fun activatedAccountId(): String? =
        database.syncDao().automaticSyncAccountId()

    override suspend fun ringEnabledOnThisDevice(): Boolean =
        database.syncDao().isRingEnabledOnThisDevice()

    override suspend fun replacePendingConflicts(conflicts: List<SyncConflictEntity>) {
        database.syncDao().replacePendingConflicts(conflicts)
    }
}
