package com.rohitvarma.ringwise.mobile

import java.io.File
import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Test

/**
 * Snapshot of how every supported (and deliberately rejected) voice phrasing parses, so a parser
 * change can only alter results on purpose. The expected file was first recorded from the parser
 * before the "for 15 min" countdown fix; differences were reviewed line by line.
 *
 * After an intended change, copy build/voice-transcript-golden-actual.txt over
 * src/test/resources/voice-transcript-golden.txt and review the diff.
 */
class VoiceTranscriptGoldenTest {
    private val clocks = listOf(
        ZonedDateTime.parse("2026-08-15T10:00:00-04:00[America/New_York]"),
        ZonedDateTime.parse("2026-08-15T21:30:00-04:00[America/New_York]"),
    )

    @Test
    fun everyPhraseParsesExactlyAsRecorded() {
        val actual = clocks.joinToString("") { now ->
            PHRASES.joinToString("") { phrase ->
                "[${"%02d:%02d".format(now.hour, now.minute)}] $phrase => ${render(phrase, now)}\n"
            } + ANSWERED.joinToString("") { (phrase, answers) ->
                "[${"%02d:%02d".format(now.hour, now.minute)}] $phrase + $answers => " +
                    "${render(phrase, now, answers)}\n"
            }
        }
        File("build").mkdirs()
        File("build/voice-transcript-golden-actual.txt").writeText(actual)
        val expected = javaClass.getResource("/voice-transcript-golden.txt")?.readText()
        // Fields AlarmDraft defaults from the real clock must never reach the snapshot (unless
        // today happens to be one of the fixture dates the snapshot legitimately contains).
        val today = LocalDate.now().toString()
        if (expected?.contains(today) != true) {
            assertFalse("Snapshot depends on today's real date", actual.contains(today))
        }
        assertNotNull("Missing golden file; see build/voice-transcript-golden-actual.txt", expected)
        if (expected != actual) {
            val expectedLines = expected!!.lines()
            val actualLines = actual.lines()
            val changed = actualLines.indices.filter { expectedLines.getOrNull(it) != actualLines[it] }
            fail(
                "${changed.size} parse results changed:\n" + changed.take(40).joinToString("\n") { index ->
                    "- ${expectedLines.getOrNull(index)}\n+ ${actualLines[index]}"
                },
            )
        }
    }

    private fun render(phrase: String, now: ZonedDateTime, answers: List<String> = emptyList()): String =
        when (val result = VoiceTranscriptAlarmParser.parse(phrase, now, answers)) {
            is VoiceTranscriptParseResult.Failure ->
                "${if (result.asksFollowUp) "ASK" else "FAIL"} ${result.message}"
            is VoiceTranscriptParseResult.Success ->
                "OK \"${result.confirmation}\" " + result.drafts.joinToString(" | ", transform = ::describe)
        }

    private fun describe(draft: AlarmDraft): String = buildList {
        add(draft.scheduleKind.name)
        add("%02d:%02d".format(draft.hour, draft.minute))
        add("label=${draft.label}")
        when (draft.scheduleKind) {
            ScheduleKind.COUNTDOWN -> add("countdown=${draft.countdownMinutes}")
            ScheduleKind.ONCE, ScheduleKind.SPECIFIC_DATES -> {
                add("dates=${draft.specificDates.sorted()}")
                add("start=${draft.startDate}")
            }
            ScheduleKind.DAILY -> {
                add("everyDays=${draft.interval}")
                add("start=${draft.startDate}")
            }
            ScheduleKind.WEEKLY -> {
                add("days=${draft.selectedDays.sorted()}")
                add("everyWeeks=${draft.interval}")
            }
            ScheduleKind.MONTHLY -> {
                add(draft.monthlyPatternKind.name)
                if (draft.monthlyPatternKind == MonthlyPatternKind.DAY_OF_MONTH) {
                    add("days=${draft.monthlyDaysOfMonth.sorted()}")
                } else {
                    add("ordinal=${draft.monthlyWeekOrdinal} ${draft.monthlyDayOfWeek}")
                }
                add("everyMonths=${draft.interval}")
            }
            ScheduleKind.YEARLY -> {
                add("month=${draft.yearlyMonth}")
                add("days=${draft.yearlyDaysOfMonth.sorted()}")
            }
            ScheduleKind.FIXED_INTERVAL -> {
                add("everyMinutes=${draft.fixedIntervalMinutes}")
                add("start=${draft.startDate}")
            }
            ScheduleKind.HOURLY -> add("everyHours=${draft.interval} until=${draft.hourlyEndHour}:${draft.hourlyEndMinute}")
            ScheduleKind.ON_OFF -> add("on=${draft.onDays} off=${draft.offDays}")
        }
        add(
            "end=${draft.endMode}" +
                (draft.endDateInclusive?.let { " $it" } ?: "") +
                (draft.maxOccurrences?.let { " x$it" } ?: ""),
        )
    }.joinToString("; ")

    private companion object {
        val PHRASES = listOf(
            // One-time clock times
            "Set alarm at 9 AM to wake up",
            "set alarm at 7:30 pm",
            "wake me up at 6 am",
            "alarm at 6.30 pm to cook dinner",
            "set an alarm for 7 pm",
            "set an alarm for 7:45 am to leave for work",
            "set alarm at 7 p.m. to take medicine",
            "alarm 7 pm take allergy medicine",
            "set alarm at 11:59 pm",
            "set alarm at 12 am",
            "set alarm at 12 pm to eat lunch",
            "Set alarm at 8 PM to prepare Friday report",
            "set alarm tomorrow at 6:45 am to catch the train",
            "set alarm day after tomorrow at 5 pm",
            "set alarm on Monday at 8 am to call the bank",
            "set alarm on September 20th at 9 am to renew license",
            "set alarm on 20th September at 9 am",
            "Today at 9 AM to call dad",
            "Today at 11 PM to call dad",
            // Missing AM or PM, missing time, invalid input
            "Tomorrow at 7 to call dad",
            "set an alarm for 7",
            "Set alarm tomorrow to call dad",
            "remind me to stretch",
            "set alarm",
            "",
            "hello",
            "set alarm at 25 pm",
            // Countdowns: original "in" forms
            "Set an alarm in 20 minutes to check the oven",
            "in 5 minutes",
            "set alarm in 1 hour",
            "set alarm in 2 hours to move the car",
            "set alarm in 90 mins",
            "remind me in 10 min to call mom",
            "set alarm in 0 minutes",
            "set alarm in 1500 minutes",
            "set alarm in 30 min at 7 pm",
            // Countdowns: forms added with the "for 15 min" fix
            "set alarm for 15 min to take the bread out",
            "Set a 15 minute alarm to check the laundry",
            "set a 10-minute timer",
            "alarm after 2 hours to move the car",
            "remind me 20 minutes from now to call mom",
            "set an alarm in an hour",
            "set an alarm in half an hour",
            "wake me up for 45 mins",
            "set alarm for 30 minutes",
            "set timer for 5 minutes",
            "alarm for 1 hour",
            "set alarm 10 minutes later",
            "set alarm for half an hour to rest",
            "set alarm for 15 min to move the sprinkler",
            "set alarm for 15 minutes from now",
            "set alarm 2 hours from now to check the laundry",
            "set a reminder for 10 minutes to take out the trash",
            "start a 25 minute countdown",
            "take a 20 min nap",
            "nap for 20 minutes",
            "set alarm to study for an hour",
            "wake me in 8 hours",
            "set alarm in 24 hours",
            "set alarm in 25 hours",
            // Unclaimed durations: must fail instead of defaulting to the next minute
            "alarm 15 min check the oven",
            "15 minutes",
            "set alarm 20 minutes",
            // Durations alongside clock times, dates or repeats keep their earlier meaning
            "set alarm for 1:55 pm",
            "set alarm for office hours",
            "remind me in the morning to call mom",
            "alarm in 5",
            "set alarm for 5",
            "remind me tomorrow at 5 pm to stretch for 15 minutes",
            "set alarm at 9 am for 2 days",
            "set alarm at 6 pm for 3 days to take antibiotics",
            "set alarm at 7 pm for 15 minutes of stretching",
            "set alarm for 15 minutes at 7 pm",
            "remind me every day to walk for 30 minutes",
            "every day at 7 pm walk for 30 minutes",
            "set alarm every monday to practice for 20 minutes",
            "tomorrow at 9 am meditate for 10 minutes",
            "set alarm today for 15 minutes",
            "set alarm tomorrow for 15 minutes",
            // Daily and every-N-days
            "Set a daily alarm at 7 PM to prepare tomorrow's lunch",
            "Set a daily alarm to prepare tomorrow's lunch",
            "Set a daily alarm at 1 PM to do brush",
            "every day at 9 pm to take medicine",
            "daily at 8 am",
            "every other day at 8 pm",
            "Set an alarm every other day at 7 PM to water the ferns",
            "Set alarm every 3 days at 5 PM to get 300 forms from Sam",
            // Weekly
            "Set an alarm every Monday Wednesday and Friday at 8 AM to exercise",
            "Remind me to submit timesheet weekdays at 4:30 PM",
            "every weekend at 9 am",
            "every saturday at 10 am to clean the house",
            "every other monday at 9 am",
            "every sunday at 8 pm to plan the week",
            // Monthly
            "Every month on the 1st, 2nd and 3rd at 9 AM to pay rent",
            "every month on the 15th at 9 am to pay rent",
            "Set an alarm monthly on the 5th, 12th and 29th at 8 PM to check supplies",
            "Set an alarm monthly on the last Friday at 6 PM to review budget",
            "Set an alarm on the first Monday of every month at 8 AM to submit report",
            "Set a monthly alarm at 5 PM to pay monthly bill due on 6th",
            "Set alarm 16th and 17th of every month at 8 PM to do something",
            "Set alarm sixteen and seventeen of every month at 8 PM to do something",
            "Set alarm sixteenth and seventeenth each month at 8 PM to do something",
            "Set alarm 3 4 5 of every month at 6 PM to pay Water bill due on 6th",
            "Set a daily alarm every month on the 1st at 7 PM to check medicine",
            // Yearly
            "Every year on April 9 and 10 at 9 AM to renew the parking permit",
            "every year on december 25 at 8 am",
            // Several dates or times
            "Set alarm today, tomorrow and day after tomorrow to charge car at 11 PM",
            "Set alarm tomorrow 11:00 a.m. and 6:00 p.m. to get package from Post O",
            "Set alarm tomorrow at 7 PM or 8 PM to check medicine",
            "set alarm at 7 pm and 8 pm",
            "set alarm Sunday morning 8:15 a.m. for Tailor appointment at 10:00 a.m.",
            "set alarm today 5:00 p.m. and tomorrow 9:00 a.m. to pick up dry cleaning fro",
            "set alarm 6 pm today and 10 am tomorrow to pick up package",
            "set alarm 6 pm and tomorrow 10 am to pick up package",
            "set alarm 6 am to leave for the 9 am flight",
            "set alarm 6 am to leave for the 9 am flight to denver",
            "set alarm at 7 pm for medicine or 8 pm",
            "set alarm at 7 am for medicine and 8 pm",
            "Set alarm at 7 AM for medicine and again at 8 PM",
            "Set alarm at 7 AM for weekdays and weekends at 9 AM",
            "Set alarm at 7 AM for tailor appointment at 9 AM and set another alarm at noon",
            "Set alarm at 7 AM for medicine at 8 PM too",
            "Set alarm at 7 AM for my first dose at 8 PM for my second dose",
            "Set alarm at 7 AM for medicine at 8 PM, to take the second dose",
            "set alarm today 6 pm and tomorrow 10 am to pick up package from locker 24",
            "set alarm sunday 7:30 am for tailor appointment at 9 am in suite 3",
            "Set alarm at 7 AM for the tailor appointment at 9 AM every Sunday",
            "Set alarm today 6 PM and tomorrow 10 AM to take medicine every week",
            "Set alarm today 6 PM and tomorrow 10 AM to pick up package and at 11 for lunch",
            "Set an alarm tomorrow and every Friday at 7 PM to check medicine",
            // Repeating intervals
            "Set alarm at 8:30 PM to go team meeting repeat every 15 minutes a total of four count",
            "Set alarm at 8:30 PM to go team meeting repeat 15 minutes total of friday count",
            "Set alarm Sunday 10:30 AM to go to tailor and repeat every 15 min for 3 times",
            "Set alarm Sunday 7:30 AM for tailor appointment at 9 AM and repeat every 15 min for 3 times",
            "Set alarm every 15 minutes on Friday at 8:30 PM to check medicine",
            "every 10 minutes 6 times starting at 9 pm",
            "every 30 minutes for 4 times",
            "repeat every 1 hour 3 times at 8 am",
            "every 15 minutes",
            "Set alarm in 2 hours repeat every 45 minutes to pick up parcel from locker total 5 times",
            "set alarm after 30 minutes and every 10 minutes 3 times to check oven",
            // End dates and starting dates
            "Set alarm every other day at 8 PM until September 20th to return Pixel phone",
            "Set alarm every other day till 20th September return Pixel phone",
            "Set alarm every other day till 20th of September to return Pixel phone",
            "Set alarm starting February 15th 2027 for 6 days to cancel Magazine Plus me",
            "Set alarm starting February 15th 2028 at 6 PM to renew subscription",
            "starting tomorrow for 5 days at 7 am to take antibiotics",
            "every day at 9 pm until october 30th",
            // Spelled-out numbers: durations
            "remind me in six hours to add milk in google keeps list",
            "set alarm in twenty five minutes",
            "set alarm in twenty-five minutes to check the oven",
            "remind me in ninety minutes to call mom",
            "set alarm in a hundred and twenty minutes",
            "set alarm for two hours to move the car",
            "alarm after three hours",
            "remind me in an hour and a half to stretch",
            "set alarm in one and a half hours",
            "set alarm in 2 and a half hours",
            "set alarm in two hours and thirty minutes to check the laundry",
            "set alarm in an hour and fifteen minutes",
            "set alarm in 1 hour 30 minutes",
            "set alarm in 1.5 hours",
            "set alarm in a couple of hours to move the car",
            "set alarm in a quarter of an hour",
            "set alarm in three quarters of an hour",
            "set alarm in a half hour",
            "remind me in a minute to check the door",
            "set a fifteen minute timer",
            "take a twenty minute nap",
            "set alarm ten minutes from now",
            "set alarm twenty minutes",
            "set alarm in thirty hours",
            "every two hours for three times at 8 am",
            "every hour and a half for 4 times",
            // Spelled-out numbers: clock times
            "set alarm at seven pm to check medicine",
            "set alarm at seven thirty pm",
            "set alarm at seven oh five a.m.",
            "set alarm at 7 30 pm to call mom",
            "set alarm at 730 pm",
            "set alarm at 7.30 pm",
            "set alarm at seven o'clock pm",
            "set alarm at seven in the morning to take pills",
            "set alarm for 6:30 in the evening",
            "set alarm at seven to take pills",
            "set alarm at seven thirty tomorrow",
            "set alarm june 14 10 pm to pay rent",
            "remind me at 8 am to take two in the morning",
            "remind me to eat at five guys",
            // Days of the month said without a month
            "Uber 18th 19th 20th 21st for cloud reset",
            "set alarm 18th 19th 20th 21st at 9 am for claude reset",
            "set alarm on the 18th at 9 am for claude reset",
            "set alarm on the 5th at 9 am",
            "set alarm on the 31st and the 2nd at 9 am to pay rent",
            "set alarm on the eighteenth at 9 am",
            "set alarm at 9 am first aid class",
            "set alarm at 7 pm for 20th century film night",
            "set alarm at 9 am on the second floor",
        )

        /** A request, then the spoken answers to the follow-up questions it raised. */
        val ANSWERED: List<Pair<String, List<String>>> = listOf(
            "Uber 18th 19th 20th 21st for cloud reset" to listOf("9 am"),
            "Uber 18th 19th 20th 21st for cloud reset" to listOf("nine"),
            "Uber 18th 19th 20th 21st for cloud reset" to listOf("nine", "in the morning"),
            "Uber 18th 19th 20th 21st for cloud reset" to listOf("in 20 minutes"),
            "set alarm October 18th 19th 20th 21st for claude reset" to listOf("7:30 p.m."),
            "remind me to stretch" to listOf("now"),
            "remind me to stretch" to listOf("20 minutes"),
            "remind me to stretch" to listOf("in an hour and a half"),
            "remind me to stretch" to listOf("seven thirty tonight"),
            "remind me to stretch" to listOf("at 6"),
            "remind me to stretch" to listOf("at 6", "evening"),
            "remind me to stretch" to listOf("banana"),
            "remind me to stretch" to listOf("1530"),
            "remind me to stretch" to listOf("noon"),
            "remind me to stretch" to listOf("30 hours"),
            "set alarm at seven to take pills" to listOf("pm"),
            "set alarm at seven to take pills" to listOf("in the morning"),
            "set alarm at seven to take pills" to listOf("7 pm"),
            "set alarm at seven to take pills" to listOf("what"),
            "set alarm at 7:30 tomorrow" to listOf("evening"),
            "remind me every day to walk" to listOf("in 20 minutes"),
            "remind me every day to walk" to listOf("6 am"),
            "set alarm tomorrow for claude reset" to listOf("9", "a.m."),
            "set alarm" to listOf("7 pm"),
            "remind me to stretch" to listOf("banana", "nine"),
            "remind me to stretch" to listOf("banana", "nine", "p.m."),
            "remind me to stretch" to listOf("banana", "7 pm"),
            "set alarm at seven to take pills" to listOf("what", "evening"),
        )
    }
}
