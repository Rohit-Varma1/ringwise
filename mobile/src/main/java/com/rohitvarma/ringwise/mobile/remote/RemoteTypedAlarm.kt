package com.rohitvarma.ringwise.mobile.remote

import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.mobile.PhoneVoiceAlarmPreparation
import com.rohitvarma.ringwise.mobile.ResolvedVoiceTranscript
import com.rohitvarma.ringwise.mobile.preparePhoneVoiceAlarmRequest
import com.rohitvarma.ringwise.mobile.resolveVoiceTranscript
import com.rohitvarma.ringwise.mobile.scheduleSummary
import com.rohitvarma.ringwise.mobile.typedAlarmRequest
import com.rohitvarma.ringwise.mobile.typedAlarmWording
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * New alarms typed on the web page (2026-12-01). The page sends the words, this phone reads them
 * with the Type alarm shortcut's parser and answers what it understood (nothing is saved); Set then
 * sends the same words back with the moment they were read ([RemoteAlarmRequest.readAt]), so "in 20
 * minutes" still means the time that was shown, and the phone saves only if it reads exactly what
 * the preview showed ([RemoteAlarmRequest.fingerprint]).
 *
 * Every alarm's id comes from the page's key for that Set, so sending it again (a lost answer, a
 * second press, a retry after the phone was interrupted) can never make a second alarm.
 */
data class RemoteAlarmRequest(
    val text: String,
    val answers: List<String>,
    val key: String,
    val readAt: Long,
    val fingerprint: String,
    /** For Undo: the revision each alarm was saved with, in order. */
    val revisions: List<Long>,
)

internal object RemoteTypedAlarm {
    const val MAX_TEXT = 300
    const val MAX_ANSWERS = 3
    const val MAX_ALARMS = 24
    const val SHOWN_RINGS = 3

    /** A preview this old is read again before it can be set. */
    val MAX_PREVIEW_AGE: Duration = Duration.ofHours(1)

    /** The first ring must still be this far ahead when it is set. */
    val MIN_LEAD: Duration = Duration.ofSeconds(10)

    fun decode(value: Any?): RemoteAlarmRequest? {
        val map = value as? Map<*, *> ?: return null
        fun list(name: String): List<*> = map[name] as? List<*> ?: emptyList<Any>()
        return RemoteAlarmRequest(
            text = (map["text"] as? String).orEmpty(),
            answers = list("answers").map { it as? String ?: return null },
            key = (map["key"] as? String).orEmpty(),
            readAt = (map["readAt"] as? Number)?.toLong() ?: 0L,
            fingerprint = (map["fingerprint"] as? String).orEmpty(),
            revisions = list("revisions").map { (it as? Number)?.toLong() ?: return null },
        )
    }

    sealed interface Reading {
        val resolved: ResolvedVoiceTranscript

        data class Understood(
            val alarms: List<AlarmDefinition>,
            val rings: List<List<Instant>>,
            val confirmation: String,
            val fingerprint: String,
            override val resolved: ResolvedVoiceTranscript,
        ) : Reading

        data class Ask(val question: String, override val resolved: ResolvedVoiceTranscript) : Reading
        data class Refused(val message: String, override val resolved: ResolvedVoiceTranscript) : Reading
    }

    /** What these words mean, read at [readAt] in [zone]. Saves nothing. */
    fun read(text: String, answers: List<String>, readAt: Instant, zone: ZoneId): Reading {
        val now = readAt.atZone(zone)
        val words = typedAlarmRequest(text)
        val typedAnswers = answers.map(::typedAlarmRequest)
        val resolved = resolveVoiceTranscript(listOf(words), emptySet(), null, now, typedAnswers)
        return when (val prepared = preparePhoneVoiceAlarmRequest(resolved.result, now)) {
            is PhoneVoiceAlarmPreparation.Failure ->
                if (prepared.asksFollowUp && answers.size < MAX_ANSWERS) Reading.Ask(prepared.message, resolved)
                else Reading.Refused(typedAlarmWording(prepared.message), resolved)

            is PhoneVoiceAlarmPreparation.Success -> {
                val rings = prepared.alarms.map { firstRings(it, readAt) }
                when {
                    prepared.alarms.size > MAX_ALARMS -> Reading.Refused(
                        "That makes ${prepared.alarms.size} alarms. Set up to $MAX_ALARMS at a time.", resolved)
                    rings.any { it.isEmpty() } -> Reading.Refused("That alarm would never ring. Check its date and time.", resolved)
                    else -> Reading.Understood(
                        prepared.alarms, rings, prepared.confirmation, fingerprint(prepared.alarms), resolved)
                }
            }
        }
    }

    /** Null when the preview the page showed is exactly what would be saved now; otherwise why not. */
    fun refuseSet(request: RemoteAlarmRequest, reading: Reading, now: Instant): String? = when {
        reading !is Reading.Understood || reading.fingerprint != request.fingerprint ->
            "The phone now reads that differently from what the page showed (the date or time zone changed?), so nothing was set. Check it again."
        Duration.between(Instant.ofEpochMilli(request.readAt), now) > MAX_PREVIEW_AGE ->
            "That was checked over an hour ago, so nothing was set. Check it again."
        reading.rings.any { it.first() <= now.plus(MIN_LEAD) } ->
            "The first ring shown has already passed, so nothing was set. Check it again."
        else -> null
    }

    fun alarmId(key: String, index: Int): String =
        UUID.nameUUIDFromBytes("ringwise-web|$key|$index".toByteArray(StandardCharsets.UTF_8)).toString()

    /** The alarms as they are saved: the previewed ones, with the ids of this [key]. */
    fun withIds(alarms: List<AlarmDefinition>, key: String, now: Instant): List<AlarmDefinition> =
        alarms.mapIndexed { index, alarm -> alarm.copy(id = alarmId(key, index), createdAt = now, updatedAt = now) }

    fun previewReply(reading: Reading.Understood, readAt: Instant, zone: ZoneId): Map<String, Any?> = mapOf(
        "kind" to "preview",
        "readAt" to readAt.toEpochMilli(),
        "zone" to zone.id,
        "fingerprint" to reading.fingerprint,
        "items" to items(reading, readAt.atZone(zone).toLocalDate()),
    )

    private fun items(reading: Reading.Understood, today: java.time.LocalDate) =
        reading.alarms.mapIndexed { index, alarm ->
            mapOf(
                "label" to alarm.label.take(LABEL_SHOWN),
                // A one-time alarm's date is its ring; only a repeat has something to add.
                "repeat" to repeatText(alarm, today),
                "rings" to reading.rings[index].map(Instant::toEpochMilli),
            )
        }

    private fun repeatText(alarm: AlarmDefinition, today: java.time.LocalDate): String {
        val rule = alarm.schedule.rule
        if (rule is RecurrenceRule.Once) return ""
        val summary = scheduleSummary(alarm.schedule, today).removeSuffix(" · Forever")
        // The app's "Mon" beside the ring's own "Mon, Dec 7" would not read as a repeat.
        return if (rule is RecurrenceRule.Weekly && rule.everyWeeks == 1) "Weekly · $summary" else summary
    }

    private fun firstRings(alarm: AlarmDefinition, after: Instant): List<Instant> = buildList {
        var cursor = after
        while (size < SHOWN_RINGS) {
            val next = NextOccurrenceCalculator.nextAfter(alarm.schedule, cursor) ?: break
            add(next)
            cursor = next
        }
    }

    /** Everything that decides what would be saved, so a changed reading is never saved unseen. */
    private fun fingerprint(alarms: List<AlarmDefinition>): String {
        val source = alarms.joinToString("\n") { "${it.label}|${it.schedule}|${it.rotationPlan}|${it.wakeConfirmationMode}" }
        return MessageDigest.getInstance("SHA-256").digest(source.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private const val LABEL_SHOWN = 160
}
