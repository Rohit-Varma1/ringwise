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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId

class AlarmBackupTest {
    private val created = Instant.parse("2026-08-09T12:00:00Z")
    private val updated = Instant.parse("2026-08-09T13:00:00Z")

    @Test
    fun codec_roundTripsEveryRuleAndSettings() {
        val rules = listOf(
            RecurrenceRule.Once(LocalDate.of(2026, 8, 10), LocalTime.of(7, 15)),
            RecurrenceRule.Daily(LocalTime.of(8, 0), everyDays = 2),
            RecurrenceRule.Weekly(
                LocalTime.of(9, 30),
                setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
                everyWeeks = 3,
            ),
            RecurrenceRule.Monthly(
                LocalTime.of(10, 0),
                MonthlyPattern.DayOfMonth(31, DateOverflowPolicy.SKIP),
                everyMonths = 2,
            ),
            RecurrenceRule.Monthly(
                LocalTime.of(10, 3),
                MonthlyPattern.DaysOfMonth(setOf(1, 2, 3)),
            ),
            RecurrenceRule.Monthly(
                LocalTime.of(10, 5),
                MonthlyPattern.NthWeekday(-1, DayOfWeek.FRIDAY),
            ),
            // The second weekend's Sunday and the Saturday before the last Sunday.
            RecurrenceRule.Monthly(
                LocalTime.of(9, 0),
                MonthlyPattern.NthWeekday(2, DayOfWeek.SATURDAY, dayOffset = 1),
            ),
            RecurrenceRule.Monthly(
                LocalTime.of(9, 0),
                MonthlyPattern.NthWeekday(-1, DayOfWeek.SUNDAY, dayOffset = -1),
            ),
            RecurrenceRule.Yearly(
                LocalTime.of(11, 0),
                Month.FEBRUARY,
                setOf(28, 29),
                everyYears = 4,
                overflowPolicy = DateOverflowPolicy.SKIP,
            ),
            RecurrenceRule.SpecificDates(
                LocalTime.of(12, 0),
                setOf(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 10)),
            ),
            RecurrenceRule.HourlyWindow(
                LocalTime.of(8, 0),
                LocalTime.of(20, 0),
                everyHours = 3,
                days = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
            ),
            RecurrenceRule.FixedInterval(LocalTime.of(20, 30), everyMinutes = 15),
            RecurrenceRule.OnOffCycle(LocalTime.of(13, 0), onDays = 2, offDays = 3),
        )
        val alarms = rules.mapIndexed { index, rule -> alarm("alarm-$index", rule, index) }
        val backup = AlarmBackup(
            exportedAt = updated,
            appVersion = "0.1.0",
            alarms = alarms,
            settings = BackupSettings(
                snoozeChoices = listOf(5, 10, 20, 45),
                lastUsedSnoozeMinutes = 20,
                maxSnoozesPerOccurrence = 4,
                upcomingAdjustmentMinutes = 20,
                widgetAdjustments = WidgetAdjustmentConfiguration.create(listOf(7, 12), listOf(22, 75), 25),
                gradualVolumeEnabled = false,
                gradualVolumeSeconds = 120,
                alarmVibrationEnabled = true,
                alarmVibrationPulseMillis = 750,
                alarmVibrationPauseMillis = 1_500,
                alarmVibrationDelayed = true,
                alarmSoundEnabled = false,
                alarmSoundType = AlarmSoundType.RINGTONE,
                alarmSoundUri = "content://media/ringtone/42",
                useSystemAlarmVolume = false,
                alarmVolumePercent = 12,
                appThemePreset = AppThemePreset.CUSTOM,
                appThemePrimaryArgb = 0xFFE91E63,
                appThemeAccentArgb = 0xFFFFEA00,
                wakeConfirmationEnabled = true,
                wakeConfirmationDelayMinutes = 20,
                wakeConfirmationMaxReringAttempts = 3,
                ringingTimeoutMinutes = 6,
            ),
        )

        val encoded = AlarmBackupCodec.encode(backup)
        val decoded = AlarmBackupCodec.decode(encoded)

        assertEquals(backup, decoded)
        assertTrue(encoded.contains("Quoted \\\"label\\\""))
    }

    @Test
    fun codec_oldBackupWithoutSoundToggleKeepsSoundEnabled() {
        val current = AlarmBackupCodec.encode(
            AlarmBackup(updated, "0.1.0", emptyList(), BackupSettings(listOf(10, 20), null)),
        )
        val legacy = current.replace(Regex(",\\s*\"alarmSoundEnabled\"\\s*:\\s*true"), "")
        assertTrue(!legacy.contains("alarmSoundEnabled"))
        assertTrue(AlarmBackupCodec.decode(legacy).settings.alarmSoundEnabled)
    }

    @Test fun codec_oldBackupWithoutWidgetAdjustmentsKeepsTheExistingDefaults() {
        val current = AlarmBackupCodec.encode(
            AlarmBackup(updated, "0.1.0", emptyList(), BackupSettings(listOf(10, 20), null)),
        )
        val legacy = current.replace(Regex(",\\s*\"widgetAdjustments\"\\s*:\\s*\\{[^}]*}"), "")
        assertTrue(!legacy.contains("widgetAdjustments"))
        assertEquals(WidgetAdjustmentConfiguration.DEFAULT, AlarmBackupCodec.decode(legacy).settings.widgetAdjustments)
    }

    @Test(expected = AlarmBackupFormatException::class)
    fun codec_rejectsWidgetAmountsThatWouldCreateNegativeLaterButtons() {
        val current = AlarmBackupCodec.encode(
            AlarmBackup(updated, "0.1.0", emptyList(), BackupSettings(listOf(10, 20), null)),
        )
        AlarmBackupCodec.decode(current.replace("\"quickLaterMinutes\": 30", "\"quickLaterMinutes\": -30"))
    }

    @Test
    fun codec_oldBackupWithoutRingingTimeoutUsesFiveMinuteDefault() {
        val current = AlarmBackupCodec.encode(
            AlarmBackup(
                updated,
                "0.1.0",
                emptyList(),
                BackupSettings(listOf(10, 20), null, ringingTimeoutMinutes = 6),
            ),
        )
        val legacy = current.replace(
            Regex(",\\s*\"ringingTimeoutMinutes\"\\s*:\\s*6"),
            "",
        )

        val decoded = AlarmBackupCodec.decode(legacy)

        assertEquals(
            RingingTimeoutConfiguration.DEFAULT.minutes,
            decoded.settings.ringingTimeoutMinutes,
        )
    }

    @Test
    fun alarmPayload_roundTripsOneAlarmWithoutBackupSettings() {
        val expected = alarm(
            "sync-alarm",
            RecurrenceRule.OnOffCycle(LocalTime.of(7, 45), onDays = 2, offDays = 1),
            3,
        ).copy(
            googleTaskLink = GoogleTaskLink(taskId = "google-task-42"),
            wakeConfirmationMode = WakeConfirmationMode.ALWAYS,
        )

        val encoded = AlarmBackupCodec.encodeAlarmPayload(expected)
        val decoded = AlarmBackupCodec.decodeAlarmPayload(encoded)

        assertEquals(expected, decoded)
        assertTrue(encoded.contains("com.rohitvarma.ringwise.sync.alarm"))
    }

    @Test(expected = AlarmBackupFormatException::class)
    fun codec_rejectsDuplicateAlarmIds() {
        val alarm = alarm("same", RecurrenceRule.Daily(LocalTime.NOON), 0)
        val encoded = AlarmBackupCodec.encode(
            AlarmBackup(updated, "0.1.0", listOf(alarm, alarm), BackupSettings(listOf(10, 20), null)),
        )

        AlarmBackupCodec.decode(encoded)
    }

    @Test
    fun codec_rejectsBackupsFromANewerSchema() {
        val encoded = AlarmBackupCodec.encode(
            AlarmBackup(updated, "0.1.0", emptyList(), BackupSettings(listOf(10, 20), null)),
        ).replaceFirst("\"schemaVersion\": 1", "\"schemaVersion\": 99")

        val error = runCatching { AlarmBackupCodec.decode(encoded) }.exceptionOrNull()

        assertTrue(error is AlarmBackupFormatException)
        assertTrue(error?.message.orEmpty().contains("newer app"))
    }

    @Test
    fun planner_updatesMatchesWithNewRevisionAndAddsNewAlarms() {
        val current = alarm("matching", RecurrenceRule.Daily(LocalTime.NOON), 0).copy(revision = 5)
        val incomingMatch = current.copy(label = "Imported", revision = 2)
        val incomingNew = alarm("new", RecurrenceRule.Daily(LocalTime.MIDNIGHT), 1)
        val now = Instant.parse("2026-08-10T12:00:00Z")

        val plan = AlarmImportPlanner.plan(
            imported = listOf(incomingMatch, incomingNew),
            existing = listOf(current),
            mode = AlarmImportMode.UPDATE_MATCHING,
            now = now,
        )

        assertEquals(1, plan.newAlarmCount)
        assertEquals(1, plan.updatedAlarmCount)
        assertEquals(0, plan.copiedAlarmCount)
        assertEquals(6, plan.alarmsToSave.first { it.id == "matching" }.revision)
        assertEquals(now, plan.alarmsToSave.first { it.id == "matching" }.updatedAt)
    }

    @Test
    fun planner_keepBothCreatesFreshIndependentAlarmIds() {
        val incoming = listOf(
            alarm("one", RecurrenceRule.Daily(LocalTime.NOON), 0).copy(
                googleTaskLink = GoogleTaskLink(taskId = "shared-task"),
            ),
            alarm("two", RecurrenceRule.Daily(LocalTime.MIDNIGHT), 1),
        )
        val ids = ArrayDeque(listOf("copy-one", "copy-two"))
        val now = Instant.parse("2026-08-10T12:00:00Z")

        val plan = AlarmImportPlanner.plan(
            imported = incoming,
            existing = incoming,
            mode = AlarmImportMode.KEEP_BOTH,
            now = now,
            newId = { ids.removeFirst() },
        )

        assertEquals(2, plan.copiedAlarmCount)
        assertEquals(listOf("copy-one", "copy-two"), plan.alarmsToSave.map(AlarmDefinition::id))
        assertTrue(plan.alarmsToSave.all { it.revision == 1L && it.createdAt == now })
        assertTrue(plan.alarmsToSave.all { it.googleTaskLink == null })
    }

    private fun alarm(
        id: String,
        rule: RecurrenceRule,
        index: Int,
    ): AlarmDefinition = AlarmDefinition(
        id = id,
        label = if (index == 0) "Quoted \"label\"" else "Alarm $index",
        enabled = index % 2 == 0,
        schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = LocalDate.of(2026, 8, 9),
            rule = rule,
            endDateInclusive = if (rule is RecurrenceRule.Once) null else LocalDate.of(2030, 12, 31),
            maxOccurrences = null,
            excludedDates = setOf(LocalDate.of(2026, 12, 25)),
        ),
        rotationPlan = RotationPlan(
            steps = listOf(
                RotationStep("small", "Vacuum upstairs", "First step", 1),
                RotationStep("large", "Vacuum downstairs", null, 2),
            ),
            advanceMode = RotationAdvanceMode.ON_CONFIRMED_COMPLETION,
        ),
        rotationPosition = index.toLong(),
        revision = index.toLong() + 1,
        createdAt = created,
        updatedAt = updated,
    )
}
