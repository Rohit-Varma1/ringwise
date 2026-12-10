package com.rohitvarma.ringwise.mobile

import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.RecurrenceRule
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneVoiceAlarmPreparationTest {
    private val now = ZonedDateTime.of(
        2026,
        8,
        30,
        12,
        0,
        0,
        0,
        ZoneId.of("America/New_York"),
    )

    @Test
    fun monthlyDates_arePreparedForPhonePersistence() {
        val result = preparePhoneVoiceAlarmRequest(
            transcript = "Set alarm 3rd 4th 5th of every month at 6 PM to pay Water bill",
            now = now,
        ) as PhoneVoiceAlarmPreparation.Success

        assertEquals(1, result.alarms.size)
        assertEquals("Pay water bill", result.alarms.single().label)
        val rule = result.alarms.single().schedule.rule as RecurrenceRule.Monthly
        assertEquals(setOf(3, 4, 5), (rule.pattern as MonthlyPattern.DaysOfMonth).days)
    }

    @Test
    fun multipleClockTimes_prepareOneAlarmPerTime() {
        val result = preparePhoneVoiceAlarmRequest(
            transcript = "Set alarm tomorrow 11:00 a.m. and 6:00 p.m. to get package from Post O",
            now = now,
        ) as PhoneVoiceAlarmPreparation.Success

        assertEquals(2, result.alarms.size)
        assertEquals(setOf(11, 18), result.alarms.map { alarm ->
            (alarm.schedule.rule as RecurrenceRule.Once).time.hour
        }.toSet())
    }

    @Test
    fun ambiguousClock_isRejectedBeforePersistence() {
        val result = preparePhoneVoiceAlarmRequest(
            transcript = "Set alarm at 7 to call dad",
            now = now,
        )

        assertTrue(result is PhoneVoiceAlarmPreparation.Failure)
        assertEquals(
            "7 AM or PM?",
            (result as PhoneVoiceAlarmPreparation.Failure).message,
        )
    }
}
