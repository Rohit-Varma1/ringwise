package com.rohitvarma.ringwise.mobile

import com.rohitvarma.ringwise.mobile.data.ReliabilityEventEntity
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventSource
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.runtime.ReliabilityTestStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ReliabilityHistoryTest {
    private val now = Instant.parse("2026-08-12T16:00:00Z")

    @Test
    fun summary_countsUniqueOccurrencesAndSnoozeActions() {
        val events = listOf(
            event("schedule-1", "occurrence-1", ReliabilityEventType.SCHEDULED, now.minusSeconds(120)),
            event("schedule-2", "occurrence-1", ReliabilityEventType.SCHEDULED, now.minusSeconds(90)),
            event("snooze-1", "occurrence-1", ReliabilityEventType.SNOOZED, now.minusSeconds(80)),
            event("snooze-2", "occurrence-1", ReliabilityEventType.SNOOZED, now.minusSeconds(70)),
            event("rang-1", "occurrence-1", ReliabilityEventType.RANG, now.minusSeconds(60)),
            event("schedule-3", "occurrence-2", ReliabilityEventType.SCHEDULED, now.minusSeconds(50)),
            event("missed-1", "occurrence-2", ReliabilityEventType.MISSED, now.minusSeconds(40)),
        )

        val summary = summarizeReliability(events, now.minusSeconds(300))

        assertEquals(2, summary.scheduled)
        assertEquals(1, summary.rang)
        assertEquals(2, summary.snoozed)
        assertEquals(1, summary.missed)
        assertEquals(50, summary.deliveryRatePercent)
    }

    @Test
    fun summary_doesNotTreatDeliveredThenUnansweredOccurrenceAsDeliveryFailure() {
        val events = listOf(
            event("rang", "occurrence-1", ReliabilityEventType.RANG, now.minusSeconds(60)),
            event("missed", "occurrence-1", ReliabilityEventType.MISSED, now.minusSeconds(30)),
        )

        val summary = summarizeReliability(events, now.minusSeconds(300))

        assertEquals(1, summary.rang)
        assertEquals(1, summary.missed)
        assertEquals(100, summary.deliveryRatePercent)
    }

    @Test
    fun summaryAndFilter_ignoreOlderEventsAndSelectRequestedType() {
        val old = event(
            "old",
            "occurrence-old",
            ReliabilityEventType.MISSED,
            now.minusSeconds(600),
        )
        val rang = event("rang", "occurrence-1", ReliabilityEventType.RANG, now.minusSeconds(30))
        val snoozed = event(
            "snoozed",
            "occurrence-1",
            ReliabilityEventType.SNOOZED,
            now.minusSeconds(20),
        )

        val summary = summarizeReliability(listOf(old, rang, snoozed), now.minusSeconds(300))
        val filtered = filterReliabilityEvents(
            listOf(old, rang, snoozed),
            ReliabilityHistoryFilter.SNOOZED,
        )

        assertEquals(0, summary.missed)
        assertEquals(listOf(snoozed), filtered)
    }

    @Test
    fun timelineSearch_matchesAlarmActionDetailAndVisibleTargetTime() {
        val adjusted = event(
            "adjusted",
            "occurrence-1",
            ReliabilityEventType.ADJUSTED,
            now.minusSeconds(20),
        ).copy(
            alarmLabel = "Renew car registration 3rd March",
            effectiveAtEpochMilli = Instant.parse("2026-08-14T21:25:00Z").toEpochMilli(),
            detail = "Moved +20 min from upcoming queue",
        )
        val skipped = event(
            "skipped",
            "occurrence-2",
            ReliabilityEventType.SKIPPED,
            now.minusSeconds(10),
        )

        assertEquals(
            listOf(adjusted),
            filterReliabilityEvents(listOf(adjusted, skipped), ReliabilityHistoryFilter.ALL, "registration"),
        )
        assertEquals(
            listOf(adjusted),
            filterReliabilityEvents(
                listOf(adjusted, skipped),
                ReliabilityHistoryFilter.ADJUSTED,
                "moved +20",
            ),
        )
        assertEquals(
            listOf(skipped),
            filterReliabilityEvents(
                listOf(adjusted, skipped),
                ReliabilityHistoryFilter.SKIPPED,
            ),
        )
    }

    @Test
    fun diagnosticExportContainsReadinessTestResultAndTimeline() {
        val diagnostics = ReliabilityDiagnostics(
            loading = false,
            packageName = "com.rohitvarma.ringwise",
            versionName = "0.1.30-dev",
            versionCode = 100033,
            notificationsReady = true,
            exactAlarmReady = true,
            fullScreenReady = true,
            overlayReady = false,
            batteryOptimizationExempt = true,
            backgroundRestricted = false,
            manufacturer = "Samsung",
            batteryGuidance = "Use Unrestricted.",
            ringEnabledOnDevice = true,
            nextOccurrence = null,
            nextAlarmLabel = null,
        )
        val testStatus = ReliabilityTestStatus(
            scheduledAt = now.minusSeconds(60),
            deliveredAt = now.minusSeconds(58),
            dismissedAt = now.minusSeconds(50),
        )
        val event = event("rang", "occurrence-1", ReliabilityEventType.RANG, now)

        val root = Json.parseToJsonElement(
            encodeReliabilityDiagnostics(diagnostics, testStatus, listOf(event), now),
        ).jsonObject

        assertEquals(1, root.getValue("schemaVersion").jsonPrimitive.content.toInt())
        assertTrue(root.getValue("readiness").jsonObject.getValue("engineReady").jsonPrimitive.content.toBoolean())
        assertEquals(
            2_000L,
            root.getValue("deliveryTest").jsonObject
                .getValue("deliveryDelayMillis").jsonPrimitive.content.toLong(),
        )
        assertEquals(
            "rang",
            root.getValue("timeline").jsonArray.single().jsonObject
                .getValue("id").jsonPrimitive.content,
        )
    }

    @Test
    fun hideTests_dropsOnlyAlarmsNamedTest() {
        val real = event("real", "occurrence-1", ReliabilityEventType.RANG, now).copy(alarmLabel = "Take allergy")
        val test = event("test", "occurrence-2", ReliabilityEventType.RANG, now).copy(alarmLabel = "Test - ignore")
        val contest = event("contest", "occurrence-3", ReliabilityEventType.RANG, now).copy(alarmLabel = "Contest entry")

        assertEquals(
            listOf("real", "contest"),
            filterReliabilityEvents(listOf(real, test, contest), ReliabilityHistoryFilter.ALL, hideTests = true).map { it.id },
        )
        assertEquals(3, filterReliabilityEvents(listOf(real, test, contest), ReliabilityHistoryFilter.ALL).size)
        assertEquals(
            listOf("real"),
            filterReliabilityEvents(listOf(real, test), ReliabilityHistoryFilter.RANG, "", hideTests = true).map { it.id },
        )
    }

    private fun event(
        id: String,
        occurrenceId: String,
        type: ReliabilityEventType,
        at: Instant,
    ) = ReliabilityEventEntity(
        id = id,
        occurrenceId = occurrenceId,
        alarmId = "alarm-1",
        alarmLabel = "Test alarm",
        type = type.name,
        scheduledAtEpochMilli = now.minusSeconds(120).toEpochMilli(),
        effectiveAtEpochMilli = now.minusSeconds(60).toEpochMilli(),
        eventAtEpochMilli = at.toEpochMilli(),
        detail = null,
        source = ReliabilityEventSource.ANDROID.name,
    )
}
