package com.rohitvarma.ringwise.mobile

/**
 * The user's own distinctive words (names, brands, medicines) taken from existing alarm labels,
 * used to steer speech alternatives and the on-device rewrite toward how this user speaks.
 */
internal object VoiceVocabulary {
    private const val LIMIT = 80

    fun fromLabels(labels: List<String>): List<String> = labels
        .flatMap(::voiceWords)
        .filter { it.length >= 3 && it !in COMMON_WORDS && !it.all(Char::isDigit) }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(LIMIT)
        .map { it.key }

    /** Everyday words the speech engine already gets right; they add nothing as hints. */
    private val COMMON_WORDS = setOf(
        "the", "and", "for", "you", "your", "with", "from", "into", "onto", "this", "that", "these",
        "those", "are", "was", "were", "has", "have", "had", "not", "but", "all", "any", "out", "off",
        "about", "after", "before", "again", "then", "than", "there", "here", "when", "what", "which",
        "who", "why", "how", "some", "more", "most", "very", "just", "also", "only", "each", "every",
        "day", "days", "daily", "week", "weeks", "weekly", "month", "months", "monthly", "year",
        "years", "yearly", "today", "tomorrow", "tonight", "morning", "evening", "night", "noon",
        "hour", "hours", "minute", "minutes", "time", "times", "once", "twice", "first", "second",
        "third", "last", "next", "due", "date", "monday", "tuesday", "wednesday", "thursday",
        "friday", "saturday", "sunday", "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december", "alarm", "alarms",
        "remind", "reminder", "voice", "test", "take", "taking", "give", "get", "got", "put", "make",
        "sure", "turn", "go", "going", "pick", "pay", "call", "check", "order", "buy", "apply",
        "stop", "start", "wake", "now", "back", "home", "office", "work", "car", "phone", "bill",
        "medicine", "medicines", "cream", "water", "plants", "clothes", "package", "locker", "new",
        "old", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "twenty", "thirty", "forty", "fifty", "half", "quarter", "use", "used",
        "need", "want", "look", "into", "issue", "fix", "set", "can", "will", "should", "would",
        "could", "his", "her", "him", "she", "they", "them", "our", "its",
    )
}
