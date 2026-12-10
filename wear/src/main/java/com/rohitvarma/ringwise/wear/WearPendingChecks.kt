package com.rohitvarma.ringwise.wear

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A question the phone is waiting on, shown on the watch so it can be answered there:
 * "Have you done it?" after a dismiss, or "Did you complete it?" after a missed ring.
 */
data class WearPendingCheck(
    val kind: String,
    val occurrenceId: String,
    val alarmId: String,
    /** The version of the question; the same alarm asks again with a new one after it re-rings. */
    val expectedUpdatedAtEpochMilli: Long,
    val title: String,
    val effectiveAtEpochMilli: Long,
    /** When it rings again unless answered; 0 for a missed alarm. */
    val dueAtEpochMilli: Long,
) {
    val isMissed: Boolean get() = kind == WearAlarmProtocol.CHECK_KIND_MISSED

    /** Names this exact question: two alarms, or two rounds of one alarm, never share it. */
    val checkId: String get() = "$kind:$occurrenceId:$expectedUpdatedAtEpochMilli"

    /** False once a "Have you done it?" check has reached the time it rings again. */
    fun stillWaiting(nowEpochMilli: Long): Boolean = isMissed || dueAtEpochMilli > nowEpochMilli
}

internal object WearPendingCheckCodec {
    fun encode(checks: List<WearPendingCheck>): String = checks.joinToString("\n") {
        listOf(
            it.kind,
            encodeText(it.occurrenceId),
            encodeText(it.alarmId),
            it.expectedUpdatedAtEpochMilli,
            encodeText(it.title),
            it.effectiveAtEpochMilli,
            it.dueAtEpochMilli,
        ).joinToString("\t")
    }

    fun decode(encoded: String?): List<WearPendingCheck> = encoded.orEmpty().lineSequence()
        .filter(String::isNotBlank)
        .mapNotNull { line ->
            runCatching {
                val parts = line.split('\t')
                require(parts.size >= 7)
                WearPendingCheck(
                    kind = parts[0].also { require(it in KNOWN_KINDS) },
                    occurrenceId = decodeText(parts[1]),
                    alarmId = decodeText(parts[2]),
                    expectedUpdatedAtEpochMilli = parts[3].toLong(),
                    title = decodeText(parts[4]),
                    effectiveAtEpochMilli = parts[5].toLong(),
                    dueAtEpochMilli = parts[6].toLong(),
                )
            }.getOrNull()
        }
        .toList()

    val KNOWN_KINDS = setOf(WearAlarmProtocol.CHECK_KIND_DONE, WearAlarmProtocol.CHECK_KIND_MISSED)

    private fun encodeText(value: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decodeText(value: String): String =
        String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)
}

/** A newer list from the phone replaces the stored one; an older or repeated one is dropped. */
internal fun acceptsPendingChecks(incomingGeneratedAt: Long, storedGeneratedAt: Long): Boolean =
    incomingGeneratedAt > storedGeneratedAt

/** The watch's copy of the phone's waiting questions. The phone is the only one that changes it. */
object WearPendingCheckStore {
    private val mutableChecks = MutableStateFlow<List<WearPendingCheck>>(emptyList())
    /** Everything the phone last listed, including checks whose re-ring time has passed. */
    val checks: StateFlow<List<WearPendingCheck>> = mutableChecks.asStateFlow()
    private lateinit var preferences: SharedPreferences
    private lateinit var applicationContext: Context
    private var initialized = false

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        applicationContext = context.applicationContext
        preferences = applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        mutableChecks.value = WearPendingCheckCodec.decode(preferences.getString(KEY_CHECKS, null))
        initialized = true
    }

    /** The questions that can still be answered at [nowEpochMilli]. */
    fun waiting(context: Context, nowEpochMilli: Long = System.currentTimeMillis()): List<WearPendingCheck> {
        initialize(context)
        return mutableChecks.value.filter { it.stillWaiting(nowEpochMilli) }
    }

    @Synchronized
    fun replaceFromPhone(context: Context, generatedAtEpochMilli: Long, checks: List<WearPendingCheck>): Boolean {
        initialize(context)
        if (!acceptsPendingChecks(generatedAtEpochMilli, preferences.getLong(KEY_GENERATED_AT, Long.MIN_VALUE))) {
            return false
        }
        preferences.edit()
            .putLong(KEY_GENERATED_AT, generatedAtEpochMilli)
            .putString(KEY_CHECKS, WearPendingCheckCodec.encode(checks))
            .apply()
        val changed = mutableChecks.value != checks
        mutableChecks.value = checks
        if (changed) WearNextAlarmSurfaceUpdater.requestUpdates(applicationContext)
        return true
    }

    private const val PREFERENCES_NAME = "wear_pending_checks"
    private const val KEY_CHECKS = "checks"
    private const val KEY_GENERATED_AT = "generated_at"
}

object WearPendingCheckDataHandler {
    fun refresh(context: Context) {
        Wearable.getDataClient(context.applicationContext).dataItems
            .addOnSuccessListener { buffer ->
                try {
                    buffer.asSequence()
                        .filter { it.uri.path == WearAlarmProtocol.PENDING_CHECKS_PATH }
                        .forEach { apply(context, it) }
                } finally {
                    buffer.release()
                }
            }
            .addOnFailureListener { error -> Log.w(TAG, "Unable to refresh waiting checks", error) }
    }

    fun apply(context: Context, dataItem: DataItem) {
        val data = runCatching { DataMapItem.fromDataItem(dataItem).dataMap }
            .onFailure { Log.w(TAG, "Ignoring malformed waiting checks", it) }
            .getOrNull()
            ?: return
        if (data.getInt(WearAlarmProtocol.KEY_SCHEMA_VERSION) != WearAlarmProtocol.SCHEMA_VERSION) return
        val generatedAt = data.getLong(WearAlarmProtocol.KEY_GENERATED_AT, Long.MIN_VALUE)
        if (generatedAt == Long.MIN_VALUE) return
        val checks = data.getDataMapArrayList(WearAlarmProtocol.KEY_CHECKS).orEmpty()
            .mapNotNull(::parse)
            .distinctBy(WearPendingCheck::checkId)
            .take(MAX_CHECKS)
        if (WearPendingCheckStore.replaceFromPhone(context, generatedAt, checks)) {
            Log.i(TAG, "phone lists ${checks.size} waiting check(s)")
        }
    }

    private fun parse(data: DataMap): WearPendingCheck? {
        val kind = data.getString(WearAlarmProtocol.KEY_CHECK_KIND)
            ?.takeIf { it in WearPendingCheckCodec.KNOWN_KINDS } ?: return null
        val occurrenceId = data.getString(WearAlarmProtocol.KEY_OCCURRENCE_ID)
            ?.takeIf(String::isNotBlank) ?: return null
        val expectedUpdatedAt = data.getLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, Long.MIN_VALUE)
        if (expectedUpdatedAt == Long.MIN_VALUE) return null
        return WearPendingCheck(
            kind = kind,
            occurrenceId = occurrenceId,
            alarmId = data.getString(WearAlarmProtocol.KEY_ALARM_ID).orEmpty(),
            expectedUpdatedAtEpochMilli = expectedUpdatedAt,
            title = data.getString(WearAlarmProtocol.KEY_TITLE)?.takeIf(String::isNotBlank) ?: "Alarm",
            effectiveAtEpochMilli = data.getLong(WearAlarmProtocol.KEY_EFFECTIVE_AT, 0L),
            dueAtEpochMilli = data.getLong(WearAlarmProtocol.KEY_DUE_AT, 0L),
        )
    }

    private const val MAX_CHECKS = 6
    private const val TAG = "WearPendingChecks"
}

/** Where one answer sent from the watch stands. Only [Answered] means the phone took it. */
sealed interface WearCheckAnswerStatus {
    val requestId: String
    val answer: String

    data class Sending(override val requestId: String, override val answer: String) : WearCheckAnswerStatus
    /** Sent, but the phone has not replied yet. */
    data class Unconfirmed(override val requestId: String, override val answer: String) : WearCheckAnswerStatus
    data class Answered(
        override val requestId: String,
        override val answer: String,
        val message: String,
    ) : WearCheckAnswerStatus
    data class Failed(
        override val requestId: String,
        override val answer: String,
        val message: String,
        /** The message never left the watch, so nothing was changed and it can be tried again. */
        val notSent: Boolean,
    ) : WearCheckAnswerStatus
}

internal val WearCheckAnswerStatus.inFlight: Boolean
    get() = this is WearCheckAnswerStatus.Sending || this is WearCheckAnswerStatus.Unconfirmed

/**
 * Answers sent this run of the app, by [WearPendingCheck.checkId]. Kept outside the activity so a
 * reply that arrives after the screen was recreated still lands on its card.
 */
object WearCheckAnswerStore {
    private val mutableStatuses = MutableStateFlow<Map<String, WearCheckAnswerStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, WearCheckAnswerStatus>> = mutableStatuses.asStateFlow()

    /** False when this question was already answered or an answer to it is being sent. */
    @Synchronized
    fun begin(check: WearPendingCheck, requestId: String, answer: String): Boolean {
        val current = mutableStatuses.value[check.checkId]
        if (current is WearCheckAnswerStatus.Sending || current is WearCheckAnswerStatus.Answered) return false
        mutableStatuses.value = mutableStatuses.value +
            (check.checkId to WearCheckAnswerStatus.Sending(requestId, answer))
        return true
    }

    @Synchronized
    fun notSent(requestId: String) = update(requestId) { status ->
        WearCheckAnswerStatus.Failed(
            requestId,
            status.answer,
            "Phone is not connected. Nothing was changed.",
            notSent = true,
        )
    }

    @Synchronized
    fun markUnconfirmed(requestId: String) = update(requestId) { status ->
        if (status is WearCheckAnswerStatus.Sending) {
            WearCheckAnswerStatus.Unconfirmed(requestId, status.answer)
        } else {
            status
        }
    }

    @Synchronized
    fun applyResult(requestId: String, success: Boolean, message: String) = update(requestId) { status ->
        when {
            // A late "already answered" for a tap the phone had in fact taken changes nothing.
            status is WearCheckAnswerStatus.Answered -> status
            success -> WearCheckAnswerStatus.Answered(requestId, status.answer, message)
            else -> WearCheckAnswerStatus.Failed(requestId, status.answer, message, notSent = false)
        }
    }

    @Synchronized
    fun clear() {
        mutableStatuses.value = emptyMap()
    }

    private fun update(requestId: String, change: (WearCheckAnswerStatus) -> WearCheckAnswerStatus) {
        val entry = mutableStatuses.value.entries.firstOrNull { it.value.requestId == requestId } ?: return
        mutableStatuses.value = mutableStatuses.value + (entry.key to change(entry.value))
    }
}

object WearCheckAnswerSender {
    /**
     * Sends [answer] for exactly [check] and follows it in [WearCheckAnswerStore]. Runs outside
     * any screen, so the outcome is recorded even if the list was closed meanwhile.
     */
    fun answer(context: Context, check: WearPendingCheck, answer: String) {
        val requestId = UUID.randomUUID().toString()
        if (!WearCheckAnswerStore.begin(check, requestId, answer)) return
        Log.i(TAG, "sending $answer for ${check.checkId}")
        send(context, check, answer, requestId) { sent ->
            if (!sent) {
                WearCheckAnswerStore.notSent(requestId)
            } else {
                Handler(Looper.getMainLooper()).postDelayed(
                    { WearCheckAnswerStore.markUnconfirmed(requestId) },
                    REPLY_WAIT_MILLIS,
                )
            }
        }
    }

    private fun send(
        context: Context,
        check: WearPendingCheck,
        answer: String,
        requestId: String,
        onMessageSent: (Boolean) -> Unit,
    ) {
        val payload = DataMap().apply {
            putInt(WearAlarmProtocol.KEY_SCHEMA_VERSION, WearAlarmProtocol.SCHEMA_VERSION)
            putString(WearAlarmProtocol.KEY_REQUEST_ID, requestId)
            putString(WearAlarmProtocol.KEY_CHECK_KIND, check.kind)
            putString(WearAlarmProtocol.KEY_ANSWER, answer)
            putString(WearAlarmProtocol.KEY_OCCURRENCE_ID, check.occurrenceId)
            putString(WearAlarmProtocol.KEY_ALARM_ID, check.alarmId)
            putLong(WearAlarmProtocol.KEY_EXPECTED_UPDATED_AT, check.expectedUpdatedAtEpochMilli)
            putString(WearAlarmProtocol.KEY_TITLE, check.title)
        }.toByteArray()
        val applicationContext = context.applicationContext
        Wearable.getNodeClient(applicationContext).connectedNodes
            .addOnSuccessListener { nodes ->
                if (nodes.isEmpty()) {
                    onMessageSent(false)
                    return@addOnSuccessListener
                }
                val messageClient = Wearable.getMessageClient(applicationContext)
                Tasks.whenAllComplete(
                    nodes.map { messageClient.sendMessage(it.id, WearAlarmProtocol.CHECK_ANSWER_MESSAGE_PATH, payload) },
                )
                    .addOnSuccessListener { results -> onMessageSent(results.any { it.isSuccessful }) }
                    .addOnFailureListener { onMessageSent(false) }
            }
            .addOnFailureListener { onMessageSent(false) }
    }

    private const val REPLY_WAIT_MILLIS = 8_000L
    private const val TAG = "WearPendingChecks"
}

/** What a check card shows beside its heading, and whether its buttons still work. */
internal data class WearCheckCardState(
    val pill: String?,
    val pillIsProblem: Boolean,
    val buttonsEnabled: Boolean,
    /** The phone took an answer, or the question is over: the buttons are replaced by a line. */
    val closedLine: String?,
)

/**
 * A card stays where it is for the whole visit. What it says follows the answer sent from it and
 * whether the phone still lists the question: [listedByPhone] false means it was answered
 * somewhere else or has rung again.
 */
internal fun wearCheckCardState(
    check: WearPendingCheck,
    status: WearCheckAnswerStatus?,
    listedByPhone: Boolean,
    phoneConnected: Boolean,
    nowEpochMilli: Long,
): WearCheckCardState = when {
    status is WearCheckAnswerStatus.Answered -> WearCheckCardState(
        pill = if (status.answer == WearAlarmProtocol.ANSWER_REMIND) "IN 10 MIN" else "DONE",
        pillIsProblem = false,
        buttonsEnabled = false,
        closedLine = if (status.answer == WearAlarmProtocol.ANSWER_REMIND) {
            "Rings again in 10 min"
        } else if (check.isMissed) {
            "Marked done"
        } else {
            "Won't ask again this time"
        },
    )
    // The phone no longer lists it. Only the phone's own reply says DONE (above); without one,
    // even right after a tap here, the card says no more than it knows: it may have been answered
    // somewhere else first, or be ringing again.
    !listedByPhone -> WearCheckCardState(
        pill = "ENDED",
        pillIsProblem = false,
        buttonsEnabled = false,
        closedLine = "Answered or ringing again",
    )
    status is WearCheckAnswerStatus.Sending ->
        WearCheckCardState("SENDING…", pillIsProblem = false, buttonsEnabled = false, closedLine = null)
    !check.stillWaiting(nowEpochMilli) -> WearCheckCardState(
        pill = "RINGING",
        pillIsProblem = false,
        buttonsEnabled = false,
        closedLine = "It is ringing again",
    )
    // Sent, no reply: the phone may or may not have it, so it can be sent again.
    status is WearCheckAnswerStatus.Unconfirmed ->
        WearCheckCardState("NO REPLY", pillIsProblem = true, buttonsEnabled = phoneConnected, closedLine = null)
    status is WearCheckAnswerStatus.Failed -> WearCheckCardState(
        pill = if (status.notSent) "NOT SENT" else "NOT SAVED",
        pillIsProblem = true,
        buttonsEnabled = phoneConnected,
        closedLine = null,
    )
    else -> WearCheckCardState(pill = null, pillIsProblem = false, buttonsEnabled = phoneConnected, closedLine = null)
}
