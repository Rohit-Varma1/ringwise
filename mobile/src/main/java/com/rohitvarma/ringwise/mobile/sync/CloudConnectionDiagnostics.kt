package com.rohitvarma.ringwise.mobile.sync

import android.content.Context
import android.util.Log
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Disk writes are serialized off the UI thread and never block sign-in or alarm handling. */
internal object CloudConnectionDiagnostics {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val commands = Channel<() -> Unit>(64)
    private var journal: CloudConnectionJournal? = null
    private var initialized = false

    @Synchronized fun initialize(context: Context) {
        if (initialized) return
        initialized = true
        journal = CloudConnectionJournal(File(context.applicationContext.noBackupFilesDir, "cloud-connection"))
        scope.launch {
            for (command in commands) runCatching(command)
                .onFailure { Log.w("RingwiseCloud", "Could not write connection diagnostics") }
        }
        var previous: Boolean? = null
        runCatching {
            FirebaseAuth.getInstance().addAuthStateListener { auth ->
                val connected = auth.currentUser != null
                if (connected != previous) {
                    record(CloudConnectionStep.SESSION, if (connected) CloudConnectionOutcome.CONNECTED
                        else CloudConnectionOutcome.SIGNED_OUT)
                    previous = connected
                }
            }
        }.onFailure { error ->
            record(CloudConnectionStep.SESSION, CloudConnectionOutcome.FAILED, error)
        }
    }

    fun record(step: CloudConnectionStep, outcome: CloudConnectionOutcome, error: Throwable? = null) {
        val at = System.currentTimeMillis()
        val code = error?.let(::connectionErrorCode).orEmpty()
        Log.i("RingwiseCloud", "$step $outcome $code")
        if (!commands.trySend { journal?.append(at, step, outcome, code) }.isSuccess) {
            Log.w("RingwiseCloud", "Connection diagnostic queue full; event omitted")
        }
    }

    suspend fun report(): String {
        val result = CompletableDeferred<String>()
        commands.send {
            result.complete(runCatching { journal?.report(System.currentTimeMillis()) }
                .getOrNull() ?: "Connection details are unavailable.")
        }
        return result.await()
    }

    suspend fun <T> trace(step: CloudConnectionStep, block: suspend () -> T): T {
        record(step, CloudConnectionOutcome.STARTED)
        try {
            return block().also { record(step, CloudConnectionOutcome.SUCCEEDED) }
        } catch (error: Exception) {
            record(step, if (error is CancellationException) CloudConnectionOutcome.CANCELED
                else CloudConnectionOutcome.FAILED, error)
            throw error
        }
    }
}

internal fun connectionErrorCode(error: Throwable): String {
    val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
    val parts = mutableListOf<String>()
    var current: Throwable? = error
    while (current != null && seen.add(current) && parts.size < 4) {
        val code = when (val item = current) {
            is FirebaseAuthException -> item.errorCode
            is FirebaseFirestoreException -> item.code.name
            is GetCredentialException -> item.type
            is ApiException -> item.statusCode.toString()
            else -> ""
        }
        parts += current.javaClass.simpleName + if (code.isNotBlank()) ":$code" else ""
        current = current.cause
    }
    return safeDiagnosticCode(parts.joinToString(" > "))
}
