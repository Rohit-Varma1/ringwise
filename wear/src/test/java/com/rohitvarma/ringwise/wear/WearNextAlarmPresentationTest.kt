package com.rohitvarma.ringwise.wear

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearNextAlarmPresentationTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = Instant.parse("2026-08-19T16:00:00Z")

    @Test
    fun `adjusted effective time is shown with connected protected status`() {
        val result = wearNextAlarmPresentation(
            occurrence = occurrenceAt("2026-08-20T00:30:00Z", "Take medicine"),
            connection = WearPhoneConnectionState(known = true, connected = true),
            hasOfflineBackup = true,
            exactAlarmReady = true,
            now = now,
            zoneId = zone,
            locale = Locale.US,
        )

        assertEquals("8:30 PM", result.time)
        assertEquals("8:30p", result.compactTime)
        assertEquals("12:00 PM", result.normalTime)
        assertEquals("Today", result.date)
        assertEquals("Phone connected · Watch backup armed", result.deliveryStatus)
        assertTrue(result.backupReady)
    }

    @Test
    fun `phone offline still reports armed watch backup`() {
        val result = wearNextAlarmPresentation(
            occurrence = occurrenceAt("2026-08-20T14:00:00Z", "Morning alarm"),
            connection = WearPhoneConnectionState(known = true, connected = false),
            hasOfflineBackup = true,
            exactAlarmReady = true,
            now = now,
            zoneId = zone,
            locale = Locale.US,
        )

        assertEquals("Tomorrow", result.date)
        assertEquals("Phone offline · Watch backup armed", result.deliveryStatus)
    }

    @Test
    fun `future alarm is not claimed to be backed up when outside cache`() {
        val result = wearNextAlarmPresentation(
            occurrence = occurrenceAt("2026-09-15T13:00:00Z", "Birthday reminder"),
            connection = WearPhoneConnectionState(known = true, connected = false),
            hasOfflineBackup = false,
            exactAlarmReady = true,
            now = now,
            zoneId = zone,
            locale = Locale.US,
        )

        assertEquals("Birthday reminder", result.title)
        assertEquals("Phone offline · no cached alarm", result.deliveryStatus)
        assertFalse(result.backupReady)
    }

    @Test
    fun `active ringing takes precedence over cached next alarm`() {
        val ringing = WearRingingState(
            occurrenceId = "ringing",
            backupId = "backup",
            alarmId = "alarm",
            alarmRevision = 4,
            scheduledAtEpochMilli = now.toEpochMilli(),
            expectedUpdatedAtEpochMilli = now.toEpochMilli(),
            effectiveAtEpochMilli = now.toEpochMilli(),
            title = "Wake up now",
            snoozeChoicesMinutes = listOf(5, 10),
            snoozeCount = 0,
            maxSnoozes = null,
            snoozeAllowed = true,
            offlineBackup = false,
            changedAtEpochMilli = now.toEpochMilli(),
        )

        val result = wearNextAlarmPresentation(
            occurrence = occurrenceAt("2026-08-20T14:00:00Z", "Later alarm"),
            ringing = ringing,
            connection = WearPhoneConnectionState(known = true, connected = true),
            hasOfflineBackup = true,
            exactAlarmReady = true,
            now = now,
            zoneId = zone,
            locale = Locale.US,
        )

        assertEquals("NOW", result.time)
        assertEquals("Wake up now", result.title)
        assertEquals("Ringing now", result.date)
    }

    @Test
    fun `compact time never exceeds complication short text contract`() {
        val result = wearNextAlarmPresentation(
            occurrence = occurrenceAt("2026-08-20T04:30:00Z", "Midnight"),
            connection = WearPhoneConnectionState(),
            hasOfflineBackup = true,
            exactAlarmReady = true,
            now = now,
            zoneId = zone,
            locale = Locale.US,
        )

        assertTrue(result.compactTime.length <= 7)
    }

    private fun occurrenceAt(instant: String, title: String) = WearOfflineOccurrence(
        backupId = "backup-$instant",
        occurrenceId = "occurrence-$instant",
        alarmId = "alarm-$instant",
        alarmRevision = 1,
        scheduledAtEpochMilli = now.toEpochMilli(),
        effectiveAtEpochMilli = Instant.parse(instant).toEpochMilli(),
        expectedUpdatedAtEpochMilli = now.toEpochMilli(),
        title = title,
        snoozeCount = 0,
    )
}
