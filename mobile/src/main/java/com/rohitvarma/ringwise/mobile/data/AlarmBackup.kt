package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.DateOverflowPolicy
import com.rohitvarma.ringwise.core.GoogleTaskLink
import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.core.RotationPlan
import com.rohitvarma.ringwise.core.RotationStep
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.util.UUID

data class BackupSettings(
    val snoozeChoices: List<Int>,
    val lastUsedSnoozeMinutes: Int?,
    val maxSnoozesPerOccurrence: Int? = null,
    val upcomingAdjustmentMinutes: Int = UpcomingAdjustmentPreferences.DEFAULT_MINUTES,
    val gradualVolumeEnabled: Boolean = GradualVolumeConfiguration.DEFAULT.enabled,
    val gradualVolumeSeconds: Int = GradualVolumeConfiguration.DEFAULT.durationSeconds,
    val alarmVibrationEnabled: Boolean = AlarmVibrationConfiguration.DEFAULT.enabled,
    val alarmVibrationPulseMillis: Int = AlarmVibrationConfiguration.DEFAULT.pulseMillis,
    val alarmVibrationPauseMillis: Int = AlarmVibrationConfiguration.DEFAULT.pauseMillis,
    val alarmVibrationDelayed: Boolean = AlarmVibrationConfiguration.DEFAULT.delayUntilFullVolume,
    val alarmSoundEnabled: Boolean = AlarmSoundConfiguration.DEFAULT.enabled,
    val alarmSoundType: AlarmSoundType = AlarmSoundConfiguration.DEFAULT.type,
    val alarmSoundUri: String? = AlarmSoundConfiguration.DEFAULT.uriString,
    val useSystemAlarmVolume: Boolean = AlarmSoundConfiguration.DEFAULT.useSystemVolume,
    val alarmVolumePercent: Int = AlarmSoundConfiguration.DEFAULT.volumePercent,
    val appThemePreset: AppThemePreset = AppThemeConfiguration.DEFAULT.preset,
    val appThemePrimaryArgb: Long = AppThemeConfiguration.DEFAULT.primaryArgb,
    val appThemeAccentArgb: Long = AppThemeConfiguration.DEFAULT.accentArgb,
    val wakeConfirmationEnabled: Boolean = WakeConfirmationConfiguration.DEFAULT.enabled,
    val wakeConfirmationDelayMinutes: Int = WakeConfirmationConfiguration.DEFAULT.delayMinutes,
    val wakeConfirmationMaxReringAttempts: Int =
        WakeConfirmationConfiguration.DEFAULT.maxReringAttempts,
    val ringingTimeoutMinutes: Int = RingingTimeoutConfiguration.DEFAULT.minutes,
    val widgetAdjustments: WidgetAdjustmentConfiguration = WidgetAdjustmentConfiguration.DEFAULT,
)

data class AlarmBackup(
    val exportedAt: Instant,
    val appVersion: String,
    val alarms: List<AlarmDefinition>,
    val settings: BackupSettings,
)

enum class AlarmImportMode {
    UPDATE_MATCHING,
    KEEP_BOTH,
}

data class AlarmImportSummary(
    val newAlarmCount: Int,
    val matchingAlarmCount: Int,
)

data class AlarmImportPlan(
    val alarmsToSave: List<AlarmDefinition>,
    val newAlarmCount: Int,
    val updatedAlarmCount: Int,
    val copiedAlarmCount: Int,
)

class AlarmBackupFormatException(
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

object AlarmImportPlanner {
    fun summarize(
        imported: List<AlarmDefinition>,
        existing: List<AlarmDefinition>,
    ): AlarmImportSummary {
        val existingIds = existing.mapTo(hashSetOf(), AlarmDefinition::id)
        val matching = imported.count { it.id in existingIds }
        return AlarmImportSummary(
            newAlarmCount = imported.size - matching,
            matchingAlarmCount = matching,
        )
    }

    fun plan(
        imported: List<AlarmDefinition>,
        existing: List<AlarmDefinition>,
        mode: AlarmImportMode,
        now: Instant,
        newId: () -> String = { UUID.randomUUID().toString() },
    ): AlarmImportPlan {
        val existingById = existing.associateBy(AlarmDefinition::id)
        return when (mode) {
            AlarmImportMode.UPDATE_MATCHING -> {
                var added = 0
                var updated = 0
                val alarms = imported.map { incoming ->
                    val current = existingById[incoming.id]
                    if (current == null) {
                        added += 1
                        incoming
                    } else {
                        updated += 1
                        incoming.copy(
                            revision = maxOf(current.revision, incoming.revision) + 1,
                            createdAt = minOf(current.createdAt, incoming.createdAt),
                            updatedAt = maxOf(now, current.createdAt, incoming.createdAt),
                        )
                    }
                }
                AlarmImportPlan(
                    alarmsToSave = alarms,
                    newAlarmCount = added,
                    updatedAlarmCount = updated,
                    copiedAlarmCount = 0,
                )
            }
            AlarmImportMode.KEEP_BOTH -> {
                val reservedIds = existingById.keys.toMutableSet()
                val copies = imported.map { incoming ->
                    var candidate = newId()
                    while (candidate.isBlank() || !reservedIds.add(candidate)) {
                        candidate = newId()
                    }
                    incoming.copy(
                        id = candidate,
                        googleTaskLink = null,
                        revision = 1,
                        createdAt = now,
                        updatedAt = now,
                    )
                }
                AlarmImportPlan(
                    alarmsToSave = copies,
                    newAlarmCount = 0,
                    updatedAlarmCount = 0,
                    copiedAlarmCount = copies.size,
                )
            }
        }
    }
}

object AlarmBackupCodec {
    const val MIME_TYPE = "application/json"
    const val FILE_EXTENSION = ".ringwise.json"
    const val MAX_BACKUP_BYTES = 8 * 1024 * 1024
    private const val FORMAT = "com.rohitvarma.ringwise.backup"
    private const val ALARM_PAYLOAD_FORMAT = "com.rohitvarma.ringwise.sync.alarm"
    private const val SCHEMA_VERSION = 1
    private const val MAX_ALARMS = 10_000
    private val json = Json { prettyPrint = true }
    private val compactJson = Json

    /**
     * Encodes one alarm as a self-identifying, versioned cloud payload. This deliberately reuses
     * the backup alarm schema so backup and sync cannot quietly disagree about recurrence fields.
     */
    fun encodeAlarmPayload(alarm: AlarmDefinition): String = compactJson.encodeToString(
        JsonElement.serializer(),
        buildJsonObject {
            put("format", ALARM_PAYLOAD_FORMAT)
            put("schemaVersion", SCHEMA_VERSION)
            put("alarm", encodeAlarm(alarm))
        },
    )

    fun decodeAlarmPayload(value: String): AlarmDefinition {
        if (value.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            throw AlarmBackupFormatException("Alarm payload is larger than 8 MB")
        }
        return try {
            val root = compactJson.parseToJsonElement(value).jsonObject
            if (root.requiredString("format") != ALARM_PAYLOAD_FORMAT) {
                throw AlarmBackupFormatException("This is not an Ringwise sync payload")
            }
            val version = root.requiredInt("schemaVersion")
            if (version != SCHEMA_VERSION) {
                throw AlarmBackupFormatException(
                    if (version > SCHEMA_VERSION) {
                        "Alarm payload version $version needs a newer app"
                    } else {
                        "Alarm payload version $version is no longer supported"
                    },
                )
            }
            decodeAlarm(root.requiredObject("alarm"))
        } catch (error: AlarmBackupFormatException) {
            throw error
        } catch (error: Exception) {
            throw AlarmBackupFormatException("Alarm payload is damaged or incomplete", error)
        }
    }

    fun encode(backup: AlarmBackup): String {
        require(backup.alarms.size <= MAX_ALARMS) { "Backup has too many alarms" }
        val root = buildJsonObject {
            put("format", FORMAT)
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAt", backup.exportedAt.toString())
            put("appVersion", backup.appVersion)
            put("alarms", buildJsonArray {
                backup.alarms.forEach { add(encodeAlarm(it)) }
            })
            put("settings", buildJsonObject {
                put("snoozeChoicesMinutes", intArray(backup.settings.snoozeChoices))
                putNullableNumber("lastUsedSnoozeMinutes", backup.settings.lastUsedSnoozeMinutes)
                putNullableNumber(
                    "maxSnoozesPerOccurrence",
                    backup.settings.maxSnoozesPerOccurrence,
                )
                put("upcomingAdjustmentMinutes", backup.settings.upcomingAdjustmentMinutes)
                put("gradualVolumeEnabled", backup.settings.gradualVolumeEnabled)
                put("gradualVolumeSeconds", backup.settings.gradualVolumeSeconds)
                put("alarmVibrationEnabled", backup.settings.alarmVibrationEnabled)
                put("alarmVibrationPulseMillis", backup.settings.alarmVibrationPulseMillis)
                put("alarmVibrationPauseMillis", backup.settings.alarmVibrationPauseMillis)
                put("alarmVibrationDelayed", backup.settings.alarmVibrationDelayed)
                put("alarmSoundEnabled", backup.settings.alarmSoundEnabled)
                put("alarmSoundType", backup.settings.alarmSoundType.name)
                putNullableString("alarmSoundUri", backup.settings.alarmSoundUri)
                put("useSystemAlarmVolume", backup.settings.useSystemAlarmVolume)
                put("alarmVolumePercent", backup.settings.alarmVolumePercent)
                put("appThemePreset", backup.settings.appThemePreset.name)
                put("appThemePrimaryArgb", backup.settings.appThemePrimaryArgb)
                put("appThemeAccentArgb", backup.settings.appThemeAccentArgb)
                put("wakeConfirmationEnabled", backup.settings.wakeConfirmationEnabled)
                put(
                    "wakeConfirmationDelayMinutes",
                    backup.settings.wakeConfirmationDelayMinutes,
                )
                put(
                    "wakeConfirmationMaxReringAttempts",
                    backup.settings.wakeConfirmationMaxReringAttempts,
                )
                put("ringingTimeoutMinutes", backup.settings.ringingTimeoutMinutes)
                put("widgetAdjustments", buildJsonObject {
                    put("earlierMinutes", intArray(backup.settings.widgetAdjustments.earlierMinutes))
                    put("laterMinutes", intArray(backup.settings.widgetAdjustments.laterMinutes))
                    put("quickLaterMinutes", backup.settings.widgetAdjustments.quickLaterMinutes)
                })
            })
        }
        return json.encodeToString(JsonElement.serializer(), root)
    }

    fun decode(value: String): AlarmBackup {
        if (value.toByteArray(Charsets.UTF_8).size > MAX_BACKUP_BYTES) {
            throw AlarmBackupFormatException("Backup is larger than 8 MB")
        }
        return try {
            val root = json.parseToJsonElement(value).jsonObject
            if (root.requiredString("format") != FORMAT) {
                throw AlarmBackupFormatException("This is not an Ringwise backup")
            }
            val version = root.requiredInt("schemaVersion")
            if (version != SCHEMA_VERSION) {
                throw AlarmBackupFormatException(
                    if (version > SCHEMA_VERSION) {
                        "Backup version $version needs a newer app"
                    } else {
                        "Backup version $version is no longer supported"
                    },
                )
            }
            val alarmValues = root.requiredArray("alarms")
            if (alarmValues.size > MAX_ALARMS) {
                throw AlarmBackupFormatException("Backup contains too many alarms")
            }
            val alarms = alarmValues.map { decodeAlarm(it.jsonObject) }
            if (alarms.map(AlarmDefinition::id).distinct().size != alarms.size) {
                throw AlarmBackupFormatException("Backup contains duplicate alarm IDs")
            }
            val settings = root.requiredObject("settings")
            val snoozeChoices = settings.requiredArray("snoozeChoicesMinutes")
                .map { it.jsonPrimitive.int }
            val lastUsedSnooze = settings.optionalInt("lastUsedSnoozeMinutes")
            val maxSnoozesPerOccurrence = settings.optionalInt("maxSnoozesPerOccurrence")
            val upcomingAdjustment = settings.optionalInt("upcomingAdjustmentMinutes")
                ?: UpcomingAdjustmentPreferences.DEFAULT_MINUTES
            val widgetAdjustments = settings.optionalObject("widgetAdjustments")?.let { value ->
                val earlier = value.requiredArray("earlierMinutes").map { it.jsonPrimitive.int }
                val later = value.requiredArray("laterMinutes").map { it.jsonPrimitive.int }
                val quick = value.requiredInt("quickLaterMinutes")
                if (!WidgetAdjustmentConfiguration.validChoices(earlier, WidgetAdjustmentConfiguration.MAX_EARLIER_CHOICES) ||
                    !WidgetAdjustmentConfiguration.validChoices(later, WidgetAdjustmentConfiguration.MAX_LATER_CHOICES) ||
                    quick !in 1..WidgetAdjustmentConfiguration.MAX_MINUTES
                ) {
                    throw AlarmBackupFormatException("Backup contains invalid widget adjustments")
                }
                WidgetAdjustmentConfiguration.create(earlier, later, quick)
            } ?: WidgetAdjustmentConfiguration.DEFAULT
            val gradualVolumeEnabled = settings.optionalBoolean("gradualVolumeEnabled")
                ?: GradualVolumeConfiguration.DEFAULT.enabled
            val gradualVolumeSeconds = settings.optionalInt("gradualVolumeSeconds")
                ?: GradualVolumeConfiguration.DEFAULT.durationSeconds
            val alarmVibrationEnabled = settings.optionalBoolean("alarmVibrationEnabled")
                ?: AlarmVibrationConfiguration.DEFAULT.enabled
            val alarmVibrationPulseMillis = settings.optionalInt("alarmVibrationPulseMillis")
                ?: AlarmVibrationConfiguration.DEFAULT.pulseMillis
            val alarmVibrationPauseMillis = settings.optionalInt("alarmVibrationPauseMillis")
                ?: AlarmVibrationConfiguration.DEFAULT.pauseMillis
            val alarmVibrationDelayed = settings.optionalBoolean("alarmVibrationDelayed")
                ?: AlarmVibrationConfiguration.DEFAULT.delayUntilFullVolume
            val alarmSoundEnabled = settings.optionalBoolean("alarmSoundEnabled")
                ?: AlarmSoundConfiguration.DEFAULT.enabled
            val alarmSoundTypeName = settings.optionalString("alarmSoundType")
                ?: AlarmSoundConfiguration.DEFAULT.type.name
            val alarmSoundType = AlarmSoundType.entries.firstOrNull {
                it.name == alarmSoundTypeName
            } ?: throw AlarmBackupFormatException("Backup contains an invalid alarm sound type")
            val alarmSoundUri = settings.optionalString("alarmSoundUri")
            val useSystemAlarmVolume = settings.optionalBoolean("useSystemAlarmVolume")
                ?: AlarmSoundConfiguration.DEFAULT.useSystemVolume
            val alarmVolumePercent = settings.optionalInt("alarmVolumePercent")
                ?: AlarmSoundConfiguration.DEFAULT.volumePercent
            val appThemePresetName = settings.optionalString("appThemePreset")
                ?: AppThemeConfiguration.DEFAULT.preset.name
            val appThemePreset = AppThemePreset.entries.firstOrNull {
                it.name == appThemePresetName
            } ?: throw AlarmBackupFormatException("Backup contains an invalid app theme")
            val appThemePrimaryArgb = settings.optionalLong("appThemePrimaryArgb")
                ?: appThemePreset.primaryArgb
            val appThemeAccentArgb = settings.optionalLong("appThemeAccentArgb")
                ?: appThemePreset.accentArgb
            val wakeConfirmationEnabled = settings.optionalBoolean("wakeConfirmationEnabled")
                ?: WakeConfirmationConfiguration.DEFAULT.enabled
            val wakeConfirmationDelayMinutes =
                settings.optionalInt("wakeConfirmationDelayMinutes")
                    ?: WakeConfirmationConfiguration.DEFAULT.delayMinutes
            val wakeConfirmationMaxReringAttempts =
                settings.optionalInt("wakeConfirmationMaxReringAttempts")
                    ?: WakeConfirmationConfiguration.DEFAULT.maxReringAttempts
            val ringingTimeoutMinutes = settings.optionalInt("ringingTimeoutMinutes")
                ?: RingingTimeoutConfiguration.DEFAULT.minutes
            if (
                snoozeChoices.size !in SnoozeConfiguration.MIN_CHOICES..SnoozeConfiguration.MAX_CHOICES ||
                snoozeChoices.any { it !in 1..180 } ||
                snoozeChoices.distinct().size != snoozeChoices.size ||
                lastUsedSnooze != null && lastUsedSnooze !in snoozeChoices ||
                maxSnoozesPerOccurrence != null &&
                maxSnoozesPerOccurrence !in
                SnoozeConfiguration.MIN_MAX_SNOOZES..SnoozeConfiguration.MAX_MAX_SNOOZES
            ) {
                throw AlarmBackupFormatException("Backup contains invalid snooze choices")
            }
            if (upcomingAdjustment !in UpcomingAdjustmentPreferences.SUPPORTED_MINUTES) {
                throw AlarmBackupFormatException("Backup contains an invalid adjustment step")
            }
            if (gradualVolumeSeconds !in GradualVolumeConfiguration.SUPPORTED_DURATIONS_SECONDS) {
                throw AlarmBackupFormatException("Backup contains an invalid volume-ramp duration")
            }
            if (
                alarmVibrationPulseMillis !in AlarmVibrationConfiguration.SUPPORTED_PULSE_MILLIS ||
                alarmVibrationPauseMillis !in AlarmVibrationConfiguration.SUPPORTED_PAUSE_MILLIS
            ) {
                throw AlarmBackupFormatException("Backup contains invalid vibration settings")
            }
            if (
                alarmSoundUri != null && alarmSoundUri.length > AlarmSoundConfiguration.MAX_URI_LENGTH ||
                alarmVolumePercent !in AlarmSoundConfiguration.MIN_VOLUME_PERCENT..
                    AlarmSoundConfiguration.MAX_VOLUME_PERCENT
            ) {
                throw AlarmBackupFormatException("Backup contains invalid alarm sound settings")
            }
            if (
                appThemePrimaryArgb !in 0xFF000000L..0xFFFFFFFFL ||
                appThemeAccentArgb !in 0xFF000000L..0xFFFFFFFFL
            ) {
                throw AlarmBackupFormatException("Backup contains invalid app theme colors")
            }
            val appThemeConfiguration = AppThemeConfiguration.create(
                preset = appThemePreset,
                primaryArgb = appThemePrimaryArgb,
                accentArgb = appThemeAccentArgb,
            )
            if (
                wakeConfirmationDelayMinutes !in
                WakeConfirmationConfiguration.SUPPORTED_DELAY_MINUTES ||
                wakeConfirmationMaxReringAttempts !in
                WakeConfirmationConfiguration.SUPPORTED_RERING_ATTEMPTS
            ) {
                throw AlarmBackupFormatException(
                    "Backup contains invalid follow-up check settings",
                )
            }
            if (ringingTimeoutMinutes !in RingingTimeoutConfiguration.SUPPORTED_MINUTES) {
                throw AlarmBackupFormatException("Backup contains an invalid ringing timeout")
            }
            AlarmBackup(
                exportedAt = Instant.parse(root.requiredString("exportedAt")),
                appVersion = root.requiredString("appVersion"),
                alarms = alarms,
                settings = BackupSettings(
                    snoozeChoices = snoozeChoices.sorted(),
                    lastUsedSnoozeMinutes = lastUsedSnooze,
                    maxSnoozesPerOccurrence = maxSnoozesPerOccurrence,
                    upcomingAdjustmentMinutes = upcomingAdjustment,
                    gradualVolumeEnabled = gradualVolumeEnabled,
                    gradualVolumeSeconds = gradualVolumeSeconds,
                    alarmVibrationEnabled = alarmVibrationEnabled,
                    alarmVibrationPulseMillis = alarmVibrationPulseMillis,
                    alarmVibrationPauseMillis = alarmVibrationPauseMillis,
                    alarmVibrationDelayed = alarmVibrationDelayed,
                    alarmSoundEnabled = alarmSoundEnabled,
                    alarmSoundType = alarmSoundType,
                    alarmSoundUri = alarmSoundUri,
                    useSystemAlarmVolume = useSystemAlarmVolume,
                    alarmVolumePercent = alarmVolumePercent,
                    appThemePreset = appThemeConfiguration.preset,
                    appThemePrimaryArgb = appThemeConfiguration.primaryArgb,
                    appThemeAccentArgb = appThemeConfiguration.accentArgb,
                    wakeConfirmationEnabled = wakeConfirmationEnabled,
                    wakeConfirmationDelayMinutes = wakeConfirmationDelayMinutes,
                    wakeConfirmationMaxReringAttempts = wakeConfirmationMaxReringAttempts,
                    ringingTimeoutMinutes = ringingTimeoutMinutes,
                    widgetAdjustments = widgetAdjustments,
                ),
            )
        } catch (error: AlarmBackupFormatException) {
            throw error
        } catch (error: Exception) {
            throw AlarmBackupFormatException("Backup is damaged or incomplete", error)
        }
    }

    private fun encodeAlarm(alarm: AlarmDefinition): JsonObject = buildJsonObject {
        put("id", alarm.id)
        put("label", alarm.label)
        put("enabled", alarm.enabled)
        put("schedule", encodeSchedule(alarm.schedule))
        put("rotationPlan", alarm.rotationPlan?.let(::encodeRotationPlan) ?: JsonNull)
        put("rotationPosition", alarm.rotationPosition)
        put("googleTaskLink", alarm.googleTaskLink?.let { link ->
            buildJsonObject {
                put("taskListId", link.taskListId)
                putNullableString("taskId", link.taskId)
            }
        } ?: JsonNull)
        put("wakeConfirmationMode", alarm.wakeConfirmationMode.name)
        put("revision", alarm.revision)
        put("createdAt", alarm.createdAt.toString())
        put("updatedAt", alarm.updatedAt.toString())
    }

    private fun decodeAlarm(value: JsonObject): AlarmDefinition = AlarmDefinition(
        id = value.requiredString("id"),
        label = value.requiredString("label"),
        enabled = value.requiredBoolean("enabled"),
        schedule = decodeSchedule(value.requiredObject("schedule")),
        rotationPlan = value.optionalObject("rotationPlan")?.let(::decodeRotationPlan),
        rotationPosition = value.requiredLong("rotationPosition"),
        googleTaskLink = value.optionalObject("googleTaskLink")?.let { link ->
            GoogleTaskLink(
                taskListId = link.requiredString("taskListId"),
                taskId = link.optionalString("taskId"),
            )
        },
        wakeConfirmationMode = value.optionalString("wakeConfirmationMode")?.let { mode ->
            WakeConfirmationMode.entries.firstOrNull { it.name == mode }
                ?: throw AlarmBackupFormatException(
                    "Backup contains an invalid follow-up check mode",
                )
        } ?: WakeConfirmationMode.USE_APP_SETTING,
        revision = value.requiredLong("revision"),
        createdAt = Instant.parse(value.requiredString("createdAt")),
        updatedAt = Instant.parse(value.requiredString("updatedAt")),
    )

    private fun encodeSchedule(schedule: Schedule): JsonObject = buildJsonObject {
        put("zoneId", schedule.zoneId.id)
        put("startDate", schedule.startDate.toString())
        putNullableString("endDateInclusive", schedule.endDateInclusive?.toString())
        putNullableNumber("maxOccurrences", schedule.maxOccurrences)
        put("excludedDates", dateArray(schedule.excludedDates))
        put("rule", encodeRule(schedule.rule))
    }

    private fun decodeSchedule(value: JsonObject): Schedule = Schedule(
        zoneId = ZoneId.of(value.requiredString("zoneId")),
        startDate = LocalDate.parse(value.requiredString("startDate")),
        rule = decodeRule(value.requiredObject("rule")),
        endDateInclusive = value.optionalString("endDateInclusive")?.let(LocalDate::parse),
        maxOccurrences = value.optionalInt("maxOccurrences"),
        excludedDates = value.requiredArray("excludedDates")
            .mapTo(linkedSetOf()) { LocalDate.parse(it.jsonPrimitive.content) },
    )

    private fun encodeRule(rule: RecurrenceRule): JsonObject = buildJsonObject {
        when (rule) {
            is RecurrenceRule.Once -> {
                put("type", "once")
                put("date", rule.date.toString())
                put("time", rule.time.toString())
            }
            is RecurrenceRule.Daily -> {
                put("type", "daily")
                put("time", rule.time.toString())
                put("everyDays", rule.everyDays)
            }
            is RecurrenceRule.Weekly -> {
                put("type", "weekly")
                put("time", rule.time.toString())
                put("days", dayArray(rule.days))
                put("everyWeeks", rule.everyWeeks)
            }
            is RecurrenceRule.Monthly -> {
                put("type", "monthly")
                put("time", rule.time.toString())
                put("everyMonths", rule.everyMonths)
                put("pattern", encodeMonthlyPattern(rule.pattern))
            }
            is RecurrenceRule.Yearly -> {
                put("type", "yearly")
                put("time", rule.time.toString())
                put("month", rule.month.name)
                put("dayOfMonth", rule.dayOfMonth)
                put("daysOfMonth", intArray(rule.daysOfMonth.sorted()))
                put("everyYears", rule.everyYears)
                put("overflowPolicy", rule.overflowPolicy.name)
            }
            is RecurrenceRule.SpecificDates -> {
                put("type", "specificDates")
                put("time", rule.time.toString())
                put("dates", dateArray(rule.dates))
            }
            is RecurrenceRule.HourlyWindow -> {
                put("type", "hourlyWindow")
                put("startTime", rule.startTime.toString())
                put("endTimeInclusive", rule.endTimeInclusive.toString())
                put("everyHours", rule.everyHours)
                put("days", dayArray(rule.days))
            }
            is RecurrenceRule.FixedInterval -> {
                put("type", "fixedInterval")
                put("startTime", rule.startTime.toString())
                put("everyMinutes", rule.everyMinutes)
            }
            is RecurrenceRule.OnOffCycle -> {
                put("type", "onOffCycle")
                put("time", rule.time.toString())
                put("onDays", rule.onDays)
                put("offDays", rule.offDays)
            }
        }
    }

    private fun decodeRule(value: JsonObject): RecurrenceRule = when (value.requiredString("type")) {
        "once" -> RecurrenceRule.Once(
            date = LocalDate.parse(value.requiredString("date")),
            time = LocalTime.parse(value.requiredString("time")),
        )
        "daily" -> RecurrenceRule.Daily(
            time = LocalTime.parse(value.requiredString("time")),
            everyDays = value.requiredInt("everyDays"),
        )
        "weekly" -> RecurrenceRule.Weekly(
            time = LocalTime.parse(value.requiredString("time")),
            days = value.requiredDays("days"),
            everyWeeks = value.requiredInt("everyWeeks"),
        )
        "monthly" -> RecurrenceRule.Monthly(
            time = LocalTime.parse(value.requiredString("time")),
            pattern = decodeMonthlyPattern(value.requiredObject("pattern")),
            everyMonths = value.requiredInt("everyMonths"),
        )
        "yearly" -> RecurrenceRule.Yearly(
            time = LocalTime.parse(value.requiredString("time")),
            month = Month.valueOf(value.requiredString("month")),
            daysOfMonth = value.optionalInts("daysOfMonth")
                ?: setOf(value.requiredInt("dayOfMonth")),
            everyYears = value.requiredInt("everyYears"),
            overflowPolicy = DateOverflowPolicy.valueOf(value.requiredString("overflowPolicy")),
        )
        "specificDates" -> RecurrenceRule.SpecificDates(
            time = LocalTime.parse(value.requiredString("time")),
            dates = value.requiredDates("dates"),
        )
        "hourlyWindow" -> RecurrenceRule.HourlyWindow(
            startTime = LocalTime.parse(value.requiredString("startTime")),
            endTimeInclusive = LocalTime.parse(value.requiredString("endTimeInclusive")),
            everyHours = value.requiredInt("everyHours"),
            days = value.requiredDays("days"),
        )
        "fixedInterval" -> RecurrenceRule.FixedInterval(
            startTime = LocalTime.parse(value.requiredString("startTime")),
            everyMinutes = value.requiredInt("everyMinutes"),
        )
        "onOffCycle" -> RecurrenceRule.OnOffCycle(
            time = LocalTime.parse(value.requiredString("time")),
            onDays = value.requiredInt("onDays"),
            offDays = value.requiredInt("offDays"),
        )
        else -> throw AlarmBackupFormatException("Backup has an unknown recurrence type")
    }

    private fun encodeMonthlyPattern(pattern: MonthlyPattern): JsonObject = buildJsonObject {
        when (pattern) {
            is MonthlyPattern.DayOfMonth -> {
                put("type", "dayOfMonth")
                put("day", pattern.day)
                put("overflowPolicy", pattern.overflowPolicy.name)
            }
            is MonthlyPattern.DaysOfMonth -> {
                put("type", "daysOfMonth")
                put("days", intArray(pattern.days.sorted()))
                put("overflowPolicy", pattern.overflowPolicy.name)
            }
            is MonthlyPattern.NthWeekday -> {
                // A shifted day gets its own type, so an older build refuses it instead of
                // ringing on the unshifted day.
                put("type", if (pattern.dayOffset == 0) "nthWeekday" else "nthWeekdayShifted")
                put("ordinal", pattern.ordinal)
                put("dayOfWeek", pattern.dayOfWeek.name)
                if (pattern.dayOffset != 0) put("dayOffset", pattern.dayOffset)
            }
        }
    }

    private fun decodeMonthlyPattern(value: JsonObject): MonthlyPattern =
        when (value.requiredString("type")) {
            "dayOfMonth" -> MonthlyPattern.DayOfMonth(
                day = value.requiredInt("day"),
                overflowPolicy = DateOverflowPolicy.valueOf(
                    value.requiredString("overflowPolicy"),
                ),
            )
            "daysOfMonth" -> MonthlyPattern.DaysOfMonth(
                days = value.requiredArray("days")
                    .mapTo(linkedSetOf()) { it.jsonPrimitive.int },
                overflowPolicy = DateOverflowPolicy.valueOf(
                    value.requiredString("overflowPolicy"),
                ),
            )
            "nthWeekday" -> MonthlyPattern.NthWeekday(
                ordinal = value.requiredInt("ordinal"),
                dayOfWeek = DayOfWeek.valueOf(value.requiredString("dayOfWeek")),
            )
            "nthWeekdayShifted" -> MonthlyPattern.NthWeekday(
                ordinal = value.requiredInt("ordinal"),
                dayOfWeek = DayOfWeek.valueOf(value.requiredString("dayOfWeek")),
                dayOffset = value.requiredInt("dayOffset"),
            )
            else -> throw AlarmBackupFormatException("Backup has an unknown monthly pattern")
        }

    private fun encodeRotationPlan(plan: RotationPlan): JsonObject = buildJsonObject {
        put("advanceMode", plan.advanceMode.name)
        put("steps", buildJsonArray {
            plan.steps.forEach { step ->
                add(buildJsonObject {
                    put("id", step.id)
                    put("title", step.title)
                    putNullableString("details", step.details)
                    put("repeatCount", step.repeatCount)
                })
            }
        })
    }

    private fun decodeRotationPlan(value: JsonObject): RotationPlan = RotationPlan(
        steps = value.requiredArray("steps").map { element ->
            val step = element.jsonObject
            RotationStep(
                id = step.requiredString("id"),
                title = step.requiredString("title"),
                details = step.optionalString("details"),
                repeatCount = step.requiredInt("repeatCount"),
            )
        },
        advanceMode = RotationAdvanceMode.valueOf(value.requiredString("advanceMode")),
    )

    private fun dayArray(days: Set<DayOfWeek>): JsonArray = buildJsonArray {
        days.sortedBy(DayOfWeek::getValue).forEach { add(JsonPrimitive(it.name)) }
    }

    private fun dateArray(dates: Set<LocalDate>): JsonArray = buildJsonArray {
        dates.sorted().forEach { add(JsonPrimitive(it.toString())) }
    }

    private fun intArray(values: List<Int>): JsonArray = buildJsonArray {
        values.forEach { add(JsonPrimitive(it)) }
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableString(
        name: String,
        value: String?,
    ) {
        put(name, value?.let(::JsonPrimitive) ?: JsonNull)
    }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableNumber(
        name: String,
        value: Number?,
    ) {
        put(name, value?.let(::JsonPrimitive) ?: JsonNull)
    }

    private fun JsonObject.requiredString(name: String): String =
        this[name]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
            ?: throw AlarmBackupFormatException("Backup is missing $name")

    private fun JsonObject.optionalString(name: String): String? =
        this[name]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content

    private fun JsonObject.requiredInt(name: String): Int =
        this[name]?.takeUnless { it is JsonNull }?.jsonPrimitive?.int
            ?: throw AlarmBackupFormatException("Backup is missing $name")

    private fun JsonObject.optionalInt(name: String): Int? =
        this[name]?.takeUnless { it is JsonNull }?.jsonPrimitive?.int

    private fun JsonObject.optionalLong(name: String): Long? =
        this[name]?.takeUnless { it is JsonNull }?.jsonPrimitive?.long

    private fun JsonObject.optionalBoolean(name: String): Boolean? =
        this[name]?.takeUnless { it is JsonNull }?.jsonPrimitive?.boolean

    private fun JsonObject.requiredLong(name: String): Long =
        this[name]?.takeUnless { it is JsonNull }?.jsonPrimitive?.long
            ?: throw AlarmBackupFormatException("Backup is missing $name")

    private fun JsonObject.requiredBoolean(name: String): Boolean =
        this[name]?.takeUnless { it is JsonNull }?.jsonPrimitive?.boolean
            ?: throw AlarmBackupFormatException("Backup is missing $name")

    private fun JsonObject.requiredArray(name: String): JsonArray =
        this[name]?.takeUnless { it is JsonNull }?.jsonArray
            ?: throw AlarmBackupFormatException("Backup is missing $name")

    private fun JsonObject.requiredObject(name: String): JsonObject =
        this[name]?.takeUnless { it is JsonNull }?.jsonObject
            ?: throw AlarmBackupFormatException("Backup is missing $name")

    private fun JsonObject.optionalObject(name: String): JsonObject? =
        this[name]?.takeUnless { it is JsonNull }?.jsonObject

    private fun JsonObject.requiredDays(name: String): Set<DayOfWeek> =
        requiredArray(name).mapTo(linkedSetOf()) { DayOfWeek.valueOf(it.jsonPrimitive.content) }

    private fun JsonObject.requiredDates(name: String): Set<LocalDate> =
        requiredArray(name).mapTo(linkedSetOf()) { LocalDate.parse(it.jsonPrimitive.content) }

    private fun JsonObject.optionalInts(name: String): Set<Int>? =
        this[name]?.takeUnless { it is JsonNull }?.jsonArray
            ?.mapTo(linkedSetOf()) { it.jsonPrimitive.int }
}
