package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class WearVoiceAlarmRequestTest {
    @Test
    fun summary_preservesDailyRecurrenceAndLabel() {
        val request = WearVoiceAlarmRequest(
            requestId = "request-1",
            hour = 13,
            minute = 0,
            message = "Do brush",
            calendarDays = (Calendar.SUNDAY..Calendar.SATURDAY).toList(),
        )

        assertEquals("Daily", request.recurrenceLabel)
        assertEquals("Do brush · Daily · 1:00 PM", request.summary)
    }

    @Test
    fun summary_marksSubsetAsSelectedDays() {
        val request = WearVoiceAlarmRequest(
            requestId = "request-2",
            hour = 7,
            minute = 15,
            message = "Weekdays",
            calendarDays = listOf(Calendar.MONDAY, Calendar.FRIDAY),
        )

        assertEquals("Selected days", request.recurrenceLabel)
    }

    @Test
    fun invalidDayValues_doNotFakeDailyRecurrence() {
        val request = WearVoiceAlarmRequest(
            requestId = "request-3",
            hour = 8,
            minute = 0,
            message = "Test",
            calendarDays = listOf(8, 9, 10, 11, 12, 13, 14),
        )

        assertEquals(emptyList<Int>(), request.validCalendarDays)
        assertEquals("One time", request.recurrenceLabel)
    }

    @Test
    fun transcriptSummary_preservesTheSpokenRequest() {
        val request = WearVoiceTranscriptRequest(
            requestId = "transcript-1",
            transcript = "Set an alarm today and tomorrow at 11 PM to charge car",
        )

        assertEquals(
            "“Set an alarm today and tomorrow at 11 PM to charge car”",
            request.summary,
        )
    }

    @Test
    fun followUpQuestion_keepsTheRequestAndWaitsForAnAnswer() {
        val request = WearVoiceTranscriptRequest(
            requestId = "transcript-2",
            transcript = "October 18th for Claude reset",
        )
        WearVoiceAlarmStore.begin(request)

        WearVoiceAlarmStore.applyResult("transcript-2", success = false, message = "What time?", followUp = true)

        assertEquals(WearVoiceAlarmStatus.Asked(request, "What time?"), WearVoiceAlarmStore.status.value)

        val answered = request.copy(requestId = "transcript-3", answers = listOf("9 AM"))
        assertEquals("“9 AM”", answered.summary)
        WearVoiceAlarmStore.begin(answered)
        WearVoiceAlarmStore.applyResult("transcript-3", success = true, message = "Claude reset · Oct 18 · 9:00 AM")

        assertEquals(
            WearVoiceAlarmStatus.Saved("transcript-3", "Claude reset · Oct 18 · 9:00 AM"),
            WearVoiceAlarmStore.status.value,
        )
    }

    @Test
    fun followUpQuestion_stopsAfterThreeAnswers() {
        val request = WearVoiceTranscriptRequest(
            requestId = "transcript-4",
            transcript = "remind me to stretch",
            answers = listOf("banana", "banana", "banana"),
        )
        WearVoiceAlarmStore.begin(request)

        WearVoiceAlarmStore.applyResult("transcript-4", success = false, message = "What time?", followUp = true)

        assertEquals(WearVoiceAlarmStatus.Failed("transcript-4", "What time?"), WearVoiceAlarmStore.status.value)
    }
}
