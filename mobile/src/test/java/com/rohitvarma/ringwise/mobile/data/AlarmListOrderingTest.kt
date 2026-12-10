package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AlarmListOrderingTest {
    private val now = Instant.parse("2026-08-10T01:00:00Z")

    @Test
    fun enabledUpcomingAlarms_areOrderedByNextActualRingTime() {
        val unordered = listOf(
            dailyAlarm("lights-out", LocalTime.of(23, 25)),
            dailyAlarm("dishes", LocalTime.of(21, 40)),
            dailyAlarm("read", LocalTime.of(22, 55)),
            dailyAlarm("lunchbox", LocalTime.of(22, 5)),
            dailyAlarm("lock-doors", LocalTime.of(22, 35)),
        )

        assertEquals(
            listOf("dishes", "lunchbox", "lock-doors", "read", "lights-out"),
            AlarmListOrdering.sort(unordered, now).map(AlarmDefinition::id),
        )
    }

    @Test
    fun disabledAndExpiredAlarms_followEnabledUpcomingAlarms() {
        val enabledUpcoming = dailyAlarm("enabled-upcoming", LocalTime.of(23, 0))
        val disabledUpcoming = dailyAlarm(
            id = "disabled-upcoming",
            time = LocalTime.of(21, 30),
            enabled = false,
        )
        val enabledExpired = onceAlarm("enabled-expired", enabled = true)
        val disabledExpired = onceAlarm("disabled-expired", enabled = false)

        assertEquals(
            listOf(
                "enabled-upcoming",
                "disabled-upcoming",
                "enabled-expired",
                "disabled-expired",
            ),
            AlarmListOrdering.sort(
                listOf(disabledExpired, enabledExpired, disabledUpcoming, enabledUpcoming),
                now,
            ).map(AlarmDefinition::id),
        )
    }

    @Test
    fun skippedOccurrence_isNotUsedForListOrder() {
        val first = dailyAlarm("first", LocalTime.of(21, 50))
        val second = dailyAlarm("second", LocalTime.of(22, 15))
        val skipped = requireNotNull(OccurrencePlanner.next(listOf(first), now))

        assertEquals(
            listOf("second", "first"),
            AlarmListOrdering.sort(
                alarms = listOf(first, second),
                after = now,
                skippedOccurrences = listOf(skipped),
            ).map(AlarmDefinition::id),
        )
    }

    @Test
    fun carriedAdjustmentOrdersAlarmByMovedTimeAfterNormalTimePasses() {
        val after = Instant.parse("2026-08-12T12:00:00Z")
        val birthday = AlarmDefinition(
            id = "renewal",
            label = "Renew car registration",
            enabled = true,
            schedule = Schedule(
                zoneId = ZoneId.of("UTC"),
                startDate = LocalDate.of(2026, 8, 12),
                rule = RecurrenceRule.Daily(LocalTime.of(10, 5)),
            ),
            createdAt = after,
            updatedAt = after,
        )
        val evening = AlarmDefinition(
            id = "evening",
            label = "Evening",
            enabled = true,
            schedule = Schedule(
                zoneId = ZoneId.of("UTC"),
                startDate = LocalDate.of(2026, 8, 12),
                rule = RecurrenceRule.Daily(LocalTime.of(20, 0)),
            ),
            createdAt = after,
            updatedAt = after,
        )
        val scheduled = Instant.parse("2026-08-12T10:05:00Z")
        val moved = Instant.parse("2026-08-12T18:40:00Z")
        val adjustment = OccurrenceAdjustmentEntity(
            id = "renewal:${scheduled.toEpochMilli()}",
            alarmId = birthday.id,
            alarmRevision = birthday.revision,
            scheduleFingerprint = birthday.schedule.toString(),
            scheduledAtEpochMilli = scheduled.toEpochMilli(),
            adjustedAtEpochMilli = moved.toEpochMilli(),
            updatedAtEpochMilli = after.toEpochMilli(),
        )

        assertEquals(
            listOf("renewal", "evening"),
            AlarmListOrdering.sort(
                alarms = listOf(evening, birthday),
                after = after,
                adjustments = listOf(adjustment),
            ).map(AlarmDefinition::id),
        )
        assertEquals(
            moved,
            nextOccurrenceForAlarm(
                alarm = birthday,
                after = after,
                adjustments = listOf(adjustment),
            )?.effectiveAt,
        )
    }

    private fun dailyAlarm(
        id: String,
        time: LocalTime,
        enabled: Boolean = true,
    ): AlarmDefinition = alarm(
        id = id,
        enabled = enabled,
        rule = RecurrenceRule.Daily(time),
    )

    private fun onceAlarm(id: String, enabled: Boolean): AlarmDefinition = alarm(
        id = id,
        enabled = enabled,
        rule = RecurrenceRule.Once(LocalDate.of(2026, 8, 9), LocalTime.NOON),
    )

    private fun alarm(
        id: String,
        enabled: Boolean,
        rule: RecurrenceRule,
    ): AlarmDefinition = AlarmDefinition(
        id = id,
        label = id,
        enabled = enabled,
        schedule = Schedule(
            zoneId = ZoneId.of("America/New_York"),
            startDate = LocalDate.of(2026, 8, 9),
            rule = rule,
        ),
        createdAt = Instant.parse("2026-08-01T00:00:00Z"),
        updatedAt = Instant.parse("2026-08-01T00:00:00Z"),
    )
}
