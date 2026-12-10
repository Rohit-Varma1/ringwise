package com.rohitvarma.ringwise.wear

import android.content.Context
import android.content.SharedPreferences
import com.rohitvarma.ringwise.core.WearAlarmProtocol
import java.nio.charset.StandardCharsets
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class WearOfflineOccurrence(
    val backupId: String,
    val occurrenceId: String,
    val alarmId: String,
    val alarmRevision: Long,
    val scheduledAtEpochMilli: Long,
    val effectiveAtEpochMilli: Long,
    val expectedUpdatedAtEpochMilli: Long,
    val title: String,
    val snoozeCount: Int,
    val localOverride: Boolean = false,
    /** When the alarm next rings after this occurrence; null for a one-time alarm or an older phone. */
    val nextScheduledAtEpochMilli: Long? = null,
)

data class WearOfflineScheduleConfiguration(
    val snoozeChoicesMinutes: List<Int>,
    val maxSnoozes: Int?,
    val upcomingAdjustmentMinutes: Int = DEFAULT_UPCOMING_ADJUSTMENT_MINUTES,
    /** The longest move-later the phone accepts; the dial stops there. */
    val moveLaterMaxMinutes: Int = WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES,
    /** Whether the phone can take back a skip sent from the list. */
    val canUndoSkip: Boolean = false,
)

data class WearOfflineScheduleStatus(
    val cachedOccurrenceCount: Int = 0,
    val generatedAtEpochMilli: Long? = null,
    /** True next phone alarm, including alarms beyond the offline cache horizon. */
    val nextAlarm: WearOfflineOccurrence? = null,
    /** Earliest occurrence that is actually cached and can ring independently. */
    val offlineBackupOccurrence: WearOfflineOccurrence? = null,
    val upcomingAdjustmentMinutes: Int = DEFAULT_UPCOMING_ADJUSTMENT_MINUTES,
    /** Chronologically ordered upcoming alarms eligible for display and management. */
    val upcomingAlarms: List<WearOfflineOccurrence> = emptyList(),
    val moveLaterMaxMinutes: Int = WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES,
    val canUndoSkip: Boolean = false,
)

internal data class HandledOfflineOccurrence(
    val expectedUpdatedAtEpochMilli: Long,
    val expiresAtEpochMilli: Long,
)

/** Local source of truth used after the phone/Data Layer disappears. */
object WearOfflineScheduleStore {
    private val mutableStatus = MutableStateFlow(WearOfflineScheduleStatus())
    val status: StateFlow<WearOfflineScheduleStatus> = mutableStatus.asStateFlow()
    private lateinit var preferences: SharedPreferences
    private lateinit var applicationContext: Context
    private var initialized = false

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        applicationContext = context.applicationContext
        preferences = applicationContext.getSharedPreferences(
            PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )
        publishStatus()
        initialized = true
    }

    @Synchronized
    fun replacePhoneSnapshot(
        context: Context,
        generatedAtEpochMilli: Long,
        horizonThroughEpochMilli: Long,
        configuration: WearOfflineScheduleConfiguration,
        phoneOccurrences: List<WearOfflineOccurrence>,
        nextAlarm: WearOfflineOccurrence?,
    ): Boolean {
        initialize(context)
        if (!acceptsPhoneSnapshot(generatedAtEpochMilli, preferences.getLong(KEY_GENERATED_AT, Long.MIN_VALUE),
                preferences.getInt(KEY_READER_VERSION, 0))) {
            return false
        }
        val now = System.currentTimeMillis()
        val handled = readHandled()
            .filterValues { it.expiresAtEpochMilli > now }
            .toMutableMap()
        val incomingByBackupId = (phoneOccurrences + listOfNotNull(nextAlarm))
            .associateBy(WearOfflineOccurrence::backupId)
        handled.entries.removeAll { (backupId, handledOccurrence) ->
            incomingByBackupId[backupId]?.let { occurrence ->
                !handledOccurrence.blocks(occurrence, now)
            } == true
        }
        val localOverrides = readOccurrences()
            .filter { occurrence ->
                if (!occurrence.localOverride || occurrence.effectiveAtEpochMilli <= now) {
                    return@filter false
                }
                val phoneOccurrence = incomingByBackupId[occurrence.backupId]
                phoneOccurrence == null ||
                    phoneOccurrence.expectedUpdatedAtEpochMilli <=
                    occurrence.expectedUpdatedAtEpochMilli
            }
        // A ring found late and waiting for the phone's answer is not in any schedule (its time
        // has passed), whether it was skipped or is really due. The answer or its deadline
        // decides it, not the schedule's silence.
        val awaitingAnswer = readOccurrences().filter { occurrence ->
            incomingByBackupId[occurrence.backupId] == null &&
                WearBackupRingCheck.awaitsAnswer(context, occurrence, now)
        }
        val merged = buildMap<String, WearOfflineOccurrence> {
            phoneOccurrences.forEach { occurrence ->
                if (handled[occurrence.backupId]?.blocks(occurrence, now) != true) {
                    put(occurrence.backupId, occurrence)
                }
            }
            awaitingAnswer.forEach { put(it.backupId, it) }
            localOverrides.forEach { put(it.backupId, it) }
        }.values.sortedBy(WearOfflineOccurrence::effectiveAtEpochMilli)
        write(
            occurrences = merged,
            handled = handled,
            generatedAtEpochMilli = generatedAtEpochMilli,
            horizonThroughEpochMilli = horizonThroughEpochMilli,
            configuration = configuration,
            nextAlarm = nextAlarm,
        )
        WearUpcomingAlarmActionStore.applyPhoneSnapshot(phoneOccurrences, nextAlarm)
        return true
    }

    @Synchronized
    fun next(context: Context, nowEpochMilli: Long = System.currentTimeMillis()): WearOfflineOccurrence? {
        initialize(context)
        val earliestAllowed = nowEpochMilli - OVERDUE_GRACE_MILLIS
        val occurrences = readOccurrences()
        // Too late to ring at all, unless it was found in time and is waiting for the phone's answer.
        val stale = occurrences.filter {
            it.effectiveAtEpochMilli < earliestAllowed &&
                !WearBackupRingCheck.awaitsAnswer(context, it, nowEpochMilli)
        }
        if (stale.isNotEmpty()) {
            val handled = readHandled().toMutableMap()
            stale.forEach { occurrence ->
                handled[occurrence.backupId] = HandledOfflineOccurrence(
                    expectedUpdatedAtEpochMilli = occurrence.expectedUpdatedAtEpochMilli,
                    expiresAtEpochMilli = nowEpochMilli + HANDLED_RETENTION_MILLIS,
                )
            }
            writeOccurrencesAndHandled(
                occurrences.filterNot { it in stale },
                handled,
            )
        }
        return readOccurrences()
            .filter {
                it.effectiveAtEpochMilli >= earliestAllowed ||
                    WearBackupRingCheck.awaitsAnswer(context, it, nowEpochMilli)
            }
            .minByOrNull(WearOfflineOccurrence::effectiveAtEpochMilli)
    }

    /**
     * The rings, other than [exceptBackupId], whose time has already passed: found late together
     * with the next one. Call after [next], which has dropped those too late to ring at all.
     */
    @Synchronized
    fun othersFoundLate(
        context: Context,
        exceptBackupId: String,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ): List<WearOfflineOccurrence> {
        initialize(context)
        return readOccurrences().filter {
            it.backupId != exceptBackupId &&
                nowEpochMilli - it.effectiveAtEpochMilli > BACKUP_RING_LATE_AFTER_MILLIS
        }
    }

    @Synchronized
    fun get(context: Context, backupId: String): WearOfflineOccurrence? {
        initialize(context)
        return readOccurrences().firstOrNull { it.backupId == backupId }
    }

    @Synchronized
    fun occurrencesAt(
        context: Context,
        effectiveAtEpochMilli: Long,
    ): List<WearOfflineOccurrence> {
        initialize(context)
        return readOccurrences()
            .filter { it.effectiveAtEpochMilli == effectiveAtEpochMilli }
            .sortedWith(compareBy(WearOfflineOccurrence::alarmId, WearOfflineOccurrence::backupId))
    }

    @Synchronized
    fun takeForRinging(
        context: Context,
        backupId: String,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ): WearOfflineOccurrence? {
        initialize(context)
        val occurrence = readOccurrences().firstOrNull { it.backupId == backupId } ?: return null
        if (nowEpochMilli + EARLY_TRIGGER_TOLERANCE_MILLIS < occurrence.effectiveAtEpochMilli) {
            return null
        }
        val handled = readHandled().toMutableMap().apply {
            put(
                backupId,
                HandledOfflineOccurrence(
                    expectedUpdatedAtEpochMilli = occurrence.expectedUpdatedAtEpochMilli,
                    expiresAtEpochMilli = nowEpochMilli + HANDLED_RETENTION_MILLIS,
                ),
            )
        }
        writeOccurrencesAndHandled(
            readOccurrences().filterNot { it.backupId == backupId },
            handled,
        )
        return occurrence
    }

    @Synchronized
    fun markHandled(
        context: Context,
        backupId: String,
        expectedUpdatedAtEpochMilli: Long,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ) {
        initialize(context)
        val handled = readHandled().toMutableMap().apply {
            put(
                backupId,
                HandledOfflineOccurrence(
                    expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
                    expiresAtEpochMilli = nowEpochMilli + HANDLED_RETENTION_MILLIS,
                ),
            )
        }
        writeOccurrencesAndHandled(
            readOccurrences().filterNot { it.backupId == backupId },
            handled,
        )
    }

    @Synchronized
    fun removeClearedFromPhone(
        context: Context,
        occurrenceId: String,
        expectedUpdatedAtEpochMilli: Long,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ) {
        initialize(context)
        val matching = readOccurrences().filter { occurrence ->
            occurrence.occurrenceId == occurrenceId &&
                phoneClearBlocksState(
                    expectedUpdatedAtEpochMilli,
                    occurrence.expectedUpdatedAtEpochMilli,
                )
        }
        if (matching.isEmpty()) return
        val matchingBackupIds = matching.mapTo(mutableSetOf(), WearOfflineOccurrence::backupId)
        val handled = readHandled().toMutableMap().apply {
            matchingBackupIds.forEach { backupId ->
                put(
                    backupId,
                    HandledOfflineOccurrence(
                        expectedUpdatedAtEpochMilli = expectedUpdatedAtEpochMilli,
                        expiresAtEpochMilli = nowEpochMilli + HANDLED_RETENTION_MILLIS,
                    ),
                )
            }
        }
        writeOccurrencesAndHandled(
            readOccurrences().filterNot { it.backupId in matchingBackupIds },
            handled,
        )
    }

    /**
     * The phone answered a backup ring check with a later time for that ring (moved or snoozed
     * there). Its version replaces the watch's copy, and the mark left by a ring that had already
     * started goes, so the next schedule's same ring is not taken for the old one.
     */
    @Synchronized
    fun adoptPhoneOccurrence(context: Context, occurrence: WearOfflineOccurrence) {
        initialize(context)
        writeOccurrencesAndHandled(
            readOccurrences()
                .filterNot { it.backupId == occurrence.backupId }
                .plus(occurrence.copy(localOverride = false))
                .sortedBy(WearOfflineOccurrence::effectiveAtEpochMilli),
            readHandled() - occurrence.backupId,
        )
    }

    @Synchronized
    fun remove(context: Context, backupId: String) {
        initialize(context)
        writeOccurrencesAndHandled(
            readOccurrences().filterNot { it.backupId == backupId },
            readHandled(),
        )
    }

    @Synchronized
    fun snooze(
        context: Context,
        ringing: WearRingingState,
        minutes: Int,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ) {
        initialize(context)
        val snoozed = WearOfflineOccurrence(
            backupId = ringing.backupId,
            occurrenceId = ringing.occurrenceId,
            alarmId = ringing.alarmId,
            alarmRevision = ringing.alarmRevision,
            scheduledAtEpochMilli = ringing.scheduledAtEpochMilli,
            effectiveAtEpochMilli = nowEpochMilli + minutes * 60_000L,
            expectedUpdatedAtEpochMilli = ringing.expectedUpdatedAtEpochMilli,
            title = ringing.title,
            snoozeCount = ringing.snoozeCount + 1,
            localOverride = true,
        )
        val occurrences = readOccurrences()
            .filterNot { it.backupId == ringing.backupId }
            .plus(snoozed)
            .sortedBy(WearOfflineOccurrence::effectiveAtEpochMilli)
        writeOccurrencesAndHandled(occurrences, readHandled())
    }

    /**
     * Removes the complete cached schedule for an alarm after the user permanently deletes it
     * while ringing. The durable Watch action will apply the same deletion on the phone later if
     * the devices are currently disconnected.
     */
    @Synchronized
    fun deleteAlarm(
        context: Context,
        ringing: WearRingingState,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ) {
        initialize(context)
        val matching = readOccurrences().filter { it.alarmId == ringing.alarmId }
        val handled = readHandled().toMutableMap().apply {
            matching.forEach { occurrence ->
                put(
                    occurrence.backupId,
                    HandledOfflineOccurrence(
                        expectedUpdatedAtEpochMilli = occurrence.expectedUpdatedAtEpochMilli,
                        expiresAtEpochMilli = nowEpochMilli + HANDLED_RETENTION_MILLIS,
                    ),
                )
            }
            put(
                ringing.backupId,
                HandledOfflineOccurrence(
                    expectedUpdatedAtEpochMilli = ringing.expectedUpdatedAtEpochMilli,
                    expiresAtEpochMilli = nowEpochMilli + HANDLED_RETENTION_MILLIS,
                ),
            )
        }
        preferences.edit()
            .putString(
                KEY_OCCURRENCES,
                WearOfflineOccurrenceCodec.encode(
                    readOccurrences().filterNot { it.alarmId == ringing.alarmId },
                ),
            )
            .putString(KEY_HANDLED, encodeHandled(handled))
            .apply {
                if (readNextAlarm()?.alarmId == ringing.alarmId) remove(KEY_NEXT_ALARM)
            }
            .apply()
        publishStatus()
    }

    @Synchronized
    fun configuration(context: Context): WearOfflineScheduleConfiguration {
        initialize(context)
        val choices = preferences.getString(KEY_SNOOZE_CHOICES, null)
            ?.split(',')
            ?.mapNotNull(String::toIntOrNull)
            ?.filter { it in 1..180 }
            ?.distinct()
            .orEmpty()
            .ifEmpty { listOf(5, 10, 15, 20, 30) }
        val max = preferences.getInt(KEY_MAX_SNOOZES, UNLIMITED_SNOOZES)
            .takeUnless { it == UNLIMITED_SNOOZES }
        val upcomingAdjustmentMinutes = normalizeUpcomingAdjustmentMinutes(
            preferences.getInt(
                KEY_UPCOMING_ADJUSTMENT_MINUTES,
                DEFAULT_UPCOMING_ADJUSTMENT_MINUTES,
            ),
        )
        return WearOfflineScheduleConfiguration(choices, max, upcomingAdjustmentMinutes,
            normalizeMoveLaterMaxMinutes(preferences.getInt(KEY_MOVE_LATER_MAX_MINUTES,
                WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES)),
            preferences.getBoolean(KEY_CAN_UNDO_SKIP, false))
    }

    @Synchronized
    fun count(context: Context): Int {
        initialize(context)
        return readOccurrences().size
    }

    /**
     * Returns presentation state without pruning, marking, or otherwise
     * mutating the durable offline-ringing queue.
     */
    @Synchronized
    fun displaySnapshot(
        context: Context,
        nowEpochMilli: Long = System.currentTimeMillis(),
    ): WearOfflineScheduleStatus {
        initialize(context)
        return buildDisplaySnapshot(nowEpochMilli)
    }

    private fun readOccurrences(): List<WearOfflineOccurrence> =
        WearOfflineOccurrenceCodec.decode(preferences.getString(KEY_OCCURRENCES, null).orEmpty())

    private fun readNextAlarm(): WearOfflineOccurrence? = WearOfflineOccurrenceCodec
        .decode(preferences.getString(KEY_NEXT_ALARM, null).orEmpty())
        .firstOrNull()

    private fun readHandled(): Map<String, HandledOfflineOccurrence> =
        preferences.getString(KEY_HANDLED, null)
        .orEmpty()
        .lineSequence()
        .mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size !in 2..3) return@mapNotNull null
            val id = runCatching { decodeText(parts[0]) }.getOrNull() ?: return@mapNotNull null
            val expectedUpdatedAt = if (parts.size == 3) {
                parts[1].toLongOrNull() ?: return@mapNotNull null
            } else {
                // Older Watch builds only stored an expiry. Treat that legacy marker
                // as blocking an equally old/unknown snapshot, while allowing a
                // versioned phone update such as a missed-alarm reminder to replace it.
                Long.MIN_VALUE
            }
            val expiresAt = parts.last().toLongOrNull() ?: return@mapNotNull null
            id to HandledOfflineOccurrence(expectedUpdatedAt, expiresAt)
        }
        .toMap()

    private fun write(
        occurrences: List<WearOfflineOccurrence>,
        handled: Map<String, HandledOfflineOccurrence>,
        generatedAtEpochMilli: Long,
        horizonThroughEpochMilli: Long,
        configuration: WearOfflineScheduleConfiguration,
        nextAlarm: WearOfflineOccurrence?,
    ) {
        preferences.edit()
            .putString(KEY_OCCURRENCES, WearOfflineOccurrenceCodec.encode(occurrences))
            .putString(KEY_HANDLED, encodeHandled(handled))
            .putLong(KEY_GENERATED_AT, generatedAtEpochMilli)
            .putInt(KEY_READER_VERSION, SNAPSHOT_READER_VERSION)
            .putLong(KEY_HORIZON_THROUGH, horizonThroughEpochMilli)
            .putString(KEY_SNOOZE_CHOICES, configuration.snoozeChoicesMinutes.joinToString(","))
            .putInt(
                KEY_UPCOMING_ADJUSTMENT_MINUTES,
                normalizeUpcomingAdjustmentMinutes(configuration.upcomingAdjustmentMinutes),
            )
            .putInt(KEY_MOVE_LATER_MAX_MINUTES, normalizeMoveLaterMaxMinutes(configuration.moveLaterMaxMinutes))
            .putBoolean(KEY_CAN_UNDO_SKIP, configuration.canUndoSkip)
            .apply {
                nextAlarm?.let {
                    putString(KEY_NEXT_ALARM, WearOfflineOccurrenceCodec.encode(listOf(it)))
                } ?: remove(KEY_NEXT_ALARM)
                configuration.maxSnoozes?.let { putInt(KEY_MAX_SNOOZES, it) }
                    ?: remove(KEY_MAX_SNOOZES)
            }
            .apply()
        publishStatus()
    }

    private fun writeOccurrencesAndHandled(
        occurrences: List<WearOfflineOccurrence>,
        handled: Map<String, HandledOfflineOccurrence>,
    ) {
        preferences.edit()
            .putString(KEY_OCCURRENCES, WearOfflineOccurrenceCodec.encode(occurrences))
            .putString(KEY_HANDLED, encodeHandled(handled))
            .apply()
        publishStatus()
    }

    private fun publishStatus() {
        mutableStatus.value = buildDisplaySnapshot(System.currentTimeMillis())
        WearNextAlarmSurfaceUpdater.requestUpdates(applicationContext)
    }

    private fun buildDisplaySnapshot(nowEpochMilli: Long): WearOfflineScheduleStatus {
        val generatedAt = preferences.getLong(KEY_GENERATED_AT, Long.MIN_VALUE)
            .takeUnless { it == Long.MIN_VALUE }
        return buildWearOfflineScheduleStatus(
            cachedOccurrences = readOccurrences(),
            phoneNextAlarm = readNextAlarm(),
            handledByBackupId = readHandled(),
            generatedAtEpochMilli = generatedAt,
            nowEpochMilli = nowEpochMilli,
            upcomingAdjustmentMinutes = preferences.getInt(
                KEY_UPCOMING_ADJUSTMENT_MINUTES,
                DEFAULT_UPCOMING_ADJUSTMENT_MINUTES,
            ),
            moveLaterMaxMinutes = preferences.getInt(KEY_MOVE_LATER_MAX_MINUTES,
                WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES),
            canUndoSkip = preferences.getBoolean(KEY_CAN_UNDO_SKIP, false),
        )
    }

    private fun encodeHandled(
        handled: Map<String, HandledOfflineOccurrence>,
    ): String = handled.entries.joinToString("\n") {
        "${encodeText(it.key)}\t${it.value.expectedUpdatedAtEpochMilli}" +
            "\t${it.value.expiresAtEpochMilli}"
    }

    private const val PREFERENCES_NAME = "wear_offline_schedule"
    private const val KEY_OCCURRENCES = "occurrences"
    private const val KEY_NEXT_ALARM = "next_alarm"
    private const val KEY_HANDLED = "handled"
    private const val KEY_GENERATED_AT = "generated_at"
    private const val KEY_READER_VERSION = "snapshot_reader_version"
    private const val KEY_HORIZON_THROUGH = "horizon_through"
    private const val KEY_SNOOZE_CHOICES = "snooze_choices"
    private const val KEY_MAX_SNOOZES = "max_snoozes"
    private const val KEY_UPCOMING_ADJUSTMENT_MINUTES = "upcoming_adjustment_minutes"
    private const val KEY_MOVE_LATER_MAX_MINUTES = "move_later_max_minutes"
    private const val KEY_CAN_UNDO_SKIP = "can_undo_skip"
    private const val UNLIMITED_SNOOZES = -1
    private const val OVERDUE_GRACE_MILLIS = 2 * 60_000L
    private const val EARLY_TRIGGER_TOLERANCE_MILLIS = 5_000L
    private const val HANDLED_RETENTION_MILLIS = 8 * 24 * 60 * 60_000L
}

internal fun buildWearOfflineScheduleStatus(
    cachedOccurrences: List<WearOfflineOccurrence>,
    phoneNextAlarm: WearOfflineOccurrence?,
    handledByBackupId: Map<String, HandledOfflineOccurrence>,
    generatedAtEpochMilli: Long?,
    nowEpochMilli: Long,
    upcomingAdjustmentMinutes: Int = DEFAULT_UPCOMING_ADJUSTMENT_MINUTES,
    moveLaterMaxMinutes: Int = WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES,
    canUndoSkip: Boolean = false,
): WearOfflineScheduleStatus {
    val earliestAllowed = nowEpochMilli - DISPLAY_OVERDUE_GRACE_MILLIS
    val offlineBackup = cachedOccurrences.asSequence()
        .filter { occurrence ->
            occurrence.effectiveAtEpochMilli >= earliestAllowed &&
                (
                    occurrence.localOverride ||
                        handledByBackupId[occurrence.backupId]
                            ?.blocks(occurrence, nowEpochMilli) != true
                )
        }
        .minByOrNull(WearOfflineOccurrence::effectiveAtEpochMilli)
    val locallyOverriddenBackupIds = cachedOccurrences.asSequence()
        .filter(WearOfflineOccurrence::localOverride)
        .mapTo(mutableSetOf(), WearOfflineOccurrence::backupId)
    val validPhoneNext = phoneNextAlarm?.takeIf { occurrence ->
        occurrence.effectiveAtEpochMilli >= earliestAllowed &&
            handledByBackupId[occurrence.backupId]
                ?.blocks(occurrence, nowEpochMilli) != true &&
            occurrence.backupId !in locallyOverriddenBackupIds
    }
    val upcomingAlarms = buildList {
        validPhoneNext?.let { add(it) }
        cachedOccurrences.forEach { occurrence ->
            if (
                occurrence.effectiveAtEpochMilli >= earliestAllowed &&
                (
                    occurrence.localOverride ||
                        handledByBackupId[occurrence.backupId]
                            ?.blocks(occurrence, nowEpochMilli) != true
                )
            ) {
                add(occurrence)
            }
        }
    }
        .distinctBy(WearOfflineOccurrence::backupId)
        .sortedWith(
            compareBy<WearOfflineOccurrence>(
                WearOfflineOccurrence::effectiveAtEpochMilli,
                WearOfflineOccurrence::scheduledAtEpochMilli,
                WearOfflineOccurrence::alarmId,
            ),
        )
    val nextAlarm = upcomingAlarms.firstOrNull()
    return WearOfflineScheduleStatus(
        cachedOccurrenceCount = cachedOccurrences.size,
        generatedAtEpochMilli = generatedAtEpochMilli,
        nextAlarm = nextAlarm,
        offlineBackupOccurrence = offlineBackup,
        upcomingAdjustmentMinutes = normalizeUpcomingAdjustmentMinutes(upcomingAdjustmentMinutes),
        upcomingAlarms = upcomingAlarms,
        moveLaterMaxMinutes = normalizeMoveLaterMaxMinutes(moveLaterMaxMinutes),
        canUndoSkip = canUndoSkip,
    )
}

private fun HandledOfflineOccurrence.blocks(
    occurrence: WearOfflineOccurrence,
    nowEpochMilli: Long,
): Boolean = expiresAtEpochMilli > nowEpochMilli &&
    (
        occurrence.expectedUpdatedAtEpochMilli == Long.MIN_VALUE ||
            occurrence.expectedUpdatedAtEpochMilli <= expectedUpdatedAtEpochMilli
        )

private const val DISPLAY_OVERDUE_GRACE_MILLIS = 2 * 60_000L
internal const val DEFAULT_UPCOMING_ADJUSTMENT_MINUTES = 10
private val SUPPORTED_UPCOMING_ADJUSTMENT_MINUTES = setOf(5, 10, 15, 20, 30)

internal fun normalizeUpcomingAdjustmentMinutes(minutes: Int): Int =
    minutes.takeIf { it in SUPPORTED_UPCOMING_ADJUSTMENT_MINUTES }
        ?: DEFAULT_UPCOMING_ADJUSTMENT_MINUTES

/**
 * Raised whenever this app starts reading something new from the phone's snapshot. Version 2 added
 * each alarm's next ring, the longest move the phone accepts, and whether it can undo a skip.
 */
internal const val SNAPSHOT_READER_VERSION = 2

/**
 * A snapshot older than the stored one is always dropped, and so is the same one seen again. The
 * exception is the same one seen by a newer build of this app than the one that stored it: a phone
 * updated just before the watch has already sent what the newer build reads, and the older build
 * saved it without that, so it is taken once more rather than waiting for the next change.
 */
internal fun acceptsPhoneSnapshot(incomingGeneratedAt: Long, storedGeneratedAt: Long, storedReaderVersion: Int): Boolean =
    incomingGeneratedAt > storedGeneratedAt ||
        (incomingGeneratedAt == storedGeneratedAt && storedReaderVersion < SNAPSHOT_READER_VERSION)

/** Never below the dial's old last stop nor above its longest one, whatever a phone sends. */
internal fun normalizeMoveLaterMaxMinutes(minutes: Int): Int =
    minutes.coerceIn(WearAlarmProtocol.LEGACY_MOVE_LATER_MAX_MINUTES, WearAlarmProtocol.MOVE_LATER_MINUTES.max())

internal object WearOfflineOccurrenceCodec {
    fun encode(occurrences: List<WearOfflineOccurrence>): String = occurrences.joinToString("\n") {
        listOf(
            encodeText(it.backupId),
            encodeText(it.occurrenceId),
            encodeText(it.alarmId),
            it.alarmRevision,
            it.scheduledAtEpochMilli,
            it.effectiveAtEpochMilli,
            it.expectedUpdatedAtEpochMilli,
            encodeText(it.title),
            it.snoozeCount,
            if (it.localOverride) 1 else 0,
            // Last, so rows written before it existed still read; empty for a one-time alarm.
            it.nextScheduledAtEpochMilli ?: "",
        ).joinToString("\t")
    }

    fun decode(encoded: String): List<WearOfflineOccurrence> = encoded.lineSequence()
        .filter(String::isNotBlank)
        .mapNotNull { line ->
            runCatching {
                val parts = line.split('\t')
                require(parts.size in 10..11)
                WearOfflineOccurrence(
                    backupId = decodeText(parts[0]),
                    occurrenceId = decodeText(parts[1]),
                    alarmId = decodeText(parts[2]),
                    alarmRevision = parts[3].toLong(),
                    scheduledAtEpochMilli = parts[4].toLong(),
                    effectiveAtEpochMilli = parts[5].toLong(),
                    expectedUpdatedAtEpochMilli = parts[6].toLong(),
                    title = decodeText(parts[7]),
                    snoozeCount = parts[8].toInt(),
                    localOverride = parts[9] == "1",
                    nextScheduledAtEpochMilli = parts.getOrNull(10)?.toLongOrNull(),
                )
            }.getOrNull()
        }
        .toList()
}

private fun encodeText(value: String): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

private fun decodeText(value: String): String = String(
    Base64.getUrlDecoder().decode(value),
    StandardCharsets.UTF_8,
)
