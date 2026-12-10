package com.rohitvarma.ringwise.mobile.runtime

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Collapses a burst of reconcile requests (for example deleting many alarms at once) into one
 * reconcile instead of one per alarm. A request arriving while a reconcile runs queues exactly one
 * more; a running reconcile is never cancelled, since that could leave alarms unscheduled.
 */
internal object CoalescedReconcile {
    private const val SETTLE_MILLIS = 400L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val requests = Channel<Context>(Channel.CONFLATED)

    init {
        scope.launch {
            for (context in requests) {
                // Let the rest of the burst arrive; the conflated channel keeps only one request.
                delay(SETTLE_MILLIS)
                val latest = requests.tryReceive().getOrNull() ?: context
                runCatching { AlarmRuntime.reconciler(latest).reconcile() }
                    .onFailure { Log.e("RingwiseWidget", "Coalesced reconcile failed", it) }
            }
        }
    }

    fun request(context: Context) {
        requests.trySend(context.applicationContext)
    }
}
