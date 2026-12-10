package com.rohitvarma.ringwise.mobile

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTranscriptAlarmParserTest {
    private val now = ZonedDateTime.parse("2026-08-15T10:00:00-04:00[America/New_York]")

    @Test
    fun relativeDateList_createsOneSpecificDatesSchedule() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm today, tomorrow and day after tomorrow to charge car at 11 PM",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.SPECIFIC_DATES, result.draft.scheduleKind)
        assertEquals("Charge car", result.draft.label)
        assertEquals(23, result.draft.hour)
        assertEquals(
            setOf(
                LocalDate.of(2026, 8, 15),
                LocalDate.of(2026, 8, 16),
                LocalDate.of(2026, 8, 17),
            ),
            result.draft.specificDates,
        )
        assertEquals("Charge car · Aug 15–17 · 11:00 PM", result.confirmation)
    }

    @Test
    fun dailyRequest_preservesLabelAndRecurrence() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set a daily alarm at 1 PM to do brush",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.DAILY, result.draft.scheduleKind)
        assertEquals("Do brush", result.draft.label)
    }

    @Test
    fun weekdaysRequest_createsWeeklySchedule() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Remind me to submit timesheet weekdays at 4:30 PM",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.WEEKLY, result.draft.scheduleKind)
        assertEquals(
            setOf(
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
            ),
            result.draft.selectedDays,
        )
        assertEquals("Submit timesheet", result.draft.label)
    }

    @Test
    fun namedRecurringDays_createWeeklySchedule() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set an alarm every Monday Wednesday and Friday at 8 AM to exercise",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.WEEKLY, result.draft.scheduleKind)
        assertEquals(
            setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY),
            result.draft.selectedDays,
        )
    }

    @Test
    fun timeWithoutDate_usesNextAvailableOccurrence() {
        val result = VoiceTranscriptAlarmParser.parse("Set alarm at 9 AM to wake up", now)
            as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.ONCE, result.draft.scheduleKind)
        assertEquals(LocalDate.of(2026, 8, 16), result.draft.startDate)
    }

    @Test
    fun explicitTodayInThePast_failsInsteadOfMovingItSilently() {
        val result = VoiceTranscriptAlarmParser.parse("Today at 9 AM to call dad", now)

        assertTrue(result is VoiceTranscriptParseResult.Failure)
        assertEquals(
            "That time has already passed today",
            (result as VoiceTranscriptParseResult.Failure).message,
        )
    }

    @Test
    fun ambiguousTimeWithoutAmOrPm_failsSafely() {
        val result = VoiceTranscriptAlarmParser.parse("Tomorrow at 7 to call dad", now)

        assertTrue(result is VoiceTranscriptParseResult.Failure)
        result as VoiceTranscriptParseResult.Failure
        assertEquals("7 AM or PM?", result.message)
        assertTrue(result.asksFollowUp)
    }

    @Test
    fun ambiguousTime_isSettledByTheAnswer() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Tomorrow at 7 to call dad",
            now,
            answers = listOf("in the evening"),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(19, result.draft.hour)
        assertEquals(LocalDate.of(2026, 8, 16), result.draft.startDate)
        assertEquals("Call dad", result.draft.label)
    }

    @Test
    fun omittedTime_asksInsteadOfDefaultingToTheNextMinute() {
        val result = VoiceTranscriptAlarmParser.parse("Set alarm tomorrow to call dad", now)

        assertTrue(result is VoiceTranscriptParseResult.Failure)
        result as VoiceTranscriptParseResult.Failure
        assertEquals("What time?", result.message)
        assertTrue(result.asksFollowUp)
    }

    @Test
    fun omittedTime_takesTheAnsweredClockAndKeepsTheRequest() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm tomorrow to call dad",
            now,
            answers = listOf("nine", "a.m."),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(9, result.draft.hour)
        assertEquals(0, result.draft.minute)
        assertEquals(LocalDate.of(2026, 8, 16), result.draft.startDate)
        assertEquals("Call dad · Aug 16 · 9:00 AM", result.confirmation)
    }

    @Test
    fun omittedTime_bareAnswerAsksForAmOrPm() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm tomorrow to call dad",
            now,
            answers = listOf("nine"),
        ) as VoiceTranscriptParseResult.Failure

        assertEquals("9 AM or PM?", result.message)
        assertTrue(result.asksFollowUp)
    }

    @Test
    fun omittedTime_answeredWithADurationCountsFromNow() {
        val result = VoiceTranscriptAlarmParser.parse(
            "remind me to stretch",
            now,
            answers = listOf("twenty minutes"),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.COUNTDOWN, result.draft.scheduleKind)
        assertEquals(20, result.draft.countdownMinutes)
        assertEquals("Stretch", result.draft.label)
    }

    @Test
    fun daysOfTheMonthWithoutAMonth_areTheNextSuchDates() {
        val october = ZonedDateTime.parse("2026-10-12T10:50:00-04:00[America/New_York]")
        val result = VoiceTranscriptAlarmParser.parse(
            "Uber 18th 19th 20th 21st for cloud reset",
            october,
            answers = listOf("9 am"),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.SPECIFIC_DATES, result.draft.scheduleKind)
        assertEquals(
            (18..21).mapTo(linkedSetOf()) { day -> LocalDate.of(2026, 10, day) },
            result.draft.specificDates,
        )
        assertEquals("Cloud reset · Oct 18–21 · 9:00 AM", result.confirmation)

        val passed = VoiceTranscriptAlarmParser.parse(
            "set alarm on the 5th at 9 am",
            october,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(LocalDate.of(2026, 11, 5), passed.draft.startDate)
    }

    @Test
    fun omittedTime_answeredNow_usesNextMinuteAtWhichPhoneReceivesRequest() {
        val requestTime = ZonedDateTime.parse(
            "2026-08-15T10:00:37-04:00[America/New_York]",
        )
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm tomorrow to call dad",
            requestTime,
            answers = listOf("now"),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(10, result.draft.hour)
        assertEquals(1, result.draft.minute)
        assertEquals(LocalDate.of(2026, 8, 16), result.draft.startDate)
        assertEquals("Call dad · Aug 16 · 10:01 AM · request time", result.confirmation)
    }

    @Test
    fun omittedTime_keepsScheduleWordsInsidePurposeOutOfRecurrence() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set a daily alarm to prepare tomorrow's lunch",
            now,
            answers = listOf("now"),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.DAILY, result.draft.scheduleKind)
        assertEquals("Prepare tomorrow's lunch", result.draft.label)
        assertTrue(result.confirmation.endsWith("· request time"))
    }

    @Test
    fun futureStartForSeveralDays_createsConsecutiveSpecificDatesAtRequestTime() {
        val requestTime = ZonedDateTime.parse(
            "2026-08-21T11:53:29-04:00[America/New_York]",
        )
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm starting February 15th 2027 for 6 days to cancel Magazine Plus me",
            requestTime,
            answers = listOf("now"),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.SPECIFIC_DATES, result.draft.scheduleKind)
        assertEquals(11, result.draft.hour)
        assertEquals(54, result.draft.minute)
        assertEquals("Cancel magazine plus me", result.draft.label)
        assertEquals(
            (15..20).mapTo(linkedSetOf()) { day -> LocalDate.of(2027, 2, day) },
            result.draft.specificDates,
        )
        assertEquals(
            "Cancel magazine plus me · Feb 15–20 · 11:54 AM · request time",
            result.confirmation,
        )
    }

    @Test
    fun explicitStartingYear_isNotReplacedWithNextMatchingCalendarDate() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm starting February 15th 2028 at 6 PM to renew subscription",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(LocalDate.of(2028, 2, 15), result.draft.startDate)
        assertEquals(setOf(LocalDate.of(2028, 2, 15)), result.draft.specificDates)
    }

    @Test
    fun alternateDayRequest_setsTwoDayInterval() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set an alarm every other day at 7 PM to water the ferns",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.DAILY, result.draft.scheduleKind)
        assertEquals(2, result.draft.interval)
        assertEquals("Water the ferns", result.draft.label)
        assertEquals("Water the ferns · Every 2 days · 7:00 PM", result.confirmation)
    }

    @Test
    fun multiDayIntervalRequest_showsExactIntervalInConfirmation() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm every 3 days at 5 PM to get 300 forms from Sam",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.DAILY, result.draft.scheduleKind)
        assertEquals(3, result.draft.interval)
        assertEquals("Get 300 forms from sam", result.draft.label)
        assertEquals("Get 300 forms from sam · Every 3 days · 5:00 PM", result.confirmation)
    }

    @Test
    fun alternateDayRequest_withDayFirstEndDate_stopsOnThatDate() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm every other day till 20th of September to return Pixel phone",
            now,
            answers = listOf("now"),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.DAILY, result.draft.scheduleKind)
        assertEquals(2, result.draft.interval)
        assertEquals(ScheduleEndMode.ON_DATE, result.draft.endMode)
        assertEquals(LocalDate.of(2026, 9, 20), result.draft.endDateInclusive)
        assertEquals("Return pixel phone", result.draft.label)
        assertTrue(result.confirmation.contains("Until Sep 20"))
    }

    @Test
    fun alternateDayRequest_withMonthFirstEndDateAndExplicitTime_stopsOnThatDate() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm every other day at 8 PM until September 20th to return Pixel phone",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(20, result.draft.hour)
        assertEquals(ScheduleEndMode.ON_DATE, result.draft.endMode)
        assertEquals(LocalDate.of(2026, 9, 20), result.draft.endDateInclusive)
        assertEquals("Return pixel phone", result.draft.label)
    }

    @Test
    fun alternateDayRequest_withoutPurposeMarker_keepsEndDateOutOfLabel() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm every other day till 20th September return Pixel phone",
            now,
            answers = listOf("now"),
        ) as VoiceTranscriptParseResult.Success

        assertEquals(LocalDate.of(2026, 9, 20), result.draft.endDateInclusive)
        assertEquals("Return pixel phone", result.draft.label)
    }

    @Test
    fun monthlyMultiDateRequest_usesOneMonthlyAlarm() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Every month on the 1st, 2nd and 3rd at 9 AM to pay rent",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.MONTHLY, result.draft.scheduleKind)
        assertEquals(setOf(1, 2, 3), result.draft.monthlyDaysOfMonth)
        assertEquals("Pay rent", result.draft.label)
    }

    @Test
    fun monthlyDatesBeforeRecurrence_areUnderstoodGenerically() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm 16th and 17th of every month at 8 PM to do something",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.MONTHLY, result.draft.scheduleKind)
        assertEquals(setOf(16, 17), result.draft.monthlyDaysOfMonth)
        assertEquals("Do something", result.draft.label)
        assertEquals("Do something · Monthly · 16, 17 · 8:00 PM", result.confirmation)
    }

    @Test
    fun monthlyDatesBeforeRecurrence_winOverADueDateInsideTheLabel() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm 3 4 5 of every month at 6 PM to pay Water bill due on 6th",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.MONTHLY, result.draft.scheduleKind)
        assertEquals(setOf(3, 4, 5), result.draft.monthlyDaysOfMonth)
        assertEquals("Pay water bill due on 6th", result.draft.label)
    }

    @Test
    fun monthlyWordAndDueDateInsideLabel_doNotInventMonthlySchedule() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set a monthly alarm at 5 PM to pay monthly bill due on 6th",
            now,
        )

        assertTrue(result is VoiceTranscriptParseResult.Failure)
        assertEquals(
            "Please say which dates of the month",
            (result as VoiceTranscriptParseResult.Failure).message,
        )
    }

    @Test
    fun spokenMonthlyDatesBeforeRecurrence_areUnderstoodGenerically() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm sixteenth and seventeenth each month at 8 PM to do something",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(setOf(16, 17), result.draft.monthlyDaysOfMonth)
    }

    @Test
    fun cardinalMonthlyDatesAndAlternateWordOrder_areUnderstood() {
        val before = VoiceTranscriptAlarmParser.parse(
            "Set alarm sixteen and seventeen of every month at 8 PM to do something",
            now,
        ) as VoiceTranscriptParseResult.Success
        val after = VoiceTranscriptAlarmParser.parse(
            "Set an alarm monthly on the 5th, 12th and 29th at 8 PM to check supplies",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(setOf(16, 17), before.draft.monthlyDaysOfMonth)
        assertEquals(setOf(5, 12, 29), after.draft.monthlyDaysOfMonth)
    }

    @Test
    fun monthlyOrdinalWeekday_isUnderstoodInEitherNaturalOrder() {
        val before = VoiceTranscriptAlarmParser.parse(
            "Set an alarm on the first Monday of every month at 8 AM to submit report",
            now,
        ) as VoiceTranscriptParseResult.Success
        val after = VoiceTranscriptAlarmParser.parse(
            "Set an alarm monthly on the last Friday at 6 PM to review budget",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.MONTHLY, before.draft.scheduleKind)
        assertEquals(MonthlyPatternKind.NTH_WEEKDAY, before.draft.monthlyPatternKind)
        assertEquals(1, before.draft.monthlyWeekOrdinal)
        assertEquals(DayOfWeek.MONDAY, before.draft.monthlyDayOfWeek)
        assertEquals(
            "Submit report · Monthly · First Monday · 8:00 AM",
            before.confirmation,
        )
        assertEquals(MonthlyPatternKind.NTH_WEEKDAY, after.draft.monthlyPatternKind)
        assertEquals(-1, after.draft.monthlyWeekOrdinal)
        assertEquals(DayOfWeek.FRIDAY, after.draft.monthlyDayOfWeek)
    }

    @Test
    fun yearlyMultiDateRequest_supportsAnnualReminder() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Every year on April 9 and 10 at 9 AM to renew the parking permit",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.YEARLY, result.draft.scheduleKind)
        assertEquals(java.time.Month.APRIL, result.draft.yearlyMonth)
        assertEquals(setOf(9, 10), result.draft.yearlyDaysOfMonth)
        assertEquals("Renew the parking permit", result.draft.label)
    }

    @Test
    fun countdownRequest_doesNotNeedAmOrPm() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set an alarm in 20 minutes to check the oven",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.COUNTDOWN, result.draft.scheduleKind)
        assertEquals(20, result.draft.countdownMinutes)
        assertEquals("Check the oven", result.draft.label)
    }

    @Test
    fun forDuration_isACountdownNotAnAlarmOneMinuteFromNow() {
        // "for 15 min" once set an alarm for one minute from now.
        val result = VoiceTranscriptAlarmParser.parse(
            "set alarm for 15 min to take the bread out",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.COUNTDOWN, result.draft.scheduleKind)
        assertEquals(15, result.draft.countdownMinutes)
        assertEquals("Take the bread out", result.draft.label)
        assertEquals("Take the bread out · In 15 minutes", result.confirmation)
    }

    @Test
    fun otherNaturalCountdownPhrasings_countFromNow() {
        val cases = mapOf(
            "Set a 15 minute alarm to check the laundry" to 15,
            "set a 10-minute timer" to 10,
            "alarm after 2 hours to move the car" to 120,
            "remind me 20 minutes from now to call mom" to 20,
            "set an alarm in an hour" to 60,
            "set an alarm in half an hour" to 30,
            "wake me up for 45 mins" to 45,
        )
        cases.forEach { (phrase, minutes) ->
            val result = VoiceTranscriptAlarmParser.parse(phrase, now)
            assertTrue(phrase, result is VoiceTranscriptParseResult.Success)
            result as VoiceTranscriptParseResult.Success
            assertEquals(phrase, ScheduleKind.COUNTDOWN, result.draft.scheduleKind)
            assertEquals(phrase, minutes, result.draft.countdownMinutes)
        }
    }

    @Test
    fun anUnrecognizedDurationFailsInsteadOfDefaultingToTheNextMinute() {
        val result = VoiceTranscriptAlarmParser.parse("alarm 15 min check the oven", now)

        assertTrue(result is VoiceTranscriptParseResult.Failure)
        assertTrue((result as VoiceTranscriptParseResult.Failure).message.contains("in 15 minutes"))
    }

    @Test
    fun durationsWithClockTimesOrRepeatsKeepTheirMeaning() {
        val clock = VoiceTranscriptAlarmParser.parse(
            "set alarm at 7 pm for 15 minutes of stretching",
            now,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(ScheduleKind.ONCE, clock.draft.scheduleKind)
        assertEquals(19, clock.draft.hour)

        val daily = VoiceTranscriptAlarmParser.parse(
            "remind me every day to walk for 30 minutes",
            now,
            answers = listOf("now"),
        ) as VoiceTranscriptParseResult.Success
        assertTrue(daily.draft.scheduleKind != ScheduleKind.COUNTDOWN)
    }

    @Test
    fun finiteMinuteRepeat_createsOneRepeatingIntervalAlarm() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm at 8:30 PM to go team meeting repeat every 15 minutes a total of four count",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.FIXED_INTERVAL, result.draft.scheduleKind)
        assertEquals("Go team meeting", result.draft.label)
        assertEquals(15, result.draft.fixedIntervalMinutes)
        assertEquals(ScheduleEndMode.AFTER_COUNT, result.draft.endMode)
        assertEquals(4, result.draft.maxOccurrences)
        assertEquals(
            "Go team meeting · Every 15 min · 4 occurrences · 8:30 PM",
            result.confirmation,
        )
    }

    @Test
    fun finiteMinuteRepeat_onNamedWeekday_startsOnThatWeekday() {
        val fridayMorning = ZonedDateTime.parse(
            "2026-08-28T11:00:00-04:00[America/New_York]",
        )

        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm Sunday 10:30 AM to go to tailor and repeat every 15 min for 3 times",
            fridayMorning,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.FIXED_INTERVAL, result.draft.scheduleKind)
        assertEquals(LocalDate.of(2026, 8, 30), result.draft.startDate)
        assertEquals("Go to tailor", result.draft.label)
        assertEquals(15, result.draft.fixedIntervalMinutes)
        assertEquals(ScheduleEndMode.AFTER_COUNT, result.draft.endMode)
        assertEquals(3, result.draft.maxOccurrences)
    }

    @Test
    fun watchMisheardFourAsFriday_isCorrectedOnlyInsideTotalCountClause() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm at 8:30 PM to go team meeting repeat 15 minutes total of friday count",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.FIXED_INTERVAL, result.draft.scheduleKind)
        assertEquals(4, result.draft.maxOccurrences)
        assertEquals("Go team meeting", result.draft.label)
    }

    // A Watch request where "said" is the speech engine's slip of "set": the alarm must end
    // after 5 rings, not repeat daily forever.
    @Test
    fun watchDailyForFiveTimes_endsAfterFiveRings() {
        val result = VoiceTranscriptAlarmParser.parse(
            "said daily alarm for 5 times at 12:00 p.m. to do spare laptop at a station",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.DAILY, result.draft.scheduleKind)
        assertEquals(12, result.draft.hour)
        assertEquals(0, result.draft.minute)
        assertEquals(ScheduleEndMode.AFTER_COUNT, result.draft.endMode)
        assertEquals(5, result.draft.maxOccurrences)
        assertEquals("Do spare laptop at a station", result.draft.label)
        assertEquals("Do spare laptop at a station · Daily · 5 occurrences · 12:00 PM", result.confirmation)
        assertEquals(1, result.drafts.size)
    }

    @Test
    fun dailyCountPhrasings_allEndAfterFiveRingsWithoutCountInName() {
        listOf(
            "set daily alarm for five times at 12 pm to do spare laptop at a station" to "Do spare laptop at a station",
            "daily alarm 5 times at 12 pm" to "Voice alarm",
            "set an alarm daily at noon for 5 times" to "Voice alarm",
            "every day at 12 pm for 5 times take vitamins" to "Take vitamins",
            "every day at 12 pm to take vitamins for 5 times" to "Take vitamins",
        ).forEach { (request, label) ->
            val result = VoiceTranscriptAlarmParser.parse(request, now)
            assertTrue("$request -> $result", result is VoiceTranscriptParseResult.Success)
            val draft = (result as VoiceTranscriptParseResult.Success).draft
            assertEquals(request, ScheduleKind.DAILY, draft.scheduleKind)
            assertEquals(request, 1, draft.interval)
            assertEquals(request, 12, draft.hour)
            assertEquals(request, 0, draft.minute)
            assertEquals(request, ScheduleEndMode.AFTER_COUNT, draft.endMode)
            assertEquals(request, 5, draft.maxOccurrences)
            assertEquals(request, label, draft.label)
            assertEquals(request, "$label · Daily · 5 occurrences · 12:00 PM", result.confirmation)
        }
    }

    @Test
    fun spelledCounts_areReadWhole() {
        listOf(
            "daily alarm for forty five times at 9 am" to 45,
            "daily alarm for forty-five times at 9 am" to 45,
            "daily alarm for one hundred times at 9 am" to 100,
            "daily alarm for twenty one rings at 9 am" to 21,
            "daily alarm for twelve times at 9 am" to 12,
        ).forEach { (request, count) ->
            val result = VoiceTranscriptAlarmParser.parse(request, now)
            assertTrue("$request -> $result", result is VoiceTranscriptParseResult.Success)
            val draft = (result as VoiceTranscriptParseResult.Success).draft
            assertEquals(request, ScheduleEndMode.AFTER_COUNT, draft.endMode)
            assertEquals(request, count, draft.maxOccurrences)
        }
        // Over the limit: refused with a message, never an endless alarm.
        val tooMany = VoiceTranscriptAlarmParser.parse("daily alarm for one hundred and one times at 9 am", now)
        assertTrue("$tooMany", tooMany is VoiceTranscriptParseResult.Failure)
    }

    @Test
    fun dailyCount_reachesTheSavedAlarmOnTheWatchAndTypedPaths() {
        val heard = "said daily alarm for 5 times at 12:00 p.m. to do spare laptop at a station"
        // The Watch path, with a rewrite that lost the count: the heard count is kept.
        val watch = resolveVoiceTranscript(
            hypotheses = listOf(heard),
            vocabulary = emptySet(),
            refined = "set daily alarm at 12 pm to do spare laptop at a station",
            now = now,
        )
        val watchResult = watch.result as VoiceTranscriptParseResult.Success
        assertEquals(5, watchResult.draft.maxOccurrences)
        assertEquals(ScheduleEndMode.AFTER_COUNT, watchResult.draft.endMode)

        val typed = VoiceTranscriptAlarmParser.parse(
            typedAlarmRequest("daily alarm for 5 times at 12 pm to do spare laptop at a station"),
            now,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(ScheduleKind.DAILY, typed.draft.scheduleKind)
        assertEquals(5, typed.draft.maxOccurrences)

        val saved = preparePhoneVoiceAlarmRequest(heard, now) as PhoneVoiceAlarmPreparation.Success
        assertEquals(5, saved.alarms.single().schedule.maxOccurrences)
        assertEquals(null, saved.alarms.single().schedule.endDateInclusive)
    }

    @Test
    fun weeklyCount_endsAfterThoseRings() {
        val result = VoiceTranscriptAlarmParser.parse(
            "every monday at 9 am for 3 times to stretch",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.WEEKLY, result.draft.scheduleKind)
        assertEquals(setOf(DayOfWeek.MONDAY), result.draft.selectedDays)
        assertEquals(ScheduleEndMode.AFTER_COUNT, result.draft.endMode)
        assertEquals(3, result.draft.maxOccurrences)
        assertEquals("Stretch", result.draft.label)
        assertEquals("Stretch · Mon · 3 occurrences · 9:00 AM", result.confirmation)
    }

    @Test
    fun timesInsideThePurposeOrPerDay_neverEndADailyAlarm() {
        listOf(
            "every day at 9 pm to take medicine 2 times",
            "every day at 9 am take pills 3 times a day",
        ).forEach { request ->
            val result = VoiceTranscriptAlarmParser.parse(request, now) as VoiceTranscriptParseResult.Success
            assertEquals(request, ScheduleKind.DAILY, result.draft.scheduleKind)
            assertEquals(request, ScheduleEndMode.FOREVER, result.draft.endMode)
            assertEquals(request, null, result.draft.maxOccurrences)
        }
        val medicine = VoiceTranscriptAlarmParser.parse(
            "every day at 9 pm to take medicine 2 times",
            now,
        ) as VoiceTranscriptParseResult.Success
        assertEquals("Take medicine 2 times", medicine.draft.label)
    }

    @Test
    fun countWithoutARepeatOrWithAnEndDate_isRefusedNotDropped() {
        val once = VoiceTranscriptAlarmParser.parse("set alarm at 9 am for 5 times", now)
        assertEquals(
            VoiceTranscriptParseResult.Failure("A number of times needs a repeating schedule, like “daily for 5 times”"),
            once,
        )
        val both = VoiceTranscriptAlarmParser.parse("every day at 9 pm until october 30th for 5 times", now)
        assertEquals(
            VoiceTranscriptParseResult.Failure("Please choose an end date or a number of times, not both"),
            both,
        )
    }

    @Test
    fun minuteRepeatWithoutCount_asksHowManyTimesInsteadOfGuessingWeekly() {
        val request = "Set alarm every 15 minutes on Friday at 8:30 PM to check medicine"
        val asked = VoiceTranscriptAlarmParser.parse(request, now) as VoiceTranscriptParseResult.Failure
        assertTrue(asked.asksFollowUp)
        assertEquals("How many times should it ring?", asked.message)

        val result = VoiceTranscriptAlarmParser.parse(request, now, answers = listOf("four times"))
            as VoiceTranscriptParseResult.Success
        assertEquals(ScheduleKind.FIXED_INTERVAL, result.draft.scheduleKind)
        assertEquals(15, result.draft.fixedIntervalMinutes)
        assertEquals(4, result.draft.maxOccurrences)
        assertEquals(LocalDate.of(2026, 8, 21), result.draft.startDate)
        assertEquals("Check medicine", result.draft.label)
    }

    @Test
    fun repeatStartingAfterDelay_startsAtThatTimeAndAsksHowManyTimes() {
        // Once made a one-time alarm with the repeat in its name.
        val requestNow = ZonedDateTime.parse("2026-11-04T16:20:10-05:00[America/New_York]")
        listOf(
            "Set alarm in 2 hours repeat every 45 minutes to pick up parcel from locker",
            "set alarm every 45 minutes after 2 hours to pick up parcel from locker",
            "Set alarm after 2 hours repeat 45 minutes pick up parcel from locker",
            "set alarm 2 hours from now and every 45 minutes to pick up parcel from locker",
        ).forEach { request ->
            val asked = VoiceTranscriptAlarmParser.parse(request, requestNow)
            assertTrue(request, asked is VoiceTranscriptParseResult.Failure && asked.asksFollowUp)
            assertEquals(request, "How many times should it ring?", (asked as VoiceTranscriptParseResult.Failure).message)

            val result = VoiceTranscriptAlarmParser.parse(request, requestNow, answers = listOf("5"))
            assertTrue("$request -> $result", result is VoiceTranscriptParseResult.Success)
            val draft = (result as VoiceTranscriptParseResult.Success).draft
            assertEquals(request, ScheduleKind.FIXED_INTERVAL, draft.scheduleKind)
            assertEquals(request, 45, draft.fixedIntervalMinutes)
            assertEquals(request, 5, draft.maxOccurrences)
            assertEquals(request, 18, draft.hour)
            assertEquals(request, 21, draft.minute)
            assertEquals(request, LocalDate.of(2026, 11, 4), draft.startDate)
            assertEquals(request, "Pick up parcel from locker", draft.label)
        }
    }

    @Test
    fun repeatCountAnswer_acceptsWordsAndRetriesOnNonsense() {
        val requestNow = ZonedDateTime.parse("2026-11-05T22:50:00-05:00[America/New_York]")
        val request = "set alarm in 2 hours repeat every 30 minutes to stretch"
        val retry = VoiceTranscriptAlarmParser.parse(request, requestNow, answers = listOf("banana"))
            as VoiceTranscriptParseResult.Failure
        assertTrue(retry.asksFollowUp)
        assertEquals("How many times? Say a number, like 5", retry.message)

        val result = VoiceTranscriptAlarmParser.parse(request, requestNow, answers = listOf("banana", "six times"))
            as VoiceTranscriptParseResult.Success
        assertEquals(6, result.draft.maxOccurrences)
        assertEquals(30, result.draft.fixedIntervalMinutes)
        // Two hours after 10:50 PM is tomorrow.
        assertEquals(0, result.draft.hour)
        assertEquals(50, result.draft.minute)
        assertEquals(LocalDate.of(2026, 11, 6), result.draft.startDate)
        assertEquals("Stretch", result.draft.label)
    }

    @Test
    fun repeatWithCountAndNoTime_stillAsksTheTimeAfterTheCount() {
        val request = "set alarm every 20 minutes to drink water"
        val askedTime = VoiceTranscriptAlarmParser.parse(request, now, answers = listOf("3"))
            as VoiceTranscriptParseResult.Failure
        assertTrue(askedTime.asksFollowUp)
        val result = VoiceTranscriptAlarmParser.parse(request, now, answers = listOf("3", "at 4 pm"))
            as VoiceTranscriptParseResult.Success
        assertEquals(3, result.draft.maxOccurrences)
        assertEquals(16, result.draft.hour)
        assertEquals("Drink water", result.draft.label)
    }

    @Test
    fun plainCountdownWithoutRepeat_isUnchanged() {
        val result = VoiceTranscriptAlarmParser.parse("set alarm in 2 hours to pick up parcel", now)
            as VoiceTranscriptParseResult.Success
        assertEquals(ScheduleKind.COUNTDOWN, result.draft.scheduleKind)
        assertEquals(120, result.draft.countdownMinutes)
    }

    @Test
    fun weekdayInsideTrailingLabel_doesNotMoveOneTimeAlarmToThatWeekday() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm at 8 PM to prepare Friday report",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.ONCE, result.draft.scheduleKind)
        assertEquals(LocalDate.of(2026, 8, 15), result.draft.startDate)
        assertEquals("Prepare friday report", result.draft.label)
    }

    @Test
    fun relativeDateInsideTrailingLabel_doesNotOverrideDailyRecurrence() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set a daily alarm at 7 PM to prepare tomorrow's lunch",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(ScheduleKind.DAILY, result.draft.scheduleKind)
        assertEquals("Prepare tomorrow's lunch", result.draft.label)
    }

    @Test
    fun conflictingRecurrenceFamilies_failInsteadOfChoosingOne() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set a daily alarm every month on the 1st at 7 PM to check medicine",
            now,
        )

        assertTrue(result is VoiceTranscriptParseResult.Failure)
        assertEquals(
            "I heard more than one repeat schedule. Please choose one recurrence",
            (result as VoiceTranscriptParseResult.Failure).message,
        )
    }

    @Test
    fun specificDateAndRecurringSchedule_failInsteadOfChoosingOne() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set an alarm tomorrow and every Friday at 7 PM to check medicine",
            now,
        )

        assertTrue(result is VoiceTranscriptParseResult.Failure)
        assertEquals(
            "I heard both specific dates and a repeating schedule. Please choose one",
            (result as VoiceTranscriptParseResult.Failure).message,
        )
    }

    @Test
    fun multipleAlarmTimes_failInsteadOfSilentlyUsingTheFirst() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm tomorrow at 7 PM or 8 PM to check medicine",
            now,
        )

        assertTrue(result is VoiceTranscriptParseResult.Failure)
        assertEquals(
            "I heard more than one alarm time. Please say one time per request",
            (result as VoiceTranscriptParseResult.Failure).message,
        )
    }

    @Test
    fun multipleAlarmTimes_joinedByAnd_createOneAlarmPerTime() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Set alarm tomorrow 11:00 a.m. and 6:00 p.m. to get package from Post O",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(2, result.drafts.size)
        assertEquals(listOf(11, 18), result.drafts.map(AlarmDraft::hour))
        assertEquals(listOf(0, 0), result.drafts.map(AlarmDraft::minute))
        assertEquals(
            listOf(LocalDate.of(2026, 8, 16), LocalDate.of(2026, 8, 16)),
            result.drafts.map(AlarmDraft::startDate),
        )
        assertTrue(result.drafts.all { draft -> draft.scheduleKind == ScheduleKind.ONCE })
        assertTrue(result.drafts.all { draft -> draft.label == "Get package from post o" })
        assertEquals(
            "Get package from post o · 2 alarms · Aug 16 · 11:00 AM, 6:00 PM",
            result.confirmation,
        )
    }

    @Test
    fun multipleAlarmTimes_withTheCommaDroppedBySpeechRecognition_createOneAlarmPerTime() {
        // Speech recognition can drop the comma between the first two times.
        val result = VoiceTranscriptAlarmParser.parse(
            "set alarm tomorrow 10:00 a.m. 2:00 p.m. and 5:00 p.m. to check the slow cooker",
            now,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(listOf(10, 14, 17), result.drafts.map(AlarmDraft::hour))
        assertEquals(listOf(0, 0, 0), result.drafts.map(AlarmDraft::minute))
        assertTrue(result.drafts.all { draft -> draft.startDate == LocalDate.of(2026, 8, 16) })
        assertTrue(result.drafts.all { draft -> draft.scheduleKind == ScheduleKind.ONCE })
        assertTrue(result.drafts.all { draft -> draft.label == "Check the slow cooker" })
        assertEquals(
            "Check the slow cooker · 3 alarms · Aug 16 · 10:00 AM, 2:00 PM, 5:00 PM",
            result.confirmation,
        )
    }

    @Test
    fun multipleAlarmTimes_separatedOnlyBySpaces_createOneAlarmPerTime() {
        val result = VoiceTranscriptAlarmParser.parse("set alarm at 7 pm 8 pm 9 pm", now)
            as VoiceTranscriptParseResult.Success

        assertEquals(listOf(19, 20, 21), result.drafts.map(AlarmDraft::hour))
    }

    @Test
    fun timeRange_isNotReadAsAList() {
        val result = VoiceTranscriptAlarmParser.parse("set alarm from 9 am to 5 pm", now)

        assertTrue(result is VoiceTranscriptParseResult.Failure)
    }

    // Was refused as "more than one alarm time": the second time belongs to the purpose.
    @Test
    fun timeInsideThePurpose_staysInTheName() {
        val friday = ZonedDateTime.parse("2026-11-13T14:12:00-05:00[America/New_York]")
        val result = VoiceTranscriptAlarmParser.parse(
            "set alarm Sunday morning 8:15 a.m. for Tailor appointment at 10:00 a.m.",
            friday,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(1, result.drafts.size)
        assertEquals(ScheduleKind.ONCE, result.draft.scheduleKind)
        assertEquals(java.time.LocalDate.of(2026, 11, 15), result.draft.startDate)
        assertEquals(8 to 15, result.draft.hour to result.draft.minute)
        assertEquals("Tailor appointment at 10:00 AM", result.draft.label)
        assertEquals("Tailor appointment at 10:00 AM · Nov 15 · 8:15 AM", result.confirmation)

        val unpunctuated = VoiceTranscriptAlarmParser.parse(
            "set alarm sunday morning 8:15 am for tailor appointment at 10 am",
            friday,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(result.drafts, unpunctuated.drafts)
    }

    @Test
    fun timeInsideThePurpose_otherWordings() {
        val flight = VoiceTranscriptAlarmParser.parse("set alarm 6 am to leave for the 9 am flight", now)
            as VoiceTranscriptParseResult.Success
        assertEquals(1, flight.drafts.size)
        assertEquals(6, flight.draft.hour)
        assertEquals("Leave for the 9:00 AM flight", flight.draft.label)

        // Found by review round 5: a destination is not a second purpose.
        val denver = VoiceTranscriptAlarmParser.parse("set alarm 6 am to leave for the 9 am flight to denver", now)
            as VoiceTranscriptParseResult.Success
        assertEquals(1, denver.drafts.size)
        assertEquals(6, denver.draft.hour)
        assertEquals("Leave for the 9:00 AM flight to denver", denver.draft.label)

        val weekly = VoiceTranscriptAlarmParser.parse("every sunday at 7:30 am for tailor at 9 am", now)
            as VoiceTranscriptParseResult.Success
        assertEquals(ScheduleKind.WEEKLY, weekly.draft.scheduleKind)
        assertEquals(setOf(DayOfWeek.SUNDAY), weekly.draft.selectedDays)
        assertEquals(7 to 30, weekly.draft.hour to weekly.draft.minute)
        assertEquals("Tailor at 9:00 AM", weekly.draft.label)

        val suite = VoiceTranscriptAlarmParser.parse(
            "set alarm sunday 7:30 am for tailor appointment at 9 am in suite 3",
            now,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(1, suite.drafts.size)
        assertEquals(7 to 30, suite.draft.hour to suite.draft.minute)
        assertEquals("Tailor appointment at 9:00 AM in suite 3", suite.draft.label)

        val noonAlarm = VoiceTranscriptAlarmParser.parse("set alarm 11 am to pack for the noon train", now)
            as VoiceTranscriptParseResult.Success
        assertEquals(11, noonAlarm.draft.hour)
        assertEquals("Pack for the noon train", noonAlarm.draft.label)

        val alarmAtNoon = VoiceTranscriptAlarmParser.parse("set alarm at noon to call about the 3 pm meeting", now)
            as VoiceTranscriptParseResult.Success
        assertEquals(12, alarmAtNoon.draft.hour)
        assertEquals("Call about the 3:00 PM meeting", alarmAtNoon.draft.label)
    }

    // A transcript cut off by the Watch, once refused as "more than one alarm time".
    @Test
    fun eachTimeWithItsOwnDay_makesOneAlarmPerPair() {
        val friday = ZonedDateTime.parse("2026-11-13T14:12:00-05:00[America/New_York]")
        val result = VoiceTranscriptAlarmParser.parse(
            "set alarm today 5:00 p.m. and tomorrow 9:00 a.m. to pick up dry cleaning fro",
            friday,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(2, result.drafts.size)
        assertTrue(result.drafts.all { it.scheduleKind == ScheduleKind.ONCE })
        assertEquals(
            listOf(
                java.time.LocalDate.of(2026, 11, 13) to (17 to 0),
                java.time.LocalDate.of(2026, 11, 14) to (9 to 0),
            ),
            result.drafts.map { it.startDate to (it.hour to it.minute) },
        )
        assertTrue(result.drafts.all { it.label == "Pick up dry cleaning fro" })
        assertEquals("Pick up dry cleaning fro · 2 alarms · Nov 13 5:00 PM, Nov 14 9:00 AM", result.confirmation)

        val dayAfterTime = VoiceTranscriptAlarmParser.parse(
            "set alarm 5 pm today and 9 am tomorrow to pick up package",
            friday,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(result.drafts.map { it.startDate to it.hour }, dayAfterTime.drafts.map { it.startDate to it.hour })

        val locker = VoiceTranscriptAlarmParser.parse(
            "set alarm today 5 pm and tomorrow 9 am to pick up package from locker 24",
            friday,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(result.drafts.map { it.startDate to it.hour }, locker.drafts.map { it.startDate to it.hour })
        assertTrue(locker.drafts.all { it.label == "Pick up package from locker 24" })

        val weekdays = VoiceTranscriptAlarmParser.parse(
            "set alarm tonight at 9 pm and on monday morning at 7 am to call mom",
            friday,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(
            listOf(java.time.LocalDate.of(2026, 11, 13) to 21, java.time.LocalDate.of(2026, 11, 16) to 7),
            weekdays.drafts.map { it.startDate to it.hour },
        )
    }

    @Test
    fun eachTimeWithItsOwnDay_refusesWhatItCannotPair() {
        val friday = ZonedDateTime.parse("2026-11-20T15:58:00-05:00[America/New_York]")
        listOf(
            // The first time has no day of its own.
            "set alarm 6 pm and tomorrow 10 am to pick up package",
            // "every" would only reach one of the two.
            "set alarm every monday 7 am and tuesday 9 am",
            "set alarm today 6 pm or tomorrow 10 am",
            // Already passed today: refused, never moved to another day.
            "set alarm today 9 am and tomorrow 10 am",
            // Found by review 2026-11-20: each would have made wrong alarms without a word.
            "Set alarm today 6 PM and tomorrow 10 AM or 11",
            "Set alarm between today 6 PM and tomorrow 10 AM",
            "Set alarm Monday 7 AM and Tuesday 9 AM next month",
            "Set alarm today 6 PM and tomorrow 10 AM to take medicine and repeat the second one every 15 minutes for 3 times",
            "set alarm next monday 7 am and tuesday 9 am",
            "set alarm today 6 pm and tomorrow 10 am to pick up package actually make it 11 am",
            // Found by review round 3, 2026-11-20.
            "Set alarm today 6 PM and tomorrow 10 AM to take medicine every week",
            "Set alarm today 6 PM and tomorrow 10 AM to pick up package and at 11 for lunch",
            "Set alarm today 6 PM and tomorrow 10 AM to pick up package too",
        ).forEach { request ->
            val result = VoiceTranscriptAlarmParser.parse(request, friday)
            assertTrue(request, result is VoiceTranscriptParseResult.Failure)
        }
    }

    @Test
    fun listsChoicesAndRanges_areNotAPurpose() {
        listOf(
            "set alarm at 7 pm for medicine or 8 pm",
            "set alarm at 7 am for medicine and 8 pm",
            "set alarm at 7 am to 9 am",
            "set alarm at 7 am for the 9 am",
            // Found by review 2026-11-20: each would have hidden a second alarm in the name.
            "Set alarm at 7 AM for medicine and again at 8 PM",
            "Set alarm at 7 AM for weekdays and weekends at 9 AM",
            "Set alarm at 7 AM for tailor appointment at 9 AM and set another alarm at noon",
            "Set alarm at 7 AM for tailor appointment at 9 AM and another alarm at 10",
            "set alarm at 7 am for gym on friday at 9 am",
            "Set alarm at 7 AM for medicine actually make it 8 AM",
            "set alarm at 7 am for medicine instead at 8 am",
            "set alarm at 7 am for medicine sorry 8 am",
            // Found by review round 3, 2026-11-20: a lost dose, a lost correction, a lost repeat.
            "Set alarm at 7 AM for medicine at 8 PM too",
            "Set alarm tomorrow 7 AM for medicine scratch that 8 AM",
            "Set alarm at 7 AM for the tailor appointment at 9 AM every Sunday",
            "Set alarm at 7 AM for the tailor appointment at 9 AM and at 11 for lunch",
            "Set alarm at 7 AM for medicine at 8 PM as well",
            // Found by review round 4: the second time brings its own purpose.
            "Set alarm at 7 AM for my first dose at 8 PM for my second dose",
            "Set alarm at 7 AM for medicine at 8 PM for the second dose",
            "Set alarm at 7 AM for medicine at 8 PM to take the second dose",
            "Set alarm at 7 AM for medicine at 8 PM second dose for dad",
            // Found by review round 6: a comma or a word before the second purpose.
            "Set alarm at 7 AM for medicine at 8 PM, to take the second dose",
            "Set alarm at 7 AM for medicine at 8 PM sharp to take the second dose",
            "Set alarm at 7 AM for medicine at 8 PM dose to take",
            "Set alarm at 7 AM for tailor appointment at 9 AM in suite 3 at 11",
        ).forEach { request ->
            val result = VoiceTranscriptAlarmParser.parse(request, now)
            assertTrue(request, result is VoiceTranscriptParseResult.Failure)
        }
        val list = VoiceTranscriptAlarmParser.parse("set alarm at 7 pm and 8 pm to check medicine", now)
            as VoiceTranscriptParseResult.Success
        assertEquals(listOf(19, 20), list.drafts.map(AlarmDraft::hour))
    }

    // Once made two rings that day only, not on the 23rd of each month.
    @Test
    fun monthlyDayWithRepeats_makesOneMonthlyAlarmPerRingTime() {
        val morning = ZonedDateTime.parse("2026-11-10T07:05:00-05:00[America/New_York]")
        val result = VoiceTranscriptAlarmParser.parse(
            typedAlarmRequest("Pay Gas bill 23rd of every month at 10 am repeat every 3 hours for 2 times"),
            morning,
        ) as VoiceTranscriptParseResult.Success

        assertEquals(2, result.drafts.size)
        assertTrue(result.drafts.all { it.scheduleKind == ScheduleKind.MONTHLY })
        assertTrue(result.drafts.all { it.monthlyDaysOfMonth == setOf(23) })
        assertTrue(result.drafts.all { it.label == "Pay gas bill" })
        assertEquals(listOf(10 to 0, 13 to 0), result.drafts.map { it.hour to it.minute })
        assertEquals("Pay gas bill · Monthly · 23 · 10:00 AM, 1:00 PM", result.confirmation)
    }

    @Test
    fun dailyAndWeeklyWithRepeats_keepTheirDays() {
        val daily = VoiceTranscriptAlarmParser.parse(
            "every day at 9 am take pill repeat every 4 hours 3 times",
            now,
        ) as VoiceTranscriptParseResult.Success
        assertTrue(daily.drafts.all { it.scheduleKind == ScheduleKind.DAILY })
        assertEquals(listOf(9, 13, 17), daily.drafts.map { it.hour })
        assertEquals("Take pill · Daily · 9:00 AM, 1:00 PM, 5:00 PM", daily.confirmation)

        val weekly = VoiceTranscriptAlarmParser.parse(
            "every monday and wednesday at 9 am stretch and repeat every 30 min for 3 times",
            now,
        ) as VoiceTranscriptParseResult.Success
        assertTrue(weekly.drafts.all { it.selectedDays == setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY) })
        assertEquals(listOf(9 to 0, 9 to 30, 10 to 0), weekly.drafts.map { it.hour to it.minute })
        assertTrue(weekly.drafts.all { it.label == "Stretch" })
    }

    @Test
    fun monthlyWeekdayWithNumberlessRepeat_isTwoMonthlyAlarms() {
        val result = VoiceTranscriptAlarmParser.parse(
            "remind me on the 2nd saturday of every month at 9 am to clean repeat every hour 2 times",
            now,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(listOf(9, 10), result.drafts.map { it.hour })
        assertTrue(result.drafts.all { it.monthlyPatternKind == MonthlyPatternKind.NTH_WEEKDAY })
        assertEquals("Clean · Monthly · Second Saturday · 9:00 AM, 10:00 AM", result.confirmation)
    }

    @Test
    fun repeatsInsideARepeatingDay_mustStayBeforeMidnightAndWithinEight() {
        val pastMidnight = VoiceTranscriptAlarmParser.parse(
            "23rd of every month at 10 pm pay bill repeat every 3 hours for 2 times",
            now,
        )
        assertTrue(pastMidnight is VoiceTranscriptParseResult.Failure)
        val tooMany = VoiceTranscriptAlarmParser.parse(
            "23rd of every month at 9 am pay bill repeat every 10 min for 9 times",
            now,
        )
        assertTrue(tooMany is VoiceTranscriptParseResult.Failure)
        val noDate = VoiceTranscriptAlarmParser.parse("every month at 9 am pay bill repeat every hour 3 times", now)
        assertEquals("Please say which dates of the month", (noDate as VoiceTranscriptParseResult.Failure).message)
    }

    @Test
    fun oneOffDateWithRepeats_startsOnThatDate() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Pay Gas bill on the 17th at 11 am repeat every 3 hours for 2 times",
            now,
        ) as VoiceTranscriptParseResult.Success
        assertEquals(ScheduleKind.FIXED_INTERVAL, result.draft.scheduleKind)
        assertEquals(LocalDate.of(2026, 8, 17), result.draft.startDate)
        assertEquals("Pay gas bill", result.draft.label)
        assertEquals(180, result.draft.fixedIntervalMinutes)
        assertEquals(2, result.draft.maxOccurrences)
    }

    @Test
    fun recurringTimeList_confirmsTheScheduleNotToday() {
        val result = VoiceTranscriptAlarmParser.parse(
            "Pay Gas bill 23rd of every month at 10 am and 1 pm",
            now,
        ) as VoiceTranscriptParseResult.Success
        assertEquals("Pay gas bill · Monthly · 23 · 10:00 AM, 1:00 PM", result.confirmation)
    }
}
