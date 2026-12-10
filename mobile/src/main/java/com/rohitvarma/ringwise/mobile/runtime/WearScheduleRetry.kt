package com.rohitvarma.ringwise.mobile.runtime

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.sync.AlarmSyncMutationGate

/**
 * Sends the watch's offline copy of the schedule again when a send was refused or not answered.
 *
 * Only the copy is sent: the phone's own alarm was registered before the send, so a retry never
 * reconciles and never cancels and registers that alarm again. Each retry sends the schedule as it
 * stands then. The retry is an alarm, so it survives the process dying, wakes the phone and is
 * allowed while it idles. After the last one the next alarm change sends the copy anyway. A sent
 * copy is one Play services took, not one the watch confirmed.
 *
 * Every send that fails starts a new cycle of retries, and a cycle is stored (its generation and
 * the retry now armed), so a retry delivered from an older cycle, or one already replaced, does
 * nothing. All the bookkeeping happens under [AlarmSyncMutationGate], the lock every send runs
 * under, so a retry finishing cannot cancel a newer cycle another send has just started. A retry
 * arms its successor before it does anything that can fail or be interrupted, and the successor is
 * only cancelled once a send has gone through or the cycle has run out.
 */
internal object WearScheduleRetry {
    const val ACTION = "com.rohitvarma.ringwise.action.RETRY_WEAR_SCHEDULE"
    private const val EXTRA_GENERATION = "com.rohitvarma.ringwise.extra.WEAR_RETRY_GENERATION"
    private const val EXTRA_ATTEMPT = "com.rohitvarma.ringwise.extra.WEAR_RETRY_ATTEMPT"
    private const val PREFS = "ringwise_wear_schedule_retry"
    private const val KEY_GENERATION = "armed_generation"
    private const val KEY_ATTEMPT = "armed_attempt"
    /** The last cycle number handed out. Kept when a cycle is cleared, so numbers never repeat. */
    private const val KEY_LAST_GENERATION = "last_generation"
    private const val TAG = "WearScheduleRetry"

    /** How long to wait before each retry. */
    private val DELAYS_MILLIS = longArrayOf(30_000L, 2 * 60_000L, 10 * 60_000L)

    /** A cycle and the retry in it that is armed now. */
    data class Armed(val generation: Long, val attempt: Int)

    /**
     * What a delivered retry should do: run it, booking [next] first (null when it is the last),
     * or ignore it because it belongs to an older cycle or was replaced.
     */
    sealed interface Decision {
        data class Run(val next: Armed?) : Decision
        data object Ignore : Decision
    }

    fun decide(armed: Armed?, delivered: Armed, retries: Int = DELAYS_MILLIS.size): Decision = when {
        armed != delivered -> Decision.Ignore
        delivered.attempt + 1 < retries -> Decision.Run(Armed(delivered.generation, delivered.attempt + 1))
        else -> Decision.Run(null)
    }

    /** Where the cycle counter and the armed retry are kept. */
    interface Store {
        var lastGeneration: Long
        var armed: Armed?
    }

    /**
     * The retry bookkeeping, apart from Android's alarms so it can be tested: what is stored when
     * a cycle starts or clears, and what a delivered retry does to the store before any of its
     * work. The caller holds [AlarmSyncMutationGate] throughout.
     */
    class Book(private val store: Store, private val retries: Int = DELAYS_MILLIS.size) {
        /** A send failed: a cycle with a number never handed out before, at its first retry. */
        fun startCycle(): Armed = Armed(store.lastGeneration + 1L, 0).also {
            store.lastGeneration = it.generation
            store.armed = it
        }

        /** A send went through, or the cycle ran out. The counter is kept. */
        fun clear() {
            store.armed = null
        }

        /**
         * A retry was delivered. Its successor is stored as the armed retry before the caller does
         * anything else, so the caller arms it first too.
         */
        fun begin(delivered: Armed): Decision = decide(store.armed, delivered, retries).also { decision ->
            if (decision is Decision.Run) decision.next?.let { store.armed = it }
        }
    }

    private class PrefsStore(context: Context) : Store {
        private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        override var lastGeneration: Long
            get() = prefs.getLong(KEY_LAST_GENERATION, 0L)
            set(value) { prefs.edit().putLong(KEY_LAST_GENERATION, value).commit() }
        override var armed: Armed?
            get() = if (prefs.contains(KEY_GENERATION)) Armed(prefs.getLong(KEY_GENERATION, 0L), prefs.getInt(KEY_ATTEMPT, 0)) else null
            // Written synchronously, so a retry delivered after this sees it.
            set(value) {
                val edit = prefs.edit()
                if (value == null) edit.remove(KEY_GENERATION).remove(KEY_ATTEMPT)
                else edit.putLong(KEY_GENERATION, value.generation).putInt(KEY_ATTEMPT, value.attempt)
                edit.commit()
            }
    }

    private fun book(context: Context) = Book(PrefsStore(context))

    /** A send failed: starts a new cycle. Call under [AlarmSyncMutationGate]. */
    fun startCycle(context: Context) {
        schedule(context, book(context).startCycle())
    }

    /** A send went through: no retry is needed. Call under [AlarmSyncMutationGate]. */
    fun clear(context: Context) {
        book(context).clear()
        val app = context.applicationContext
        PendingIntent.getBroadcast(app, REQUEST_CODE, Intent(app, ReconcileReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let {
            app.getSystemService(AlarmManager::class.java).cancel(it)
            it.cancel()
        }
    }

    /** Runs a delivered retry from [ReconcileReceiver]. */
    suspend fun run(context: Context, intent: Intent) {
        val delivered = Armed(intent.getLongExtra(EXTRA_GENERATION, -1L), intent.getIntExtra(EXTRA_ATTEMPT, -1))
        AlarmSyncMutationGate.withLock {
            val book = book(context)
            when (val decision = book.begin(delivered)) {
                Decision.Ignore -> Log.i(TAG, "Ignoring retry $delivered: the armed one is ${PrefsStore(context).armed}")
                is Decision.Run -> {
                    // Book the successor before anything that can fail or be cut short.
                    decision.next?.let { schedule(context, it) }
                    val sent = runCatching {
                        val database = AlarmRuntime.database(context)
                        val syncDao = database.syncDao()
                        syncDao.bindInstallation(InstallIdentity(context).id())
                        WearOfflineSchedulePublisher(context, database)
                            .publishCurrentSnapshot(ringingEnabledOnPhone = syncDao.isRingEnabledOnThisDevice())
                    }.onFailure { Log.w(TAG, "Watch schedule retry ${delivered.attempt + 1} failed to run", it) }
                        .getOrDefault(false)
                    when {
                        sent -> {
                            clear(context)
                            Log.i(TAG, "Watch schedule sent on retry ${delivered.attempt + 1}")
                        }
                        decision.next == null -> {
                            clear(context)
                            Log.w(TAG, "Watch schedule still not sent after ${DELAYS_MILLIS.size} retries; the next alarm change sends it")
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("ScheduleExactAlarm")
    /** Sets Android's alarm for [armed], which the [Book] has already stored. */
    private fun schedule(context: Context, armed: Armed) {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java)
        val due = SystemClock.elapsedRealtime() + DELAYS_MILLIS[armed.attempt]
        val callback = PendingIntent.getBroadcast(app, REQUEST_CODE,
            Intent(app, ReconcileReceiver::class.java).setAction(ACTION)
                .putExtra(EXTRA_GENERATION, armed.generation).putExtra(EXTRA_ATTEMPT, armed.attempt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, callback)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, callback)
            }
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, due, callback)
        }
        Log.i(TAG, "Watch schedule retry ${armed.attempt + 1} of ${DELAYS_MILLIS.size} armed for ${DELAYS_MILLIS[armed.attempt]}ms (cycle ${armed.generation})")
    }

    private const val REQUEST_CODE = 0x57A7
}
