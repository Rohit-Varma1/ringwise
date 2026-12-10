package com.rohitvarma.ringwise.mobile

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

sealed interface VoiceTranscriptParseResult {
    data class Success(
        val draft: AlarmDraft,
        val confirmation: String,
        val additionalDrafts: List<AlarmDraft> = emptyList(),
    ) : VoiceTranscriptParseResult {
        val drafts: List<AlarmDraft>
            get() = listOf(draft) + additionalDrafts
    }

    /**
     * [asksFollowUp] marks a request that was understood but is missing something: [message] is
     * then a short question ("What time?") whose spoken answer can be passed back to
     * [VoiceTranscriptAlarmParser.parse] with the original transcript.
     */
    data class Failure(
        val message: String,
        val asksFollowUp: Boolean = false,
    ) : VoiceTranscriptParseResult
}

/**
 * Deterministic natural-language support for the Watch mic. Unsupported or ambiguous requests
 * fail explicitly so Ringwise never guesses its way into a wrong alarm. A request that only lacks
 * its time asks for it instead; the answers so far come back in [parse]'s `answers`.
 */
object VoiceTranscriptAlarmParser {
    fun parse(
        transcript: String,
        now: ZonedDateTime = ZonedDateTime.now(),
        answers: List<String> = emptyList(),
    ): VoiceTranscriptParseResult {
        val normalized = normalize(transcript)
        if (normalized.isBlank()) return VoiceTranscriptParseResult.Failure("I did not hear an alarm request")
        FIXED_INTERVAL_PATTERN.find(normalized)?.let { interval ->
            // "in 2 hours, repeat every 45 minutes": the 2 hours is when the repeats start.
            intervalStartAsClock(normalized, interval, now)?.let { return parse(it, now, answers) }
            if (FINITE_COUNT_PATTERNS.none { it.containsMatchIn(normalized) }) {
                // The count is always the first question, so later answers are about the time.
                val countIndex = answers.indexOfFirst { spokenCount(it) != null }
                if (countIndex < 0) {
                    return ask(if (answers.isEmpty()) "How many times should it ring?" else "How many times? Say a number, like 5")
                }
                val count = spokenCount(answers[countIndex])
                return parse("$normalized total $count times", now, answers.drop(countIndex + 1))
            }
        }
        // The newest answer on its own, then with the one before it ("nine", then "PM"). An
        // earlier answer that made no sense never spoils a later one.
        val answerCandidates = listOf(answers.takeLast(1), answers.takeLast(2)).distinct().mapNotNull(::normalizeAnswer)
        findCountdown(normalized)?.let { (countdownMinutes, matchedDuration) ->
            return countdownResult(extractLabel(normalized, matchedDuration), countdownMinutes, now)
        }
        val clockMentions = clockMentions(normalized)
        // "Sunday 7:30 am for tailor appointment at 9 am": the 9 am belongs to the name.
        val namesLaterClocks = clockMentions.size > 1 && laterClocksArePurpose(normalized, clockMentions)
        val explicitClock = if (namesLaterClocks) {
            parseClock(clockMentions.first().text)
        } else {
            parseClock(normalized)
        }
        val bareClock = if (explicitClock == null) BARE_CLOCK_PATTERN.find(normalized) else null
        if (bareClock != null) {
            val bareTime = bareClock.value.removePrefix("at").trim()
            val bareHour = bareTime.substringBefore(':').toInt()
            val bareMinute = bareTime.substringAfter(':', "0").toInt()
            if (bareHour > 23 || bareMinute > 59) {
                return VoiceTranscriptParseResult.Failure("Please say a time like 7:30 PM")
            }
            if (bareHour == 0 || bareHour > 12) {
                // Only one reading: "at 15:30" is 3:30 PM.
                val spoken = LocalTime.of(bareHour, bareMinute).format(DISPLAY_TIME).lowercase(Locale.US)
                return parse(normalized.replaceRange(bareClock.range, "at $spoken"), now)
            }
            val answeredClock = answerCandidates.firstNotNullOfOrNull { parseClock(it)?.matchedText }
                ?: answerCandidates.firstNotNullOfOrNull(MERIDIEM_PATTERN::find)
                    ?.let { meridiem -> "$bareTime ${meridiem.value}" }
                ?: return ask("$bareTime AM or PM?")
            return parse(normalized.replaceRange(bareClock.range, "at $answeredClock"), now)
        }
        if (clockMentions.size > 1 && !namesLaterClocks) {
            return parseMultipleClockRequest(normalized, clockMentions, now)
        }
        // A duration the countdown forms did not claim ("15 min to …") must not quietly become an
        // alarm one minute from now; the omitted-time default is for requests with no time at all.
        if (isPlainOneTimeRequest(normalized) && UNCLAIMED_DURATION_PATTERN.containsMatchIn(normalized)) {
            if (countdownPatterns(normalized).any { it.containsMatchIn(normalized) }) {
                return VoiceTranscriptParseResult.Failure("Please use a countdown from 1 minute to 24 hours")
            }
            return VoiceTranscriptParseResult.Failure(
                "Say “in 15 minutes” for a countdown, or say a time like 7:30 PM",
            )
        }
        if (
            explicitClock == null && FIXED_INTERVAL_PATTERN.containsMatchIn(normalized) &&
            FINITE_COUNT_PATTERNS.none { it.containsMatchIn(normalized) }
        ) {
            // Asking for a time first would only lead to this refusal one answer later.
            return VoiceTranscriptParseResult.Failure("Please say how many total times this alarm should ring")
        }
        val answeredTime = answerCandidates.map { answeredTime(it, now) }.firstOrNull { it !is AnsweredTime.Ask }
            ?: answeredTime(answerCandidates.firstOrNull(), now)
        val parsedClock = explicitClock ?: when (val answered = answeredTime) {
            is AnsweredTime.Clock -> answered.clock
            is AnsweredTime.Ask -> return ask(answered.question)
            is AnsweredTime.Countdown -> {
                if (!isPlainOneTimeRequest(normalized) || bareOrdinalDays(normalized).isNotEmpty()) {
                    return ask("What clock time, like 9 AM?")
                }
                return countdownResult(extractLabel(normalized, matchedTime = null), answered.minutes, now)
            }
        }
        // "daily alarm for 5 times at 12 pm": a ring count on a calendar repeat. Its words are
        // read once here and left out of the schedule and the name; an interval reads its own.
        val ringCount = if (FIXED_INTERVAL_PATTERN.containsMatchIn(normalized)) {
            null
        } else {
            calendarRingCount(normalized, purposeStart = schedulingText(normalized, parsedClock).length)
        }
        val scheduleSource = ringCount?.let { count -> withoutRingCount(normalized, count) } ?: normalized
        val schedulingText = schedulingText(scheduleSource, parsedClock)
        val today = now.toLocalDate()
        val endDateSelection = parseEndDateSelection(schedulingText, parsedClock.time, now)
        if (END_DATE_PREFIX_PATTERN.containsMatchIn(schedulingText) && endDateSelection == null) {
            return VoiceTranscriptParseResult.Failure("Please say a valid end date")
        }
        val relativeDates = relativeDates(schedulingText, today)
        if (relativeDates.any { date ->
                date < today || (date == today && parsedClock.time <= now.toLocalTime())
            }
        ) {
            return VoiceTranscriptParseResult.Failure("That time has already passed today")
        }
        val startingDateMatch = STARTING_DATE_PATTERN.find(schedulingText)
        val startingDateSelection = startingDateMatch?.let { match ->
            parseStartingDateSelection(match, parsedClock.time, now)
                ?: return VoiceTranscriptParseResult.Failure("Please say a valid starting date")
        }
        if (startingDateSelection != null && relativeDates.isNotEmpty()) {
            return VoiceTranscriptParseResult.Failure(
                "I heard more than one starting date. Please choose one",
            )
        }
        val consecutiveDaysMatch = CONSECUTIVE_DAYS_PATTERN.find(schedulingText)
        val consecutiveDayCount = consecutiveDaysMatch?.groupValues?.get(1)?.let(::parseCountNumber)
        if (consecutiveDaysMatch != null && consecutiveDayCount !in 1..100) {
            return VoiceTranscriptParseResult.Failure(
                "Please use a consecutive-day count from 1 through 100",
            )
        }

        val fixedIntervalMatch = FIXED_INTERVAL_PATTERN.find(normalized)
        if (fixedIntervalMatch != null) {
            val everyMinutes = parseIntervalMinutes(fixedIntervalMatch)
                ?: return VoiceTranscriptParseResult.Failure("Please say a valid repeat interval")
            val countMatch = FINITE_COUNT_PATTERNS.firstNotNullOfOrNull { it.find(normalized) }
                ?: return VoiceTranscriptParseResult.Failure(
                    "Please say how many total times this alarm should ring",
                )
            val occurrenceCount = parseCountNumber(countMatch.groupValues[1])
                ?.takeIf { it in 1..100 }
                ?: return VoiceTranscriptParseResult.Failure(
                    "Please use a total count from 1 through 100",
                )
            // The request read without its repeat words: "7th of every month at 11 am".
            val withoutRepeat = listOf(fixedIntervalMatch.value, countMatch.value)
                .fold(normalized) { text, phrase ->
                    text.replace(Regex("(?:,?\\s*\\b(?:and|then)\\s+)?" + Regex.escape(phrase)), " ")
                }
                .replace(Regex("\\s+"), " ")
                .trim()
            fun atClock(time: LocalTime): String {
                val spoken = time.format(DISPLAY_TIME).lowercase(Locale.US)
                return parsedClock.matchedText
                    ?.let { matched -> withoutRepeat.replaceFirst(matched, spoken) }
                    ?: "$withoutRepeat at $spoken"
            }
            val dayPlan = parse(atClock(parsedClock.time), now)
            val dayPlanDrafts = (dayPlan as? VoiceTranscriptParseResult.Success)?.drafts.orEmpty()
            if (dayPlanDrafts.isNotEmpty() && dayPlanDrafts.all { it.scheduleKind in CALENDAR_REPEAT_KINDS }) {
                // "7th of every month at 11 am, repeat every 3 hours for 2 times": the repeats
                // happen on each of those days, so each ring time is its own alarm on that schedule.
                return repeatsOnEachDay(atClock = ::atClock, start = parsedClock.time, everyMinutes, occurrenceCount, now)
            }
            if (dayPlan is VoiceTranscriptParseResult.Failure && CALENDAR_REPEAT_HINT.containsMatchIn(withoutRepeat)) {
                return dayPlan
            }
            if (relativeDates.size > 1) {
                return VoiceTranscriptParseResult.Failure(
                    "A repeating interval needs one starting date",
                )
            }
            val intervalStartDays = mentionedDays(schedulingText)
            if (intervalStartDays.size > 1) {
                return VoiceTranscriptParseResult.Failure(
                    "A repeating interval needs one starting weekday",
                )
            }
            val explicitStartCount = listOf(
                startingDateSelection != null,
                relativeDates.isNotEmpty(),
                intervalStartDays.isNotEmpty(),
            ).count { it }
            if (explicitStartCount > 1) {
                return VoiceTranscriptParseResult.Failure(
                    "I heard more than one starting date. Please choose one",
                )
            }
            // A one-off date the shortcut readers above do not know ("on the 7th", "Dec 7").
            val dayPlanDate = dayPlanDrafts.singleOrNull()
                ?.takeIf { it.scheduleKind == ScheduleKind.ONCE }
                ?.startDate
            val startDate = startingDateSelection?.date
                ?: relativeDates.singleOrNull()
                ?: intervalStartDays.singleOrNull()?.let { day ->
                    nextDateFor(day, parsedClock.time, now)
                }
                ?: parsedClock.defaultDate
                ?: dayPlanDate
                ?: if (parsedClock.time > now.toLocalTime()) today else today.plusDays(1)
            // The one-off reading also takes its date words out of the name ("on the 7th").
            val label = dayPlanDrafts.singleOrNull()
                ?.takeIf { it.scheduleKind == ScheduleKind.ONCE }
                ?.label
                ?: extractLabel(
                    text = normalized,
                    matchedTime = parsedClock.matchedText,
                    additionalNoise = listOf(fixedIntervalMatch.value, countMatch.value),
                )
            val base = VoiceAlarmDraftFactory.create(
                hour = parsedClock.time.hour,
                minute = parsedClock.time.minute,
                message = label,
                calendarDays = emptyList(),
                zoneId = now.zone,
            ) ?: return VoiceTranscriptParseResult.Failure("I could not understand that alarm time")
            val draft = base.copy(
                scheduleKind = ScheduleKind.FIXED_INTERVAL,
                startDate = startDate,
                fixedIntervalMinutes = everyMinutes,
                endMode = ScheduleEndMode.AFTER_COUNT,
                maxOccurrences = occurrenceCount,
            )
            return VoiceTranscriptParseResult.Success(draft, confirmation(draft))
        }

        val mentionedDays = mentionedDays(schedulingText)
        val dailyInterval = dailyInterval(schedulingText)
        val weeklyInterval = weeklyInterval(schedulingText)
        val isDaily = DAILY_PATTERN.containsMatchIn(schedulingText) || dailyInterval != null
        val isWeekdays = WEEKDAYS_PATTERN.containsMatchIn(schedulingText)
        val monthlyRequested = MONTHLY_PATTERN.containsMatchIn(schedulingText)
        // "the 2nd weekend of every month" is a monthly request, not every weekend.
        val isWeekends = WEEKENDS_PATTERN.containsMatchIn(schedulingText) &&
            !(monthlyRequested && MONTHLY_ORDINAL_WEEKEND_PATTERN.containsMatchIn(schedulingText))
        val yearlyRequested = YEARLY_PATTERN.containsMatchIn(schedulingText)
        // "every 2nd Saturday" with no month can mean every other week or once a month, and "on
        // the 2nd Saturday" is not the 2nd of a month: ask rather than guess.
        if (!monthlyRequested && !yearlyRequested) {
            MONTHLY_ORDINAL_ITEM_WITH_ORDINAL_PATTERN.find(schedulingText)?.let { match ->
                val day = match.groupValues[2].replaceFirstChar(Char::titlecase)
                return VoiceTranscriptParseResult.Failure(
                    "Say “every other $day” for every two weeks, or say “the ${match.groupValues[1]} $day of every month”",
                )
            }
        }
        // Read the month's days with the time taken out, so the 9 of "9 am" is never a date.
        val monthlyText = parsedClock.matchedText?.let { schedulingText.replace(it, " ") } ?: schedulingText
        val monthlyOrdinalSelection = if (monthlyRequested) {
            parseMonthlyOrdinalSelection(monthlyText)
        } else {
            null
        }
        val monthlySelection = if (monthlyRequested && monthlyOrdinalSelection == null) {
            parseMonthlySelection(monthlyText)
        } else {
            null
        }
        if (monthlyRequested && monthlySelection == null && monthlyOrdinalSelection == null) {
            return VoiceTranscriptParseResult.Failure("Please say which dates of the month")
        }
        val isRecurringNamedDays = mentionedDays.isNotEmpty() &&
            (RECURRING_DAY_PATTERN.containsMatchIn(schedulingText) ||
                EVERY_OTHER_WEEK_PATTERN.containsMatchIn(schedulingText)) &&
            !monthlyRequested &&
            !yearlyRequested
        val monthDateSelection = parseMonthDateSelection(schedulingText, parsedClock.matchedText)
        val bareOrdinalDays = if (
            monthDateSelection == null && !monthlyRequested && !yearlyRequested &&
            startingDateSelection == null && consecutiveDaysMatch == null && endDateSelection == null
        ) {
            bareOrdinalDays(schedulingText)
        } else {
            emptyList()
        }
        if (yearlyRequested && monthDateSelection == null) {
            return VoiceTranscriptParseResult.Failure("Please include a month and date")
        }
        val recurringFamilies = listOf(
            isDaily,
            isWeekdays || isWeekends || isRecurringNamedDays,
            monthlyRequested,
            yearlyRequested,
        ).count { it }
        if (recurringFamilies > 1) {
            return VoiceTranscriptParseResult.Failure(
                "I heard more than one repeat schedule. Please choose one recurrence",
            )
        }
        if (relativeDates.isNotEmpty() && recurringFamilies > 0) {
            return VoiceTranscriptParseResult.Failure(
                "I heard both specific dates and a repeating schedule. Please choose one",
            )
        }
        if (consecutiveDayCount != null && recurringFamilies > 0) {
            return VoiceTranscriptParseResult.Failure(
                "I heard both a limited date range and a repeating schedule. Please choose one",
            )
        }

        val consecutiveDates = consecutiveDayCount?.let { count ->
            val firstDate = startingDateSelection?.date
                ?: relativeDates.singleOrNull()
                ?: parsedClock.defaultDate
                ?: if (parsedClock.time > now.toLocalTime()) today else today.plusDays(1)
            (0 until count).mapTo(linkedSetOf()) { offset -> firstDate.plusDays(offset.toLong()) }
        }

        val scheduleKind: ScheduleKind
        val selectedDays: Set<DayOfWeek>
        val specificDates: Set<LocalDate>
        val startDate: LocalDate
        var interval = 1
        var monthlyDays = setOf(today.dayOfMonth)
        var monthlyPatternKind = MonthlyPatternKind.DAY_OF_MONTH
        var monthlyWeekOrdinal = 1
        var monthlyDayOfWeek = today.dayOfWeek
        var monthlyDayOffset = 0
        var yearlyMonth = today.month
        var yearlyDays = setOf(today.dayOfMonth)
        when {
            consecutiveDates != null -> {
                scheduleKind = if (consecutiveDates.size == 1) {
                    ScheduleKind.ONCE
                } else {
                    ScheduleKind.SPECIFIC_DATES
                }
                selectedDays = emptySet()
                specificDates = consecutiveDates
                startDate = consecutiveDates.min()
            }
            startingDateSelection != null -> {
                scheduleKind = ScheduleKind.ONCE
                selectedDays = emptySet()
                specificDates = setOf(startingDateSelection.date)
                startDate = startingDateSelection.date
            }
            relativeDates.size > 1 -> {
                scheduleKind = ScheduleKind.SPECIFIC_DATES
                selectedDays = emptySet()
                specificDates = relativeDates
                startDate = relativeDates.min()
            }
            relativeDates.size == 1 -> {
                scheduleKind = ScheduleKind.ONCE
                selectedDays = emptySet()
                specificDates = relativeDates
                startDate = relativeDates.single()
            }
            yearlyRequested -> {
                val selection = requireNotNull(monthDateSelection)
                scheduleKind = ScheduleKind.YEARLY
                selectedDays = emptySet()
                specificDates = setOf(today)
                startDate = today
                yearlyMonth = selection.month
                yearlyDays = selection.days
            }
            monthlyRequested -> {
                scheduleKind = ScheduleKind.MONTHLY
                selectedDays = emptySet()
                specificDates = setOf(today)
                startDate = today
                monthlyOrdinalSelection?.let { selection ->
                    val first = selection.picks.first()
                    monthlyPatternKind = MonthlyPatternKind.NTH_WEEKDAY
                    monthlyWeekOrdinal = first.ordinal
                    monthlyDayOfWeek = first.dayOfWeek
                    monthlyDayOffset = first.dayOffset
                } ?: run {
                    monthlyDays = requireNotNull(monthlySelection).days
                }
            }
            isDaily -> {
                scheduleKind = ScheduleKind.DAILY
                selectedDays = DayOfWeek.entries.toSet()
                specificDates = setOf(today)
                startDate = today
                interval = dailyInterval ?: 1
            }
            isWeekdays -> {
                scheduleKind = ScheduleKind.WEEKLY
                selectedDays = WEEKDAYS
                specificDates = setOf(today)
                startDate = today
                interval = weeklyInterval ?: 1
            }
            isWeekends -> {
                scheduleKind = ScheduleKind.WEEKLY
                selectedDays = WEEKENDS
                specificDates = setOf(today)
                startDate = today
                interval = weeklyInterval ?: 1
            }
            isRecurringNamedDays -> {
                scheduleKind = ScheduleKind.WEEKLY
                selectedDays = mentionedDays
                specificDates = setOf(today)
                startDate = today
                interval = weeklyInterval ?: 1
            }
            monthDateSelection != null -> {
                val dates = monthDateSelection.days.mapTo(linkedSetOf()) { day ->
                    nextCalendarDate(monthDateSelection.month, day, parsedClock.time, now)
                }
                scheduleKind = if (dates.size == 1) ScheduleKind.ONCE else ScheduleKind.SPECIFIC_DATES
                selectedDays = emptySet()
                specificDates = dates
                startDate = dates.min()
            }
            bareOrdinalDays.isNotEmpty() -> {
                val dates = bareOrdinalDays.mapTo(linkedSetOf()) { (day, _) ->
                    nextDayOfMonth(day, parsedClock.time, now)
                }
                scheduleKind = if (dates.size == 1) ScheduleKind.ONCE else ScheduleKind.SPECIFIC_DATES
                selectedDays = emptySet()
                specificDates = dates
                startDate = dates.min()
            }
            mentionedDays.isNotEmpty() -> {
                val dates = mentionedDays.mapTo(linkedSetOf()) { day ->
                    nextDateFor(day, parsedClock.time, now)
                }
                scheduleKind = if (dates.size == 1) ScheduleKind.ONCE else ScheduleKind.SPECIFIC_DATES
                selectedDays = emptySet()
                specificDates = dates
                startDate = dates.min()
            }
            else -> {
                val date = if (parsedClock.time > now.toLocalTime()) today else today.plusDays(1)
                scheduleKind = ScheduleKind.ONCE
                selectedDays = emptySet()
                specificDates = setOf(date)
                startDate = date
            }
        }

        val label = extractLabel(
            text = scheduleSource,
            matchedTime = parsedClock.matchedText,
            additionalNoise = listOfNotNull(
                monthlySelection?.matchedText,
                monthlyOrdinalSelection?.matchedText,
                monthDateSelection?.matchedText,
                startingDateSelection?.matchedText,
                consecutiveDaysMatch?.value,
                endDateSelection?.matchedText,
            ) + bareOrdinalDays.map { (_, matchedText) -> matchedText },
        )
        val base = VoiceAlarmDraftFactory.create(
            hour = parsedClock.time.hour,
            minute = parsedClock.time.minute,
            message = label,
            calendarDays = emptyList(),
            zoneId = now.zone,
        ) ?: return VoiceTranscriptParseResult.Failure("I could not understand that alarm time")
        val supportsEndDate = scheduleKind !in setOf(
            ScheduleKind.ONCE,
            ScheduleKind.COUNTDOWN,
            ScheduleKind.SPECIFIC_DATES,
        )
        if (endDateSelection != null && !supportsEndDate) {
            return VoiceTranscriptParseResult.Failure(
                "An end date needs a repeating schedule",
            )
        }
        if (endDateSelection != null && endDateSelection.date < startDate) {
            return VoiceTranscriptParseResult.Failure(
                "The end date must be on or after the start date",
            )
        }
        val occurrenceCount = ringCount?.let { count ->
            if (scheduleKind !in CALENDAR_REPEAT_KINDS) {
                return VoiceTranscriptParseResult.Failure(
                    "A number of times needs a repeating schedule, like “daily for 5 times”",
                )
            }
            if (endDateSelection != null) {
                return VoiceTranscriptParseResult.Failure(
                    "Please choose an end date or a number of times, not both",
                )
            }
            parseCountNumber(count.groupValues[1])
                ?.takeIf { it in 1..100 }
                ?: return VoiceTranscriptParseResult.Failure(
                    "Please use a total count from 1 through 100",
                )
        }
        val draft = base.copy(
            scheduleKind = scheduleKind,
            interval = interval,
            selectedDays = selectedDays,
            startDate = startDate,
            endMode = when {
                endDateSelection != null -> ScheduleEndMode.ON_DATE
                occurrenceCount != null -> ScheduleEndMode.AFTER_COUNT
                else -> ScheduleEndMode.FOREVER
            },
            maxOccurrences = occurrenceCount,
            endDateInclusive = endDateSelection?.date,
            specificDates = specificDates,
            monthlyDaysOfMonth = monthlyDays,
            monthlyPatternKind = monthlyPatternKind,
            monthlyWeekOrdinal = monthlyWeekOrdinal,
            monthlyDayOfWeek = monthlyDayOfWeek,
            monthlyDayOffset = monthlyDayOffset,
            yearlyMonth = yearlyMonth,
            yearlyDayOfMonth = yearlyDays.min(),
            yearlyDaysOfMonth = yearlyDays,
        )
        // One alarm per extra weekday: "the 2nd Saturday and Sunday" is two monthly alarms.
        val extraPicks = monthlyOrdinalSelection
            ?.takeIf { scheduleKind == ScheduleKind.MONTHLY }
            ?.picks
            ?.drop(1)
            .orEmpty()
        val additionalDrafts = extraPicks.map { pick ->
            draft.copy(
                monthlyWeekOrdinal = pick.ordinal,
                monthlyDayOfWeek = pick.dayOfWeek,
                monthlyDayOffset = pick.dayOffset,
            )
        }
        val confirmationText = if (additionalDrafts.isEmpty()) {
            confirmation(draft)
        } else {
            confirmation(draft, scheduleText = monthlyPicksText(requireNotNull(monthlyOrdinalSelection)))
        }
        val parsedConfirmation = confirmationText + if (parsedClock.usedRequestTime) {
            " · request time"
        } else {
            ""
        }
        return VoiceTranscriptParseResult.Success(
            draft = draft,
            confirmation = parsedConfirmation,
            additionalDrafts = additionalDrafts,
        )
    }

    private fun ask(question: String) = VoiceTranscriptParseResult.Failure(question, asksFollowUp = true)

    /**
     * A repeat request that starts after a delay ("in 2 hours", "after 45 minutes", "10 minutes
     * from now") with the delay turned into the clock time it lands on, rounded up to the minute
     * like a countdown. Null when there is no delay or a clock time was said.
     */
    private fun intervalStartAsClock(text: String, interval: MatchResult, now: ZonedDateTime): String? {
        if (parseClock(text) != null || BARE_CLOCK_PATTERN.containsMatchIn(text)) return null
        val match = INTERVAL_START_PATTERNS.asSequence()
            .flatMap { it.findAll(text) }
            .firstOrNull { it.range.first > interval.range.last || it.range.last < interval.range.first }
            ?: return null
        val amountText = match.groups["amount"]?.value
        val minutes = when {
            amountText == null -> if (match.value.contains("half")) 30 else 60
            match.groups["unit"]?.value.orEmpty().startsWith("h") -> amountText.toInt() * 60
            else -> amountText.toInt()
        }.takeIf { it in 1..1_440 } ?: return null
        val exact = now.plusMinutes(minutes.toLong())
        val start = if (exact.second == 0 && exact.nano == 0) exact else exact.plusMinutes(1)
        val spoken = start.toLocalTime().withSecond(0).withNano(0).format(DISPLAY_TIME).lowercase(Locale.US)
        return text.replaceRange(match.range, "at $spoken")
    }

    /**
     * How many times a daily, weekly, monthly or yearly alarm rings before it ends: "for 5 times",
     * "a total of 5 rings", or "5 times" said before the purpose. Not "3 times a day", which is
     * how often, not how long; not a bare "count 5" ("to count 5 sheep"), which only an interval's
     * count may use; and not a bare "2 times" inside the purpose ("to take medicine 2 times"), so
     * the name can never quietly end a daily alarm. [purposeStart] is where the purpose begins.
     */
    private fun calendarRingCount(text: String, purposeStart: Int): MatchResult? =
        FINITE_COUNT_PATTERNS.filter { it !== BARE_COUNT_PATTERN }.firstNotNullOfOrNull { pattern ->
            pattern.findAll(text).firstOrNull { match ->
                !PER_PERIOD_AFTER_COUNT_PATTERN.containsMatchIn(text.substring(match.range.last + 1)) &&
                    (pattern !== BARE_TIMES_PATTERN || match.range.first < purposeStart)
            }
        }

    /** [text] with the ring count and a joining "and"/"then" before it taken out. */
    private fun withoutRingCount(text: String, count: MatchResult): String =
        (text.substring(0, count.range.first).replace(Regex(",?\\s*\\b(?:and|then)\\s*$"), " ") +
            " " + text.substring(count.range.last + 1))
            .replace(Regex("\\s+"), " ")
            .trim()

    /** The answer to "How many times?": "5", "five", "5 times", "for 6 rings". */
    private fun spokenCount(answer: String): Int? {
        val match = SPOKEN_COUNT_ANSWER_PATTERN.find(normalize(answer)) ?: return null
        return parseCountNumber(match.groupValues[1])
    }

    private fun countdownResult(
        label: String,
        countdownMinutes: Int,
        now: ZonedDateTime,
    ): VoiceTranscriptParseResult {
        val base = VoiceAlarmDraftFactory.create(
            hour = now.hour,
            minute = now.minute,
            message = label,
            calendarDays = emptyList(),
            zoneId = now.zone,
        ) ?: return VoiceTranscriptParseResult.Failure("I could not understand that countdown")
        val draft = base.copy(
            scheduleKind = ScheduleKind.COUNTDOWN,
            countdownMinutes = countdownMinutes,
        )
        val duration = if (countdownMinutes % 60 == 0) {
            "${countdownMinutes / 60} hour${if (countdownMinutes == 60) "" else "s"}"
        } else {
            "$countdownMinutes minute${if (countdownMinutes == 1) "" else "s"}"
        }
        return VoiceTranscriptParseResult.Success(draft, "$label · In $duration")
    }

    /**
     * The spoken answers to "What time?" so far, as one phrase the clock and countdown readers
     * understand: "nine" then "in the evening" becomes "at 9 pm".
     */
    private fun normalizeAnswer(answers: List<String>): String? {
        val spoken = answers.joinToString(" ") { it.trim() }.takeIf(String::isNotBlank) ?: return null
        var text = normalize(spoken).replace(Regex("\\bo'?\\s?clock\\b"), " ")
        if (!MERIDIEM_PATTERN.containsMatchIn(text)) {
            text = text
                .replace(ANSWER_MORNING_PATTERN, " am")
                .replace(ANSWER_EVENING_PATTERN, " pm")
        }
        return normalize("at " + text.replace(Regex("^(?:at|for|by|around|about)\\s+"), ""))
    }

    private sealed interface AnsweredTime {
        data class Clock(val clock: ParsedClock) : AnsweredTime
        data class Countdown(val minutes: Int) : AnsweredTime
        data class Ask(val question: String) : AnsweredTime
    }

    /** What the answer to "What time?" means; with no usable answer yet, the question itself. */
    private fun answeredTime(answer: String?, now: ZonedDateTime): AnsweredTime {
        if (answer == null) return AnsweredTime.Ask("What time?")
        if (ANSWER_NOW_PATTERN.containsMatchIn(answer)) return AnsweredTime.Clock(requestTimeClock(now))
        val countdown = findCountdown(answer)
            ?: UNCLAIMED_DURATION_PATTERN.find(answer)?.let { duration -> findCountdown("in ${duration.value}") }
        if (countdown != null) return AnsweredTime.Countdown(countdown.first)
        if (UNCLAIMED_DURATION_PATTERN.containsMatchIn(answer)) {
            return AnsweredTime.Ask("Please use 1 minute to 24 hours. What time?")
        }
        parseClock(answer)?.let { clock ->
            return AnsweredTime.Clock(ParsedClock(time = clock.time, matchedText = null))
        }
        val bare = ANSWER_BARE_CLOCK_PATTERN.find(answer) ?: return AnsweredTime.Ask("What time, like 9 AM?")
        val hour = bare.groupValues[1].toInt()
        val minute = bare.groupValues[2].ifBlank { "0" }.toInt()
        if (hour > 23 || minute > 59) return AnsweredTime.Ask("What time, like 9 AM?")
        if (hour == 0 || hour > 12) {
            return AnsweredTime.Clock(ParsedClock(time = LocalTime.of(hour, minute), matchedText = null))
        }
        val spoken = if (minute == 0) "$hour" else "$hour:%02d".format(minute)
        return AnsweredTime.Ask("$spoken AM or PM?")
    }

    /**
     * Days of the month said without a month ("18th 19th", "on the eighteenth"). Only clear
     * ordinals count, so a label such as "second floor" is never read as a date.
     */
    private fun bareOrdinalDays(text: String): List<Pair<Int, String>> =
        BARE_ORDINAL_DAY_PATTERN.findAll(text).mapNotNull { match ->
            val day = match.groupValues[1].toIntOrNull() ?: ORDINAL_WORDS[match.groupValues[2]]
            day?.takeIf { it in 1..31 }?.let { it to match.value }
        }.toList()

    /** The next date with this day of the month at [time]: this month if still ahead, else a later one. */
    private fun nextDayOfMonth(day: Int, time: LocalTime, now: ZonedDateTime): LocalDate {
        var month = java.time.YearMonth.from(now)
        while (true) {
            if (day <= month.lengthOfMonth()) {
                val date = month.atDay(day)
                if (date > now.toLocalDate() || (date == now.toLocalDate() && time > now.toLocalTime())) {
                    return date
                }
            }
            month = month.plusMonths(1)
        }
    }

    private fun parseClock(text: String): ParsedClock? {
        if (NOON_PATTERN.containsMatchIn(text)) {
            return ParsedClock(LocalTime.NOON, NOON_PATTERN.find(text)!!.value)
        }
        if (MIDNIGHT_PATTERN.containsMatchIn(text)) {
            return ParsedClock(LocalTime.MIDNIGHT, MIDNIGHT_PATTERN.find(text)!!.value)
        }
        val match = AM_PM_TIME_PATTERN.find(text) ?: return null
        val rawHour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].ifBlank { "0" }.toIntOrNull() ?: return null
        if (rawHour !in 1..12 || minute !in 0..59) return null
        val isPm = match.groupValues[3] == "pm"
        val hour = when {
            rawHour == 12 && !isPm -> 0
            rawHour != 12 && isPm -> rawHour + 12
            else -> rawHour
        }
        return ParsedClock(LocalTime.of(hour, minute), match.value)
    }

    private fun requestTimeClock(now: ZonedDateTime): ParsedClock {
        val target = now.plusMinutes(1).withSecond(0).withNano(0)
        return ParsedClock(
            time = target.toLocalTime(),
            matchedText = null,
            usedRequestTime = true,
            defaultDate = target.toLocalDate(),
        )
    }

    private fun clockMentions(text: String): List<ClockMention> = buildList {
        addAll(AM_PM_TIME_PATTERN.findAll(text).map { match ->
            ClockMention(match.value, match.range)
        })
        addAll(NOON_PATTERN.findAll(text).map { match ->
            ClockMention(match.value, match.range)
        })
        addAll(MIDNIGHT_PATTERN.findAll(text).map { match ->
            ClockMention(match.value, match.range)
        })
    }.sortedBy { mention -> mention.range.first }

    /**
     * True when the second of two times sits inside a purpose that follows the first ("7:30 am
     * for tailor appointment at 9 am", "6 am to leave for the 9 am flight"): one alarm, the later
     * time is part of its name. Anything that could be a second alarm keeps the old refusal: a
     * list ("7 am for medicine and again at 8 pm"), a range ("7 am to 9 am"), a choice ("or"),
     * day or repeat words before the second time, a third time, or after it anything
     * [mayHideAnotherAlarm] flags ("8 pm too", "every sunday", "and at 11 for lunch").
     */
    private fun laterClocksArePurpose(text: String, mentions: List<ClockMention>): Boolean {
        if (mentions.size != 2) return false
        val gap = text.substring(mentions[0].range.last + 1, mentions[1].range.first)
        val purpose = PURPOSE_BEFORE_CLOCK_PATTERN.matchEntire(gap) ?: return false
        val words = purpose.groupValues[1].split(' ').filter(String::isNotBlank)
        if (words.none { it !in PURPOSE_FILLER_WORDS }) return false
        if (words.any { it in PURPOSE_BREAK_WORDS } || DATE_OR_REPEAT_HINT.containsMatchIn(gap)) return false
        if (CORRECTION_PATTERN.containsMatchIn(gap)) return false
        val afterSecond = text.substring(mentions[1].range.last + 1)
        // "7 am for my first dose at 8 pm for my second dose" or "… at 8 pm, to take the second": the
        // second time has its own purpose. Only a trip's destination is let through ("flight to denver").
        if (SECOND_PURPOSE_PATTERN.containsMatchIn(afterSecond.replace(DESTINATION_PATTERN, " "))) return false
        return !mayHideAnotherAlarm(afterSecond)
    }

    /**
     * Words after the times that could ask for another ring, change a time or repeat only some
     * of the alarms: "too", "scratch that", "every sunday", "and at 11 for lunch". Reading them
     * as part of the name could silently lose a dose, so the request is refused instead. A
     * labelled number ("locker 24", "suite 3") is a place, not a time.
     */
    private fun mayHideAnotherAlarm(tail: String): Boolean {
        val words = tail.replace(LOCATION_NUMBER_PATTERN, " ")
        return ANOTHER_ALARM_PATTERN.containsMatchIn(words) || CORRECTION_PATTERN.containsMatchIn(words) ||
            DATE_OR_REPEAT_HINT.containsMatchIn(words) || EXTRA_RING_PATTERN.containsMatchIn(words)
    }

    /**
     * Each time said with its own day, "today 6 pm and tomorrow 10 am to pick up package" or
     * "6 pm today and 10 am tomorrow": one request per pair, sharing the words around them.
     * Null when any time lacks its own day, or the shared words could mean something other than
     * a plain name ("or 11", "between", "next month", a repeat that may be for one of them).
     */
    private fun dayPairedRequests(text: String, mentions: List<ClockMention>): List<String>? {
        if (FIXED_INTERVAL_PATTERN.containsMatchIn(text)) return null
        val gaps = mentions.zipWithNext { current, next -> text.substring(current.range.last + 1, next.range.first) }
        val before = text.substring(0, mentions.first().range.first)
        val after = text.substring(mentions.last().range.last + 1)
        fun sharedWordsAreClear(prefix: String, suffix: String) =
            !DATE_OR_REPEAT_HINT.containsMatchIn(prefix) && !PAIRED_PREFIX_BREAK_PATTERN.containsMatchIn(prefix) &&
                (suffix.isBlank() || PURPOSE_PREFIX_AFTER_TIME_PATTERN.containsMatchIn(suffix)) &&
                !mayHideAnotherAlarm(suffix)

        // Day before each time: "today 6 pm and tomorrow 10 am".
        val dayFirst = DAY_BEFORE_FIRST_CLOCK_PATTERN.matchEntire(before)?.let { first ->
            val laterDays = gaps.map { gap -> DAY_BETWEEN_CLOCKS_PATTERN.matchEntire(gap)?.groupValues?.get(1) ?: return@let null }
            val prefix = first.groupValues[1]
            if (!sharedWordsAreClear(prefix, after)) return@let null
            (listOf(first.groupValues[2]) + laterDays).zip(mentions) { day, mention -> "$prefix $day ${mention.text} $after" }
        }
        if (dayFirst != null) return dayFirst

        // Day after each time: "6 pm today and 10 am tomorrow".
        val last = DAY_AFTER_LAST_CLOCK_PATTERN.matchEntire(after) ?: return null
        val earlierDays = gaps.map { gap -> DAY_AFTER_CLOCK_PATTERN.matchEntire(gap)?.groupValues?.get(1) ?: return null }
        val suffix = last.groupValues[2]
        if (!sharedWordsAreClear(before, suffix)) return null
        return (earlierDays + last.groupValues[1]).zip(mentions) { day, mention -> "$before ${mention.text} $day $suffix" }
    }

    private fun parseMultipleClockRequest(
        text: String,
        mentions: List<ClockMention>,
        now: ZonedDateTime,
    ): VoiceTranscriptParseResult {
        if (mentions.size > MAX_CLOCKS_PER_REQUEST) {
            return VoiceTranscriptParseResult.Failure(
                "Please use no more than $MAX_CLOCKS_PER_REQUEST alarm times per request",
            )
        }
        val hasOnlyExplicitListSeparators = mentions.zipWithNext().all { (current, next) ->
            text.substring(current.range.last + 1, next.range.first)
                .matches(CLOCK_LIST_SEPARATOR_PATTERN)
        }
        val dayPairedRequests = if (hasOnlyExplicitListSeparators) null else dayPairedRequests(text, mentions)
        if (!hasOnlyExplicitListSeparators && dayPairedRequests == null) {
            return VoiceTranscriptParseResult.Failure(
                "I heard more than one alarm time. Please say one time per request",
            )
        }

        val clockListRange = mentions.first().range.first..mentions.last().range.last
        val singleClockRequests = dayPairedRequests ?: mentions.map { mention ->
            buildString {
                append(text.substring(0, clockListRange.first))
                append(mention.text)
                append(text.substring(clockListRange.last + 1))
            }
        }
        val parsed = singleClockRequests.map { request -> parse(request.replace(Regex("\\s+"), " ").trim(), now) }
        parsed.filterIsInstance<VoiceTranscriptParseResult.Failure>().firstOrNull()?.let { failure ->
            return failure
        }
        val successes = parsed.filterIsInstance<VoiceTranscriptParseResult.Success>()
        val drafts = successes.flatMap(VoiceTranscriptParseResult.Success::drafts)
        if (drafts.size != mentions.size) {
            return VoiceTranscriptParseResult.Failure("Phone could not prepare every alarm time")
        }
        if (drafts.any { it.scheduleKind != ScheduleKind.ONCE }) {
            return VoiceTranscriptParseResult.Success(
                draft = drafts.first(),
                confirmation = timesConfirmation(successes.first(), drafts),
                additionalDrafts = drafts.drop(1),
            )
        }
        val sharedDate = drafts
            .map(AlarmDraft::startDate)
            .distinct()
            .singleOrNull()
            ?.format(DISPLAY_DATE)
        val times = drafts.joinToString(", ") { draft ->
            val time = LocalTime.of(draft.hour, draft.minute).format(DISPLAY_TIME)
            // Each time said with its own day: "Nov 20 6:00 PM, Nov 21 10:00 AM".
            if (dayPairedRequests != null && sharedDate == null) "${draft.startDate.format(DISPLAY_DATE)} $time" else time
        }
        val dateText = sharedDate?.let { date -> " · $date" }.orEmpty()
        return VoiceTranscriptParseResult.Success(
            draft = drafts.first(),
            confirmation = "${drafts.first().label} · ${drafts.size} alarms$dateText · $times",
            additionalDrafts = drafts.drop(1),
        )
    }

    /**
     * A repeating schedule with repeats inside each of its days ("7th of every month at 11 am,
     * every 3 hours, 2 times"): one alarm per ring time, all on that schedule. Every ring must
     * land on the same day, or a monthly 7th would ring on the 8th.
     */
    private fun repeatsOnEachDay(
        atClock: (LocalTime) -> String,
        start: LocalTime,
        everyMinutes: Int,
        count: Int,
        now: ZonedDateTime,
    ): VoiceTranscriptParseResult {
        if (count > MAX_CLOCKS_PER_REQUEST) {
            return VoiceTranscriptParseResult.Failure(
                "A repeating schedule can ring up to $MAX_CLOCKS_PER_REQUEST times a day",
            )
        }
        val lastMinute = start.toSecondOfDay() / 60 + (count - 1).toLong() * everyMinutes
        if (lastMinute >= 24 * 60) {
            return VoiceTranscriptParseResult.Failure(
                "Every repeat must ring before midnight on the same day. Please use fewer times or a shorter gap",
            )
        }
        val parsed = (0 until count).map { index ->
            parse(atClock(start.plusMinutes(index.toLong() * everyMinutes)), now)
        }
        parsed.filterIsInstance<VoiceTranscriptParseResult.Failure>().firstOrNull()?.let { return it }
        val successes = parsed.filterIsInstance<VoiceTranscriptParseResult.Success>()
        val drafts = successes.flatMap(VoiceTranscriptParseResult.Success::drafts)
        return VoiceTranscriptParseResult.Success(
            draft = drafts.first(),
            confirmation = timesConfirmation(successes.first(), drafts),
            additionalDrafts = drafts.drop(1),
        )
    }

    /** The first alarm's confirmation with every ring time: "Pay bill · Monthly · 7 · 11:00 AM, 2:00 PM". */
    private fun timesConfirmation(first: VoiceTranscriptParseResult.Success, drafts: List<AlarmDraft>): String {
        val firstTime = " · " + LocalTime.of(first.draft.hour, first.draft.minute).format(DISPLAY_TIME)
        val times = drafts.map { LocalTime.of(it.hour, it.minute) }.distinct().sorted()
            .joinToString(", ") { it.format(DISPLAY_TIME) }
        val schedule = first.confirmation.substringBeforeLast(firstTime, missingDelimiterValue = first.draft.label)
        return "$schedule · $times"
    }

    /**
     * A purpose introduced immediately after the clock belongs to the label, not the schedule.
     * This prevents titles such as "prepare Friday report" and "pay monthly bill due on 6th"
     * from changing recurrence. Explicit fixed-interval clauses remain supported after a label
     * because they are parsed separately from the full transcript above.
     */
    private fun schedulingText(text: String, parsedClock: ParsedClock): String {
        val matchedTime = parsedClock.matchedText ?: return PURPOSE_TO_PATTERN.findAll(text)
            .lastOrNull()
            ?.range
            ?.first
            ?.let { purposeStart -> text.substring(0, purposeStart) }
            ?: text
        val timeStart = text.indexOf(matchedTime).takeIf { it >= 0 } ?: return text
        val timeEnd = timeStart + matchedTime.length
        val afterTime = text.substring(timeEnd)
        if (!PURPOSE_PREFIX_AFTER_TIME_PATTERN.containsMatchIn(afterTime)) return text
        return text.substring(0, timeEnd)
    }

    private fun parseStartingDateSelection(
        match: MatchResult,
        time: LocalTime,
        now: ZonedDateTime,
    ): StartingDateSelection? {
        val month = MONTH_PATTERNS.entries.firstOrNull { (_, pattern) ->
            pattern.matches(match.groupValues[1])
        }?.key ?: return null
        val day = parseDayNumbers(match.groupValues[2]).singleOrNull() ?: return null
        val year = match.groupValues[3].toIntOrNull()
        val date = if (year != null) {
            runCatching { LocalDate.of(year, month, day) }.getOrNull()
        } else {
            nextCalendarDate(month, day, time, now)
        } ?: return null
        if (date < now.toLocalDate() ||
            (date == now.toLocalDate() && time <= now.toLocalTime())
        ) {
            return null
        }
        return StartingDateSelection(date, match.value)
    }

    private fun parseEndDateSelection(
        text: String,
        time: LocalTime,
        now: ZonedDateTime,
    ): EndDateSelection? {
        val dayFirstMatch = END_DATE_DAY_MONTH_PATTERN.find(text)
        val monthFirstMatch = END_DATE_MONTH_DAY_PATTERN.find(text)
        val match = dayFirstMatch ?: monthFirstMatch ?: return null
        val dayText: String
        val monthText: String
        val yearText: String
        if (dayFirstMatch != null) {
            dayText = match.groupValues[1]
            monthText = match.groupValues[2]
            yearText = match.groupValues[3]
        } else {
            monthText = match.groupValues[1]
            dayText = match.groupValues[2]
            yearText = match.groupValues[3]
        }
        val month = MONTH_PATTERNS.entries.firstOrNull { (_, pattern) ->
            pattern.matches(monthText)
        }?.key ?: return null
        val day = parseDayNumbers(dayText).singleOrNull() ?: return null
        val year = yearText.toIntOrNull()
        val date = if (year != null) {
            runCatching { LocalDate.of(year, month, day) }.getOrNull()
                ?.takeIf { it >= now.toLocalDate() }
        } else {
            nextCalendarDate(month, day, time, now)
        } ?: return null
        return EndDateSelection(date = date, matchedText = match.value)
    }

    /**
     * Minutes from now and the matched phrase. "in 15 minutes" always counts; "for/after 15 min",
     * "15 minutes from now" and "a 15-minute alarm" only when no clock time or repeat is spoken,
     * where they can mean nothing else.
     */
    private fun findCountdown(text: String): Pair<Int, String>? {
        for (pattern in countdownPatterns(text)) {
            val match = pattern.find(text) ?: continue
            val amountText = match.groups["amount"]?.value
            val minutes = when {
                amountText == null -> if (match.value.contains("half")) 30 else 60
                else -> {
                    val amount = amountText.toIntOrNull()?.takeIf { it in 1..1_440 } ?: continue
                    if (match.groups["unit"]?.value.orEmpty().startsWith("h")) amount * 60 else amount
                }
            }
            return minutes.takeIf { it in 1..1_440 }?.let { it to match.value }
        }
        return null
    }

    private fun countdownPatterns(text: String): List<Regex> = if (isPlainOneTimeRequest(text)) {
        listOf(COUNTDOWN_PATTERN) + STANDALONE_COUNTDOWN_PATTERNS
    } else {
        listOf(COUNTDOWN_PATTERN)
    }

    /** No clock time, repeat, or date: the only shape where a bare duration means "from now". */
    private fun isPlainOneTimeRequest(text: String): Boolean =
        parseClock(text) == null && !BARE_CLOCK_PATTERN.containsMatchIn(text) &&
            FIXED_INTERVAL_PATTERN.find(text) == null && !DATE_OR_REPEAT_HINT.containsMatchIn(text)

    private fun parseIntervalMinutes(match: MatchResult): Int? {
        // "every hour", "every half hour", "every hour and a half": no number said.
        match.groups["word"]?.value?.let { word ->
            return when {
                word.startsWith("half") -> 30
                word.contains("and a half") -> 90
                word.startsWith("hour") -> 60
                else -> 1
            }
        }
        val amount = parseCountNumber(match.groups["amount"]?.value.orEmpty())
            ?.takeIf { it in 1..10_080 }
            ?: return null
        val unit = match.groups["unit"]?.value.orEmpty()
        return if (unit.startsWith("hour") || unit.startsWith("hr")) {
            (amount * 60).takeIf { it <= 10_080 }
        } else {
            amount
        }
    }

    private fun parseCountNumber(value: String): Int? {
        val normalizedValue = value.trim().replace(Regex("\\s+"), " ")
        return normalizedValue.toIntOrNull()
            ?: CARDINAL_DAY_WORDS[normalizedValue]
            // Watch speech recognition occasionally turns "four count" into "Friday count".
            ?: normalizedValue.takeIf { it == "friday" }?.let { 4 }
    }

    private fun dailyInterval(text: String): Int? = when {
        ALTERNATE_DAY_PATTERN.containsMatchIn(text) -> 2
        else -> EVERY_N_DAYS_PATTERN.find(text)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 365)
    }

    private fun weeklyInterval(text: String): Int? = if (EVERY_OTHER_WEEK_PATTERN.containsMatchIn(text)) {
        2
    } else EVERY_N_WEEKS_PATTERN
        .find(text)
        ?.groupValues
        ?.get(1)
        ?.toIntOrNull()
        ?.coerceIn(1, 52)

    private fun parseMonthlySelection(text: String): DaySelection? {
        val matches = sequenceOf(
            MONTHLY_DAYS_BEFORE_RECURRENCE_PATTERN.find(text),
            MONTHLY_DAYS_AFTER_RECURRENCE_PATTERN.find(text),
            MONTHLY_DAYS_CLAUSE_PATTERN.find(text),
        ).filterNotNull()
        return matches.firstNotNullOfOrNull { match ->
            parseDayNumbers(match.groupValues[1])
                .takeIf(Set<Int>::isNotEmpty)
                ?.let { days -> DaySelection(days, match.value) }
        }
    }

    /**
     * "the 2nd Saturday", "the first Monday and Wednesday", "2nd saturday and sunday" or "the
     * last weekend". A Saturday and Sunday with one ordinal mean that weekend: the Nth Saturday
     * and the Sunday right after it (for "last", the last Sunday and the Saturday before it), so
     * both days are always one weekend even when the month starts on a Sunday.
     */
    private fun parseMonthlyOrdinalSelection(text: String): MonthlyOrdinalSelection? {
        MONTHLY_ORDINAL_WEEKEND_PATTERN.find(text)?.let { match ->
            val ordinal = ordinalValue(match.groupValues[1]) ?: return null
            return MonthlyOrdinalSelection(weekendPicks(ordinal), weekend = true, matchedText = match.value)
        }
        val match = MONTHLY_ORDINAL_LIST_PATTERN.find(text) ?: return null
        var ordinal: Int? = null
        val picks = MONTHLY_ORDINAL_ITEM_PATTERN.findAll(match.value).mapNotNull { item ->
            item.groups[1]?.value?.let { ordinal = ordinalValue(it) }
            val dayOfWeek = DAY_NAME_TO_DAY_OF_WEEK[item.groupValues[2]] ?: return@mapNotNull null
            ordinal?.let { MonthlyWeekdayPick(it, dayOfWeek) }
        }.distinct().toList()
        if (picks.isEmpty()) return null
        val weekendDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        if (picks.size == 2 && picks.map { it.dayOfWeek }.toSet() == weekendDays &&
            picks.map { it.ordinal }.distinct().size == 1
        ) {
            return MonthlyOrdinalSelection(weekendPicks(picks.first().ordinal), weekend = true, matchedText = match.value)
        }
        return MonthlyOrdinalSelection(picks, weekend = false, matchedText = match.value)
    }

    private fun weekendPicks(ordinal: Int): List<MonthlyWeekdayPick> = if (ordinal == -1) {
        listOf(
            MonthlyWeekdayPick(-1, DayOfWeek.SUNDAY, dayOffset = -1),
            MonthlyWeekdayPick(-1, DayOfWeek.SUNDAY),
        )
    } else {
        listOf(
            MonthlyWeekdayPick(ordinal, DayOfWeek.SATURDAY),
            MonthlyWeekdayPick(ordinal, DayOfWeek.SATURDAY, dayOffset = 1),
        )
    }

    private fun ordinalValue(word: String): Int? = when (word) {
        "first", "1st" -> 1
        "second", "2nd" -> 2
        "third", "3rd" -> 3
        "fourth", "4th" -> 4
        "fifth", "5th" -> 5
        "last" -> -1
        else -> null
    }

    /** "Second weekend (Sat, Sun)" or "First Mon, First Wed". */
    private fun monthlyPicksText(selection: MonthlyOrdinalSelection): String {
        fun short(day: DayOfWeek) = day.name.take(3).lowercase().replaceFirstChar(Char::titlecase)
        val picks = selection.picks
        return if (selection.weekend) {
            "Monthly · ${monthlyOrdinalLabel(picks.first().ordinal)} weekend (Sat, Sun)"
        } else {
            "Monthly · " + picks.joinToString(", ") { "${monthlyOrdinalLabel(it.ordinal)} ${short(it.dayOfWeek)}" }
        }
    }

    private fun parseMonthDateSelection(text: String, matchedTime: String?): MonthDateSelection? {
        val withoutTime = matchedTime?.let { text.replace(it, " ") } ?: text
        val monthEntry = MONTH_PATTERNS.entries.firstOrNull { (_, pattern) ->
            pattern.containsMatchIn(withoutTime)
        } ?: return null
        val monthMatch = monthEntry.value.find(withoutTime) ?: return null
        val afterMonth = withoutTime.substring(monthMatch.range.last + 1)
        val followingClause = afterMonth.substringBeforeAny(
            " every year",
            " yearly",
            " annually",
            " at ",
            " to ",
            " for ",
        )
        val followingDays = parseDayNumbers(followingClause)
        val precedingClause = withoutTime
            .substring(0, monthMatch.range.first)
            .substringAfterLast(" on ")
        val precedingDays = parseDayNumbers(precedingClause)
        val days = (followingDays.ifEmpty { precedingDays })
            .filterTo(linkedSetOf()) { it <= monthEntry.key.maxLength() }
        if (days.isEmpty()) return null
        val matchedText = if (followingDays.isNotEmpty()) {
            "${monthMatch.value} $followingClause"
        } else {
            "$precedingClause ${monthMatch.value}"
        }.replace(Regex("\\s+"), " ").trim()
        return MonthDateSelection(monthEntry.key, days, matchedText)
    }

    private fun parseDayNumbers(value: String): Set<Int> {
        val numeric = NUMERIC_DAY_PATTERN.findAll(value)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
        val words = DAY_WORD_PATTERN.findAll(value)
            .mapNotNull { match -> DAY_WORDS[match.value] }
        return (numeric + words).filterTo(linkedSetOf()) { it in 1..31 }
    }

    private fun relativeDates(text: String, today: LocalDate): Set<LocalDate> {
        val dates = linkedSetOf<LocalDate>()
        var remaining = text
        if (DAY_AFTER_TOMORROW_PATTERN.containsMatchIn(remaining)) {
            dates += today.plusDays(2)
            remaining = remaining.replace(DAY_AFTER_TOMORROW_PATTERN, " ")
        }
        if (TOMORROW_PATTERN.containsMatchIn(remaining)) dates += today.plusDays(1)
        if (TODAY_PATTERN.containsMatchIn(remaining)) dates += today
        return dates
    }

    private fun mentionedDays(text: String): Set<DayOfWeek> = DAY_PATTERNS
        .filterValues { pattern -> pattern.containsMatchIn(text) }
        .keys

    private fun nextDateFor(day: DayOfWeek, time: LocalTime, now: ZonedDateTime): LocalDate {
        val candidate = now.toLocalDate().with(TemporalAdjusters.nextOrSame(day))
        return if (candidate == now.toLocalDate() && time <= now.toLocalTime()) {
            candidate.plusWeeks(1)
        } else {
            candidate
        }
    }

    private fun nextCalendarDate(
        month: Month,
        day: Int,
        time: LocalTime,
        now: ZonedDateTime,
    ): LocalDate {
        var year = now.year
        fun candidate(candidateYear: Int): LocalDate? = runCatching {
            LocalDate.of(candidateYear, month, day)
        }.getOrNull()
        var date = candidate(year)
        while (date == null || date < now.toLocalDate() ||
            (date == now.toLocalDate() && time <= now.toLocalTime())
        ) {
            year += 1
            date = candidate(year)
        }
        return date
    }

    private fun extractLabel(
        text: String,
        matchedTime: String?,
        additionalNoise: List<String> = emptyList(),
    ): String {
        val trailingPurpose = if (matchedTime != null) {
            text.indexOf(matchedTime)
                .takeIf { it >= 0 }
                ?.let { timeStart -> text.substring(timeStart + matchedTime.length) }
                ?.let { afterTime -> PURPOSE_AFTER_TIME_PATTERN.find(afterTime)?.groupValues?.get(1) }
        } else {
            purposeAfterLastMarker(text)
        }
        var label = trailingPurpose ?: matchedTime?.let { text.replace(it, " ") } ?: text
        additionalNoise.sortedByDescending(String::length).forEach { noise ->
            label = label.replace(noise, " ")
        }
        if (additionalNoise.isNotEmpty()) {
            label = label.replace(Regex("\\b(?:and|then)\\s*$"), " ")
        }
        if (trailingPurpose == null) {
            LABEL_NOISE_PATTERNS.forEach { pattern -> label = label.replace(pattern, " ") }
        }
        label = label
            .replace(Regex("(?!(?<=\\d):(?=\\d))[^a-z0-9' -]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', '\'')
            // A time kept in the name ("tailor appointment at 9 am") reads as one: "9:00 AM".
            .replace(AM_PM_TIME_PATTERN) { match -> parseClock(match.value)?.time?.format(DISPLAY_TIME) ?: match.value }
        return label.ifBlank { "Voice alarm" }.replaceFirstChar { char ->
            if (char.isLowerCase()) char.titlecase(Locale.getDefault()) else char.toString()
        }
    }

    private fun confirmation(draft: AlarmDraft, scheduleText: String? = null): String {
        val time = LocalTime.of(draft.hour, draft.minute).format(DISPLAY_TIME)
        val schedule = scheduleText ?: when (draft.scheduleKind) {
            ScheduleKind.DAILY -> if (draft.interval <= 1) {
                "Daily"
            } else {
                "Every ${draft.interval} days"
            }
            ScheduleKind.WEEKLY -> draft.selectedDays
                .sortedBy(DayOfWeek::getValue)
                .joinToString(" ") { it.name.take(3).lowercase().replaceFirstChar(Char::titlecase) } +
                if (draft.interval > 1) " · every ${draft.interval} weeks" else ""
            ScheduleKind.SPECIFIC_DATES -> specificDatesText(draft.specificDates)
            ScheduleKind.ONCE -> draft.startDate.format(DISPLAY_DATE)
            ScheduleKind.MONTHLY -> if (
                draft.monthlyPatternKind == MonthlyPatternKind.DAY_OF_MONTH
            ) {
                "Monthly · ${draft.monthlyDaysOfMonth.sorted().joinToString(", ")}"
            } else {
                monthlyWeekdayConfirmation(draft)
            }
            ScheduleKind.YEARLY ->
                "Every ${draft.yearlyMonth.name.take(3).lowercase().replaceFirstChar(Char::titlecase)} · " +
                    draft.yearlyDaysOfMonth.sorted().joinToString(", ")
            ScheduleKind.COUNTDOWN -> "In ${draft.countdownMinutes} minutes"
            ScheduleKind.FIXED_INTERVAL ->
                "Every ${draft.fixedIntervalMinutes} min · ${draft.maxOccurrences} occurrences"
            else -> draft.scheduleKind.title
        }
        val ending = if (
            draft.endMode == ScheduleEndMode.ON_DATE && draft.endDateInclusive != null
        ) {
            " · Until ${draft.endDateInclusive.format(DISPLAY_DATE)}"
        } else if (
            // An interval already says its count: "Every 15 min · 4 occurrences".
            draft.endMode == ScheduleEndMode.AFTER_COUNT && draft.scheduleKind != ScheduleKind.FIXED_INTERVAL
        ) {
            " · ${draft.maxOccurrences} occurrences"
        } else {
            ""
        }
        return "${draft.label} · $schedule$ending · $time"
    }

    /** "Oct 18–21", "Oct 31, Nov 2" or "Aug 3, 9–11"; a long scattered list is "12 dates from Oct 18". */
    private fun specificDatesText(dates: Set<LocalDate>): String {
        val runs = mutableListOf<MutableList<LocalDate>>()
        dates.sorted().forEach { date ->
            val run = runs.lastOrNull()
            if (run != null && run.last().plusDays(1) == date) run += date else runs += mutableListOf(date)
        }
        if (runs.size > MAX_LISTED_DATE_RUNS) {
            return "${dates.size} dates from ${runs.first().first().format(DISPLAY_DATE)}"
        }
        var shownMonth: java.time.YearMonth? = null
        fun show(date: LocalDate): String {
            val month = java.time.YearMonth.from(date)
            return (if (month == shownMonth) date.dayOfMonth.toString() else date.format(DISPLAY_DATE))
                .also { shownMonth = month }
        }
        return runs.joinToString(", ") { run ->
            when (run.size) {
                1 -> show(run.first())
                2 -> "${show(run.first())}, ${show(run.last())}"
                else -> "${show(run.first())}–${show(run.last())}"
            }
        }
    }

    private fun normalize(value: String): String = value
        .lowercase(Locale.US)
        .replace('’', '\'')
        .replace(Regex("\\ba\\.?\\s*m\\.?(?![a-z0-9])"), "am")
        .replace(Regex("\\bp\\.?\\s*m\\.?(?![a-z0-9])"), "pm")
        .replace(Regex("\\s+"), " ")
        .trim()
        .let(SpokenNumberNormalizer::normalize)

    private fun purposeAfterLastMarker(text: String): String? {
        val marker = PURPOSE_MARKER_PATTERN.findAll(text).lastOrNull() ?: return null
        return text.substring(marker.range.last + 1).trim().takeIf(String::isNotBlank)
    }

    private data class ParsedClock(
        val time: LocalTime,
        val matchedText: String?,
        val usedRequestTime: Boolean = false,
        val defaultDate: LocalDate? = null,
    )
    private data class ClockMention(
        val text: String,
        val range: IntRange,
    )
    private data class StartingDateSelection(
        val date: LocalDate,
        val matchedText: String,
    )
    private data class EndDateSelection(
        val date: LocalDate,
        val matchedText: String,
    )
    private data class DaySelection(val days: Set<Int>, val matchedText: String)
    private data class MonthlyWeekdayPick(
        val ordinal: Int,
        val dayOfWeek: DayOfWeek,
        val dayOffset: Int = 0,
    )
    private data class MonthlyOrdinalSelection(
        val picks: List<MonthlyWeekdayPick>,
        val weekend: Boolean,
        val matchedText: String,
    )
    private data class MonthDateSelection(
        val month: Month,
        val days: Set<Int>,
        val matchedText: String,
    )

    private val DISPLAY_TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
    private val DISPLAY_DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US)
    private const val MAX_CLOCKS_PER_REQUEST = 8
    private val CALENDAR_REPEAT_KINDS = setOf(
        ScheduleKind.DAILY,
        ScheduleKind.WEEKLY,
        ScheduleKind.MONTHLY,
        ScheduleKind.YEARLY,
    )
    private val CALENDAR_REPEAT_HINT = Regex(
        "\\b(?:daily|every day|each day|weekdays?|weekends?|monthly|every month|each month|" +
            "of (?:the|every|each) month|yearly|annually|every year|each year)\\b",
    )
    private const val MAX_LISTED_DATE_RUNS = 4
    private val MERIDIEM_PATTERN = Regex("\\b(?:am|pm)\\b")
    private val ANSWER_MORNING_PATTERN = Regex("\\s*\\b(?:(?:in the|this)\\s+)?morning\\b")
    private val ANSWER_EVENING_PATTERN =
        Regex("\\s*\\b(?:(?:in the|this|at)\\s+)?(?:afternoon|evening|night)\\b|\\s*\\btonight\\b")
    private val ANSWER_NOW_PATTERN = Regex("\\b(?:now|right away|immediately)\\b")
    private val ANSWER_BARE_CLOCK_PATTERN = Regex("^at (\\d{1,2})(?:[:.\\s]?(\\d{2}))?$")
    private val AM_PM_TIME_PATTERN = Regex("\\b(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)\\b")
    private val BARE_CLOCK_PATTERN = Regex("\\bat\\s+\\d{1,2}(?::\\d{2})?\\b")
    private const val DURATION_UNIT = "(?<unit>minutes?|mins?|hours?|hrs?)"
    private val COUNTDOWN_PATTERN = Regex(
        "\\bin\\s+(?:(?<amount>\\d{1,4})\\s*$DURATION_UNIT|(?:an|one|half an)\\s+hour)\\b",
    )
    private const val DURATION_LEAD = "(?:(?:start|set|take|have)\\s+)?(?:an?\\s+)?"
    private val STANDALONE_COUNTDOWN_PATTERNS = listOf(
        // "set alarm for 15 min to …", "alarm after 2 hours", "for half an hour", "for 15 minutes from now"
        Regex(
            "\\b(?:for|after)\\s+(?:(?<amount>\\d{1,4})\\s*$DURATION_UNIT|(?:an|one|half an)\\s+hour)" +
                "(?:\\s+(?:from now|later))?\\b",
        ),
        // "15 minutes from now", "10 mins later"
        Regex("\\b(?<amount>\\d{1,4})\\s*$DURATION_UNIT\\s+(?:from now|later)\\b"),
        // "set a 15 minute alarm", "start a 25-minute countdown"
        Regex(
            "\\b$DURATION_LEAD(?<amount>\\d{1,4})[\\s-]*$DURATION_UNIT\\s+" +
                "(?:alarm|timer|countdown|reminder)\\b",
        ),
        // "take a 20 min nap": the activity stays as the label
        Regex("\\b$DURATION_LEAD(?<amount>\\d{1,4})[\\s-]*$DURATION_UNIT(?=\\s+(?:nap|break)\\b)"),
    )
    private val DATE_OR_REPEAT_HINT = Regex(
        "\\b(?:every|each|daily|weekly|monthly|yearly|weekdays?|weekends?|today|tonight|tomorrow|" +
            "starting|until|through|monday|tuesday|wednesday|thursday|friday|saturday|sunday|" +
            "january|february|march|april|june|july|august|september|october|november|december)\\b",
    )
    private val UNCLAIMED_DURATION_PATTERN = Regex(
        "\\b(?:\\d{1,4}\\s*(?:minutes?|mins?|hours?|hrs?)|(?:an|half an)\\s+hour)\\b",
    )
    private val NOON_PATTERN = Regex("\\bnoon\\b")
    private val MIDNIGHT_PATTERN = Regex("\\bmidnight\\b")
    private val DAY_AFTER_TOMORROW_PATTERN = Regex("\\b(?:the\\s+)?day after tomorrow\\b")
    private val TOMORROW_PATTERN = Regex("\\btomorrow\\b")
    private val TODAY_PATTERN = Regex("\\btoday\\b")
    private val DAILY_PATTERN = Regex("\\b(?:daily|every day|each day)\\b")
    private val ALTERNATE_DAY_PATTERN = Regex("\\b(?:every other day|alternate days?|every alternate day)\\b")
    private val EVERY_N_DAYS_PATTERN = Regex("\\bevery\\s+(\\d{1,3})\\s+days?\\b")
    private val EVERY_N_WEEKS_PATTERN = Regex("\\bevery\\s+(\\d{1,2})\\s+weeks?\\b")
    // "every other Saturday", "alternate Mondays", "every other week"
    private val EVERY_OTHER_WEEK_PATTERN = Regex(
        "\\b(?:every other|every alternate|alternate)\\s+(?:week|$WEEKDAY_NAME_WORDS)s?\\b",
    )
    private val EVERY_OTHER_WORD_PATTERN = Regex(
        "\\b(?:other|alternate)\\s+weeks?\\b|\\b(?:other|alternate)\\b(?=\\s+(?:$WEEKDAY_NAME_WORDS)s?\\b)",
    )
    private val WEEKDAYS_PATTERN = Regex("\\bweekdays?\\b")
    private val WEEKENDS_PATTERN = Regex("\\bweekends?\\b")
    private val RECURRING_DAY_PATTERN = Regex("\\b(?:every|each|weekly)\\b")
    private val MONTHLY_PATTERN = Regex("\\b(?:monthly|every month|each month|of (?:the|every|each) month)\\b")
    private val YEARLY_PATTERN = Regex("\\b(?:yearly|annually|every year|each year)\\b")
    private val MONTHLY_DAYS_CLAUSE_PATTERN = Regex(
        "\\b(?:on|dates?)\\s+(.+?)(?=\\s+(?:at|to|for)\\b|$)",
    )
    private val PURPOSE_AFTER_TIME_PATTERN = Regex("^\\s*(?:to|for)\\s+(.+)$")
    private val PURPOSE_PREFIX_AFTER_TIME_PATTERN = Regex("^\\s*(?:to|for)\\b")
    private val PURPOSE_MARKER_PATTERN = Regex("\\b(?:to|for)\\s+")
    private val PURPOSE_TO_PATTERN = Regex("\\bto\\s+")
    // Speech recognition often drops the comma in "11 am, 3 pm and 6 pm", so a plain space between
    // two times also counts as a list. "Or" still fails: it means the time is not decided.
    private val CLOCK_LIST_SEPARATOR_PATTERN = Regex("\\s*(?:,|and|,\\s*and)?\\s*")
    // Between the alarm time and a later time named in its purpose: " for tailor appointment at ".
    private val PURPOSE_BEFORE_CLOCK_PATTERN = Regex("^\\s*(?:to|for)\\s+([a-z' ]+?)\\s*$")
    private val PURPOSE_FILLER_WORDS = setOf(
        "at", "by", "around", "about", "until", "till", "from", "to", "for", "the", "a", "an", "my",
    )
    private val PURPOSE_BREAK_WORDS = setOf(
        "and", "then", "also", "plus", "again", "another", "or", "alarm", "alarms", "remind", "wake",
    )
    private val ANOTHER_ALARM_PATTERN = Regex("\\b(?:or|another|again|also|alarms?|remind|wake)\\b")
    // A spoken change of mind: "for medicine actually make it 8 am".
    private val CORRECTION_PATTERN = Regex(
        "\\b(?:actually|instead|make it|make that|change|no|not|sorry|wait|i mean|scratch|cancel|rather|correction)\\b",
    )
    // Another ring hinted at: "too", "as well", "both", "then", "and at 11", or any number.
    private val EXTRA_RING_PATTERN = Regex("\\b(?:too|as well|both|plus|then|and at)\\b|\\d")
    private val SECOND_PURPOSE_PATTERN = Regex("\\b(?:to|for)\\b")
    private val DESTINATION_PATTERN = Regex(
        "\\b(?:flight|train|bus|trip|drive|ride|ferry|cruise|plane|cab|taxi|uber|shuttle|journey)\\s+to\\b",
    )
    private val LOCATION_NUMBER_PATTERN = Regex(
        "\\b(?:locker|suite|room|gate|unit|apt|apartment|floor|building|platform|terminal|door|box|bay|" +
            "aisle|desk|table|seat|level|block|flat|office)\\s*#?\\s*\\d{1,5}[a-z]?\\b",
    )
    private val PAIRED_PREFIX_BREAK_PATTERN = Regex("\\b(?:between|from|or|next|last|until|till|through|after|before)\\b")
    private val NUMERIC_DAY_PATTERN = Regex("\\b([1-9]|[12]\\d|3[01])(?:st|nd|rd|th)?\\b")
    private val DAY_PATTERNS = linkedMapOf(
        DayOfWeek.MONDAY to Regex("\\bmondays?\\b"),
        DayOfWeek.TUESDAY to Regex("\\btuesdays?\\b"),
        DayOfWeek.WEDNESDAY to Regex("\\bwednesdays?\\b"),
        DayOfWeek.THURSDAY to Regex("\\bthursdays?\\b"),
        DayOfWeek.FRIDAY to Regex("\\bfridays?\\b"),
        DayOfWeek.SATURDAY to Regex("\\bsaturdays?\\b"),
        DayOfWeek.SUNDAY to Regex("\\bsundays?\\b"),
    )
    private val DAY_NAME_TO_DAY_OF_WEEK = mapOf(
        "monday" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY,
    )
    private val WEEKDAYS = setOf(
        DayOfWeek.MONDAY,
        DayOfWeek.TUESDAY,
        DayOfWeek.WEDNESDAY,
        DayOfWeek.THURSDAY,
        DayOfWeek.FRIDAY,
    )
    private val WEEKENDS = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    private val MONTH_PATTERNS = Month.entries.associateWith { month ->
        val full = month.name.lowercase()
        Regex("\\b(?:$full|${full.take(3)})\\b")
    }
    private val ORDINAL_WORDS = listOf(
        "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth",
        "ninth", "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth",
        "sixteenth", "seventeenth", "eighteenth", "nineteenth", "twentieth",
        "twenty first", "twenty second", "twenty third", "twenty fourth", "twenty fifth",
        "twenty sixth", "twenty seventh", "twenty eighth", "twenty ninth", "thirtieth",
        "thirty first",
    ).mapIndexed { index, word -> word to index + 1 }.toMap()
    private val CARDINAL_DAY_WORDS = listOf(
        "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
        "eighteen", "nineteen", "twenty", "twenty one", "twenty two", "twenty three",
        "twenty four", "twenty five", "twenty six", "twenty seven", "twenty eight",
        "twenty nine", "thirty", "thirty one",
    ).mapIndexed { index, word -> word to index + 1 }.toMap()
    private val DAY_WORDS = ORDINAL_WORDS + CARDINAL_DAY_WORDS
    private val DAY_WORD_PATTERN = Regex(
        "\\b(?:${DAY_WORDS.keys.sortedByDescending(String::length).joinToString("|")})\\b",
    )
    private val BARE_ORDINAL_DAY_PATTERN = Regex(
        "\\b(?:on\\s+)?(?:the\\s+)?([1-9]|[12]\\d|3[01])(?:st|nd|rd|th)\\b|" +
            "\\b(?:on\\s+)?the\\s+(${ORDINAL_WORDS.keys.sortedByDescending(String::length).joinToString("|")})\\b" +
            "(?!\\s+(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday|time|floor|one|thing|of every)\\b)",
    )
    private val COUNT_NUMBER_TOKEN =
        "(?:\\d{1,3}|${CARDINAL_DAY_WORDS.keys.sortedByDescending(String::length).joinToString("|")}|friday)"
    private val FIXED_INTERVAL_PATTERN = Regex(
        "\\b(?:(?:repeat(?:ing)?(?:\\s+every)?|every)\\s+(?<amount>$COUNT_NUMBER_TOKEN)\\s*" +
            "(?<unit>minutes?|mins?|hours?|hrs?)|(?:repeat(?:ing)?\\s+)?every\\s+" +
            "(?<word>half (?:an )?hour|hour and a half|hour|minute))\\b",
    )
    // Declared before FINITE_COUNT_PATTERNS, which holds it: object properties start in order.
    private val BARE_COUNT_PATTERN = Regex("\\b(?:count|total)\\s+($COUNT_NUMBER_TOKEN)\\b")
    private val BARE_TIMES_PATTERN =
        Regex("\\b($COUNT_NUMBER_TOKEN)\\s*(?:times|rings)\\b(?!\\s+(?:a|an|per|each)\\s+(?:day|week|month|hour)\\b)")
    private val PER_PERIOD_AFTER_COUNT_PATTERN = Regex("^\\s+(?:a|an|per|each)\\s+(?:day|week|month|hour)\\b")
    private val FINITE_COUNT_PATTERNS = listOf(
        Regex(
            "\\b(?:a\\s+)?total(?:\\s+of)?\\s+($COUNT_NUMBER_TOKEN)\\s*" +
                "(?:times?|counts?|occurrences?|alarms?|rings?)\\b",
        ),
        Regex(
            "\\b($COUNT_NUMBER_TOKEN)\\s*(?:times?|occurrences?|alarms?|rings?)\\s+" +
                "(?:in\\s+)?total\\b",
        ),
        Regex("\\bfor\\s+($COUNT_NUMBER_TOKEN)\\s*(?:times?|occurrences?|alarms?|rings?)\\b"),
        BARE_COUNT_PATTERN,
        // Last, so the fuller forms above claim their words first: "every 10 minutes 6 times".
        BARE_TIMES_PATTERN,
    )
    private val INTERVAL_START_PATTERNS by lazy {
        listOf(
            Regex(
                "\\b(?:in|after)\\s+(?:(?<amount>\\d{1,4})\\s*$DURATION_UNIT|(?:an|one|half an)\\s+hour)" +
                    "(?:\\s+(?:from now|later))?\\b",
            ),
            Regex("\\b(?<amount>\\d{1,4})\\s*$DURATION_UNIT\\s+(?:from now|later)\\b"),
        )
    }
    private val SPOKEN_COUNT_ANSWER_PATTERN by lazy {
        Regex(
            "^(?:(?:for|about|just|only|ring)\\s+)?($COUNT_NUMBER_TOKEN)" +
                "(?:\\s*(?:times?|rings?|alarms?|occurrences?))?(?:\\s+(?:in\\s+)?total)?(?:\\s+please)?$",
        )
    }
    private val DAY_OF_MONTH_TOKEN =
        "(?:(?:[1-9]|[12]\\d|3[01])(?:st|nd|rd|th)?|" +
            "(?:${DAY_WORDS.keys.sortedByDescending(String::length).joinToString("|")}))"
    private val MONTH_NAME_TOKEN = Month.entries.joinToString("|") { month ->
        val full = month.name.lowercase()
        "(?:$full|${full.take(3)})"
    }
    private val STARTING_DATE_PATTERN = Regex(
        "\\b(?:starting(?:\\s+on)?|from)\\s+($MONTH_NAME_TOKEN)\\s+" +
            "($DAY_OF_MONTH_TOKEN)(?:\\s*,?\\s*(20\\d{2}))?\\b",
    )
    private val CONSECUTIVE_DAYS_PATTERN = Regex(
        "\\bfor\\s+($COUNT_NUMBER_TOKEN)\\s+(?:consecutive\\s+)?days?\\b",
    )
    private const val END_DATE_PREFIX =
        "(?:until|till|through|ending(?:\\s+on)?|ends?\\s+on)"
    private val END_DATE_PREFIX_PATTERN = Regex("\\b$END_DATE_PREFIX\\b")
    private val END_DATE_DAY_MONTH_PATTERN = Regex(
        "\\b$END_DATE_PREFIX\\s+(?:the\\s+)?($DAY_OF_MONTH_TOKEN)" +
            "(?:\\s+of)?\\s+($MONTH_NAME_TOKEN)(?:\\s*,?\\s*(20\\d{2}))?\\b",
    )
    private val END_DATE_MONTH_DAY_PATTERN = Regex(
        "\\b$END_DATE_PREFIX\\s+($MONTH_NAME_TOKEN)\\s+(?:the\\s+)?" +
            "($DAY_OF_MONTH_TOKEN)(?:\\s*,?\\s*(20\\d{2}))?\\b",
    )
    private val DAY_OF_MONTH_LIST =
        "((?:the\\s+)?$DAY_OF_MONTH_TOKEN" +
            "(?:(?:\\s*(?:,|and|&|or|/)\\s*|\\s+)(?:the\\s+)?$DAY_OF_MONTH_TOKEN)*)"
    private val MONTHLY_DAYS_BEFORE_RECURRENCE_PATTERN = Regex(
        "\\b$DAY_OF_MONTH_LIST\\s+(?:of\\s+)?(?:every month|each month|monthly)\\b",
    )
    private val MONTHLY_DAYS_AFTER_RECURRENCE_PATTERN = Regex(
        "\\b(?:every month|each month|monthly)\\s+(?:on\\s+)?$DAY_OF_MONTH_LIST\\b",
    )
    private const val MONTHLY_ORDINAL_WORDS = "first|second|third|fourth|fifth|last|1st|2nd|3rd|4th|5th"
    private const val WEEKDAY_NAME_WORDS = "monday|tuesday|wednesday|thursday|friday|saturday|sunday"
    // One day said with one time: "today", "tomorrow morning", "on friday".
    private const val PAIRED_DAY =
        "(?:today|tonight|tomorrow|(?:the\\s+)?day after tomorrow|(?:on\\s+)?(?:$WEEKDAY_NAME_WORDS))" +
            "(?:\\s+(?:morning|afternoon|evening|night))?"
    private val DAY_BEFORE_FIRST_CLOCK_PATTERN = Regex("^(.*?)\\b($PAIRED_DAY)\\s*(?:at\\s+)?$")
    private val DAY_BETWEEN_CLOCKS_PATTERN = Regex("^\\s*,?\\s*(?:and\\s+)?($PAIRED_DAY)\\s*(?:at\\s+)?$")
    private val DAY_AFTER_CLOCK_PATTERN = Regex("^\\s*($PAIRED_DAY)\\s*,?\\s*(?:and\\s+)?(?:at\\s+)?$")
    private val DAY_AFTER_LAST_CLOCK_PATTERN = Regex("^\\s*($PAIRED_DAY)\\b(.*)$")
    // "the 2nd saturday and sunday", "first monday, wednesday and the first friday"
    private val MONTHLY_ORDINAL_LIST_PATTERN = Regex(
        "\\b(?:the\\s+)?(?:$MONTHLY_ORDINAL_WORDS)\\s+(?:$WEEKDAY_NAME_WORDS)s?" +
            "(?:\\s*(?:,|and|&|\\+|/)\\s*(?:and\\s+)?(?:the\\s+)?(?:(?:$MONTHLY_ORDINAL_WORDS)\\s+)?" +
            "(?:$WEEKDAY_NAME_WORDS)s?)*\\b",
    )
    private val MONTHLY_ORDINAL_ITEM_PATTERN = Regex(
        "(?:\\b($MONTHLY_ORDINAL_WORDS)\\s+)?\\b($WEEKDAY_NAME_WORDS)s?\\b",
    )
    private val MONTHLY_ORDINAL_ITEM_WITH_ORDINAL_PATTERN = Regex(
        "\\b($MONTHLY_ORDINAL_WORDS)\\s+($WEEKDAY_NAME_WORDS|weekend)s?\\b",
    )
    private val MONTHLY_ORDINAL_WEEKEND_PATTERN = Regex(
        "\\b(?:the\\s+)?($MONTHLY_ORDINAL_WORDS)\\s+weekends?\\b",
    )
    private val LABEL_NOISE_PATTERNS = listOf(
        DAY_AFTER_TOMORROW_PATTERN,
        TOMORROW_PATTERN,
        TODAY_PATTERN,
        DAILY_PATTERN,
        WEEKDAYS_PATTERN,
        WEEKENDS_PATTERN,
        MONTHLY_PATTERN,
        YEARLY_PATTERN,
        ALTERNATE_DAY_PATTERN,
        EVERY_N_DAYS_PATTERN,
        EVERY_N_WEEKS_PATTERN,
        EVERY_OTHER_WORD_PATTERN,
        COUNTDOWN_PATTERN,
        *DAY_PATTERNS.values.toTypedArray(),
        Regex("\\b(?:set|create|make|add)\\b"),
        Regex("\\b(?:an?|the)\\s+alarms?\\b"),
        Regex("\\balarms?\\b"),
        Regex("\\bremind me\\b"),
        Regex("\\b(?:reminder|once|weekly)\\b"),
        Regex("\\b(?:at|on|for|and|to|each|every)\\b"),
        // "6 times starting at 9 pm": "starting" with nothing after it once the time is gone.
        Regex("\\bstarting\\s*$"),
    )

    private fun String.substringBeforeAny(vararg delimiters: String): String {
        val indexes = delimiters.map { indexOf(it) }.filter { it >= 0 }
        return if (indexes.isEmpty()) this else substring(0, indexes.min())
    }

    private fun monthlyOrdinalLabel(value: Int): String = when (value) {
        1 -> "First"
        2 -> "Second"
        3 -> "Third"
        4 -> "Fourth"
        5 -> "Fifth"
        -1 -> "Last"
        else -> "Monthly"
    }

    private fun monthlyWeekdayConfirmation(draft: AlarmDraft): String {
        val anchor = "${monthlyOrdinalLabel(draft.monthlyWeekOrdinal)} " +
            draft.monthlyDayOfWeek.name.lowercase().replaceFirstChar(Char::titlecase)
        val ringing = draft.monthlyDayOfWeek.plus(draft.monthlyDayOffset.toLong())
            .name.lowercase().replaceFirstChar(Char::titlecase)
        return "Monthly · " + when {
            draft.monthlyDayOffset == 0 -> anchor
            draft.monthlyDayOffset == 1 -> "$ringing after $anchor"
            draft.monthlyDayOffset == -1 -> "$ringing before $anchor"
            else -> anchor
        }
    }
}
