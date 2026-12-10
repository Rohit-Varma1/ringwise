package com.rohitvarma.ringwise.mobile.sync

import com.rohitvarma.ringwise.mobile.data.SyncConflictEntity
import java.time.Clock

sealed interface AutomaticSyncResult {
    data object NotActivated : AutomaticSyncResult

    data class Blocked(
        val conflictCount: Int,
        val invalidCount: Int,
        val uploadedCount: Int = 0,
        val downloadedAlarmCount: Int = 0,
        val downloadedDeletionCount: Int = 0,
    ) : AutomaticSyncResult

    data class Applied(
        val uploadedCount: Int,
        val downloadedAlarmCount: Int,
        val downloadedDeletionCount: Int,
    ) : AutomaticSyncResult
}

interface AutomaticSyncStateStore {
    suspend fun activatedAccountId(): String?
    suspend fun ringEnabledOnThisDevice(): Boolean
    suspend fun replacePendingConflicts(conflicts: List<SyncConflictEntity>)
}

fun interface AutomaticSyncGate {
    suspend fun withLock(block: suspend () -> AutomaticSyncResult): AutomaticSyncResult
}

/**
 * Runs one guarded ongoing-sync pass after the user has completed reviewed first sync.
 *
 * Conflicts and malformed cloud records stop the whole pass. Firestore rules reject a stale
 * atomic upload, while the shared mutation gate prevents a local edit from racing the reviewed
 * snapshot and cloud write.
 */
class AutomaticSyncExecutor(
    private val alarmCloud: AlarmCloudGateway,
    private val localStore: FirstSyncLocalStore,
    private val stateStore: AutomaticSyncStateStore,
    private val accountId: String,
    private val deviceId: String,
    private val clock: Clock = Clock.systemUTC(),
    /**
     * Alarms left out of this pass, both ways (like a conflicted alarm): one whose skip on this
     * phone hasn't reached the cloud yet. Its new version (a rotating alarm's next step) must not
     * get there before the skip, or another phone would advance the rotation again.
     */
    private val heldRecordIds: suspend () -> Set<String> = { emptySet() },
    private val gate: AutomaticSyncGate = object : AutomaticSyncGate {
        override suspend fun withLock(
            block: suspend () -> AutomaticSyncResult,
        ): AutomaticSyncResult = AlarmSyncMutationGate.withLock(block)
    },
) {
    suspend fun execute(): AutomaticSyncResult = gate.withLock {
        require(accountId.isNotBlank())
        require(deviceId.isNotBlank())
        if (stateStore.activatedAccountId() != accountId) {
            return@withLock AutomaticSyncResult.NotActivated
        }

        val restoredOntoDifferentInstall = localStore.bindInstallation(deviceId)
        if (restoredOntoDifferentInstall) {
            return@withLock AutomaticSyncResult.NotActivated
        }

        val local = localStore.snapshot()
        val localRecords = LocalSyncSnapshotBuilder.build(
            alarms = local.alarms,
            tombstones = local.tombstones,
            outbox = local.outbox,
            recordStates = local.recordStates,
        )
        val cloud = alarmCloud.fetchServerSnapshot()
        val prepared = FirstSyncPreparation.prepare(localRecords, cloud)
        val conflicts = FirstSyncConflictFactory.create(
            reviewed = prepared,
            localAlarms = local.alarms,
            localTombstones = local.tombstones,
            localOutbox = local.outbox,
            localRecordStates = local.recordStates,
            cloudSnapshot = cloud,
            detectedAt = clock.instant(),
        )
        stateStore.replacePendingConflicts(conflicts)
        if (prepared.rejectedCloudRecords.isNotEmpty()) {
            return@withLock AutomaticSyncResult.Blocked(
                conflictCount = conflicts.size,
                invalidCount = prepared.rejectedCloudRecords.size,
            )
        }

        // A conflict belongs to one alarm, not the whole account. Keep both copies of every
        // conflicted alarm untouched, while allowing unrelated verified changes to converge.
        // Read under the same lock a skip takes, so a skip can't land between this and the snapshot.
        val conflictRecordIds = conflicts.mapTo(hashSetOf(), SyncConflictEntity::recordId) + heldRecordIds()
        val applicable = if (conflictRecordIds.isEmpty()) {
            prepared
        } else {
            prepared.copy(
                preview = prepared.preview.copy(
                    entries = prepared.preview.entries.filterNot { it.recordId in conflictRecordIds },
                ),
            )
        }
        val plan = FirstSyncApplyPlanner.create(
            reviewed = applicable,
            localAlarms = local.alarms,
            localTombstones = local.tombstones,
            localOutbox = local.outbox,
            localRecordStates = local.recordStates,
            freshCloudSnapshot = cloud,
            deviceId = deviceId,
            clock = clock,
        )
        if (plan.uploads.isEmpty() && plan.localActions.isEmpty()) {
            return@withLock if (conflicts.isNotEmpty()) {
                AutomaticSyncResult.Blocked(
                    conflictCount = conflicts.size,
                    invalidCount = 0,
                )
            } else {
                AutomaticSyncResult.Applied(
                    uploadedCount = 0,
                    downloadedAlarmCount = 0,
                    downloadedDeletionCount = 0,
                )
            }
        }
        alarmCloud.writeAllAtomically(plan.uploads.map(FirstSyncUpload::record))
        val localResult = localStore.apply(
            plan = plan,
            ringEnabledOnThisDevice = stateStore.ringEnabledOnThisDevice(),
        )
        if (conflicts.isNotEmpty()) {
            AutomaticSyncResult.Blocked(
                conflictCount = conflicts.size,
                invalidCount = 0,
                uploadedCount = localResult.acknowledgedUploadCount,
                downloadedAlarmCount = localResult.downloadedAlarmCount,
                downloadedDeletionCount = localResult.downloadedDeletionCount,
            )
        } else {
            AutomaticSyncResult.Applied(
                uploadedCount = localResult.acknowledgedUploadCount,
                downloadedAlarmCount = localResult.downloadedAlarmCount,
                downloadedDeletionCount = localResult.downloadedDeletionCount,
            )
        }
    }
}
