package com.rohitvarma.ringwise.wear

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object WearRingingStore {
    private val mutableState = MutableStateFlow<WearRingingState?>(null)
    val state: StateFlow<WearRingingState?> = mutableState.asStateFlow()

    private lateinit var preferences: SharedPreferences
    private var initialized = false
    private var lastChangedAtEpochMilli = Long.MIN_VALUE

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
        lastChangedAtEpochMilli = preferences.getLong(KEY_CHANGED_AT, Long.MIN_VALUE)
        mutableState.value = readState()
        initialized = true
        WearNextAlarmSurfaceUpdater.requestUpdates(context)
    }

    @Synchronized
    fun update(context: Context, newState: WearRingingState): Boolean {
        initialize(context)
        if (newState.changedAtEpochMilli <= lastChangedAtEpochMilli) return false
        write(context, newState)
        return true
    }

    /**
     * Applies a live ringing state from the phone. Besides the usual newer-wins ordering, a live
     * state for the occurrence a watch backup is already ringing takes that ring over: the backup
     * stamps the watch clock and the phone stamps its own, so their order says nothing about which
     * is current, and dropping the phone state left the ring with no screen.
     */
    @Synchronized
    internal fun applyPhoneState(context: Context, newState: WearRingingState): PhoneRingingDecision {
        initialize(context)
        val decision = phoneRingingDecision(mutableState.value, lastChangedAtEpochMilli, newState)
        when (decision) {
            PhoneRingingDecision.ACCEPT_NEWER -> write(context, newState)
            // Keep the stored order monotonic so duplicates and later clears still compare.
            PhoneRingingDecision.TAKE_OVER_BACKUP -> write(
                context,
                newState.copy(
                    changedAtEpochMilli = maxOf(
                        newState.changedAtEpochMilli,
                        nextChangedAt(lastChangedAtEpochMilli),
                    ),
                ),
            )
            else -> Unit
        }
        return decision
    }

    /** The ringing state the latest phone state was compared with, for diagnostics. */
    @Synchronized
    fun lastChangedAt(): Long = lastChangedAtEpochMilli

    private fun write(context: Context, newState: WearRingingState) {
        lastChangedAtEpochMilli = newState.changedAtEpochMilli
        preferences.edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_OCCURRENCE_ID, newState.occurrenceId)
            .putString(KEY_BACKUP_ID, newState.backupId)
            .putString(KEY_ALARM_ID, newState.alarmId)
            .putLong(KEY_ALARM_REVISION, newState.alarmRevision)
            .putLong(KEY_SCHEDULED_AT, newState.scheduledAtEpochMilli)
            .putLong(KEY_EXPECTED_UPDATED_AT, newState.expectedUpdatedAtEpochMilli)
            .putLong(KEY_EFFECTIVE_AT, newState.effectiveAtEpochMilli)
            .putString(KEY_TITLE, newState.title)
            .putInt(KEY_SAME_TIME_TOTAL, newState.sameTimeTotal)
            .putString(
                KEY_SAME_TIME_TITLES,
                newState.sameTimeOtherTitles.joinToString(SAME_TIME_TITLE_SEPARATOR),
            )
            .putString(KEY_SNOOZE_CHOICES, newState.snoozeChoicesMinutes.joinToString(","))
            .putInt(KEY_SNOOZE_COUNT, newState.snoozeCount)
            .apply {
                newState.maxSnoozes?.let { putInt(KEY_MAX_SNOOZES, it) }
                    ?: remove(KEY_MAX_SNOOZES)
            }
            .putBoolean(KEY_SNOOZE_ALLOWED, newState.snoozeAllowed)
            .apply {
                newState.wakeConfirmationDelayMinutes?.let {
                    putInt(KEY_WAKE_CONFIRMATION_DELAY_MINUTES, it)
                    putInt(KEY_WAKE_CONFIRMATION_MAX_RERINGS, newState.wakeConfirmationMaxRerings)
                } ?: run {
                    remove(KEY_WAKE_CONFIRMATION_DELAY_MINUTES)
                    remove(KEY_WAKE_CONFIRMATION_MAX_RERINGS)
                }
            }
            .putBoolean(KEY_RERING_CHECK, newState.reringCheck)
            .putBoolean(KEY_OFFLINE_BACKUP, newState.offlineBackup)
            .putLong(KEY_CHANGED_AT, newState.changedAtEpochMilli)
            .apply()
        mutableState.value = newState
        WearNextAlarmSurfaceUpdater.requestUpdates(context)
    }

    @Synchronized
    fun clear(context: Context, changedAtEpochMilli: Long): Boolean {
        initialize(context)
        if (changedAtEpochMilli <= lastChangedAtEpochMilli) return false
        lastChangedAtEpochMilli = changedAtEpochMilli
        preferences.edit()
            .clear()
            .putBoolean(KEY_ACTIVE, false)
            .putLong(KEY_CHANGED_AT, changedAtEpochMilli)
            .apply()
        mutableState.value = null
        WearNextAlarmSurfaceUpdater.requestUpdates(context)
        return true
    }

    @Synchronized
    fun clearMatchingPhoneOccurrence(
        context: Context,
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        changedAtEpochMilli: Long,
    ): Boolean {
        initialize(context)
        val current = mutableState.value ?: return false
        if (
            current.occurrenceId != occurrenceId ||
            !phoneClearBlocksState(
                expectedUpdatedAtEpochMilli,
                current.expectedUpdatedAtEpochMilli,
            )
        ) {
            return false
        }
        val orderedChangedAt = maxOf(changedAtEpochMilli, nextChangedAt(lastChangedAtEpochMilli))
        lastChangedAtEpochMilli = orderedChangedAt
        preferences.edit()
            .clear()
            .putBoolean(KEY_ACTIVE, false)
            .putLong(KEY_CHANGED_AT, orderedChangedAt)
            .apply()
        mutableState.value = null
        WearNextAlarmSurfaceUpdater.requestUpdates(context)
        return true
    }

    private fun readState(): WearRingingState? {
        if (!preferences.getBoolean(KEY_ACTIVE, false)) return null
        val occurrenceId = preferences.getString(KEY_OCCURRENCE_ID, null)
            ?.takeIf(String::isNotBlank)
            ?: return null
        val choices = preferences.getString(KEY_SNOOZE_CHOICES, null)
            ?.split(',')
            ?.mapNotNull(String::toIntOrNull)
            ?.filter { it in 1..180 }
            ?.distinct()
            .orEmpty()
        if (choices.isEmpty()) return null
        val wakeConfirmationDelayMinutes = preferences.getInt(
            KEY_WAKE_CONFIRMATION_DELAY_MINUTES,
            -1,
        ).takeIf { it in 1..180 }
        return WearRingingState(
            occurrenceId = occurrenceId,
            backupId = preferences.getString(KEY_BACKUP_ID, null)
                ?.takeIf(String::isNotBlank)
                ?: occurrenceId,
            alarmId = preferences.getString(KEY_ALARM_ID, null).orEmpty(),
            alarmRevision = preferences.getLong(KEY_ALARM_REVISION, 0L),
            scheduledAtEpochMilli = preferences.getLong(KEY_SCHEDULED_AT, 0L),
            expectedUpdatedAtEpochMilli = preferences.getLong(KEY_EXPECTED_UPDATED_AT, Long.MIN_VALUE),
            effectiveAtEpochMilli = preferences.getLong(KEY_EFFECTIVE_AT, 0L),
            title = preferences.getString(KEY_TITLE, null)?.takeIf(String::isNotBlank) ?: "Alarm",
            sameTimeTotal = preferences.getInt(KEY_SAME_TIME_TOTAL, 1).coerceAtLeast(1),
            sameTimeOtherTitles = preferences.getString(KEY_SAME_TIME_TITLES, null)
                ?.split(SAME_TIME_TITLE_SEPARATOR)
                ?.filter(String::isNotBlank)
                ?.distinct()
                .orEmpty(),
            snoozeChoicesMinutes = choices,
            snoozeCount = preferences.getInt(KEY_SNOOZE_COUNT, 0),
            maxSnoozes = preferences.getInt(KEY_MAX_SNOOZES, UNLIMITED_SNOOZES)
                .takeUnless { it == UNLIMITED_SNOOZES },
            snoozeAllowed = preferences.getBoolean(KEY_SNOOZE_ALLOWED, true),
            offlineBackup = preferences.getBoolean(KEY_OFFLINE_BACKUP, false),
            changedAtEpochMilli = preferences.getLong(KEY_CHANGED_AT, Long.MIN_VALUE),
            reringCheck = preferences.getBoolean(KEY_RERING_CHECK, false),
            wakeConfirmationDelayMinutes = wakeConfirmationDelayMinutes,
            wakeConfirmationMaxRerings = preferences.getInt(
                KEY_WAKE_CONFIRMATION_MAX_RERINGS,
                0,
            ).takeIf { wakeConfirmationDelayMinutes != null && it > 0 } ?: 0,
        )
    }

    private fun nextChangedAt(value: Long): Long = when (value) {
        Long.MAX_VALUE -> Long.MAX_VALUE
        else -> value + 1L
    }

    private const val PREFERENCES_NAME = "wear_ringing_state"
    private const val KEY_ACTIVE = "active"
    private const val KEY_OCCURRENCE_ID = "occurrence_id"
    private const val KEY_BACKUP_ID = "backup_id"
    private const val KEY_ALARM_ID = "alarm_id"
    private const val KEY_ALARM_REVISION = "alarm_revision"
    private const val KEY_SCHEDULED_AT = "scheduled_at"
    private const val KEY_EXPECTED_UPDATED_AT = "expected_updated_at"
    private const val KEY_EFFECTIVE_AT = "effective_at"
    private const val KEY_TITLE = "title"
    private const val KEY_SAME_TIME_TOTAL = "same_time_total"
    private const val KEY_SAME_TIME_TITLES = "same_time_titles"
    private const val SAME_TIME_TITLE_SEPARATOR = "\u001F"
    private const val KEY_SNOOZE_CHOICES = "snooze_choices"
    private const val KEY_SNOOZE_COUNT = "snooze_count"
    private const val KEY_MAX_SNOOZES = "max_snoozes"
    private const val KEY_SNOOZE_ALLOWED = "snooze_allowed"
    private const val KEY_WAKE_CONFIRMATION_DELAY_MINUTES = "wake_confirmation_delay_minutes"
    private const val KEY_WAKE_CONFIRMATION_MAX_RERINGS = "wake_confirmation_max_rerings"
    private const val KEY_OFFLINE_BACKUP = "offline_backup"
    private const val KEY_RERING_CHECK = "rering_check"
    private const val KEY_CHANGED_AT = "changed_at"
    private const val UNLIMITED_SNOOZES = -1
}

internal enum class PhoneRingingDecision {
    /** Newer than everything applied so far: the original ordering rule. */
    ACCEPT_NEWER,
    /** A live phone state for the occurrence a watch backup is ringing; it replaces the backup. */
    TAKE_OVER_BACKUP,
    /** The same live ring delivered again (message and data item); nothing to do. */
    DUPLICATE,
    /** Not newer, and not a valid takeover: a stale or out-of-order phone state. */
    REJECT_OLDER,
    /** Matches the backup's occurrence but carries an older alarm or occurrence revision. */
    REJECT_STALE_REVISION,
}

/**
 * Pure decision for a ringing state from the phone. Phone clears are checked before this
 * (WearPhoneClearStore), so an already-dismissed occurrence never reaches a takeover.
 */
internal fun phoneRingingDecision(
    current: WearRingingState?,
    lastChangedAtEpochMilli: Long,
    incoming: WearRingingState,
): PhoneRingingDecision {
    // For the occurrence already ringing, revisions decide before any timestamp: a newer
    // publication time must never bring back an older alarm or occurrence revision.
    if (current != null && current.occurrenceId == incoming.occurrenceId &&
        isOlderRevision(incoming, current)
    ) {
        return PhoneRingingDecision.REJECT_STALE_REVISION
    }
    if (incoming.changedAtEpochMilli > lastChangedAtEpochMilli) return PhoneRingingDecision.ACCEPT_NEWER
    if (current == null || current.occurrenceId != incoming.occurrenceId || incoming.offlineBackup) {
        return PhoneRingingDecision.REJECT_OLDER
    }
    if (!current.offlineBackup) {
        return if (
            current.expectedUpdatedAtEpochMilli == incoming.expectedUpdatedAtEpochMilli &&
            current.alarmRevision == incoming.alarmRevision &&
            current.effectiveAtEpochMilli == incoming.effectiveAtEpochMilli
        ) {
            PhoneRingingDecision.DUPLICATE
        } else {
            PhoneRingingDecision.REJECT_OLDER
        }
    }
    return PhoneRingingDecision.TAKE_OVER_BACKUP
}

/** Unknown revisions (legacy states without them) never count as older, matching phone clears. */
private fun isOlderRevision(incoming: WearRingingState, current: WearRingingState): Boolean {
    val olderAlarm = incoming.alarmRevision > 0 && current.alarmRevision > 0 &&
        incoming.alarmRevision < current.alarmRevision
    val olderOccurrence = incoming.expectedUpdatedAtEpochMilli != Long.MIN_VALUE &&
        current.expectedUpdatedAtEpochMilli != Long.MIN_VALUE &&
        incoming.expectedUpdatedAtEpochMilli < current.expectedUpdatedAtEpochMilli
    return olderAlarm || olderOccurrence
}
