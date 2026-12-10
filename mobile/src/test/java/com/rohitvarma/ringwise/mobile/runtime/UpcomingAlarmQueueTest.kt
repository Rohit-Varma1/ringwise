package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class UpcomingAlarmQueueTest {
    private val now = Instant.parse("2026-08-12T12:00:00Z")

    @Test
    fun queueOrdersSeveralAlarmsByTheirEffectiveTimes() {
        val first = alarm("first", LocalTime.of(13, 0))
        val second = alarm("second", LocalTime.of(14, 0))

        val rows = planUpcomingAlarmQueue(
            alarms = listOf(second, first),
            active = emptyList(),
            skipped = emptyList(),
            adjustments = emptyList(),
            after = now,
            limit = 5,
        )

        assertEquals(listOf("first", "second", "first", "second", "first"), rows.map { it.alarm.id })
        assertEquals(Instant.parse("2026-08-12T13:00:00Z"), rows.first().occurrence.effectiveAt)
    }

    @Test
    fun aFutureOverrideCanMoveTheSecondAlarmAheadWithoutChangingItsNormalTime() {
        val first = alarm("first", LocalTime.of(13, 0))
        val second = alarm("second", LocalTime.of(14, 0))
        val normalSecondTime = Instant.parse("2026-08-12T14:00:00Z")
        val adjustment = OccurrenceAdjustmentEntity(
            id = "second:${normalSecondTime.toEpochMilli()}",
            alarmId = second.id,
            alarmRevision = second.revision,
            scheduleFingerprint = scheduleFingerprint(second),
            scheduledAtEpochMilli = normalSecondTime.toEpochMilli(),
            adjustedAtEpochMilli = Instant.parse("2026-08-12T12:30:00Z").toEpochMilli(),
            updatedAtEpochMilli = now.toEpochMilli(),
        )

        val row = planUpcomingAlarmQueue(
            alarms = listOf(first, second),
            active = emptyList(),
            skipped = emptyList(),
            adjustments = listOf(adjustment),
            after = now,
            limit = 2,
        ).first()

        assertEquals("second", row.alarm.id)
        assertEquals(normalSecondTime, row.occurrence.scheduledAt)
        assertEquals(Instant.parse("2026-08-12T12:30:00Z"), row.occurrence.adjustedAt)
    }

    @Test
    fun movedOccurrenceStaysInQueueAfterItsNormalTimePasses() {
        val birthday = alarm("birthday", LocalTime.of(9, 19))
        val normalTime = Instant.parse("2026-08-12T09:19:00Z")
        val movedTime = Instant.parse("2026-08-12T19:10:00Z")
        val adjustment = OccurrenceAdjustmentEntity(
            id = "birthday:${normalTime.toEpochMilli()}",
            alarmId = birthday.id,
            alarmRevision = birthday.revision,
            scheduleFingerprint = scheduleFingerprint(birthday),
            scheduledAtEpochMilli = normalTime.toEpochMilli(),
            adjustedAtEpochMilli = movedTime.toEpochMilli(),
            updatedAtEpochMilli = now.toEpochMilli(),
        )

        val row = planUpcomingAlarmQueue(
            alarms = listOf(birthday),
            active = emptyList(),
            skipped = emptyList(),
            adjustments = listOf(adjustment),
            after = now,
            limit = 1,
        ).single()

        assertEquals(normalTime, row.occurrence.scheduledAt)
        assertEquals(movedTime, row.occurrence.effectiveAt)
    }

    @Test
    fun staleAdjustmentIsIgnoredAfterScheduleChanges() {
        val alarm = alarm("alarm", LocalTime.of(14, 0))
        val normalTime = Instant.parse("2026-08-12T14:00:00Z")
        val adjustment = OccurrenceAdjustmentEntity(
            id = "alarm:${normalTime.toEpochMilli()}",
            alarmId = alarm.id,
            alarmRevision = alarm.revision,
            scheduleFingerprint = "an older schedule",
            scheduledAtEpochMilli = normalTime.toEpochMilli(),
            adjustedAtEpochMilli = Instant.parse("2026-08-12T13:30:00Z").toEpochMilli(),
            updatedAtEpochMilli = now.toEpochMilli(),
        )

        val row = planUpcomingAlarmQueue(
            alarms = listOf(alarm),
            active = emptyList(),
            skipped = emptyList(),
            adjustments = listOf(adjustment),
            after = now,
            limit = 1,
        ).single()

        assertNull(row.occurrence.adjustedAt)
        assertEquals(normalTime, row.occurrence.effectiveAt)
    }

    @Test
    fun materializedOccurrenceKeepsItsExistingAdjustment() {
        val alarm = alarm("alarm", LocalTime.of(14, 0))
        val active = AlarmOccurrence(
            id = "active",
            alarmId = alarm.id,
            alarmRevision = alarm.revision,
            scheduledAt = Instant.parse("2026-08-12T14:00:00Z"),
            adjustedAt = Instant.parse("2026-08-12T14:15:00Z"),
            createdAt = now,
            updatedAt = now,
        )

        val row = planUpcomingAlarmQueue(
            alarms = listOf(alarm),
            active = listOf(active),
            skipped = emptyList(),
            adjustments = emptyList(),
            after = now,
            limit = 1,
        ).single()

        assertEquals(active.id, row.occurrence.id)
        assertEquals(active.adjustedAt, row.occurrence.adjustedAt)
    }

    private fun alarm(id: String, time: LocalTime): AlarmDefinition = AlarmDefinition(
        id = id,
        label = id,
        enabled = true,
        schedule = Schedule(
            zoneId = ZoneId.of("UTC"),
            startDate = LocalDate.of(2026, 8, 12),
            rule = RecurrenceRule.Daily(time),
        ),
        createdAt = now,
        updatedAt = now,
    )
}
