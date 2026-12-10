package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenNumberNormalizerTest {
    @Test
    fun spokenDurations_becomeDigits() {
        val cases = mapOf(
            "in six hours" to "in 6 hours",
            "in twenty five minutes" to "in 25 minutes",
            "in twenty-one mins" to "in 21 mins",
            "in ninety minutes" to "in 90 minutes",
            "in a hundred and twenty minutes" to "in 120 minutes",
            "in one hundred minutes" to "in 100 minutes",
            "in an hour and a half" to "in 90 minutes",
            "in one and a half hours" to "in 90 minutes",
            "in 2 and half hours" to "in 150 minutes",
            "in two hours and a quarter" to "in 135 minutes",
            "in two hours and thirty minutes" to "in 150 minutes",
            "in an hour fifteen minutes" to "in 75 minutes",
            "in 1 hr 5 min" to "in 65 minutes",
            "in 1.5 hours" to "in 90 minutes",
            "in 0.25 hours" to "in 15 minutes",
            "in a couple of hours" to "in 2 hours",
            "in couple minutes" to "in 2 minutes",
            "in half an hour" to "in 30 minutes",
            "in a half hour" to "in 30 minutes",
            "in a quarter of an hour" to "in 15 minutes",
            "in three quarters of an hour" to "in 45 minutes",
            "in a minute" to "in 1 minute",
            "every hour and a half" to "every 90 minutes",
            "a fifteen minute timer" to "a 15 minute timer",
        )
        cases.forEach { (spoken, expected) ->
            assertEquals(spoken, expected, SpokenNumberNormalizer.normalize(spoken))
        }
    }

    @Test
    fun spokenClockTimes_becomeDigits() {
        val cases = mapOf(
            "at seven pm" to "at 7 pm",
            "at seven thirty pm" to "at 7:30 pm",
            "at twelve fifteen am" to "at 12:15 am",
            "at seven oh five am" to "at 7:05 am",
            "at seven o'clock pm" to "at 7 pm",
            "at 7 30 pm" to "at 7:30 pm",
            "at 7.30 pm" to "at 7:30 pm",
            "at 730 pm" to "at 7:30 pm",
            "at 1045 am" to "at 10:45 am",
            "at seven in the morning" to "at 7 am",
            "for 6:30 in the evening" to "for 6:30 pm",
            "at nine thirty at night" to "at 9:30 pm",
            "at seven tomorrow" to "at 7 tomorrow",
            "at seven thirty" to "at 7:30",
        )
        cases.forEach { (spoken, expected) ->
            assertEquals(spoken, expected, SpokenNumberNormalizer.normalize(spoken))
        }
    }

    @Test
    fun textThatIsNotATime_isLeftAsHeard() {
        val unchanged = listOf(
            "remind me to call someone",
            "set alarm for office hours",
            "in an hour",
            "at 7:30 pm",
            "at 7 pm",
            "in 20 minutes",
            "june 14 10 pm",
            "take two in the morning",
            "wait a minute",
            "in 1.33 hours",
            "office hours and a half day",
            "at seven percent",
            "for three times",
        )
        unchanged.forEach { text ->
            assertEquals(text, text, SpokenNumberNormalizer.normalize(text))
        }
    }
}
