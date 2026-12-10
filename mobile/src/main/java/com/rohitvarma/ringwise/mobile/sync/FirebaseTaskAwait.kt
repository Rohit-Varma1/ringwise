package com.rohitvarma.ringwise.mobile.sync

import com.google.android.gms.tasks.Task
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

internal suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnCompleteListener { completed ->
        when {
            continuation.isCompleted -> Unit
            completed.isCanceled -> continuation.cancel()
            completed.isSuccessful -> continuation.resume(completed.result)
            else -> continuation.resumeWithException(
                completed.exception ?: IllegalStateException("Firebase task failed"),
            )
        }
    }
}
