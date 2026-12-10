package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnoozeConfigurationTest {
    @Test
    fun `last used choice stays highlighted without changing list order`() {
        val configuration = SnoozeConfiguration.create(
            choices = listOf(5, 10, 20, 30),
            lastUsedMinutes = 20,
        )

        assertEquals(listOf(5, 10, 20, 30), configuration.choices)
        assertEquals(20, configuration.lastUsedMinutes)
    }

    @Test
    fun corruptChoices_areNormalizedAndInvalidLastUseIsDiscarded() {
        val configuration = SnoozeConfiguration.create(
            choices = listOf(-5, 10, 10, 500, 30),
            lastUsedMinutes = 15,
        )

        assertEquals(listOf(10, 30), configuration.choices)
        assertNull(configuration.lastUsedMinutes)
    }

    @Test
    fun emptyChoiceSet_restoresSafeDefaults() {
        val configuration = SnoozeConfiguration.create(emptyList())

        assertEquals(SnoozeConfiguration.DEFAULT_CHOICES, configuration.choices)
    }

    @Test
    fun customMinuteChoices_areAcceptedAndCappedAtTwelve() {
        val configuration = SnoozeConfiguration.create(
            listOf(1, 7, 12, 19, 26, 38, 45, 60, 75, 90, 120, 150, 180),
        )

        assertEquals(
            listOf(1, 7, 12, 19, 26, 38, 45, 60, 75, 90, 120, 150),
            configuration.choices,
        )
    }

    @Test
    fun snoozeLimit_isPerOccurrenceAndUnlimitedByDefault() {
        val unlimited = SnoozeConfiguration.create(listOf(5, 10))
        val limited = SnoozeConfiguration.create(listOf(5, 10), maxSnoozes = 4)

        assertTrue(unlimited.canSnooze(50))
        assertTrue(limited.canSnooze(3))
        assertFalse(limited.canSnooze(4))
        assertEquals(4, limited.maxSnoozes)
    }

    @Test
    fun invalidSnoozeLimit_fallsBackToUnlimited() {
        val tooSmall = SnoozeConfiguration.create(listOf(5, 10), maxSnoozes = 0)
        val tooLarge = SnoozeConfiguration.create(listOf(5, 10), maxSnoozes = 100)

        assertNull(tooSmall.maxSnoozes)
        assertNull(tooLarge.maxSnoozes)
    }
}
