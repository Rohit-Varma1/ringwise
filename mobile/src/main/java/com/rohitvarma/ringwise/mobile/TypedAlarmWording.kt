package com.rohitvarma.ringwise.mobile

/**
 * The parser's messages are written for speech ("Please say a time like 7:30 PM"). When the
 * request was typed, the same messages read as typing ones.
 */
internal fun typedAlarmWording(message: String): String = message
    .replace("Please say", "Please type")
    .replace(", or say ", ", or type ")
    .replace("I did not hear ", "I did not find ")
    .replace("I heard ", "I found ")
    .let { if (it.startsWith("Say ")) "Type " + it.removePrefix("Say ") else it }

/**
 * Speech engines write times as "6:30 a.m." or "at 6:30", but a typed request often has a bare
 * "6:30". Reading it as "at 6:30" lets the parser treat it as the time (and ask AM or PM when it
 * could be either) instead of asking "What time?".
 */
internal fun typedAlarmRequest(text: String): String = BARE_TYPED_CLOCK.replace(text.trim()) { match ->
    "at ${match.value}"
}

// "6:30" or "18:30" not already after "at" and not followed by am/pm.
private val BARE_TYPED_CLOCK = Regex(
    "(?<![\\d:])(?<!\\bat )(?<!\\bAt )(?<!\\bAT )\\b\\d{1,2}:\\d{2}\\b(?!\\s*[aApP]\\.?\\s*[mM]\\b)",
)
