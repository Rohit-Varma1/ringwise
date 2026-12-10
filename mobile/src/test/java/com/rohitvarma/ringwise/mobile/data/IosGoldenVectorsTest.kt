package com.rohitvarma.ringwise.mobile.data

import com.rohitvarma.ringwise.core.*
import kotlinx.serialization.json.*
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.*
import kotlin.random.Random

/**
 * Writes what this app computes (payloads and ring times) for the iPhone app's check to compare with:
 * ios/Checks/run.sh sets RINGWISE_GOLDEN to the file. Without it, only that every case can be computed.
 */
class IosGoldenVectorsTest {
    private val zones = listOf("UTC", "America/New_York", "Asia/Kolkata", "Europe/London", "Australia/Lord_Howe", "America/Sao_Paulo",
        "Asia/Kathmandu", "Pacific/Apia", "+05:30", "Z", "GMT+2", "America/Santiago", "Africa/Cairo")

    @Test
    fun write() {
        val base = LocalDate.of(2026, 11, 30)
        val out = buildJsonArray {
            for (seed in 0 until 8000) {
                val r = Random(seed)
                val zone = ZoneId.of(zones[r.nextInt(zones.size)])
                // Often inside the hours clocks change in, and sometimes with seconds.
                val time = LocalTime.of(if (r.nextBoolean()) r.nextInt(0, 4) else r.nextInt(24), listOf(0, 30, r.nextInt(60)).random(r),
                    if (r.nextInt(10) == 0) r.nextInt(60) else 0)
                // The last 2000: hourly and every-few-minutes alarms asked just before a clock change.
                val change = if (seed < 6000) null else zone.rules.nextTransition(
                    base.plusDays(r.nextLong(0, 500)).atStartOfDay(ZoneOffset.UTC).toInstant())
                val start = base.plusDays(r.nextLong(-900, 120))
                val days = DayOfWeek.entries.shuffled(r).take(r.nextInt(1, 8)).toSet()
                val over = DateOverflowPolicy.entries.random(r)
                val monthDays = List(r.nextInt(1, 4)) { r.nextInt(1, 32) }.toSet()
                val rule: RecurrenceRule = when (if (seed < 6000) seed % 12 else 8 + seed % 2) {
                    0 -> RecurrenceRule.Once(base.plusDays(r.nextLong(-30, 400)), time)
                    1 -> RecurrenceRule.Daily(time, r.nextInt(1, 10))
                    2 -> RecurrenceRule.Weekly(time, days, r.nextInt(1, 5))
                    3 -> RecurrenceRule.Monthly(time, MonthlyPattern.DayOfMonth(r.nextInt(1, 32), over), r.nextInt(1, 5))
                    4 -> RecurrenceRule.Monthly(time, MonthlyPattern.DaysOfMonth(monthDays, over), r.nextInt(1, 4))
                    5 -> RecurrenceRule.Monthly(time, MonthlyPattern.NthWeekday(listOf(-1, 1, 2, 3, 4, 5).random(r), DayOfWeek.entries.random(r),
                        if (r.nextBoolean()) 0 else r.nextInt(-6, 7)), r.nextInt(1, 4))
                    6 -> RecurrenceRule.Yearly(time, Month.entries.random(r), monthDays, r.nextInt(1, 4), over)
                    7 -> RecurrenceRule.SpecificDates(time, List(r.nextInt(1, 6)) { base.plusDays(r.nextLong(-60, 300)) }.toSet())
                    8 -> {
                        val from = LocalTime.of(r.nextInt(0, 20), r.nextInt(60))
                        RecurrenceRule.HourlyWindow(from, from.plusMinutes(r.nextLong(0, (23L - from.hour) * 60 + 1)), r.nextInt(1, 26), days)
                    }
                    9 -> RecurrenceRule.FixedInterval(time, listOf(7, 15, 45, 60, 90, 240, 1440, 2000, r.nextInt(5, 3000)).random(r))
                    10 -> RecurrenceRule.OnOffCycle(time, r.nextInt(1, 12), r.nextInt(1, 12))
                    else -> RecurrenceRule.Monthly(time, MonthlyPattern.NthWeekday(2, DayOfWeek.SATURDAY, seed / 12 % 2))
                }
                val schedule = Schedule(zone, start, rule,
                    endDateInclusive = if (r.nextInt(4) == 0) start.plusDays(r.nextLong(0, 1200)) else null,
                    maxOccurrences = if (r.nextInt(5) == 0) r.nextInt(1, 400) else null,
                    excludedDates = if (r.nextInt(3) == 0) List(r.nextInt(1, 8)) { base.plusDays(r.nextLong(-5, 60)) }.toSet() else emptySet())
                val rotating = seed % 7 == 0
                val alarm = AlarmDefinition(
                    id = "golden-$seed", label = if (seed % 3 == 0) "Alarm \"$seed\" é ✓ 💊 a/b" else "Alarm $seed", enabled = r.nextBoolean(),
                    schedule = schedule,
                    rotationPlan = if (rotating) RotationPlan(listOf(RotationStep("a", "First", null, r.nextInt(1, 4)), RotationStep("b", "Second", "more", 1),
                        RotationStep("c", "Third"))) else null,
                    rotationPosition = if (rotating) r.nextLong(0, 40) else 0,
                    wakeConfirmationMode = WakeConfirmationMode.entries.random(r),
                    revision = r.nextLong(1, 90), createdAt = Instant.ofEpochSecond(1_790_000_000), updatedAt = Instant.ofEpochSecond(1_790_000_500))
                var after = base.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(r.nextLong(-40L * 86_400, 400L * 86_400))
                if (change != null) after = change.instant.minusSeconds(r.nextLong(0, 4 * 3600))
                // A third of the time the question is asked exactly at a ring.
                if (r.nextInt(3) == 0) NextOccurrenceCalculator.nextAfter(schedule, after)?.let { after = it }
                val rings = buildList {
                    var cursor = after
                    repeat(12) { NextOccurrenceCalculator.nextAfter(schedule, cursor)?.let { add(it); cursor = it } ?: return@buildList }
                }
                val encoded = com.rohitvarma.ringwise.mobile.sync.AlarmSyncPayloadCodec.encode(alarm)
                add(buildJsonObject {
                    put("payload", encoded.value); put("hash", encoded.sha256); put("after", after.epochSecond)
                    put("rings", buildJsonArray { rings.forEach { add(it.epochSecond) } })
                    put("step", alarm.rotationPlan?.stepAt(alarm.rotationPosition)?.title?.let(::JsonPrimitive) ?: JsonNull)
                })
            }
        }
        assertTrue(out.size == 8000)
        System.getenv("RINGWISE_GOLDEN")?.let { File(it).writeText(out.toString()) }
    }
}
