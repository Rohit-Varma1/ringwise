package com.rohitvarma.ringwise.core

import java.util.Locale

sealed interface RingingVoiceCommand {
    /** Null uses the ordinary ten-minute voice snooze. */
    data class Snooze(val minutes: Int? = null) : RingingVoiceCommand
    data object Dismiss : RingingVoiceCommand
}

/** Diagnostics label that keeps the requested duration, e.g. "Snooze(15 min)". */
fun RingingVoiceCommand.describe(): String = when (this) {
    is RingingVoiceCommand.Snooze -> "Snooze(${minutes?.let { "$it min" } ?: "default"})"
    RingingVoiceCommand.Dismiss -> "Dismiss"
}

/** Only a complete, final utterance can operate the currently ringing alarm. */
object RingingVoiceCommandParser {
    fun parse(transcript: String, confidence: Float? = null): RingingVoiceCommand? {
        val command = parsePhrase(transcript) ?: return tailOnlySnooze(transcript, confidence)
        // A clean Pixel Watch "snooze" probe scored 0.628. Permit that reversible
        // action while retaining the stricter cutoff for dismissal.
        val minimumConfidence = if (command is RingingVoiceCommand.Snooze) 0.60f else 0.65f
        // -1 is the platform's documented "confidence unavailable" value.
        if (confidence != null && confidence != -1f &&
            (!confidence.isFinite() || confidence !in minimumConfidence..1f)
        ) {
            return null
        }
        return command
    }

    /**
     * True when [transcript] is only the end of a snooze, e.g. "for 20 minutes", or that end
     * after one misheard word ("· for 20 minutes"). Speaking as the alarm announcement ends
     * clips or garbles "snooze"; [parse] accepts this form at high confidence.
     */
    fun isTailOnlySnooze(transcript: String): Boolean =
        parsePhrase(transcript) == null && tailOnlyMinutes(transcript) != null

    private fun tailOnlySnooze(transcript: String, confidence: Float?): RingingVoiceCommand? {
        // Without its verb the phrase needs a real, high score: recorded clips scored 0.90
        // and 0.96, while a misheard duration ("50 minutes" for twenty) scored 0.69.
        if (confidence == null || !confidence.isFinite() || confidence !in TAIL_ONLY_MIN_CONFIDENCE..1f) return null
        return tailOnlyMinutes(transcript)?.let(RingingVoiceCommand::Snooze)
    }

    private fun tailOnlyMinutes(transcript: String): Int? {
        val (leadingWord, duration) = tailOnlyForm.matchEntire(normalize(transcript))?.destructured ?: return null
        if (leadingWord in tailOnlyRefusedLeadingWords) return null
        return durationMinutes(duration, bareNumber = false)
    }

    /** Words the recognizer is told to expect while an alarm rings. */
    val biasingPhrases: List<String> = listOf(
        "snooze", "dismiss", "stop", "stop the alarm", "turn it off", "snooze for", "minutes",
        "more minutes", "half an hour", "hours",
    )

    /**
     * True when [transcript] needed the relaxed forms (fillers, short durations, phrasings
     * beyond "snooze"/"dismiss"/"stop"). Diagnostics only; lets us see what they add.
     */
    fun isRelaxedForm(transcript: String): Boolean =
        parsePhrase(transcript) != null && strictPhrase(normalize(transcript)) == null

    /**
     * The transcript exactly as the recognizer returned it, for the on-device voice journal.
     * This is a personal build, so every word is kept: on 2026-10-20 a hidden word ("·")
     * left it unknown what the Watch heard instead of "dismiss".
     */
    fun journalText(transcript: String): String {
        val text = transcript.replace(Regex("\\s+"), " ").trim().replace('"', '\'')
        if (text.isEmpty()) return "(empty)"
        return if (text.length > MAX_JOURNAL_CHARS) text.take(MAX_JOURNAL_CHARS) + " …" else text
    }

    private fun normalize(transcript: String): String = transcript.lowercase(Locale.ROOT)
        .replace('’', '\'').replace(Regex("[.,!?]"), " ")
        .replace(Regex("\\s+"), " ").trim()
        .removePrefix("ringwise ")

    private fun parsePhrase(transcript: String): RingingVoiceCommand? {
        var phrase = normalize(transcript)
        // Only whole-utterance matches act, so a filler can never hide a negation:
        // "please don't stop" leaves "don't stop", which matches nothing.
        var previous: String
        do {
            previous = phrase
            leadingFillers.firstOrNull { phrase.startsWith("$it ") }?.let { phrase = phrase.removePrefix("$it ") }
            trailingFillers.firstOrNull { phrase.endsWith(" $it") }?.let { phrase = phrase.removeSuffix(" $it") }
        } while (phrase != previous)
        strictPhrase(phrase)?.let { return it }
        if (phrase in relaxedDismissals) return RingingVoiceCommand.Dismiss
        if (phrase in setOf("snooze it", "snooze me")) return RingingVoiceCommand.Snooze()
        val duration = durationForms.firstNotNullOfOrNull { form ->
            form.matchEntire(phrase)?.groupValues?.drop(1)?.joinToString(" ")
        } ?: return null
        return durationMinutes(duration, bareNumber = true)?.let(RingingVoiceCommand::Snooze)
    }

    private fun strictPhrase(phrase: String): RingingVoiceCommand? {
        if (phrase in setOf("dismiss", "dismiss alarm", "dismiss the alarm", "stop", "stop alarm", "stop the alarm")) {
            return RingingVoiceCommand.Dismiss
        }
        if (phrase == "snooze" || phrase == "snooze alarm" || phrase == "snooze the alarm") {
            return RingingVoiceCommand.Snooze()
        }
        val duration = Regex("snooze(?: (?:the )?alarm)?(?: for)? (.+?) (?:minute|minutes|min|mins)")
            .matchEntire(phrase)?.groupValues?.get(1) ?: return null
        val minutes = duration.toIntOrNull() ?: spokenNumber(duration) ?: return null
        return minutes.takeIf { it in 1..MAX_SNOOZE_MINUTES }?.let(RingingVoiceCommand::Snooze)
    }

    /**
     * Minutes for a spoken duration: "5", "five minutes", "half an hour", "4 hours",
     * "an hour and a half", "two and a half hours", "2 hours 30 minutes". A number with
     * no unit counts as minutes, and only when [bareNumber] allows it.
     */
    private fun durationMinutes(duration: String, bareNumber: Boolean): Int? {
        val minutes = if (duration == "half an hour" || duration == "half hour") {
            30
        } else {
            hourForm.matchEntire(duration)?.let(::hourFormMinutes)
                ?: minuteForm.matchEntire(duration)?.let { number(it.groupValues[1]) }
                ?: if (bareNumber) number(duration) else null
        }
        return minutes?.takeIf { it in 1..MAX_SNOOZE_MINUTES }
    }

    private fun hourFormMinutes(match: MatchResult): Int? {
        val (count, halfBefore, halfAfter, extra) = match.destructured
        val hours = (if (count == "an" || count == "a") 1 else number(count))
            ?.takeIf { it in 1..MAX_SNOOZE_MINUTES / 60 } ?: return null
        val half = halfBefore.isNotEmpty() || halfAfter.isNotEmpty()
        // "two and a half hours ten minutes" is not a duration anyone means.
        if (half && extra.isNotEmpty()) return null
        val rest = when {
            half -> 30
            extra.isNotEmpty() -> number(extra)?.takeIf { it in 1..59 } ?: return null
            else -> 0
        }
        return hours * 60 + rest
    }

    private fun number(value: String): Int? = value.toIntOrNull() ?: spokenNumber(value)

    private val leadingFillers = listOf(
        "okay", "ok", "hey", "um", "uh", "hmm", "alright", "all right", "please", "just", "ringwise",
    )
    private val trailingFillers = listOf("please", "now", "thanks", "thank you", "ringwise")
    private val relaxedDismissals = setOf(
        "dismiss it", "stop it", "turn it off", "turn off the alarm",
        "turn off alarm", "turn the alarm off", "shut it off", "i'm up", "i am up", "i'm awake", "i am awake",
    )
    /** Longest snooze a spoken command can ask for; the Watch dial also stops at 12 hours. */
    const val MAX_SNOOZE_MINUTES = 720
    private const val UNIT = "(?:minute|minutes|min|mins)"
    private const val HOUR_UNIT = "(?:hour|hours|hr|hrs)"
    private const val NUMBER = "[a-z0-9 -]+?"
    private const val TAIL_ONLY_MIN_CONFIDENCE = 0.80f
    // "for" and the unit are both required, so a bare "50 minutes" never acts. One word may
    // come first: on 2026-10-17 the phone heard "snooze" as another word ("· for 20 minutes").
    private val tailOnlyForm = Regex("(?:(\\S+) )?for (.+)")
    // A leading negation or a dismissal word turns the phrase into something other than a snooze.
    private val tailOnlyRefusedLeadingWords = setOf(
        "no", "not", "don't", "dont", "do", "never", "can't", "cant", "won't", "wont",
        "stop", "dismiss", "off",
    )
    private val minuteForm = Regex("($NUMBER) $UNIT")
    // Groups: hours, "and a half" before the unit, "and a half" after it, extra minutes.
    private val hourForm = Regex(
        "($NUMBER)( and a half)? $HOUR_UNIT( and a half)?(?:(?: and)? ($NUMBER) $UNIT)?",
    )
    private val durationForms = listOf(
        // "snooze 5", "snooze it for five", "snooze for half an hour", "snooze for 4 hours"
        Regex("snooze(?: it| me| (?:the )?alarm)?(?: for)? ([a-z0-9 -]+)"),
        // "five more minutes", "give me ten more minutes", "another 5 minutes", "two more hours"
        Regex("(?:give me |another )?($NUMBER) more ((?:$UNIT|$HOUR_UNIT))"),
        Regex("(?:give me|another) ([a-z0-9 -]+ (?:$UNIT|$HOUR_UNIT))"),
    )

    private fun spokenNumber(value: String): Int? {
        val words = value.replace('-', ' ').split(' ')
        smallNumbers[value]?.let { return it }
        tens[value]?.let { return it }
        if (words.take(2) == listOf("one", "hundred")) {
            val rest = words.drop(2).joinToString(" ").removePrefix("and ")
            return if (rest.isEmpty()) 100 else spokenNumber(rest)?.takeIf { it in 1..80 }?.plus(100)
        }
        if (words.size == 2) {
            val ten = tens[words[0]] ?: return null
            val unit = smallNumbers[words[1]]?.takeIf { it in 1..9 } ?: return null
            return ten + unit
        }
        return null
    }

    private val smallNumbers = listOf(
        "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
        "seventeen", "eighteen", "nineteen",
    ).withIndex().associate { it.value to it.index }
    private val tens = mapOf(
        "twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50,
        "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90,
    )
    private const val MAX_JOURNAL_CHARS = 200
}
