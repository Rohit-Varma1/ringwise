package com.rohitvarma.ringwise.mobile.sync

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.rohitvarma.ringwise.mobile.data.AutomaticAlarmBackup
import com.rohitvarma.ringwise.mobile.data.CloudSyncFeature
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

object AutomaticSyncRuntime {
    suspend fun syncNow(
        context: Context,
        clock: Clock = Clock.systemUTC(),
    ): AutomaticSyncResult = try {
        execute(context, clock).also { result ->
            CloudConnectionDiagnostics.record(CloudConnectionStep.AUTOMATIC_SYNC, when (result) {
                AutomaticSyncResult.NotActivated -> CloudConnectionOutcome.NOT_CONFIGURED
                is AutomaticSyncResult.Blocked -> CloudConnectionOutcome.NEEDS_REVIEW
                is AutomaticSyncResult.Applied -> CloudConnectionOutcome.SUCCEEDED
            })
        }
    } catch (error: Exception) {
        CloudConnectionDiagnostics.record(CloudConnectionStep.AUTOMATIC_SYNC,
            if (error is CancellationException) CloudConnectionOutcome.CANCELED else CloudConnectionOutcome.FAILED,
            error)
        throw error
    }

    private suspend fun execute(
        context: Context,
        clock: Clock,
    ): AutomaticSyncResult {
        if (!CloudSyncFeature.AUTOMATIC_SYNC_ENABLED) {
            return AutomaticSyncResult.NotActivated
        }
        val applicationContext = context.applicationContext
        val database = AlarmRuntime.database(applicationContext)
        // Another phone's skip or move applied here before the app stopped, before its alarm was
        // re-armed: re-arm it now, before anything that needs the network (an offline phone too).
        // Never throws.
        RingChangeSync.reconcileIfPending(database, RingChangeSync.reconcileFor(applicationContext, clock))
        val user = FirebaseAuth.getInstance().currentUser
            ?: return AutomaticSyncResult.NotActivated
        val syncDao = database.syncDao()
        val deviceId = InstallIdentity(applicationContext).id()
        // This phone's own skips and moves go up before its alarms (see sendRingChangesThenSyncAlarms),
        // when the ring-change sync is on for this account: the alarm sync below will run (not
        // NotActivated) for it, on this install (not a backup restored from another phone).
        val sendRingChangesFirst = syncDao.automaticSyncAccountId() == user.uid &&
            syncDao.boundInstallationId() == deviceId
        val sendRingChanges: suspend () -> Unit = {
            RingChangeSync.sendPendingSafely(applicationContext, user.uid, clock)
        }
        val result = sendRingChangesThenSyncAlarms(
            sendRingChanges = sendRingChanges.takeIf { sendRingChangesFirst },
        ) {
            AutomaticSyncExecutor(
                alarmCloud = FirestoreAlarmCloudGateway(
                    firestore = FirebaseFirestore.getInstance(),
                    userId = user.uid,
                ),
                localStore = FirstSyncLocalApplier(database),
                stateStore = RoomAutomaticSyncStateStore(database),
                accountId = user.uid,
                deviceId = deviceId,
                heldRecordIds = { if (sendRingChangesFirst) unsentSkips(database, clock) else emptySet() },
            ).execute()
        }

        when (result) {
            AutomaticSyncResult.NotActivated -> Unit
            is AutomaticSyncResult.Blocked -> {
                syncDao.setAutomaticSyncStatus(
                    when {
                        result.invalidCount > 0 ->
                            "Automatic sync stopped safely: ${result.invalidCount} invalid cloud record(s)."
                        result.uploadedCount > 0 ||
                            result.downloadedAlarmCount > 0 ||
                            result.downloadedDeletionCount > 0 ->
                            "Safe changes synced: ${result.uploadedCount} uploaded, " +
                                "${result.downloadedAlarmCount} downloaded, " +
                                "${result.downloadedDeletionCount} deletions applied. " +
                                "${result.conflictCount} conflict(s) still need your choice."
                        else ->
                            "Automatic sync paused: ${result.conflictCount} alarm conflict(s) need review."
                    },
                )
                if (
                    result.uploadedCount > 0 ||
                    result.downloadedAlarmCount > 0 ||
                    result.downloadedDeletionCount > 0
                ) {
                    syncDao.setAutomaticSyncLastChangeStatus(
                        "Last safe changes synced: ${result.uploadedCount} uploaded, " +
                            "${result.downloadedAlarmCount} downloaded, " +
                            "${result.downloadedDeletionCount} deletions applied.",
                    )
                    // Downloads are armed below, after the skips and moves that came with them.
                    if (!result.downloadedChanges) {
                        AutomaticAlarmBackup.writeSafely(applicationContext)
                    }
                }
            }
            is AutomaticSyncResult.Applied -> {
                syncDao.markAutomaticSyncSuccessful(clock.millis())
                syncDao.setAutomaticSyncStatus(
                    "Cloud checked safely. No local changes are waiting to sync.",
                )
                if (
                    result.uploadedCount > 0 ||
                    result.downloadedAlarmCount > 0 ||
                    result.downloadedDeletionCount > 0
                ) {
                    syncDao.setAutomaticSyncLastChangeStatus(
                        "Last change synced safely: ${result.uploadedCount} uploaded, " +
                            "${result.downloadedAlarmCount} downloaded, " +
                            "${result.downloadedDeletionCount} deletions applied.",
                    )
                }
                // Downloads are armed below, after the skips and moves that came with them.
                if (!result.downloadedChanges) {
                    AutomaticAlarmBackup.writeSafely(applicationContext)
                }
            }
        }
        // Skips and moves shared with the account's other phones, after the alarms they belong to.
        // Only for the account this phone's cloud sync is switched on for.
        val ringChangesOn = result !is AutomaticSyncResult.NotActivated &&
            syncDao.automaticSyncAccountId() == user.uid
        val runRingChanges: suspend (Boolean) -> Boolean = { reconcileAnyway ->
            RingChangeSync.runSafely(applicationContext, user.uid, clock, reconcileAnyway)
        }
        reconcileAfterSync(
            downloaded = result.downloadedChanges,
            ringChanges = runRingChanges.takeIf { ringChangesOn },
            reconcile = { AlarmRuntime.reconciler(applicationContext).reconcile() },
        )
        try {
            RingingDeviceWarningCoordinator.check(
                context = applicationContext,
                userId = user.uid,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Device-ring warnings must never block or roll back alarm synchronization.
        }
        return result
    }

    /**
     * Sends this phone's own waiting skips and moves ([sendRingChanges]; null: the ring-change sync
     * is off for this account), then runs the alarm sync ([syncAlarms]). A skip of a rotating alarm
     * advances the rotation and makes a new alarm revision: if the revision reached the cloud first,
     * another phone could download it without the skip, prepare the ring that was already used up
     * and advance the rotation a second time. The send never throws; if it takes longer than
     * [sendTimeoutMillis] (a slow network) the alarm sync goes ahead anyway, and what wasn't sent
     * goes out with the ring-change sync after it.
     */
    internal suspend fun <T> sendRingChangesThenSyncAlarms(
        sendRingChanges: (suspend () -> Unit)?,
        sendTimeoutMillis: Long = RING_CHANGES_SEND_TIMEOUT_MILLIS,
        syncAlarms: suspend () -> T,
    ): T {
        if (sendRingChanges != null) withTimeoutOrNull(sendTimeoutMillis) { sendRingChanges() }
        return syncAlarms()
    }

    /**
     * Arms what one alarm sync pass brought, with the skips and moves of the same rings imported
     * first, in one reconcile. Reconciling between the two would prepare a ring another phone
     * already skipped: for a rotating alarm that advances the rotation a second time (the skipping
     * phone already advanced it for that ring), so the next ring got the wrong step.
     *
     * [ringChanges] runs the ring-change sync (null: not on for this account), asked to re-arm
     * even if it applies nothing when [downloaded], and says whether it re-armed. If it didn't (it
     * failed, timed out or is off), downloads are armed here anyway.
     */
    internal suspend fun reconcileAfterSync(
        downloaded: Boolean,
        ringChanges: (suspend (reconcileAnyway: Boolean) -> Boolean)?,
        reconcile: suspend () -> Unit,
        ringChangesTimeoutMillis: Long = RING_CHANGES_BEFORE_ARMING_TIMEOUT_MILLIS,
    ) {
        val reconciled = if (ringChanges == null) {
            false
        } else if (downloaded) {
            // Downloaded alarms wait for the ring-change sync to be armed: never for long.
            withTimeoutOrNull(ringChangesTimeoutMillis) { ringChanges(true) } ?: false
        } else {
            ringChanges(false)
        }
        if (downloaded && !reconciled) reconcile()
    }

    /**
     * Alarms whose current version came with a skip made here that hasn't reached the cloud: that
     * version waits for its skip (see AutomaticSyncExecutor.heldRecordIds), however long the skip
     * takes, so no phone gets a rotating alarm's next step without the skip that made it. A skip
     * older than a day stops holding (a safety valve: a skip the cloud keeps refusing must not stop
     * the alarm syncing for ever).
     */
    internal suspend fun unsentSkips(database: com.rohitvarma.ringwise.mobile.data.AlarmDatabase, clock: Clock): Set<String> = try {
        val since = clock.millis() - 24 * 3600_000L
        val revisions = database.alarmDao().getAll().associate { it.alarm.id to it.alarm.revision }
        database.ringChangeDao().getAll()
            .filter {
                it.pendingPush && it.kind == com.rohitvarma.ringwise.mobile.data.RingChangeEntity.SKIP &&
                    it.changedAtEpochMilli > since && revisions[it.alarmId]?.let { r -> r >= it.alarmRevision } == true
            }
            .mapTo(hashSetOf()) { it.alarmId }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptySet()
    }

    private const val RING_CHANGES_BEFORE_ARMING_TIMEOUT_MILLIS = 30_000L
    private const val RING_CHANGES_SEND_TIMEOUT_MILLIS = 20_000L
}

/** This pass brought another phone's alarm edits or deletions, which need arming. */
internal val AutomaticSyncResult.downloadedChanges: Boolean
    get() = when (this) {
        AutomaticSyncResult.NotActivated -> false
        is AutomaticSyncResult.Blocked -> downloadedAlarmCount > 0 || downloadedDeletionCount > 0
        is AutomaticSyncResult.Applied -> downloadedAlarmCount > 0 || downloadedDeletionCount > 0
    }
