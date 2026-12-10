package com.rohitvarma.ringwise.mobile.remote

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.messaging.FirebaseMessaging
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.sync.awaitResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

/**
 * The phone's half of the web remote control. Only the phone that rings (and is signed in to
 * cloud sync) takes part: it publishes its state, registers for wake pushes and answers commands.
 * Phones with ringing off stay out of it, so a command always lands on the phone that rings.
 */
object RemoteControl {
    private const val TAG = "RingwiseRemote"
    private const val PREFERENCES = "remote_control"
    private const val KEY_PUSHED_TOKEN = "pushed_token"
    private const val KEY_PUSHED_ACCOUNT = "pushed_account"
    private const val KEY_STARTED = "started_commands"
    private const val KEY_PUSH_CHECKED_AT = "push_checked_at"

    /** A burst of changes (a skip reconciles several times) publishes once. */
    private const val PUBLISH_DEBOUNCE_MILLIS = 1_500L

    /** Without a deadline (the 15-minute worker), how long the command query may take. */
    private const val DEFAULT_QUERY_MILLIS = 30_000L

    /** The push address is rewritten from scratch at most this often, even when unchanged. */
    private const val PUSH_RECHECK_MILLIS = 6 * 60 * 60 * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val processLock = Mutex()
    private var pendingPublish: Job? = null

    /** The signed-in account, when this phone is the one that rings; otherwise null. */
    suspend fun activeAccount(context: Context): String? {
        val user = FirebaseAuth.getInstance().currentUser ?: return null
        val syncDao = AlarmRuntime.database(context).syncDao()
        if (syncDao.automaticSyncAccountId() != user.uid) return null
        if (!syncDao.isRingEnabledOnThisDevice()) return null
        return user.uid
    }

    /** Publishes the phone's state soon, once, after the current burst of changes. */
    fun requestPublish(context: Context, reason: String) {
        val app = context.applicationContext
        synchronized(this) {
            pendingPublish?.cancel()
            pendingPublish = scope.launch {
                delay(PUBLISH_DEBOUNCE_MILLIS)
                runCatching {
                    val account = activeAccount(app) ?: return@launch
                    RemoteStatePublisher(app).publish(account, reason)
                    ensurePushTokenSafely(app, account)
                    RemoteAlerts.reconcileSoon(app)
                }.onFailure { error ->
                    if (error !is CancellationException) Log.w(TAG, "State publish ($reason) failed", error)
                }
            }
        }
    }

    /**
     * Answers every pending command, oldest first, then publishes fresh state. Called from a wake
     * push (with [deadlineElapsed], an elapsedRealtime the work must start within), the 15-minute
     * sync and when the app opens.
     *
     * Once a command is started it is finished and answered even if the caller's time runs out,
     * and it is noted on the phone first: if the answer still never reaches Firestore, the next
     * pass answers "may already have been applied" rather than claiming nothing changed.
     */
    suspend fun processPending(context: Context, reason: String, deadlineElapsed: Long? = null): Int {
        val app = context.applicationContext
        val account = activeAccount(app) ?: return 0
        fun remaining(): Long = deadlineElapsed?.let { it - SystemClock.elapsedRealtime() } ?: DEFAULT_QUERY_MILLIS
        // A pass already running answers everything it finds; waiting longer than our time for
        // it would only leave this pass with no time to act.
        val locked = withTimeoutOrNull(remaining().coerceAtLeast(1)) { processLock.lock(); true } == true
        if (!locked) {
            Log.w(TAG, "($reason) another pass is still running; leaving commands to it")
            return 0
        }
        val handled: Int
        try {
            val firestore = FirebaseFirestore.getInstance()
            val deviceId = InstallIdentity(app).id()
            val snapshots = withTimeoutOrNull(remaining().coerceAtLeast(1)) {
                firestore.collection(RemoteControlProtocol.USERS).document(account)
                    .collection(RemoteControlProtocol.COMMANDS)
                    .whereEqualTo("status", RemoteControlProtocol.STATUS_PENDING)
                    .get(Source.SERVER)
                    .awaitResult()
                    .documents
            }
            if (snapshots == null) {
                Log.w(TAG, "($reason) reading commands took too long")
                return 0
            }
            val started = startedCommands(app)
            val pending = snapshots.mapNotNull { snapshot ->
                val data = snapshot.data.orEmpty().toMutableMap()
                (data["createdAt"] as? Timestamp)?.let { data["createdAt"] = it.toInstant() }
                (data["confirmedAt"] as? Timestamp)?.let { data["confirmedAt"] = it.toInstant() }
                decodeRemoteCommand(snapshot.id, data) ?: run {
                    answer(firestore, account, deviceId, snapshot.id,
                        RemoteCommandOutcome.failed("This phone's Ringwise does not understand that command. Update it."))
                    null
                }
            }.sortedBy { it.createdAt ?: Instant.EPOCH }
            val executor = RemoteCommandExecutor(app)
            var count = 0
            for (command in pending) {
                if (command.id in started) {
                    // Started on an earlier pass whose answer never landed.
                    Log.w(TAG, "command ${command.id} ${command.action.wire} was interrupted earlier; answering so")
                    val outcome = runCatching { executor.settleInterrupted(command) }.getOrNull() ?: RemoteCommandOutcome.failed(
                        "The phone was interrupted while doing this, so it may already have been applied. Check the alarm.")
                    if (answer(firestore, account, deviceId, command.id, outcome)) {
                        markFinished(app, command.id)
                    }
                    continue
                }
                if (deadlineElapsed != null && remaining() <= 0) {
                    Log.w(TAG, "($reason) out of time; ${pending.size - count} command(s) left for the next pass")
                    break
                }
                withContext(NonCancellable) {
                    val outcome = when (val check = checkRemoteCommand(command, Instant.now())) {
                        is RemoteCommandCheck.Refuse -> RemoteCommandOutcome(check.status, check.message)
                        RemoteCommandCheck.Ok -> {
                            markStarted(app, command.id)
                            runCatching { executor.execute(command) }.getOrElse { error ->
                                Log.e(TAG, "Command ${command.action.wire} failed", error)
                                RemoteCommandOutcome.failed(
                                    "The phone hit an error while doing this. Check the alarm before trying again.")
                            }
                        }
                    }
                    Log.i(TAG, "command ${command.id} ${command.action.wire} -> ${outcome.status}: ${outcome.message}")
                    if (answer(firestore, account, deviceId, command.id, outcome)) markFinished(app, command.id)
                }
                count += 1
            }
            handled = count
        } finally {
            processLock.unlock()
        }
        // Outside the lock, so a slow network here never holds up the next wake.
        val publishLimit = (deadlineElapsed?.let { remaining() + PUBLISH_GRACE_MILLIS } ?: DEFAULT_QUERY_MILLIS)
            .coerceAtLeast(PUBLISH_GRACE_MILLIS)
        withTimeoutOrNull(publishLimit) {
            runCatching { RemoteStatePublisher(app).publish(account, reason) }
                .onFailure { error -> if (error is CancellationException) throw error; Log.w(TAG, "Publish ($reason) failed", error) }
            ensurePushTokenSafely(app, account)
            RemoteAlerts.reconcileSoon(app)
        }
        if (deadlineElapsed == null) cleanUpAnswered(account)
        return handled
    }

    /** Runs [processPending] in the background, never throwing; also refreshes the push address. */
    fun processPendingSoon(context: Context, reason: String) {
        val app = context.applicationContext
        scope.launch {
            runCatching { processPending(app, reason) }
                .onFailure { error -> if (error !is CancellationException) Log.w(TAG, "Processing ($reason) failed", error) }
        }
    }

    private const val PUBLISH_GRACE_MILLIS = 4_000L

    /** True once the answer is stored in Firestore. */
    private suspend fun answer(
        firestore: FirebaseFirestore,
        account: String,
        deviceId: String,
        commandId: String,
        outcome: RemoteCommandOutcome,
    ): Boolean = withTimeoutOrNull(ANSWER_LIMIT_MILLIS) {
        runCatching {
            firestore.collection(RemoteControlProtocol.USERS).document(account)
                .collection(RemoteControlProtocol.COMMANDS).document(commandId)
                .update(
                    mapOf(
                        "status" to outcome.status,
                        "message" to outcome.message.take(RemoteControlProtocol.MAX_MESSAGE_LENGTH),
                        "handledBy" to deviceId,
                        "handledAt" to FieldValue.serverTimestamp(),
                    ) + outcome.reply?.let { mapOf("reply" to it) }.orEmpty(),
                )
                .awaitResult()
            true
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Answering $commandId failed", error)
            false
        }
    } ?: false.also { Log.w(TAG, "Answering $commandId timed out") }

    private const val ANSWER_LIMIT_MILLIS = 10_000L

    private fun startedCommands(context: Context): Set<String> =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getStringSet(KEY_STARTED, emptySet()).orEmpty().toSet()

    @Synchronized
    private fun markStarted(context: Context, id: String) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val next = (preferences.getStringSet(KEY_STARTED, emptySet()).orEmpty() + id).toList().takeLast(50).toSet()
        // commit, not apply: the note must be on disk before the alarm changes.
        preferences.edit(commit = true) { putStringSet(KEY_STARTED, next) }
    }

    @Synchronized
    private fun markFinished(context: Context, id: String) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val current = preferences.getStringSet(KEY_STARTED, emptySet()).orEmpty()
        if (id in current) preferences.edit { putStringSet(KEY_STARTED, current - id) }
    }

    private suspend fun cleanUpAnswered(account: String) {
        runCatching {
            val firestore = FirebaseFirestore.getInstance()
            val cutoff = Timestamp(java.util.Date(System.currentTimeMillis() -
                RemoteControlProtocol.ANSWERED_RETENTION.toMillis()))
            val old = firestore.collection(RemoteControlProtocol.USERS).document(account)
                .collection(RemoteControlProtocol.COMMANDS)
                .whereLessThan("createdAt", cutoff)
                .limit(100)
                .get(Source.SERVER)
                .awaitResult()
                .documents
                .filter { it.getString("status") != RemoteControlProtocol.STATUS_PENDING }
            if (old.isNotEmpty()) {
                val batch = firestore.batch()
                old.forEach { batch.delete(it.reference) }
                batch.commit().awaitResult()
            }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Cleaning old commands failed", error)
        }
    }

    /** A missing push address (no Play services, no network) must never stop commands. */
    private suspend fun ensurePushTokenSafely(context: Context, account: String, force: Boolean = false) {
        runCatching { ensurePushToken(context, account, force = force) }.onFailure { error ->
            if (error is CancellationException) throw error
            Log.w(TAG, "Storing the push address failed", error)
        }
    }

    /**
     * Stores this phone's push address for the relay when it changed, the account did, or it has
     * not been rewritten for a while (so a deleted or stale server copy heals on its own).
     */
    suspend fun ensurePushToken(context: Context, account: String, freshToken: String? = null, force: Boolean = false) {
        val token = freshToken ?: FirebaseMessaging.getInstance().token.awaitResult()
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val recheckDue = System.currentTimeMillis() - preferences.getLong(KEY_PUSH_CHECKED_AT, 0L) > PUSH_RECHECK_MILLIS
        if (!force && !recheckDue &&
            preferences.getString(KEY_PUSHED_TOKEN, null) == token &&
            preferences.getString(KEY_PUSHED_ACCOUNT, null) == account) return
        val deviceId = InstallIdentity(context).id()
        FirebaseFirestore.getInstance().collection(RemoteControlProtocol.USERS).document(account)
            .collection(RemoteControlProtocol.REMOTE).document(RemoteControlProtocol.PUSH_DOC)
            .set(
                mapOf(
                    "schemaVersion" to RemoteControlProtocol.SCHEMA_VERSION,
                    "deviceId" to deviceId,
                    "token" to token,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            .awaitResult()
        preferences.edit {
            putString(KEY_PUSHED_TOKEN, token)
            putString(KEY_PUSHED_ACCOUNT, account)
            putLong(KEY_PUSH_CHECKED_AT, System.currentTimeMillis())
        }
        Log.i(TAG, "Push address stored")
    }

    /** The app was opened: answer anything waiting and make sure the push address is current. */
    fun onAppOpened(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                val account = activeAccount(app) ?: return@launch
                ensurePushTokenSafely(app, account, force = true)
                processPending(app, "open")
            }.onFailure { error -> if (error !is CancellationException) Log.w(TAG, "Open check failed", error) }
        }
    }
}
