package com.rohitvarma.ringwise.mobile

import android.os.SystemClock
import android.util.Log
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asks the on-device Gemini Nano model (AICore) to correct speech-recognition mistakes in a voice
 * alarm request, using the speech engine's alternatives and the user's own vocabulary.
 *
 * Entirely optional: devices without the model, a model still downloading, a background caller,
 * a slow answer or any error all return null, and Ringwise uses what it heard. The result is only a
 * suggestion; [resolveVoiceTranscript] decides whether it may be used. What the user said is never
 * logged, only the model status, timing and outcome.
 */
internal object VoiceTranscriptRefiner {
    private const val TAG = "RingwiseVoice"
    private const val TIMEOUT_MILLIS = 4_000L
    private const val MAX_OUTPUT_LENGTH = 240

    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var downloadStarted = false

    suspend fun refine(hypotheses: List<String>, vocabulary: List<String>): String? {
        if (hypotheses.isEmpty()) return null
        val startedAt = SystemClock.elapsedRealtime()
        val model = runCatching { Generation.getClient() }.getOrElse {
            Log.i(TAG, "Voice refine unavailable: ${it.javaClass.simpleName}")
            return null
        }
        return try {
            when (val status = model.checkStatus()) {
                FeatureStatus.AVAILABLE -> Unit
                FeatureStatus.DOWNLOADABLE -> {
                    startDownload()
                    Log.i(TAG, "Voice refine skipped: model downloadable, download requested")
                    return null
                }
                else -> {
                    Log.i(TAG, "Voice refine skipped: model status $status")
                    return null
                }
            }
            val request = generateContentRequest(TextPart(prompt(hypotheses, vocabulary))) {
                temperature = 0f
                topK = 1
                maxOutputTokens = 96
            }
            val text = withTimeoutOrNull(TIMEOUT_MILLIS) {
                model.generateContent(request).candidates.firstOrNull()?.text
            }
            val cleaned = text?.let(::cleanOutput)
            Log.i(
                TAG,
                "Voice refine ${if (cleaned != null) "answered" else "gave no usable answer"} in " +
                    "${SystemClock.elapsedRealtime() - startedAt}ms",
            )
            cleaned
        } catch (error: Exception) {
            Log.i(TAG, "Voice refine failed: ${error.javaClass.simpleName}")
            null
        } finally {
            model.close()
        }
    }

    /** First use on a supported phone fetches the model once; later requests can use it. */
    private fun startDownload() {
        if (downloadStarted) return
        downloadStarted = true
        downloadScope.launch {
            val model = Generation.getClient()
            runCatching { model.download().collect { } }
                .onFailure { downloadStarted = false }
            model.close()
        }
    }

    internal fun prompt(hypotheses: List<String>, vocabulary: List<String>): String = buildString {
        appendLine("You correct speech-recognition mistakes in a spoken alarm request.")
        appendLine("Rules:")
        appendLine("- Reply with exactly one line: the corrected request, and nothing else.")
        appendLine("- Keep every time, date, number and repeat word (daily, every, weekdays) exactly as heard.")
        appendLine("- Fix words that were misheard, preferring the user's own words below when they sound alike,")
        appendLine("  for example \"replace oppose screen guard\" becomes \"replace Oppo's screen guard\".")
        appendLine("- If the alternatives disagree, choose the one that makes the most sense.")
        appendLine("- Do not add new information or explain anything.")
        if (vocabulary.isNotEmpty()) {
            appendLine("The user's own words: ${vocabulary.joinToString(", ")}")
        }
        appendLine("Speech-recognition alternatives, most likely first:")
        hypotheses.take(5).forEachIndexed { index, text -> appendLine("${index + 1}. $text") }
        append("Corrected request:")
    }

    internal fun cleanOutput(raw: String): String? = raw.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.isNotBlank() }
        ?.removePrefix("Corrected request:")
        ?.trim()
        ?.trim('"', '“', '”', '\'', '`')
        ?.trim()
        ?.takeIf { it.isNotBlank() && it.length <= MAX_OUTPUT_LENGTH }
}
