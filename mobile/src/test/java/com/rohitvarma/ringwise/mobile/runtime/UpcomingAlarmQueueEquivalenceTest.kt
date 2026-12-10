package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import com.rohitvarma.ringwise.mobile.data.toOccurrence
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/**
 * The queue is planned in time order across alarms and stops once it has enough. It must give
 * exactly the list the original planner gave (kept below as the reference), whatever the alarms.
 */
class UpcomingAlarmQueueEquivalenceTest {
    private val now = Instant.parse("2026-10-29T16:00:00Z")
    private val zones = listOf(ZoneId.of("UTC"), ZoneId.of("Asia/Kolkata"), ZoneId.of("America/New_York"))

    @Test
    fun timeOrderedPlanMatchesThePlanOfEveryAlarm() {
        repeat(1500) { seed ->
            val random = Random(seed)
            val alarms = List(random.nextInt(0, 40)) { alarm(random, "a$it") }
            val after = now.plus(Duration.ofMinutes(random.nextLong(-600, 600)))
            val skipped = mutableListOf<AlarmOccurrence>()
            val active = mutableListOf<AlarmOccurrence>()
            val adjustments = mutableListOf<OccurrenceAdjustmentEntity>()
            alarms.forEach { alarm ->
                var cursor = after.minus(Duration.ofHours(random.nextLong(0, 3)))
                repeat(random.nextInt(0, 30)) {
                    val occurrence = OccurrencePlanner.next(listOf(alarm), cursor, after) ?: return@forEach
                    cursor = occurrence.scheduledAt
                    when (random.nextInt(12)) {
                        0, 1, 2 -> skipped += occurrence.copy(state = OccurrenceState.SKIPPED,
                            // Now and then a skip of an older revision, which no longer counts.
                            alarmRevision = if (random.nextInt(8) == 0) alarm.revision + 1 else alarm.revision)
                        3 -> active += occurrence.copy(
                            state = OccurrenceState.entries[random.nextInt(OccurrenceState.entries.size)],
                            adjustedAt = if (random.nextBoolean()) occurrence.scheduledAt.plus(
                                Duration.ofMinutes(random.nextLong(-300, 720))) else null)
                        4 -> if (random.nextInt(3) == 0) adjustments += OccurrenceAdjustmentEntity(
                            id = adjustmentId(alarm.id, occurrence.scheduledAt.toEpochMilli()),
                            alarmId = alarm.id,
                            alarmRevision = if (random.nextInt(6) == 0) alarm.revision + 1 else alarm.revision,
                            scheduleFingerprint = if (random.nextInt(6) == 0) "old" else scheduleFingerprint(alarm),
                            scheduledAtEpochMilli = occurrence.scheduledAt.toEpochMilli(),
                            adjustedAtEpochMilli = occurrence.scheduledAt.plus(
                                Duration.ofMinutes(random.nextLong(-720, 720))).toEpochMilli(),
                            updatedAtEpochMilli = now.toEpochMilli(),
                        )
                        else -> Unit
                    }
                }
            }
            val limit = listOf(1, 3, 5, 20, 80)[random.nextInt(5)]
            val expected = referencePlan(alarms, active, skipped, adjustments, after, limit)
            val actual = planUpcomingAlarmQueue(alarms, active, skipped, adjustments, after, limit)
            assertEquals("seed $seed", expected, actual)
        }
    }

    private fun alarm(random: Random, id: String): AlarmDefinition {
        val time = LocalTime.of(random.nextInt(24), listOf(0, 15, 30, 45, 7)[random.nextInt(5)])
        val days = DayOfWeek.entries.filter { random.nextBoolean() }.toSet().ifEmpty { setOf(DayOfWeek.MONDAY) }
        val start = LocalDate.of(2026, 10, 29).plusDays(random.nextLong(-20, 5))
        val rule: RecurrenceRule = when (random.nextInt(7)) {
            0 -> RecurrenceRule.Once(start.plusDays(random.nextLong(0, 4)), time)
            1 -> RecurrenceRule.Daily(time, everyDays = random.nextInt(1, 4))
            2 -> RecurrenceRule.Weekly(time, days)
            3 -> RecurrenceRule.HourlyWindow(LocalTime.of(8, 0), LocalTime.of(20, 0), everyHours = random.nextInt(1, 4))
            4 -> RecurrenceRule.FixedInterval(time, everyMinutes = listOf(15, 45, 90, 240)[random.nextInt(4)])
            5 -> RecurrenceRule.SpecificDates(time, setOf(start.plusDays(1), start.plusDays(3), start.plusDays(9)))
            else -> RecurrenceRule.Daily(time)
        }
        return AlarmDefinition(
            id = id,
            label = id,
            enabled = random.nextInt(10) != 0,
            schedule = Schedule(
                zoneId = zones[random.nextInt(zones.size)],
                startDate = start,
                rule = rule,
                maxOccurrences = if (random.nextInt(8) == 0) random.nextInt(1, 6) else null,
            ),
            revision = random.nextLong(1, 3),
            createdAt = now.minus(Duration.ofDays(40)),
            updatedAt = now.minus(Duration.ofDays(40)),
        )
    }

    private val referenceAdjustableStates = setOf(
        OccurrenceState.SCHEDULED,
        OccurrenceState.QUEUED,
        OccurrenceState.SNOOZED,
    )

    /** The planner as it was before 0.2.79: [limit] occurrences of every alarm, then the earliest. */
    private fun referencePlan(
        alarms: List<AlarmDefinition>,
        active: List<AlarmOccurrence>,
        skipped: List<AlarmOccurrence>,
        adjustments: List<OccurrenceAdjustmentEntity>,
        after: Instant,
        limit: Int,
    ): List<UpcomingAlarmRow> {
        if (limit <= 0) return emptyList()
        val enabled = alarms.filter(AlarmDefinition::enabled)
        val alarmsById = enabled.associateBy(AlarmDefinition::id)
        val validAdjustments = adjustments.mapNotNull { adjustment ->
            val alarm = alarmsById[adjustment.alarmId] ?: return@mapNotNull null
            adjustment.takeIf {
                it.alarmRevision == alarm.revision &&
                    it.scheduleFingerprint == scheduleFingerprint(alarm)
            }
        }.associateBy {
            OccurrenceAdjustmentKey(it.alarmId, it.scheduledAtEpochMilli)
        }
        val candidates = linkedMapOf<OccurrenceAdjustmentKey, UpcomingAlarmRow>()
        enabled.forEach { alarm ->
            val skippedIds = skipped.asSequence()
                .filter { it.alarmId == alarm.id && it.alarmRevision == alarm.revision }
                .mapTo(mutableSetOf(), AlarmOccurrence::id)
            var cursor = after
            var generated = 0
            while (generated < limit) {
                val occurrence = OccurrencePlanner.nextExcluding(
                    alarm = alarm,
                    after = cursor,
                    excludedOccurrenceIds = skippedIds,
                    createdAt = after,
                ) ?: break
                val key = OccurrenceAdjustmentKey(alarm.id, occurrence.scheduledAt.toEpochMilli())
                val adjustedAt = validAdjustments[key]?.adjustedAtEpochMilli?.let(Instant::ofEpochMilli)
                candidates[key] = UpcomingAlarmRow(alarm, occurrence.copy(adjustedAt = adjustedAt))
                cursor = occurrence.scheduledAt
                generated += 1
            }
        }
        validAdjustments.values.forEach { adjustment ->
            val alarm = alarmsById[adjustment.alarmId] ?: return@forEach
            val occurrence = adjustment.toOccurrence(alarm)
            val skippedOccurrence = skipped.any {
                it.id == occurrence.id &&
                    it.alarmId == alarm.id &&
                    it.alarmRevision == alarm.revision
            }
            if (!skippedOccurrence && occurrence.effectiveAt > after) {
                val key = OccurrenceAdjustmentKey(alarm.id, adjustment.scheduledAtEpochMilli)
                candidates[key] = UpcomingAlarmRow(alarm, occurrence)
            }
        }
        active.asSequence()
            .filter { occurrence ->
                val alarm = alarmsById[occurrence.alarmId]
                alarm != null &&
                    occurrence.alarmRevision == alarm.revision &&
                    occurrence.state in referenceAdjustableStates &&
                    occurrence.effectiveAt > after
            }
            .forEach { occurrence ->
                val key = OccurrenceAdjustmentKey(
                    occurrence.alarmId,
                    occurrence.scheduledAt.toEpochMilli(),
                )
                candidates[key] = UpcomingAlarmRow(requireNotNull(alarmsById[occurrence.alarmId]), occurrence)
            }
        return candidates.values
            .asSequence()
            .filter { it.occurrence.effectiveAt > after }
            .sortedWith(
                compareBy<UpcomingAlarmRow>(
                    { it.occurrence.effectiveAt },
                    { it.occurrence.scheduledAt },
                    { it.alarm.id },
                ),
            )
            .take(limit)
            .toList()
    }
}
