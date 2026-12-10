package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.core.RotationPlan
import com.rohitvarma.ringwise.core.RotationStep
import com.rohitvarma.ringwise.core.Schedule
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

data class AmdroidAlarmRecord(
    val sourceId: Long,
    val label: String,
    val hour: Int,
    val minute: Int,
    val days: Set<DayOfWeek>,
    val enabled: Boolean,
    val recurrenceCode: Int,
    val advancedRule: String?,
    val advancedStartDateEpochMilli: Long,
    val year: Int,
    val zeroBasedMonth: Int,
    val dayOfMonth: Int,
    val interval: Int,
    val intervalFrom: Int,
    val intervalTo: Int,
)

data class AmdroidLegacySnapshot(
    val alarms: List<AmdroidAlarmRecord>,
    val snoozeChoices: List<Int>,
    val usualSnoozeMinutes: Int?,
)

data class AmdroidConversionReport(
    val sourceRowCount: Int,
    val importedAlarmCount: Int,
    val disabledAlarmCount: Int,
    val mergedRotatingPairCount: Int,
    val skippedExpiredCount: Int,
    val skippedUnsupportedCount: Int,
)

data class AmdroidConversionResult(
    val alarms: List<AlarmDefinition>,
    val settings: BackupSettings,
    val report: AmdroidConversionReport,
)

object AmdroidLegacyConverter {
    fun convert(
        snapshot: AmdroidLegacySnapshot,
        now: Instant,
        zoneId: ZoneId,
    ): AmdroidConversionResult {
        val parsedAdvanced = snapshot.alarms
            .filter { it.recurrenceCode == ADVANCED }
            .mapNotNull { record -> parseAdvanced(record, zoneId)?.let { record to it } }
            .toMutableList()
        val consumedIds = mutableSetOf<Long>()
        val imported = mutableListOf<AlarmDefinition>()
        var rotatingPairs = 0

        parsedAdvanced
            .filter { (_, parsed) ->
                parsed.rule is RecurrenceRule.Daily &&
                    parsed.rule.everyDays == 2 &&
                    parsed.endDateInclusive == null &&
                    parsed.maxOccurrences == null
            }
            .groupBy { (record, _) -> LocalTime.of(record.hour, record.minute) }
            .values
            .forEach { candidates ->
                val orderedCandidates = candidates.sortedBy { it.second.startDate }
                orderedCandidates.forEachIndexed { index, first ->
                    if (first.first.sourceId in consumedIds) return@forEachIndexed
                    val second = orderedCandidates.drop(index + 1).firstOrNull { candidate ->
                        candidate.first.sourceId !in consumedIds &&
                            candidate.second.startDate == first.second.startDate.plusDays(1) &&
                            candidate.first.enabled == first.first.enabled &&
                            labelsDescribeAlternatives(
                                first.first.importedLabel(),
                                candidate.first.importedLabel(),
                            )
                    } ?: return@forEachIndexed
                    imported += alternatingAlarm(first, second, now, zoneId)
                    consumedIds += first.first.sourceId
                    consumedIds += second.first.sourceId
                    rotatingPairs += 1
                }
            }

        var skippedExpired = 0
        var skippedUnsupported = 0
        val specificRecords = mutableListOf<AmdroidAlarmRecord>()
        snapshot.alarms.forEach { record ->
            if (record.sourceId in consumedIds) return@forEach
            when (record.recurrenceCode) {
                DAILY -> imported += dailyAlarm(record, now, zoneId)
                ADVANCED -> {
                    val parsed = parsedAdvanced.firstOrNull { it.first.sourceId == record.sourceId }
                        ?.second
                    if (parsed == null) {
                        skippedUnsupported += 1
                    } else {
                        imported += alarmFromParsedAdvanced(record, parsed, now, zoneId)
                    }
                }
                NO_REPEAT -> {
                    val alarm = oneTimeAlarm(record, now, zoneId)
                    if (alarm == null) skippedExpired += 1 else imported += alarm
                }
                SPECIFIC_DATES -> specificRecords += record
                COUNTDOWN_TIMER, ON_OFF_DAYS -> skippedUnsupported += 1
                HOURLY -> {
                    val alarm = hourlyAlarm(record, now, zoneId)
                    if (alarm == null) skippedUnsupported += 1 else imported += alarm
                }
                else -> skippedUnsupported += 1
            }
        }

        specificRecords
            .groupBy { record ->
                SpecificGroupKey(
                    label = record.importedLabel(),
                    hour = record.hour,
                    minute = record.minute,
                    enabled = record.enabled,
                )
            }
            .forEach { (key, records) ->
                val futureDates = records.mapNotNull { record ->
                    record.legacyDateOrNull()?.takeIf { date ->
                        date.atTime(key.hour, key.minute).atZone(zoneId).toInstant() > now
                    }
                }.toSortedSet()
                skippedExpired += records.size - futureDates.size
                if (futureDates.isNotEmpty()) {
                    imported += newAlarm(
                        id = "amdroid-dates-${records.minOf(AmdroidAlarmRecord::sourceId)}",
                        label = key.label,
                        enabled = key.enabled,
                        schedule = Schedule(
                            zoneId = zoneId,
                            startDate = futureDates.first(),
                            rule = RecurrenceRule.SpecificDates(
                                time = LocalTime.of(key.hour, key.minute),
                                dates = futureDates,
                            ),
                        ),
                        now = now,
                    )
                }
            }

        val sortedAlarms = imported
            .distinctBy(AlarmDefinition::id)
            .sortedWith(compareBy({ !it.enabled }, { it.label.lowercase() }, AlarmDefinition::id))
        val choices = snapshot.snoozeChoices
            .asSequence()
            .filter { it in 1..180 }
            .distinct()
            .take(SnoozeConfiguration.MAX_CHOICES)
            .sorted()
            .toList()
            .takeIf { it.size >= SnoozeConfiguration.MIN_CHOICES }
            ?: SnoozeConfiguration.DEFAULT_CHOICES
        return AmdroidConversionResult(
            alarms = sortedAlarms,
            settings = BackupSettings(
                snoozeChoices = choices,
                lastUsedSnoozeMinutes = snapshot.usualSnoozeMinutes?.takeIf { it in choices },
            ),
            report = AmdroidConversionReport(
                sourceRowCount = snapshot.alarms.size,
                importedAlarmCount = sortedAlarms.size,
                disabledAlarmCount = sortedAlarms.count { !it.enabled },
                mergedRotatingPairCount = rotatingPairs,
                skippedExpiredCount = skippedExpired,
                skippedUnsupportedCount = skippedUnsupported,
            ),
        )
    }

    private fun dailyAlarm(
        record: AmdroidAlarmRecord,
        now: Instant,
        zoneId: ZoneId,
    ): AlarmDefinition {
        val time = record.validTime()
        val startDate = record.startDate(zoneId, now)
        val rule = if (record.days.isEmpty() || record.days.size == DayOfWeek.entries.size) {
            RecurrenceRule.Daily(time)
        } else {
            RecurrenceRule.Weekly(time, record.days)
        }
        return newAlarm(
            id = record.stableId(),
            label = record.importedLabel(),
            enabled = record.enabled,
            schedule = Schedule(zoneId, startDate, rule),
            now = now,
        )
    }

    private fun oneTimeAlarm(
        record: AmdroidAlarmRecord,
        now: Instant,
        zoneId: ZoneId,
    ): AlarmDefinition? {
        val date = record.legacyDateOrNull() ?: return null
        val time = record.validTime()
        if (date.atTime(time).atZone(zoneId).toInstant() <= now) return null
        return newAlarm(
            id = record.stableId(),
            label = record.importedLabel(),
            enabled = record.enabled,
            schedule = Schedule(zoneId, date, RecurrenceRule.Once(date, time)),
            now = now,
        )
    }

    private fun hourlyAlarm(
        record: AmdroidAlarmRecord,
        now: Instant,
        zoneId: ZoneId,
    ): AlarmDefinition? {
        if (record.interval <= 0 || record.interval % 60 != 0) return null
        val start = record.intervalFrom.hhmmOrNull() ?: return null
        val end = record.intervalTo.hhmmOrNull() ?: return null
        if (end < start) return null
        return newAlarm(
            id = record.stableId(),
            label = record.importedLabel(),
            enabled = record.enabled,
            schedule = Schedule(
                zoneId = zoneId,
                startDate = record.startDate(zoneId, now),
                rule = RecurrenceRule.HourlyWindow(
                    startTime = start,
                    endTimeInclusive = end,
                    everyHours = (record.interval / 60).coerceAtLeast(1),
                    days = record.days.ifEmpty { DayOfWeek.entries.toSet() },
                ),
            ),
            now = now,
        )
    }

    private fun alarmFromParsedAdvanced(
        record: AmdroidAlarmRecord,
        parsed: ParsedAdvanced,
        now: Instant,
        zoneId: ZoneId,
    ): AlarmDefinition = newAlarm(
        id = record.stableId(),
        label = record.importedLabel(),
        enabled = record.enabled,
        schedule = Schedule(
            zoneId = zoneId,
            startDate = parsed.startDate,
            rule = parsed.rule,
            endDateInclusive = parsed.endDateInclusive,
            maxOccurrences = parsed.maxOccurrences,
        ),
        now = now,
    )

    private fun alternatingAlarm(
        first: Pair<AmdroidAlarmRecord, ParsedAdvanced>,
        second: Pair<AmdroidAlarmRecord, ParsedAdvanced>,
        now: Instant,
        zoneId: ZoneId,
    ): AlarmDefinition {
        val ordered = listOf(first, second).sortedBy { it.second.startDate }
        val startDate = ordered.first().second.startDate
        val time = ordered.first().first.validTime()
        val localNow = now.atZone(zoneId)
        val nextDate = when {
            localNow.toLocalDate() < startDate -> startDate
            localNow.toLocalTime() < time -> localNow.toLocalDate()
            else -> localNow.toLocalDate().plusDays(1)
        }
        val position = ChronoUnit.DAYS.between(startDate, maxOf(startDate, nextDate))
        val ids = ordered.map { it.first.sourceId }.sorted()
        val steps = ordered.map { (record, _) ->
            RotationStep(
                id = "amdroid-step-${record.sourceId}",
                title = record.importedLabel(),
            )
        }
        return newAlarm(
            id = "amdroid-rotation-${ids.joinToString("-")}",
            label = alternatingLabel(steps.map(RotationStep::title)),
            enabled = ordered.any { it.first.enabled },
            schedule = Schedule(
                zoneId = zoneId,
                startDate = startDate,
                rule = RecurrenceRule.Daily(time),
            ),
            rotationPlan = RotationPlan(steps, RotationAdvanceMode.EACH_OCCURRENCE),
            rotationPosition = position,
            now = now,
        )
    }

    private fun parseAdvanced(
        record: AmdroidAlarmRecord,
        zoneId: ZoneId,
    ): ParsedAdvanced? {
        val fields = record.advancedRule
            ?.split(';')
            ?.mapNotNull { token ->
                val separator = token.indexOf('=')
                if (separator <= 0) null else token.substring(0, separator) to token.substring(separator + 1)
            }
            ?.toMap()
            ?: return null
        val startDate = record.startDate(zoneId, Instant.EPOCH)
        val time = record.validTime()
        val interval = fields["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val rule = when (fields["FREQ"]) {
            "DAILY" -> RecurrenceRule.Daily(time, interval)
            "WEEKLY" -> {
                val days = fields["BYDAY"]
                    ?.split(',')
                    ?.mapNotNull(::parseRRuleDay)
                    ?.toSet()
                    .orEmpty()
                    .ifEmpty { record.days }
                    .ifEmpty { setOf(startDate.dayOfWeek) }
                RecurrenceRule.Weekly(time, days, interval)
            }
            "MONTHLY" -> RecurrenceRule.Monthly(
                time = time,
                pattern = MonthlyPattern.DayOfMonth(startDate.dayOfMonth),
                everyMonths = interval,
            )
            "YEARLY" -> RecurrenceRule.Yearly(
                time = time,
                month = startDate.month,
                dayOfMonth = startDate.dayOfMonth,
                everyYears = interval,
            )
            else -> return null
        }
        return ParsedAdvanced(
            startDate = startDate,
            rule = rule,
            endDateInclusive = fields["UNTIL"]?.let { parseUntil(it, zoneId) },
            maxOccurrences = fields["COUNT"]?.toIntOrNull()?.takeIf { it > 0 },
        )
    }

    private fun parseUntil(value: String, zoneId: ZoneId): LocalDate? = runCatching {
        when {
            value.length == 8 -> LocalDate.parse(value, BASIC_DATE_FORMAT)
            else -> Instant.from(RRULE_UNTIL_FORMAT.parse(value)).atZone(zoneId).toLocalDate()
        }
    }.getOrNull()

    private fun parseRRuleDay(value: String): DayOfWeek? = when (value.takeLast(2)) {
        "MO" -> DayOfWeek.MONDAY
        "TU" -> DayOfWeek.TUESDAY
        "WE" -> DayOfWeek.WEDNESDAY
        "TH" -> DayOfWeek.THURSDAY
        "FR" -> DayOfWeek.FRIDAY
        "SA" -> DayOfWeek.SATURDAY
        "SU" -> DayOfWeek.SUNDAY
        else -> null
    }

    private fun newAlarm(
        id: String,
        label: String,
        enabled: Boolean,
        schedule: Schedule,
        now: Instant,
        rotationPlan: RotationPlan? = null,
        rotationPosition: Long = 0,
    ): AlarmDefinition = AlarmDefinition(
        id = id,
        label = label,
        enabled = enabled,
        schedule = schedule,
        rotationPlan = rotationPlan,
        rotationPosition = rotationPosition,
        createdAt = now,
        updatedAt = now,
    )

    private fun AmdroidAlarmRecord.validTime(): LocalTime = LocalTime.of(
        hour.coerceIn(0, 23),
        minute.coerceIn(0, 59),
    )

    private fun AmdroidAlarmRecord.legacyDateOrNull(): LocalDate? = runCatching {
        val month = zeroBasedMonth + 1
        val maxDay = YearMonth.of(year, month).lengthOfMonth()
        LocalDate.of(year, month, dayOfMonth.coerceIn(1, maxDay))
    }.getOrNull()

    private fun AmdroidAlarmRecord.startDate(zoneId: ZoneId, fallback: Instant): LocalDate =
        advancedStartDateEpochMilli
            .takeIf { it > 0 }
            ?.let { Instant.ofEpochMilli(it).atZone(zoneId).toLocalDate() }
            ?: legacyDateOrNull()
            ?: fallback.atZone(zoneId).toLocalDate()

    private fun AmdroidAlarmRecord.importedLabel(): String =
        label.trim().ifBlank { "Imported alarm #$sourceId" }

    private fun AmdroidAlarmRecord.stableId(): String = "amdroid-$sourceId"

    private fun Int.hhmmOrNull(): LocalTime? = runCatching {
        LocalTime.of(this / 100, this % 100)
    }.getOrNull()

    private fun alternatingLabel(labels: List<String>): String {
        val commonSuffix = commonSuffixWords(labels)
        return if (commonSuffix.isNotEmpty()) {
            commonSuffix.joinToString(" ").replaceFirstChar(Char::uppercase) + " · alternating"
        } else {
            "Alternating imported alarm"
        }
    }

    private fun labelsDescribeAlternatives(first: String, second: String): Boolean =
        !first.equals(second, ignoreCase = true) &&
            commonSuffixWords(listOf(first, second)).size >= 2

    private fun commonSuffixWords(labels: List<String>): List<String> {
        val words = labels.map { it.trim().split(Regex("\\s+")) }
        return buildList {
            val shortest = words.minOfOrNull(List<String>::size) ?: 0
            for (offset in 1..shortest) {
                val candidates = words.map { it[it.size - offset] }
                if (candidates.map(String::lowercase).distinct().size != 1) break
                add(0, candidates.first())
            }
        }
    }

    private data class ParsedAdvanced(
        val startDate: LocalDate,
        val rule: RecurrenceRule,
        val endDateInclusive: LocalDate?,
        val maxOccurrences: Int?,
    )

    private data class SpecificGroupKey(
        val label: String,
        val hour: Int,
        val minute: Int,
        val enabled: Boolean,
    )

    private const val DAILY = 0
    private const val ADVANCED = 1
    private const val NO_REPEAT = 2
    private const val SPECIFIC_DATES = 3
    private const val COUNTDOWN_TIMER = 4
    private const val ON_OFF_DAYS = 5
    private const val HOURLY = 9
    private val BASIC_DATE_FORMAT = DateTimeFormatter.BASIC_ISO_DATE
    private val RRULE_UNTIL_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssX")
}
