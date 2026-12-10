package com.rohitvarma.ringwise.mobile

import java.time.ZonedDateTime
import java.util.Locale

/**
 * Chooses what a voice alarm request meant, combining the speech engine's alternatives, the
 * user's own vocabulary and an optional on-device model rewrite.
 *
 * The deterministic parser stays in charge of the schedule. A rewrite may only improve the label
 * of a request the parser already understood; it may set the schedule only when none of the heard
 * alternatives could be parsed at all. Anything else falls back to what was heard.
 */
internal data class ResolvedVoiceTranscript(
    val transcript: String,
    val result: VoiceTranscriptParseResult,
    val source: Source,
) {
    enum class Source { HEARD, KNOWN_WORDS, REFINED }
}

internal fun resolveVoiceTranscript(
    hypotheses: List<String>,
    vocabulary: Set<String>,
    refined: String?,
    now: ZonedDateTime,
    answers: List<String> = emptyList(),
): ResolvedVoiceTranscript {
    val heard = hypotheses.map(String::trim).filter(String::isNotBlank).distinct()
    require(heard.isNotEmpty()) { "At least one hypothesis is required" }
    val preferred = preferKnownWords(heard, vocabulary)
    val preferredSource = if (preferred == heard.first()) {
        ResolvedVoiceTranscript.Source.HEARD
    } else {
        ResolvedVoiceTranscript.Source.KNOWN_WORDS
    }
    val original = VoiceTranscriptAlarmParser.parse(preferred, now, answers)
    val base = if (original is VoiceTranscriptParseResult.Success) {
        ResolvedVoiceTranscript(preferred, original, preferredSource)
    } else {
        // Another alternative may have caught the time the first one missed.
        heard.asSequence()
            .filter { it != preferred }
            .map { it to VoiceTranscriptAlarmParser.parse(it, now, answers) }
            .firstOrNull { it.second is VoiceTranscriptParseResult.Success }
            ?.let { (text, result) -> ResolvedVoiceTranscript(text, result, ResolvedVoiceTranscript.Source.HEARD) }
            ?: ResolvedVoiceTranscript(preferred, original, preferredSource)
    }

    val rewrite = refined?.trim()?.takeIf { it.isNotBlank() && !it.equals(base.transcript, ignoreCase = true) }
        ?: return base
    val rewritten = VoiceTranscriptAlarmParser.parse(rewrite, now, answers)
    if (rewritten !is VoiceTranscriptParseResult.Success) return base
    val baseResult = base.result
    val accept = baseResult !is VoiceTranscriptParseResult.Success ||
        sameSchedule(baseResult, rewritten)
    return if (accept) {
        ResolvedVoiceTranscript(rewrite, rewritten, ResolvedVoiceTranscript.Source.REFINED)
    } else {
        base
    }
}

/**
 * One diagnostics-journal line for a voice alarm request: every alternative heard, any rewrite,
 * the answers given to follow-up questions, which text was used and what it became, so a wrong
 * alarm can be traced to the words behind it.
 */
internal fun voiceAlarmJournalLine(
    origin: String,
    hypotheses: List<String>,
    refined: String?,
    resolved: ResolvedVoiceTranscript,
    answers: List<String> = emptyList(),
): String {
    val heard = hypotheses.map(String::trim).filter(String::isNotBlank).distinct()
        .joinToString(" | ") { "\"$it\"" }
    val outcome = when (val result = resolved.result) {
        is VoiceTranscriptParseResult.Success -> "created \"${result.confirmation}\""
        is VoiceTranscriptParseResult.Failure ->
            "${if (result.asksFollowUp) "asked" else "refused"} \"${result.message}\""
    }
    val answered = if (answers.isEmpty()) "" else "answers=${answers.joinToString(" | ") { "\"${it.trim()}\"" }}; "
    return "Voice alarm request ($origin); heard=$heard; ${answered}refined=${refined?.trim()?.let { "\"$it\"" }}; " +
        "used=${resolved.source} \"${resolved.transcript}\"; $outcome"
}

/** Prefers the alternative containing the most of the user's own words; ties keep engine order. */
internal fun preferKnownWords(hypotheses: List<String>, vocabulary: Set<String>): String {
    if (vocabulary.isEmpty()) return hypotheses.first()
    return hypotheses.withIndex()
        .maxWith(compareBy<IndexedValue<String>> { (_, text) -> voiceWords(text).count(vocabulary::contains) }
            .thenByDescending { it.index })
        .value
}

/** Same alarms apart from their labels: the rewrite fixed words, not the schedule. */
private fun sameSchedule(
    first: VoiceTranscriptParseResult.Success,
    second: VoiceTranscriptParseResult.Success,
): Boolean {
    val a = first.drafts.map { it.copy(label = "") }
    val b = second.drafts.map { it.copy(label = "") }
    return a == b
}

internal fun voiceWords(text: String): List<String> =
    VOICE_WORD.findAll(text.lowercase(Locale.ROOT)).map { it.value.trimEnd('\'').removeSuffix("'s") }.toList()

private val VOICE_WORD = Regex("[a-z][a-z0-9']+")
