package com.rohitvarma.ringwise.mobile

import com.rohitvarma.ringwise.core.AlarmDefinition
import java.time.ZonedDateTime

internal sealed interface PhoneVoiceAlarmPreparation {
    data class Success(
        val alarms: List<AlarmDefinition>,
        val confirmation: String,
    ) : PhoneVoiceAlarmPreparation

    /** With [asksFollowUp], [message] is a question whose spoken answer completes the request. */
    data class Failure(
        val message: String,
        val asksFollowUp: Boolean = false,
    ) : PhoneVoiceAlarmPreparation
}

internal fun preparePhoneVoiceAlarmRequest(
    transcript: String,
    now: ZonedDateTime = ZonedDateTime.now(),
): PhoneVoiceAlarmPreparation =
    preparePhoneVoiceAlarmRequest(VoiceTranscriptAlarmParser.parse(transcript = transcript, now = now), now)

internal fun preparePhoneVoiceAlarmRequest(
    parsed: VoiceTranscriptParseResult,
    now: ZonedDateTime,
): PhoneVoiceAlarmPreparation = when (parsed) {
    is VoiceTranscriptParseResult.Failure ->
        PhoneVoiceAlarmPreparation.Failure(parsed.message, parsed.asksFollowUp)
    is VoiceTranscriptParseResult.Success -> PhoneVoiceAlarmPreparation.Success(
        alarms = parsed.drafts.map { draft ->
            draft.toAlarmDefinition(
                now = now.toInstant(),
                zoneId = now.zone,
            )
        },
        confirmation = parsed.confirmation,
    )
}
