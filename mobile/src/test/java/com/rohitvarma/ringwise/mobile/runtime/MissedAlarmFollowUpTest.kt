package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.OccurrenceState
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedAlarmFollowUpTest {
    private val scheduledAt = Instant.parse("2026-08-12T12:00:00Z")

    @Test
    fun ringingAlarm_becomesMissedAtDefaultFiveMinuteBoundary() {
        val occurrence = occurrence(OccurrenceState.RINGING)

        assertFalse(
            shouldMarkOccurrenceMissed(
                occurrence,
                Instant.parse("2026-08-12T12:04:59Z"),
            ),
        )
        assertTrue(
            shouldMarkOccurrenceMissed(
                occurrence,
                Instant.parse("2026-08-12T12:05:00Z"),
            ),
        )
    }

    @Test
    fun ringingAlarm_respectsConfiguredSixMinuteBoundary() {
        val occurrence = occurrence(OccurrenceState.RINGING)

        assertFalse(
            shouldMarkOccurrenceMissed(
                occurrence,
                Instant.parse("2026-08-12T12:05:59Z"),
                Duration.ofMinutes(6),
            ),
        )
        assertTrue(
            shouldMarkOccurrenceMissed(
                occurrence,
                Instant.parse("2026-08-12T12:06:00Z"),
                Duration.ofMinutes(6),
            ),
        )
    }

    @Test
    fun timeoutStartsWhenRingingActuallyBegins() {
        val occurrence = occurrence(OccurrenceState.RINGING).copy(
            updatedAt = Instant.parse("2026-08-12T12:04:00Z"),
        )

        assertFalse(
            shouldMarkOccurrenceMissed(
                occurrence,
                Instant.parse("2026-08-12T12:08:59Z"),
            ),
        )
        assertTrue(
            shouldMarkOccurrenceMissed(
                occurrence,
                Instant.parse("2026-08-12T12:09:00Z"),
            ),
        )
    }

    @Test
    fun nonRingingAlarm_isNeverMarkedByExactMissedCheck() {
        assertFalse(
            shouldMarkOccurrenceMissed(
                occurrence(OccurrenceState.COMPLETED),
                Instant.parse("2026-08-12T13:00:00Z"),
            ),
        )
    }

    @Test
    fun followUpReminder_isTenMinutesAfterAction() {
        val now = Instant.parse("2026-08-12T13:47:15Z")

        assertEquals(
            Instant.parse("2026-08-12T13:57:15Z"),
            missedFollowUpReminderAt(now),
        )
    }

    @Test
    fun notificationId_isStablePerOccurrence() {
        assertEquals(
            missedFollowUpNotificationId("occurrence-1"),
            missedFollowUpNotificationId("occurrence-1"),
        )
        assertNotEquals(
            missedFollowUpNotificationId("occurrence-1"),
            missedFollowUpNotificationId("occurrence-2"),
        )
    }

    private fun occurrence(state: OccurrenceState) = AlarmOccurrence(
        id = "occurrence-1",
        alarmId = "alarm-1",
        alarmRevision = 1,
        scheduledAt = scheduledAt,
        state = state,
        createdAt = scheduledAt.minusSeconds(60),
        updatedAt = scheduledAt,
    )
}
