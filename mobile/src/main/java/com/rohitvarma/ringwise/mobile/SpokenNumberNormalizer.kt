package com.rohitvarma.ringwise.mobile

/**
 * Rewrites spoken durations and clock times into the digit forms [VoiceTranscriptAlarmParser]
 * reads: "six hours" → "6 hours", "an hour and a half" → "90 minutes", "seven thirty pm" →
 * "7:30 pm". Speech recognition spells numbers out unpredictably, and a time the parser cannot
 * read would otherwise fall through to the omitted-time default (an alarm one minute from now).
 *
 * Expects lowercase text with "a.m."/"p.m." already folded to "am"/"pm". Anything it cannot
 * convert with certainty is left exactly as heard.
 */
internal object SpokenNumberNormalizer {
    fun normalize(text: String): String = PASSES.fold(text) { current, pass -> pass(current) }

    private val PASSES: List<(String) -> String> = listOf(
        ::wholeAndFractionHours,
        ::hoursAndFraction,
        ::fractionOfAnHour,
        ::hoursAndMinutes,
        ::decimalHours,
        ::spelledDurations,
        ::spelledCounts,
        ::singleMinute,
        ::splitDigitClocks,
        ::runTogetherDigitClocks,
        ::spelledClocks,
        ::dayPartClocks,
        ::bareSpelledClocks,
    )

    /** "one and a half hours", "2 and a quarter hours" */
    private fun wholeAndFractionHours(text: String) = WHOLE_AND_FRACTION_HOURS.replace(text) { match ->
        val hours = quantity(match.groupValues[1]) ?: return@replace match.value
        minutesText(hours * 60 + fractionMinutes(match.groupValues[2])) ?: match.value
    }

    /** "an hour and a half", "2 hours and a quarter", "every hour and a half" */
    private fun hoursAndFraction(text: String) = HOURS_AND_FRACTION.replace(text) { match ->
        val hours = if (match.groupValues[1].isEmpty()) 1.0 else quantity(match.groupValues[1])
        hours ?: return@replace match.value
        minutesText(hours * 60 + fractionMinutes(match.groupValues[3])) ?: match.value
    }

    /** "half an hour", "a quarter of an hour", "three quarters of an hour" */
    private fun fractionOfAnHour(text: String) = FRACTION_OF_AN_HOUR.replace(text) { match ->
        when {
            match.groupValues[1].isNotEmpty() -> "45 minutes"
            match.groupValues[2] == "half" -> "30 minutes"
            else -> "15 minutes"
        }
    }

    /** "2 hours and 30 minutes", "an hour fifteen minutes", "1 hr 30 min" */
    private fun hoursAndMinutes(text: String) = HOURS_AND_MINUTES.replace(text) { match ->
        val hours = quantity(match.groupValues[1]) ?: return@replace match.value
        val minutes = quantity(match.groupValues[2]) ?: return@replace match.value
        minutesText(hours * 60 + minutes) ?: match.value
    }

    /** "1.5 hours", "2.25 hrs" */
    private fun decimalHours(text: String) = DECIMAL_HOURS.replace(text) { match ->
        val hours = match.groupValues[1].toDoubleOrNull() ?: return@replace match.value
        minutesText(hours * 60) ?: match.value
    }

    /** "six hours", "twenty-five minutes", "a hundred and twenty minutes", "a couple of hours" */
    private fun spelledDurations(text: String) = SPELLED_DURATION.replace(text) { match ->
        val amount = quantity(match.groupValues[1])?.toInt() ?: return@replace match.value
        "$amount ${match.groupValues[2]}"
    }

    /**
     * "forty five times", "one hundred rings", "twenty-one occurrences": the whole number, so a count
     * is never read from its last word only ("forty five" as 5) or missed ("one hundred").
     */
    private fun spelledCounts(text: String) = SPELLED_COUNT.replace(text) { match ->
        val words = match.groupValues[1].trim()
        val amount = quantity(words)?.toInt() ?: return@replace match.value
        // A one-word count up to 31 ("three times") is read by the parser as it is.
        if (!words.contains(Regex("[\\s-]")) && amount <= 31) return@replace match.value
        "$amount ${match.groupValues[2]}"
    }

    /** "in a minute"; "in an hour" is already understood by the parser. */
    private fun singleMinute(text: String) = SINGLE_MINUTE.replace(text) { match ->
        "${match.groupValues[1]} 1 minute"
    }

    /** "7 30 pm", "7.30 pm"; not the day in "june 14 10 pm". */
    private fun splitDigitClocks(text: String) = SPLIT_DIGIT_CLOCK.replace(text) { match ->
        if (DAY_OF_MONTH_LEAD.containsMatchIn(text.substring(0, match.range.first))) {
            return@replace match.value
        }
        clockText(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3])
            ?: match.value
    }

    /** "730 pm", "1030 am" */
    private fun runTogetherDigitClocks(text: String) = RUN_TOGETHER_DIGIT_CLOCK.replace(text) { match ->
        clockText(match.groupValues[1].toInt(), match.groupValues[2].toInt(), match.groupValues[3])
            ?: match.value
    }

    /** "seven pm", "seven thirty pm", "seven oh five am", "7 o'clock pm" */
    private fun spelledClocks(text: String) = SPELLED_CLOCK.replace(text) { match ->
        val hour = quantity(match.groupValues[1])?.toInt() ?: return@replace match.value
        val minute = spokenMinute(match.groupValues[2]) ?: return@replace match.value
        clockText(hour, minute, match.groupValues[3]) ?: match.value
    }

    /** "at seven in the morning", "for 6:30 in the evening" */
    private fun dayPartClocks(text: String) = DAY_PART_CLOCK.replace(text) { match ->
        val hour = quantity(match.groupValues[2])?.toInt() ?: return@replace match.value
        val minute = spokenMinute(match.groupValues[3].removePrefix(":")) ?: return@replace match.value
        val meridiem = if (match.groupValues[4] == "in the morning") "am" else "pm"
        clockText(hour, minute, meridiem)?.let { "${match.groupValues[1]} $it" } ?: match.value
    }

    /** "at seven" → "at 7", so the parser asks for AM or PM instead of defaulting the time. */
    private fun bareSpelledClocks(text: String) = BARE_SPELLED_CLOCK.replace(text) { match ->
        val hour = quantity(match.groupValues[1])?.toInt() ?: return@replace match.value
        val minute = spokenMinute(match.groupValues[2]) ?: return@replace match.value
        if (minute == 0) "at $hour" else "at $hour:%02d".format(minute)
    }

    private fun fractionMinutes(word: String): Double = if (word == "half") 30.0 else 15.0

    /** Digits, number words, "a"/"an" (one) or "a couple of" (two). */
    private fun quantity(value: String): Double? {
        val text = value.trim()
        text.toDoubleOrNull()?.let { return it }
        if (text == "a" || text == "an") return 1.0
        if (COUPLE.matches(text)) return 2.0
        var total = 0
        var seen = false
        for (word in text.split(WORD_SEPARATOR)) {
            when (word) {
                "", "and" -> continue
                "a" -> continue
                "hundred" -> total = (if (total == 0) 1 else total) * 100
                else -> total += NUMBER_WORDS[word] ?: return null
            }
            seen = true
        }
        return total.toDouble().takeIf { seen }
    }

    /** Minutes spoken after an hour: "", "o'clock", "thirty", "oh five", "05". */
    private fun spokenMinute(value: String): Int? {
        val text = value.trim()
        if (text.isEmpty() || O_CLOCK.matches(text)) return 0
        text.toIntOrNull()?.let { return it.takeIf { minute -> minute in 0..59 } }
        if (text.startsWith("oh ")) return NUMBER_WORDS[text.removePrefix("oh ").trim()]?.takeIf { it in 1..9 }
        return quantity(text)?.toInt()?.takeIf { it in 10..59 }
    }

    private fun minutesText(minutes: Double): String? {
        val whole = minutes.toInt()
        if (whole < 1 || whole.toDouble() != minutes) return null
        return if (whole == 1) "1 minute" else "$whole minutes"
    }

    private fun clockText(hour: Int, minute: Int, meridiem: String): String? {
        if (hour !in 1..12 || minute !in 0..59) return null
        return if (minute == 0) "$hour $meridiem" else "$hour:%02d $meridiem".format(minute)
    }

    private val ONES = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    private val TEENS = listOf(
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen",
        "eighteen", "nineteen",
    )
    private val TENS = listOf("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")
    private val NUMBER_WORDS: Map<String, Int> =
        ONES.mapIndexed { index, word -> word to index + 1 }.toMap() +
            TEENS.mapIndexed { index, word -> word to index + 10 } +
            TENS.mapIndexed { index, word -> word to (index + 2) * 10 } +
            ("fourty" to 40)
    private val WORD_SEPARATOR = Regex("[\\s-]+")
    private val COUPLE = Regex("(?:a\\s+)?couple(?:\\s+of)?")
    private val O_CLOCK = Regex("o'?\\s?clock")

    private val ONES_TOKEN = ONES.joinToString("|")
    private val BELOW_100_TOKEN =
        "(?:(?:${TENS.joinToString("|")}|fourty)(?:[\\s-]+(?:$ONES_TOKEN))?|${TEENS.joinToString("|")}|$ONES_TOKEN)"
    private val WORD_NUMBER_TOKEN =
        "(?:(?:(?:a|$ONES_TOKEN)\\s+)?hundred(?:\\s+and)?(?:\\s+$BELOW_100_TOKEN)?|$BELOW_100_TOKEN)"
    private val COUPLE_TOKEN = "(?:a\\s+)?couple(?:\\s+of)?"
    private val WHOLE_TOKEN = "(?:\\d{1,4}|$WORD_NUMBER_TOKEN)"
    private const val HOUR_UNIT = "(?:hours?|hrs?)"
    private const val MINUTE_UNIT = "(?:minutes?|mins?)"
    private const val FRACTION = "(?:a\\s+)?(half|quarter)"
    private val CLOCK_HOUR_TOKEN =
        "(?:\\d{1,2}|${(ONES + TEENS.take(3)).joinToString("|")})"
    private val SPOKEN_MINUTE_TOKEN = "(?:oh\\s+(?:$ONES_TOKEN)|$BELOW_100_TOKEN|\\d{2}|o'?\\s?clock)"

    private val WHOLE_AND_FRACTION_HOURS = Regex("\\b($WHOLE_TOKEN)\\s+and\\s+$FRACTION\\s+$HOUR_UNIT\\b")
    private val HOURS_AND_FRACTION = Regex(
        "(?:\\b($WHOLE_TOKEN|an?)\\s+|(?<=\\b(?:every|in|for|after) )())$HOUR_UNIT\\s+and\\s+$FRACTION\\b",
    )
    private val FRACTION_OF_AN_HOUR = Regex(
        "\\b(?:(three\\s+quarters)|(?:a\\s+)?(half|quarter))(?:\\s+of)?(?:\\s+an)?[\\s-]+hour\\b",
    )
    private val HOURS_AND_MINUTES = Regex(
        "\\b($WHOLE_TOKEN|an?|$COUPLE_TOKEN)\\s*$HOUR_UNIT(?:\\s*,\\s*|\\s+and\\s+|\\s+)" +
            "($WHOLE_TOKEN|a)\\s*$MINUTE_UNIT\\b",
    )
    private val DECIMAL_HOURS = Regex("\\b(\\d{1,2}\\.\\d{1,2})\\s*$HOUR_UNIT\\b")
    private val SPELLED_DURATION = Regex(
        "\\b($WORD_NUMBER_TOKEN|$COUPLE_TOKEN)[\\s-]*(minutes?|mins?|hours?|hrs?)\\b",
    )
    private val SPELLED_COUNT = Regex(
        "\\b($WORD_NUMBER_TOKEN)[\\s-]+(times?|rings?|occurrences?)\\b",
    )
    private val SINGLE_MINUTE = Regex("\\b(in|for|after)\\s+a\\s+(?:minute|min)\\b")
    private val SPLIT_DIGIT_CLOCK = Regex("\\b(\\d{1,2})[.\\s](\\d{2})\\s*(am|pm)\\b")
    private val RUN_TOGETHER_DIGIT_CLOCK = Regex("\\b(\\d{1,2})(\\d{2})\\s*(am|pm)\\b")
    private val SPELLED_CLOCK = Regex("\\b($CLOCK_HOUR_TOKEN)((?:\\s+$SPOKEN_MINUTE_TOKEN)?)\\s*(am|pm)\\b")
    private val DAY_PART_CLOCK = Regex(
        "\\b(at|for)\\s+($CLOCK_HOUR_TOKEN)((?::\\d{2}|\\s+$SPOKEN_MINUTE_TOKEN)?)\\s+" +
            "(in the morning|in the afternoon|in the evening|at night)\\b",
    )
    private val BARE_SPELLED_CLOCK = Regex(
        "\\bat\\s+(${(ONES + TEENS.take(3)).joinToString("|")})((?:\\s+$SPOKEN_MINUTE_TOKEN)?)\\b" +
            "(?!\\s*(?:am|pm|hours?|hrs?|minutes?|mins?|times?|percent|points?|o'?\\s?clock)\\b)",
    )
    private val DAY_OF_MONTH_LEAD = Regex(
        "\\b(?:january|february|march|april|may|june|july|august|september|october|november|december|" +
            "jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec|the)\\s+$",
    )
}
