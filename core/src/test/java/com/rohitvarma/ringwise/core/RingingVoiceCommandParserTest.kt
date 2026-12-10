package com.rohitvarma.ringwise.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class RingingVoiceCommandParserTest {
    @Test fun completeCommandsAcceptCapitalizationAndSentencePunctuation() {
        listOf("dismiss", " DISMISS! ", "stop the alarm", "Ringwise dismiss alarm").forEach {
            assertEquals(it, RingingVoiceCommand.Dismiss, RingingVoiceCommandParser.parse(it))
        }
        assertEquals(RingingVoiceCommand.Snooze(), RingingVoiceCommandParser.parse("Snooze."))
    }

    @Test fun digitAndSpokenDurationsAgree() {
        mapOf(
            "snooze for 5 minutes" to 5,
            "snooze 1 minute" to 1,
            "snooze for ten minutes" to 10,
            "snooze the alarm for twenty-five minutes" to 25,
            "snooze for one hundred minutes" to 100,
            "snooze for one hundred and eighty minutes" to 180,
            "ringwise snooze for 180 minutes" to 180,
        ).forEach { (phrase, minutes) ->
            assertEquals(phrase, RingingVoiceCommand.Snooze(minutes), RingingVoiceCommandParser.parse(phrase))
        }
    }

    @Test fun backgroundConversationNegationAndMultipleActionsNeverOperateAlarm() {
        listOf(
            "don't dismiss", "do not snooze", "did you say dismiss", "I said snooze",
            "stop the alarm tomorrow", "snooze and dismiss", "snooze for ten minutes then dismiss",
            "dismiss all alarms", "delete alarm", "cancel tomorrow's alarm", "dismissed", "snoozed",
            "dismiss? no", "dismiss. don't do that", "stop music", "please don't stop", "",
        ).forEach { assertNull(it, RingingVoiceCommandParser.parse(it)) }
    }

    @Test fun malformedOrOutOfRangeDurationsCannotBecomeDefaultSnooze() {
        listOf(
            "snooze for zero minutes", "snooze for -5 minutes", "snooze for 721 minutes",
            "snooze for 5.5 minutes", "snooze for thirteen hours", "snooze for five or ten minutes",
            "snooze for 2147483648 minutes", "snooze for thirty ten minutes",
        ).forEach { assertNull(it, RingingVoiceCommandParser.parse(it)) }
    }

    @Test fun naturalHalfAwakePhrasingsAreUnderstood() {
        mapOf(
            "okay stop" to RingingVoiceCommand.Dismiss,
            "Okay, dismiss." to RingingVoiceCommand.Dismiss,
            "stop it" to RingingVoiceCommand.Dismiss,
            "please stop now" to RingingVoiceCommand.Dismiss,
            "turn it off" to RingingVoiceCommand.Dismiss,
            "I’m up" to RingingVoiceCommand.Dismiss,
            "i am awake" to RingingVoiceCommand.Dismiss,
            "snooze please" to RingingVoiceCommand.Snooze(),
            "hey snooze it" to RingingVoiceCommand.Snooze(),
            "snooze 5" to RingingVoiceCommand.Snooze(5),
            "snooze five" to RingingVoiceCommand.Snooze(5),
            "snooze it for ten" to RingingVoiceCommand.Snooze(10),
            "snooze five min please" to RingingVoiceCommand.Snooze(5),
            "snooze for half an hour" to RingingVoiceCommand.Snooze(30),
            "snooze an hour" to RingingVoiceCommand.Snooze(60),
            "five more minutes" to RingingVoiceCommand.Snooze(5),
            "just 10 more minutes" to RingingVoiceCommand.Snooze(10),
            "give me fifteen minutes" to RingingVoiceCommand.Snooze(15),
            "give me twenty more minutes" to RingingVoiceCommand.Snooze(20),
            "another 5 minutes" to RingingVoiceCommand.Snooze(5),
        ).forEach { (phrase, command) ->
            assertEquals(phrase, command, RingingVoiceCommandParser.parse(phrase))
            assertTrue(phrase, RingingVoiceCommandParser.isRelaxedForm(phrase))
        }
        assertFalse(RingingVoiceCommandParser.isRelaxedForm("snooze for 5 minutes"))
        assertFalse(RingingVoiceCommandParser.isRelaxedForm("don't stop"))
    }

    @Test fun fillersNeverHideNegationOrConversation() {
        listOf(
            "please don't stop", "okay don't dismiss", "just don't snooze", "hey stop that",
            "turn off", "turn off the lights", "snooze tomorrow", "snooze for a few hours",
            "snooze five or ten", "thirteen more hours", "give me the alarm", "more minutes",
            "i'm up already", "stop it now or else", "okay", "please",
        ).forEach { assertNull(it, RingingVoiceCommandParser.parse(it)) }
    }

    @Test fun lowOrInvalidConfidenceCannotDismiss() {
        listOf(0f, 0.64f, -2f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY).forEach {
            assertNull(RingingVoiceCommandParser.parse("dismiss", it))
        }
        listOf(null, -1f, 0.8f, 1f).forEach {
            assertEquals(RingingVoiceCommand.Dismiss, RingingVoiceCommandParser.parse("dismiss", it))
        }
    }

    @Test fun recordedWatchSnoozeScoreIsAcceptedWithoutLoweringDismissalThreshold() {
        assertEquals(RingingVoiceCommand.Snooze(), RingingVoiceCommandParser.parse("snooze", 0.6281254f))
        assertNull(RingingVoiceCommandParser.parse("dismiss", 0.6281254f))
        assertNull(RingingVoiceCommandParser.parse("snooze", 0.59f))
        assertNull(RingingVoiceCommandParser.parse("don't snooze", 0.99f))
    }

    @Test fun clippedSnoozeTailActsOnlyAtHighConfidence() {
        // Phone finals from 2026-10-09: "snooze" was spoken as the announcement ended.
        assertEquals(RingingVoiceCommand.Snooze(20), RingingVoiceCommandParser.parse("for 20 minutes", 0.90127593f))
        assertEquals(RingingVoiceCommand.Snooze(15), RingingVoiceCommandParser.parse("For 15 minutes.", 0.95912653f))
        assertEquals(RingingVoiceCommand.Snooze(90), RingingVoiceCommandParser.parse("for ninety mins", 0.8f))
        assertTrue(RingingVoiceCommandParser.isTailOnlySnooze("for 20 minutes"))
        assertFalse(RingingVoiceCommandParser.isTailOnlySnooze("snooze for 20 minutes"))
        // An unscored or weak tail never acts, and a partial (no score) is not a command.
        listOf(null, -1f, 0f, 0.79f, 1.01f, Float.NaN).forEach {
            assertNull("$it", RingingVoiceCommandParser.parse("for 20 minutes", it))
        }
        // The same morning's mishearing of "for 20 minutes", and other non-commands.
        listOf(
            "50 minutes", "20 minutes", "for 20", "for a few minutes", "for 0 minutes", "for 721 minutes",
            "for thirteen hours", "for 20 minutes then dismiss", "not for 20 minutes", "for 20 minutes please",
        ).forEach { assertNull(it, RingingVoiceCommandParser.parse(it, 0.97f)) }
    }

    @Test fun clippedSnoozeTailMayFollowOneMisheardWord() {
        // Phone final from 2026-10-17 10:21: "snooze" came out as another word, "· for 20 minutes".
        listOf("news for 20 minutes", "Snooks for 20 minutes.", "wait for 20 minutes", "okay for 20 minutes").forEach {
            assertEquals(it, RingingVoiceCommand.Snooze(20), RingingVoiceCommandParser.parse(it, 0.9251768f))
            assertTrue(it, RingingVoiceCommandParser.isTailOnlySnooze(it))
        }
        assertEquals(RingingVoiceCommand.Snooze(240), RingingVoiceCommandParser.parse("snoo for 4 hours", 0.9f))
        // Same score rules as the bare tail.
        listOf(null, -1f, 0.79f).forEach { assertNull("$it", RingingVoiceCommandParser.parse("news for 20 minutes", it)) }
        // A negation or dismissal word first, two words first, or no unit never snoozes.
        listOf(
            "no for 20 minutes", "not for 20 minutes", "don't for 20 minutes", "dont for 20 minutes",
            "never for 20 minutes", "can't for 20 minutes", "won't for 20 minutes", "do for 20 minutes",
            "stop for 20 minutes", "dismiss for 20 minutes", "off for 20 minutes",
            "don't wait for 20 minutes", "no no for 20 minutes", "news for 20", "news for 721 minutes",
        ).forEach { assertNull(it, RingingVoiceCommandParser.parse(it, 0.97f)) }
        // The journal keeps every word, including the misheard one.
        assertEquals("news for 20 minutes", RingingVoiceCommandParser.journalText("news for 20 minutes"))
    }

    @Test fun snoozeCanBeSpokenInHoursUpToTwelve() {
        mapOf(
            // Phone final on 2026-10-13, heard three times and refused.
            "Snooze for 4 hours." to 240,
            "snooze for four hours" to 240,
            "snooze 2 hrs" to 120,
            "snooze for an hour" to 60,
            "snooze the alarm for one hour" to 60,
            "snooze for an hour and a half" to 90,
            "snooze for two and a half hours" to 150,
            "snooze it for 2 hours 30 minutes" to 150,
            "snooze for one hour and fifteen minutes" to 75,
            "snooze for twelve hours" to 720,
            "snooze for 240 minutes" to 240,
            "okay snooze for 3 hours please" to 180,
            "two more hours" to 120,
            "give me an hour" to 60,
            "another 2 hours" to 120,
        ).forEach { (phrase, minutes) ->
            assertEquals(phrase, RingingVoiceCommand.Snooze(minutes), RingingVoiceCommandParser.parse(phrase))
        }
        assertEquals(RingingVoiceCommand.Snooze(240), RingingVoiceCommandParser.parse("for 4 hours", 0.9f))
        assertNull(RingingVoiceCommandParser.parse("for 4 hours", 0.79f))
        listOf(
            "snooze for zero hours", "snooze for 13 hours", "snooze for 12 hours 1 minute",
            "snooze for 2 hours 60 minutes", "snooze for 2 hours 30", "snooze for hours",
            "snooze for two and a half hours ten minutes", "snooze for 4 hours then dismiss",
            "don't snooze for 4 hours", "4 hours", "snooze for 4 or 5 hours",
        ).forEach { assertNull(it, RingingVoiceCommandParser.parse(it, 0.97f)) }
    }

    @Test fun journalTextKeepsTheWordsExactlyAsHeard() {
        assertEquals("Snooze for 15 minutes.", RingingVoiceCommandParser.journalText("Snooze for 15 minutes."))
        assertEquals("can you snooze for fifteen min", RingingVoiceCommandParser.journalText("can you snooze for fifteen min"))
        assertEquals("Dismissed", RingingVoiceCommandParser.journalText("  Dismissed\n"))
        assertEquals("say 'stop' now", RingingVoiceCommandParser.journalText("say \"stop\" now"))
        assertEquals("(empty)", RingingVoiceCommandParser.journalText("  "))
        val long = "word ".repeat(60).trim()
        assertEquals(long.take(200) + " …", RingingVoiceCommandParser.journalText(long))
    }

    @Test fun describedCommandsKeepTheSnoozeDuration() {
        assertEquals("Snooze(15 min)", RingingVoiceCommand.Snooze(15).describe())
        assertEquals("Snooze(default)", RingingVoiceCommand.Snooze().describe())
        assertEquals("Dismiss", RingingVoiceCommand.Dismiss.describe())
    }
}
