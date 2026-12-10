package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class TypedAlarmWordingTest {
    @Test
    fun speechWordsBecomeTypingWords() {
        assertEquals("Please type a time like 7:30 PM", typedAlarmWording("Please say a time like 7:30 PM"))
        assertEquals(
            "Type “in 15 minutes” for a countdown, or type a time like 7:30 PM",
            typedAlarmWording("Say “in 15 minutes” for a countdown, or say a time like 7:30 PM"),
        )
        assertEquals(
            "I found more than one starting date. Please choose one",
            typedAlarmWording("I heard more than one starting date. Please choose one"),
        )
        assertEquals("I did not find an alarm request", typedAlarmWording("I did not hear an alarm request"))
    }

    @Test
    fun otherMessagesAreUnchanged() {
        assertEquals("That time has already passed today", typedAlarmWording("That time has already passed today"))
        assertEquals("What time?", typedAlarmWording("What time?"))
    }

    @Test
    fun everyParserFailureReadsAsTyping() {
        // Every parser message must lose its speech words once typed.
        val now = java.time.ZonedDateTime.parse("2026-10-29T10:00:00+05:30[Asia/Kolkata]")
        listOf("", "gym", "every", "in 0 minutes", "remind me daily until", "9 am and 10 am every day and on the 5th")
            .forEach { request ->
                val result = VoiceTranscriptAlarmParser.parse(transcript = request, now = now)
                if (result is VoiceTranscriptParseResult.Failure) {
                    val typed = typedAlarmWording(result.message)
                    listOf("say", "heard", "hear ").forEach { word ->
                        assert(!typed.contains(word, ignoreCase = true)) { "\"$typed\" still says \"$word\"" }
                    }
                }
            }
    }
}

class TypedAlarmRequestTest {
    private val now = java.time.ZonedDateTime.parse("2026-10-29T10:00:00+05:30[Asia/Kolkata]")

    private fun parse(typed: String, answers: List<String> = emptyList()) =
        VoiceTranscriptAlarmParser.parse(
            transcript = typedAlarmRequest(typed),
            now = now,
            answers = answers.map(::typedAlarmRequest),
        )

    @Test
    fun bareTypedTimeIsReadAsTheTime() {
        assertEquals("at 6:30 tomorrow gym", typedAlarmRequest("6:30 tomorrow gym"))
        assertEquals("wake me at 6:30", typedAlarmRequest("wake me at 6:30"))
        assertEquals("6:30 am gym", typedAlarmRequest("6:30 am gym"))
        assertEquals("6:30pm gym", typedAlarmRequest("6:30pm gym"))
        assertEquals("6:30 P.M. gym", typedAlarmRequest("6:30 P.M. gym"))
        assertEquals("in 20 minutes", typedAlarmRequest("in 20 minutes"))
    }

    @Test
    fun bareTypedTimeAsksAmOrPmLikeVoice() {
        val asked = parse("6:30 tomorrow gym") as VoiceTranscriptParseResult.Failure
        assertEquals("6:30 AM or PM?", asked.message)
        assert(asked.asksFollowUp)
        val answered = parse("6:30 tomorrow gym", listOf("am")) as VoiceTranscriptParseResult.Success
        assert(answered.confirmation.contains("6:30")) { answered.confirmation }
    }

    @Test
    fun typedTimesThatNeedNoQuestionCreateTheAlarm() {
        listOf("18:30 gym", "6:30 am tomorrow gym", "6:30pm gym", "in 20 minutes tea", "7 am daily walk")
            .forEach { typed ->
                val result = parse(typed)
                assert(result is VoiceTranscriptParseResult.Success) { "$typed -> $result" }
            }
    }

    @Test
    fun typedAnswerToWhatTimeIsUnderstood() {
        val asked = parse("gym tomorrow") as VoiceTranscriptParseResult.Failure
        assertEquals("What time?", asked.message)
        assert(parse("gym tomorrow", listOf("7:15 pm")) is VoiceTranscriptParseResult.Success)
        assertEquals(
            "7:15 AM or PM?",
            (parse("gym tomorrow", listOf("7:15")) as VoiceTranscriptParseResult.Failure).message,
        )
    }
}

class MonthlyWeekdayParsingTest {
    private val now = java.time.ZonedDateTime.parse("2026-10-29T13:50:00-04:00[America/New_York]")

    private fun ringDays(typed: String, count: Int = 3): List<List<java.time.LocalDate>> {
        val parsed = VoiceTranscriptAlarmParser.parse(transcript = typedAlarmRequest(typed), now = now)
        val prepared = preparePhoneVoiceAlarmRequest(parsed, now) as? PhoneVoiceAlarmPreparation.Success
            ?: throw AssertionError("$typed -> $parsed")
        return prepared.alarms.map { alarm ->
            var after = now.toInstant()
            List(count) {
                val next = requireNotNull(com.rohitvarma.ringwise.core.NextOccurrenceCalculator.nextAfter(alarm.schedule, after))
                after = next
                next.atZone(alarm.schedule.zoneId).toLocalDate()
            }
        }
    }

    private fun date(month: Int, day: Int, year: Int = 2026) = java.time.LocalDate.of(year, month, day)

    // November 2026 starts on a Sunday: its second weekend is Sat 14 + Sun 15 (not Sun 8).
    private val secondWeekend = listOf(
        listOf(date(11, 14), date(12, 12), date(1, 9, 2027)),
        listOf(date(11, 15), date(12, 13), date(1, 10, 2027)),
    )

    @Test
    fun secondSaturdayAndSundayMeansTheSecondWeekend() {
        listOf(
            "Every 2nd saturday and sunday every month 9 am to cut nails",
            "every second saturday and second sunday of the month at 9 am cut nails",
            "2nd saturday and 2nd sunday every month 9 am cut nails",
            "2nd weekend of every month 9 am cut nails",
            "every month on the 2nd saturday & sunday at 9 a.m. to cut nails",
        ).forEach { typed -> assertEquals(typed, secondWeekend, ringDays(typed)) }
        val parsed = VoiceTranscriptAlarmParser.parse(
            transcript = "Every 2nd saturday and sunday every month 9 am to cut nails",
            now = now,
        ) as VoiceTranscriptParseResult.Success
        assertEquals("Cut nails · Monthly · Second weekend (Sat, Sun) · 9:00 AM", parsed.confirmation)
        assert(parsed.drafts.all { it.label == "Cut nails" && it.hour == 9 })
    }

    @Test
    fun lastWeekendStaysInTheMonth() {
        assertEquals(
            listOf(
                listOf(date(11, 28), date(12, 26), date(1, 30, 2027)),
                listOf(date(11, 29), date(12, 27), date(1, 31, 2027)),
            ),
            ringDays("last saturday and sunday of every month at 10 am clean car"),
        )
    }

    @Test
    fun singleAndListedOrdinalWeekdays() {
        assertEquals(listOf(listOf(date(11, 14), date(12, 12), date(1, 9, 2027))),
            ringDays("every 2nd saturday of every month at 9 am cut nails"))
        assertEquals(listOf(listOf(date(11, 8), date(12, 13), date(1, 10, 2027))),
            ringDays("every 2nd sunday of the month at 9 am cut nails"))
        assertEquals(
            listOf(listOf(date(11, 2), date(12, 7), date(1, 4, 2027)), listOf(date(11, 4), date(12, 2), date(1, 6, 2027))),
            ringDays("first monday and wednesday of every month at 8 am meeting"),
        )
    }

    @Test
    fun theTimeIsNeverReadAsADateOfTheMonth() {
        // "every month 9 am" once made an alarm on the 9th of every month.
        assertEquals(listOf(listOf(date(11, 14), date(12, 12), date(1, 9, 2027))),
            ringDays("every 2nd saturday every month 9 am cut nails"))
        val refused = VoiceTranscriptAlarmParser.parse(transcript = "every month 9 am", now = now)
        assert(refused is VoiceTranscriptParseResult.Failure) { "$refused" }
    }

    @Test
    fun everyOtherWeekday() {
        assertEquals(listOf(listOf(date(10, 31), date(11, 14), date(11, 28))),
            ringDays("every other saturday at 9 am cut nails"))
        assertEquals(listOf(listOf(date(10, 31), date(11, 14), date(11, 28))),
            ringDays("every other week on saturday at 9 am cut nails"))
        val parsed = VoiceTranscriptAlarmParser.parse(transcript = "alternate mondays at 7 am gym", now = now)
            as VoiceTranscriptParseResult.Success
        assertEquals("Gym · Mon · every 2 weeks · 7:00 AM", parsed.confirmation)
    }

    @Test
    fun ordinalWeekdayWithoutAMonthIsAskedNotGuessed() {
        listOf(
            "every 2nd saturday 9 am cut nails",
            "every second saturday at 9 am cut nails",
            "on the 2nd saturday at 9 am cut nails",
        ).forEach { typed ->
            val result = VoiceTranscriptAlarmParser.parse(transcript = typedAlarmRequest(typed), now = now)
            val failure = result as? VoiceTranscriptParseResult.Failure ?: throw AssertionError("$typed -> $result")
            assert("every other Saturday" in failure.message && "of every month" in failure.message) { failure.message }
            assert("say" !in typedAlarmWording(failure.message).lowercase()) { typedAlarmWording(failure.message) }
        }
    }

    @Test
    fun shiftedDayHasItsOwnSyncTypeSoOlderBuildsRefuseIt() {
        val alarm = (preparePhoneVoiceAlarmRequest(
            VoiceTranscriptAlarmParser.parse(transcript = "2nd weekend of every month 9 am cut nails", now = now),
            now,
        ) as PhoneVoiceAlarmPreparation.Success).alarms.last()
        val json = com.rohitvarma.ringwise.mobile.data.AlarmBackupCodec.encodeAlarmPayload(alarm).toString()
        assert("\"nthWeekdayShifted\"" in json && "\"dayOffset\":1" in json) { json }
        assertEquals(alarm, com.rohitvarma.ringwise.mobile.data.AlarmBackupCodec.decodeAlarmPayload(
            com.rohitvarma.ringwise.mobile.data.AlarmBackupCodec.encodeAlarmPayload(alarm)))
    }
}
