package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertEquals
import org.junit.Test

class DeleteUndoQueueTest {
    @Test
    fun `consecutive deletes remain independently pending`() {
        val first = enqueuePendingDeletion(emptyList(), "alarm-a")
        val second = enqueuePendingDeletion(first, "alarm-b")

        assertEquals(listOf("alarm-a", "alarm-b"), second)
    }

    @Test
    fun `undoing latest deletion preserves earlier pending alarm`() {
        val pending = listOf("alarm-a", "alarm-b")

        assertEquals(
            listOf("alarm-a"),
            removePendingDeletion(pending, "alarm-b"),
        )
    }

    @Test
    fun `same alarm is never queued twice`() {
        val pending = listOf("alarm-a", "alarm-b")

        assertEquals(pending, enqueuePendingDeletion(pending, "alarm-b"))
    }

    @Test
    fun `bulk deletion preserves order and skips alarms already pending`() {
        assertEquals(
            listOf("alarm-a", "alarm-b", "alarm-c"),
            enqueuePendingDeletions(
                pendingAlarmIds = listOf("alarm-a"),
                alarmIds = listOf("alarm-b", "alarm-a", "alarm-c"),
            ),
        )
    }

    @Test
    fun `long press enters selection with pressed alarm checked`() {
        assertEquals(
            setOf("alarm-a", "alarm-b"),
            selectedAfterLongPress(setOf("alarm-a"), "alarm-b"),
        )
    }
}
