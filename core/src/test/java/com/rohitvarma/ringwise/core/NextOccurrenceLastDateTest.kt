package com.rohitvarma.ringwise.core

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/** Stopping at a one-off or specific-dates rule's last date gives what the full scan gives. */
class NextOccurrenceLastDateTest {
    private val zones = listOf(ZoneId.of("UTC"), ZoneId.of("Asia/Kolkata"), ZoneId.of("America/New_York"),
        ZoneId.of("Europe/London"))

    @Test
    fun stoppingAtTheLastRuleDateMatchesTheFullScan() {
        val base = LocalDate.of(2026, 10, 29)
        repeat(4000) { seed ->
            val random = Random(seed)
            val time = LocalTime.of(random.nextInt(24), random.nextInt(60))
            val rule: RecurrenceRule = if (random.nextBoolean()) {
                RecurrenceRule.Once(base.plusDays(random.nextLong(-60, 60)), time)
            } else {
                RecurrenceRule.SpecificDates(time,
                    List(random.nextInt(1, 6)) { base.plusDays(random.nextLong(-60, 60)) }.toSet())
            }
            val start = base.plusDays(random.nextLong(-90, 30))
            val schedule = Schedule(
                zoneId = zones[random.nextInt(zones.size)],
                startDate = start,
                rule = rule,
                endDateInclusive = if (random.nextInt(4) == 0) start.plusDays(random.nextLong(0, 120)) else null,
                maxOccurrences = if (random.nextInt(4) == 0) random.nextInt(1, 4) else null,
                excludedDates = if (random.nextInt(4) == 0) setOf(base.plusDays(random.nextLong(-60, 60))) else emptySet(),
            )
            val after = base.atStartOfDay(ZoneId.of("UTC")).toInstant()
                .plus(Duration.ofMinutes(random.nextLong(-90L * 24 * 60, 90L * 24 * 60)))
            assertEquals("seed $seed",
                NextOccurrenceCalculator.nextAfter(schedule, after, stopAtLastRuleDate = false),
                NextOccurrenceCalculator.nextAfter(schedule, after))
        }
    }

    @Test
    fun aPassedOneOffAlarmHasNoNextTime() {
        val schedule = Schedule(ZoneId.of("UTC"), LocalDate.of(2026, 9, 28),
            RecurrenceRule.Once(LocalDate.of(2026, 9, 28), LocalTime.of(11, 0)))
        assertEquals(null, NextOccurrenceCalculator.nextAfter(schedule, Instant.parse("2026-10-29T16:00:00Z")))
    }
}
