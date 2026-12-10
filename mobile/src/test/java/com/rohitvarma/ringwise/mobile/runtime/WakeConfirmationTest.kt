package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationConfiguration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeConfirmationTest {
    @Test
    fun mode_resolvesAgainstMasterSetting() {
        assertTrue(shouldUseWakeConfirmation(WakeConfirmationMode.USE_APP_SETTING, true))
        assertFalse(shouldUseWakeConfirmation(WakeConfirmationMode.USE_APP_SETTING, false))
        assertTrue(shouldUseWakeConfirmation(WakeConfirmationMode.ALWAYS, false))
        assertFalse(shouldUseWakeConfirmation(WakeConfirmationMode.NEVER, true))
    }

    @Test
    fun dueTime_usesConfiguredDelay() {
        val dismissedAt = Instant.parse("2026-08-14T12:00:00Z")

        assertEquals(
            Instant.parse("2026-08-14T12:20:00Z"),
            wakeConfirmationDueAt(dismissedAt, 20),
        )
    }

    @Test
    fun alwaysOverride_exposesWakeCheckWhenGlobalSettingIsOff() {
        val notice = activeWakeConfirmation(
            alarm = alarm(WakeConfirmationMode.ALWAYS),
            configuration = WakeConfirmationConfiguration(
                enabled = false,
                delayMinutes = 10,
                maxReringAttempts = 3,
            ),
        )

        assertEquals("Dismiss · follow-up check in 10 min", notice?.dismissLabel)
        assertEquals(
            "Confirm “Yes, done” from the notification or Ringwise can re-ring up to 3 times.",
            notice?.explanation,
        )
    }

    @Test
    fun neverOverride_hidesWakeCheckWhenGlobalSettingIsOn() {
        assertNull(
            activeWakeConfirmation(
                alarm = alarm(WakeConfirmationMode.NEVER),
                configuration = WakeConfirmationConfiguration(
                    enabled = true,
                    delayMinutes = 10,
                    maxReringAttempts = 3,
                ),
            ),
        )
    }

    private fun alarm(mode: WakeConfirmationMode): AlarmDefinition {
        val createdAt = Instant.parse("2026-08-20T12:00:00Z")
        return AlarmDefinition(
            id = "alarm",
            label = "Test alarm",
            enabled = true,
            schedule = Schedule(
                zoneId = ZoneId.of("America/New_York"),
                startDate = LocalDate.of(2026, 8, 20),
                rule = RecurrenceRule.Daily(LocalTime.of(8, 45)),
            ),
            wakeConfirmationMode = mode,
            createdAt = createdAt,
            updatedAt = createdAt,
        )
    }
}
