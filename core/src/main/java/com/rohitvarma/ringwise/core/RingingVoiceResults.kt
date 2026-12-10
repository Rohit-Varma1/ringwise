package com.rohitvarma.ringwise.core

data class RingingVoiceResult(
    val transcript: String,
    val confidence: Float?,
    val fromCompletedPartial: Boolean = false,
    val zeroScoreConfirmedByPartial: Boolean = false,
)

/** One recognition session. Tentative words never dispatch before successful completion. */
class RingingVoiceResults {
    private var latestPartial: RingingVoiceResult? = null
    private var speechEnded = false
    private var terminal = false

    fun speechBegan() {
        if (terminal) return
        // A new speech period must not inherit a command from an earlier one.
        latestPartial = null
        speechEnded = false
    }

    fun speechEnded() {
        if (!terminal) speechEnded = true
    }

    fun partial(transcript: String, confidence: Float?) {
        if (!terminal) latestPartial = RingingVoiceResult(transcript, confidence)
    }

    fun cancel() {
        terminal = true
        latestPartial = null
    }

    fun finish(candidates: List<String>, confidence: Float?): RingingVoiceResult {
        if (terminal) return RingingVoiceResult("", null)
        terminal = true
        val tentative = latestPartial
        latestPartial = null
        val primary = RingingVoiceResult(candidates.firstOrNull().orEmpty(), confidence)
        if (confidence == 0f && tentative != null && primary.transcript.isNotBlank()) {
            // The phone's system service scored a clean "snooze" 0.0 after two
            // matching partials: an unscored result, not a rejection. Accept it
            // only when the latest partial names the same command.
            val finalCommand = RingingVoiceCommandParser.parse(primary.transcript)
            val partialCommand = RingingVoiceCommandParser.parse(
                tentative.transcript, tentative.confidence?.takeUnless { it == 0f },
            )
            if (finalCommand != null && finalCommand == partialCommand) {
                return primary.copy(confidence = null, zeroScoreConfirmedByPartial = true)
            }
        }
        // Any final text is authoritative, including an invalid top result. Never
        // promote an alternative or replace a correction with an earlier word.
        if (candidates.any(String::isNotBlank) || !speechEnded || tentative == null) return primary
        if (RingingVoiceCommandParser.parse(tentative.transcript, tentative.confidence) == null ||
            RingingVoiceCommandParser.parse(tentative.transcript, confidence) == null
        ) return primary
        // Some services finish with an empty Bundle after sending the recognized
        // phrase as a partial. Only a successful, ended session may use its latest
        // complete command, with both available confidence scores passing.
        return tentative.copy(
            confidence = confidence?.takeIf { it != -1f } ?: tentative.confidence,
            fromCompletedPartial = true,
        )
    }
}
