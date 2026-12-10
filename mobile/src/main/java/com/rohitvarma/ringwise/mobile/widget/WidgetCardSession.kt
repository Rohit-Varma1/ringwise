package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmRow
import kotlinx.serialization.json.*

/**
 * RINGING and DONE cards are presentation-only and never held in a session: an alarm that is
 * ringing now, then the brief moment after it is dismissed.
 */
internal enum class WidgetCardStatus { ACTIVE, SKIPPED, UNAVAILABLE, RINGING, DONE }

/** Identity is the scheduled occurrence, never its current position or adjusted time. */
internal data class WidgetAlarmCard(
    val alarmId: String,
    val revision: Long,
    val occurrenceId: String,
    val scheduledAt: Long,
    val effectiveAt: Long,
    val label: String,
    val status: WidgetCardStatus = WidgetCardStatus.ACTIVE,
    val actionRevision: Long = revision,
    /** The alarm's next scheduled ring after this one; null for a one-time alarm. */
    val nextScheduledAt: Long? = null,
) {
    val key: String get() = "$alarmId:$revision:$scheduledAt"

    // Deterministic across process recreation and independent of the row's position/time changes.
    val stableId: Long get() = key.fold(-3750763034362895579L) { hash, char ->
        (hash xor char.code.toLong()) * 1099511628211L
    }

    companion object {
        fun from(row: UpcomingAlarmRow) = WidgetAlarmCard(
            row.alarm.id, row.alarm.revision, row.occurrence.id,
            row.occurrence.scheduledAt.toEpochMilli(), row.occurrence.effectiveAt.toEpochMilli(),
            row.alarm.label,
            nextScheduledAt = NextOccurrenceCalculator.nextAfter(row.alarm.schedule, row.occurrence.scheduledAt)
                ?.toEpochMilli(),
        )
    }
}

internal data class WidgetCardSession(
    val cards: List<WidgetAlarmCard> = emptyList(),
    val held: Boolean = false,
    val expiresAtMillis: Long = 0L,
) {
    fun beginInteraction(nowMillis: Long = 0L, undoSeconds: Int = WidgetUndoTiming.DEFAULT_SECONDS) = copy(
        held = cards.isNotEmpty(),
        expiresAtMillis = if (expiresAtMillis > 0L) nowMillis + WidgetUndoTiming.millis(undoSeconds) else 0L,
    )

    fun hasExpired(nowMillis: Long) = expiresAtMillis > 0L && nowMillis >= expiresAtMillis

    /** Opening/closing Later changes presentation, not the alarm queue or its held slots. */
    fun cardsForPresentation(nowMillis: Long, homeScreen: Boolean = false): List<WidgetAlarmCard>? = cards.takeUnless {
        it.isEmpty() || hasExpired(nowMillis) ||
            it.any { card -> card.status == WidgetCardStatus.ACTIVE && card.effectiveAt <= nowMillis } ||
            // On the home screen a held card past its time (skipped from the watch, say) is never shown again:
            // it had turned Unavailable, which set no deadline, and stayed as "In 0m" for the rest of the
            // evening. A panel keeps its cards until its visit ends.
            (homeScreen && it.any { card -> card.effectiveAt <= nowMillis })
    }

    /** Unavailable/skipped cards retain their slot; another alarm must never inherit a tap target. */
    fun refresh(
        fresh: List<WidgetAlarmCard>,
        refreshedHeld: List<WidgetAlarmCard>,
        homeScreen: Boolean = false,
        nowMillis: Long = 0L,
        undoSeconds: Int = WidgetUndoTiming.DEFAULT_SECONDS,
        // Only populated after the backing alarm record is confirmed absent. Other unavailable
        // rows still occupy their slots, preserving the target identity for every visible action.
        deletedAlarmIds: Set<String> = emptySet(),
    ): WidgetCardSession {
        // The queue snapshot can race the alarm-record lookup below its caller. Once an ID is
        // confirmed deleted, never let that older snapshot reintroduce it in this refresh.
        val currentFresh = fresh.filterNot { it.alarmId in deletedAlarmIds }
        // An embedded panel has an explicit visit boundary. A launcher widget needs a deadline
        // or its skipped card can stay pinned forever, even across provider process recreation.
        if (homeScreen && hasExpired(nowMillis)) return WidgetCardSession(cards = currentFresh)
        val nextCards = if (held) {
            val byKey = refreshedHeld.associateBy { it.key }
            cards.mapNotNull { card ->
                if (card.alarmId in deletedAlarmIds) null
                else byKey[card.key] ?: card.copy(status = WidgetCardStatus.UNAVAILABLE)
            }.filterNot { card ->
                // A home-screen widget lets go of a skipped or unavailable card once its time has passed.
                homeScreen && card.status != WidgetCardStatus.ACTIVE && nowMillis > 0L && card.effectiveAt <= nowMillis
            }
        } else currentFresh
        if (held && nextCards.isEmpty()) return WidgetCardSession(cards = currentFresh)
        // A launcher widget also lets go once a time change leaves its held cards out of order,
        // so a moved alarm settles into its new place shortly after the last tap.
        val outOfOrder = nextCards.filter { it.status == WidgetCardStatus.ACTIVE }
            .zipWithNext().any { (earlier, later) -> earlier.effectiveAt > later.effectiveAt }
        val deadline = if (homeScreen && held &&
            (outOfOrder || nextCards.any { it.status == WidgetCardStatus.SKIPPED })) {
            expiresAtMillis.takeIf { it > 0L } ?: (nowMillis + WidgetUndoTiming.millis(undoSeconds))
        } else 0L
        return copy(cards = nextCards, expiresAtMillis = deadline)
    }

    fun encode(): String = buildJsonObject {
        put("held", held)
        put("expiresAtMillis", expiresAtMillis)
        putJsonArray("cards") {
            cards.forEach { card ->
                addJsonObject {
                    put("alarm", card.alarmId)
                    put("revision", card.revision)
                    put("occurrence", card.occurrenceId)
                    put("scheduled", card.scheduledAt)
                    put("effective", card.effectiveAt)
                    put("label", card.label)
                    put("status", card.status.name)
                    put("actionRevision", card.actionRevision)
                    card.nextScheduledAt?.let { put("next", it) }
                }
            }
        }
    }.toString()

    companion object {
        fun decode(value: String): WidgetCardSession {
            val json = Json.parseToJsonElement(value).jsonObject
            return WidgetCardSession(
                cards = json.getValue("cards").jsonArray.map { element ->
                    val card = element.jsonObject
                    WidgetAlarmCard(
                        alarmId = card.getValue("alarm").jsonPrimitive.content,
                        revision = card.getValue("revision").jsonPrimitive.long,
                        occurrenceId = card.getValue("occurrence").jsonPrimitive.content,
                        scheduledAt = card.getValue("scheduled").jsonPrimitive.long,
                        effectiveAt = card.getValue("effective").jsonPrimitive.long,
                        label = card.getValue("label").jsonPrimitive.content,
                        status = WidgetCardStatus.valueOf(card.getValue("status").jsonPrimitive.content),
                        actionRevision = card["actionRevision"]?.jsonPrimitive?.long
                            ?: card.getValue("revision").jsonPrimitive.long,
                        nextScheduledAt = card["next"]?.jsonPrimitive?.long,
                    )
                },
                held = json.getValue("held").jsonPrimitive.boolean,
                expiresAtMillis = json["expiresAtMillis"]?.jsonPrimitive?.long ?: 0L,
            )
        }
    }
}
