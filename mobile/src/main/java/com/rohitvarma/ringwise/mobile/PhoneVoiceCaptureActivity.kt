package com.rohitvarma.ringwise.mobile

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.rohitvarma.ringwise.mobile.data.AppThemePreferences
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import java.time.ZonedDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class PhoneVoiceCaptureActivity : ComponentActivity() {
    private var speechRecognizer: SpeechRecognizer? = null
    private var voiceState by mutableStateOf<PhoneVoiceState>(PhoneVoiceState.Starting())
    private var automaticStartRetryCount = 0
    // A request Ringwise asked a follow-up question about: what was heard, the question, and the
    // answers so far. Null while listening for a new request.
    private var conversation: VoiceConversation? = null
    private var answerRetryUsed = false
    // The user's own words from existing alarm labels; loaded once when the screen opens.
    private var vocabulary: List<String> = emptyList()
    // Typing instead of speaking: the mic stays off until the user asks to speak again.
    private var typingMode by mutableStateOf(false)
    private var typedDraft by mutableStateOf("")
    // The request and answers exactly as written, for the "Typed:" line and for refilling the
    // field after a failure (the parser may get a slightly reworded copy).
    private var shownWords: List<String> = emptyList()

    private val microphonePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (typingMode) return@registerForActivityResult
        if (granted) {
            startListening()
        } else {
            voiceState = PhoneVoiceState.Failure(
                message = "Microphone permission is needed to create alarms by voice.",
            )
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Palette.applyTheme(AppThemePreferences(this).load())
        lifecycleScope.launch {
            vocabulary = runCatching {
                VoiceVocabulary.fromLabels(
                    AlarmRuntime.database(this@PhoneVoiceCaptureActivity).alarmDao().getAll()
                        .map { it.alarm.label },
                )
            }.getOrDefault(emptyList())
        }
        setContent {
            MaterialTheme(colorScheme = ringwiseColorScheme()) {
                PhoneVoiceCaptureScreen(
                    state = voiceState,
                    typing = typingMode,
                    draft = typedDraft,
                    onDraftChange = { typedDraft = it },
                    onStartTyping = { startTyping() },
                    onSubmitTyped = ::submitTyped,
                    onTryAgain = ::beginVoiceCapture,
                    onAnother = { if (typingMode) startTyping(fresh = true) else beginVoiceCapture() },
                    onDone = ::finish,
                    onViewAlarms = {
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                            },
                        )
                        finish()
                    },
                )
            }
        }
        if (savedInstanceState == null) {
            startFor(intent)
        } else {
            // Android rebuilt the screen (a system setting such as the theme changed). Pick up
            // where it was instead of waiting forever on "Getting ready…".
            typedDraft = savedInstanceState.getString(STATE_TYPED_DRAFT).orEmpty()
            if (savedInstanceState.getBoolean(STATE_TYPING)) startTyping() else beginVoiceCapture()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_TYPING, typingMode)
        outState.putString(STATE_TYPED_DRAFT, typedDraft)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        startFor(intent)
    }

    private fun startFor(intent: Intent?) {
        if (intent?.action == ACTION_TYPE_ALARM) startTyping(fresh = true) else beginVoiceCapture()
    }

    /** Stops the mic at once (nothing is heard or played) and lets the request be typed. */
    private fun startTyping(fresh: Boolean = false, error: String? = null) {
        releaseSpeechRecognizer()
        typingMode = true
        if (fresh) {
            conversation = null
            typedDraft = ""
            shownWords = emptyList()
        }
        voiceState = PhoneVoiceState.Typing(question = conversation?.question, error = error)
    }

    private fun submitTyped() {
        val typed = typedDraft.trim()
        if (typed.isEmpty() || voiceState !is PhoneVoiceState.Typing) return
        val asked = conversation
        shownWords = when {
            asked == null -> listOf(typed)
            shownWords.isNotEmpty() -> shownWords + typed
            // The request was spoken and only this answer is typed.
            else -> listOf(asked.hypotheses.first()) + asked.answers + typed
        }
        handleTranscripts(listOf(typedAlarmRequest(typed)))
    }

    private fun beginVoiceCapture() {
        releaseSpeechRecognizer()
        typingMode = false
        shownWords = emptyList()
        typedDraft = ""
        automaticStartRetryCount = 0
        conversation = null
        voiceState = PhoneVoiceState.Starting()
        if (
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        startListening()
    }

    private fun startListening() {
        // A retry or permission answer can arrive after the user switched to typing.
        if (typingMode) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceState = PhoneVoiceState.Failure(
                message = "Speech recognition is unavailable on this phone.",
            )
            return
        }
        releaseSpeechRecognizer()
        voiceState = PhoneVoiceState.Starting(conversation?.question)
        val recognitionIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            if (vocabulary.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Nudges the engine toward the user's own names and brands before it guesses.
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(vocabulary))
            }
        }
        try {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).also { recognizer ->
                recognizer.setRecognitionListener(PhoneRecognitionListener())
                recognizer.startListening(recognitionIntent)
            }
        } catch (_: RuntimeException) {
            retryVoiceStartOrFail()
        }
    }

    private fun retryVoiceStartOrFail() {
        releaseSpeechRecognizer()
        if (automaticStartRetryCount >= MAX_AUTOMATIC_START_RETRIES) {
            voiceState = PhoneVoiceState.Failure(
                message = "Could not start voice input. Tap Try again.",
            )
            return
        }
        automaticStartRetryCount += 1
        lifecycleScope.launch {
            delay(VOICE_START_RETRY_DELAY_MILLIS)
            startListening()
        }
    }

    private fun handleTranscripts(spoken: List<String>) = lifecycleScope.launch {
        // What was just said is either a new request or the answer to Ringwise's question.
        val asked = conversation
        val hypotheses = asked?.hypotheses ?: spoken
        val answers = asked?.answers.orEmpty() + listOfNotNull(spoken.first().takeIf { asked != null })
        conversation = null
        answerRetryUsed = false
        val heard = hypotheses.first()
        voiceState = PhoneVoiceState.Processing(spoken.first())
        val now = ZonedDateTime.now()
        // Gemini Nano (when the phone has it) cleans up misheard words; the parser still decides
        // the schedule, and a rewrite that changes it is discarded.
        val refined = VoiceTranscriptRefiner.refine(hypotheses, vocabulary)
        val resolved = resolveVoiceTranscript(hypotheses, vocabulary.toSet(), refined, now, answers)
        android.util.Log.i("RingwiseVoice", "Voice alarm resolved from ${resolved.source}")
        com.rohitvarma.ringwise.core.RingingVoiceDiagnostics(this@PhoneVoiceCaptureActivity)
            .record(voiceAlarmJournalLine(if (typingMode) "Phone typed" else "Phone", hypotheses, refined, resolved, answers))
        val written = shownWords.takeIf { typingMode && it.isNotEmpty() } ?: (listOf(heard) + answers)
        val transcript = written.joinToString(" · ")
        when (val prepared = preparePhoneVoiceAlarmRequest(resolved.result, now)) {
            is PhoneVoiceAlarmPreparation.Failure -> {
                if (prepared.asksFollowUp && answers.size < MAX_FOLLOW_UP_QUESTIONS) {
                    conversation = VoiceConversation(hypotheses, prepared.message, answers)
                    automaticStartRetryCount = 0
                    if (typingMode) {
                        typedDraft = ""
                        startTyping()
                    } else {
                        startListening()
                    }
                } else if (typingMode) {
                    // Keep the whole request in the field so it can be fixed, not retyped.
                    typedDraft = written.joinToString(" ")
                    shownWords = emptyList()
                    startTyping(error = typedAlarmWording(prepared.message))
                } else {
                    voiceState = PhoneVoiceState.Failure(
                        message = prepared.message,
                        transcript = transcript,
                    )
                }
            }

            is PhoneVoiceAlarmPreparation.Success -> {
                runCatching {
                    val repository = AlarmRuntime.repository(this@PhoneVoiceCaptureActivity)
                    repository.saveAll(prepared.alarms)
                    AlarmRuntime.reconciler(this@PhoneVoiceCaptureActivity).reconcile()
                }.onSuccess {
                    typedDraft = ""
                    voiceState = PhoneVoiceState.Success(
                        confirmation = prepared.confirmation,
                        transcript = transcript,
                        createdCount = prepared.alarms.size,
                        source = resolved.source,
                    )
                }.onFailure {
                    if (typingMode) {
                        startTyping(error = "Ringwise understood it but could not save the alarm.")
                        return@onFailure
                    }
                    voiceState = PhoneVoiceState.Failure(
                        message = "Ringwise understood you but could not save the alarm.",
                        transcript = transcript,
                    )
                }
            }
        }
    }

    private fun releaseSpeechRecognizer() {
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    private inner class PhoneRecognitionListener : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            voiceState = PhoneVoiceState.Listening(conversation?.question)
        }

        override fun onBeginningOfSpeech() {
            voiceState = PhoneVoiceState.Listening(conversation?.question)
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            voiceState = PhoneVoiceState.Processing()
        }

        override fun onError(error: Int) {
            releaseSpeechRecognizer()
            if (
                error in TRANSIENT_START_ERRORS &&
                automaticStartRetryCount < MAX_AUTOMATIC_START_RETRIES
            ) {
                retryVoiceStartOrFail()
                return
            }
            val unheard = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            if (unheard && conversation != null && !answerRetryUsed) {
                // One more chance to answer before the whole request has to be said again. The
                // recognizer needs a moment first: restarted at once it can drop the connection.
                answerRetryUsed = true
                lifecycleScope.launch {
                    delay(VOICE_START_RETRY_DELAY_MILLIS)
                    if (conversation != null && speechRecognizer == null) startListening()
                }
                return
            }
            val asked = conversation
            conversation = null
            voiceState = PhoneVoiceState.Failure(
                message = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    -> if (asked != null) "I did not hear an answer." else "I did not hear an alarm request."

                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    -> "Voice recognition needs a network connection."

                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "Microphone permission is needed to create alarms by voice."

                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                        "Voice input is busy. Wait a moment and try again."

                    else -> "Voice recognition failed. Tap Try again."
                },
            )
        }

        override fun onResults(results: Bundle?) {
            releaseSpeechRecognizer()
            val hypotheses = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                .orEmpty()
                .map(String::trim)
                .filter(String::isNotBlank)
            if (hypotheses.isEmpty()) {
                voiceState = PhoneVoiceState.Failure("I did not hear an alarm request.")
            } else {
                handleTranscripts(hypotheses)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    override fun onDestroy() {
        releaseSpeechRecognizer()
        super.onDestroy()
    }

    companion object {
        const val ACTION_SPEAK_ALARM = "com.rohitvarma.ringwise.action.SPEAK_ALARM"
        const val ACTION_TYPE_ALARM = "com.rohitvarma.ringwise.action.TYPE_ALARM"
        private const val STATE_TYPING = "typing"
        private const val STATE_TYPED_DRAFT = "typedDraft"

        fun intent(context: Context): Intent = Intent(context, PhoneVoiceCaptureActivity::class.java)
            .setAction(ACTION_SPEAK_ALARM)

        private const val MAX_AUTOMATIC_START_RETRIES = 1
        private const val MAX_FOLLOW_UP_QUESTIONS = 3
        private const val VOICE_START_RETRY_DELAY_MILLIS = 300L
        private val TRANSIENT_START_ERRORS = setOf(
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        )
    }
}

private data class VoiceConversation(
    val hypotheses: List<String>,
    val question: String,
    val answers: List<String>,
)

private sealed interface PhoneVoiceState {
    /** [question] is Ringwise's follow-up question when the mic is opening for its answer. */
    data class Starting(val question: String? = null) : PhoneVoiceState
    data class Listening(val question: String? = null) : PhoneVoiceState
    data class Processing(val transcript: String? = null) : PhoneVoiceState
    /** Typing the request, or the answer to [question]; [error] says why the last one failed. */
    data class Typing(val question: String? = null, val error: String? = null) : PhoneVoiceState
    data class Success(
        val confirmation: String,
        val transcript: String,
        val createdCount: Int,
        /** Why the saved alarm differs from what was heard, if it does. */
        val source: ResolvedVoiceTranscript.Source = ResolvedVoiceTranscript.Source.HEARD,
    ) : PhoneVoiceState
    data class Failure(
        val message: String,
        val transcript: String? = null,
    ) : PhoneVoiceState
}

@Composable
private fun PhoneVoiceCaptureScreen(
    state: PhoneVoiceState,
    typing: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    onStartTyping: () -> Unit,
    onSubmitTyped: () -> Unit,
    onTryAgain: () -> Unit,
    onAnother: () -> Unit,
    onDone: () -> Unit,
    onViewAlarms: () -> Unit,
) {
    val typingError = (state as? PhoneVoiceState.Typing)?.error
    val inputWord = if (typing) "Typed" else "Heard"
    Box(
        modifier = Modifier
            .fillMaxSize()
            .themeBackdrop()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(22.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = when {
                    typingError != null -> Palette.Coral
                    state is PhoneVoiceState.Listening || state is PhoneVoiceState.Typing -> Palette.Sky
                    state is PhoneVoiceState.Success -> Palette.Mint
                    state is PhoneVoiceState.Failure -> Palette.Coral
                    else -> Palette.SurfaceHigh
                },
                modifier = Modifier.size(if (typing) 72.dp else 96.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(
                            if (typing) R.drawable.ic_type_alarm else R.drawable.ic_voice_alarm,
                        ),
                        contentDescription = null,
                        tint = when {
                            typingError != null -> Color(0xFF251014)
                            state is PhoneVoiceState.Listening || state is PhoneVoiceState.Typing -> Palette.OnAccent
                            state is PhoneVoiceState.Success -> Color(0xFF061712)
                            state is PhoneVoiceState.Failure -> Color(0xFF251014)
                            else -> Palette.SkyBright
                        },
                        modifier = Modifier.size(if (typing) 36.dp else 48.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Palette.Surface, RoundedCornerShape(28.dp))
                    .border(1.dp, Palette.HairlineStrong, RoundedCornerShape(28.dp))
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = when (state) {
                        is PhoneVoiceState.Starting -> state.question ?: "Getting ready…"
                        is PhoneVoiceState.Listening -> state.question ?: "Listening"
                        is PhoneVoiceState.Typing -> when {
                            state.error != null -> "Could not create"
                            state.question != null -> state.question
                            else -> "Type an alarm"
                        }
                        is PhoneVoiceState.Processing -> "Understanding…"
                        is PhoneVoiceState.Success -> if (state.createdCount == 1) {
                            "Alarm created"
                        } else {
                            "${state.createdCount} alarms created"
                        }
                        is PhoneVoiceState.Failure -> "Could not create"
                    },
                    color = Palette.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Black,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = when (state) {
                        is PhoneVoiceState.Starting -> if (state.question != null) {
                            "Getting ready to listen for your answer…"
                        } else {
                            "Ringwise will start listening automatically."
                        }
                        is PhoneVoiceState.Listening -> if (state.question != null) {
                            "Listening. Just say the answer."
                        } else {
                            "Say the complete alarm request naturally."
                        }
                        is PhoneVoiceState.Typing -> when {
                            state.error != null -> state.error
                            state.question != null -> "Type the answer."
                            else -> "Write it the way you would say it."
                        }
                        is PhoneVoiceState.Processing -> state.transcript?.let { "$inputWord: “$it”" }
                            ?: "Turning your request into an Ringwise schedule."
                        is PhoneVoiceState.Success -> state.confirmation
                        is PhoneVoiceState.Failure -> state.message
                    },
                    color = when {
                        state is PhoneVoiceState.Success -> Palette.Mint
                        state is PhoneVoiceState.Failure || typingError != null -> Palette.Coral
                        else -> Palette.TextSecondary
                    },
                    fontSize = 16.sp,
                    lineHeight = 23.sp,
                    textAlign = TextAlign.Center,
                )
                val transcript = when (state) {
                    is PhoneVoiceState.Success -> state.transcript
                    is PhoneVoiceState.Failure -> state.transcript
                    else -> null
                }
                transcript?.let {
                    Text(
                        text = "$inputWord: “$it”",
                        color = Palette.TextMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                    )
                }
                // Say plainly when the saved alarm is not word-for-word what was heard.
                val correction = when ((state as? PhoneVoiceState.Success)?.source) {
                    ResolvedVoiceTranscript.Source.REFINED -> "✨ Corrected by on-device AI"
                    ResolvedVoiceTranscript.Source.KNOWN_WORDS -> "Matched your own words"
                    else -> null
                }
                correction?.let {
                    Text(
                        text = it,
                        color = Palette.Sky,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // One field for both: while listening it offers typing (tapping it stops the mic);
            // while typing it holds the request. Kept in one place so focus survives the switch.
            val showField = state is PhoneVoiceState.Typing ||
                state is PhoneVoiceState.Starting ||
                state is PhoneVoiceState.Listening ||
                state is PhoneVoiceState.Failure ||
                (typing && state is PhoneVoiceState.Processing)
            if (showField) {
                TypedRequestField(
                    typing = typing,
                    answering = (state as? PhoneVoiceState.Typing)?.question != null,
                    draft = draft,
                    onDraftChange = onDraftChange,
                    onStartTyping = onStartTyping,
                    onSubmit = onSubmitTyped,
                )
            }

            when (state) {
                is PhoneVoiceState.Typing -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDone,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = onSubmitTyped,
                        enabled = draft.isNotBlank(),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.Sky,
                            contentColor = Palette.OnAccent,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (state.question != null) "Answer" else "Create", fontWeight = FontWeight.Bold)
                    }
                }

                is PhoneVoiceState.Success -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onAnother,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            painter = painterResource(
                                if (typing) R.drawable.ic_type_alarm else R.drawable.ic_voice_alarm,
                            ),
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(if (typing) "Type another" else "Speak another")
                    }
                    Button(
                        onClick = onDone,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.Sky,
                            contentColor = Palette.OnAccent,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Done", fontWeight = FontWeight.Bold)
                    }
                }

                is PhoneVoiceState.Failure -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDone,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = onTryAgain,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.Sky,
                            contentColor = Palette.OnAccent,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Try again", fontWeight = FontWeight.Bold)
                    }
                }

                else -> OutlinedButton(
                    onClick = onDone,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Cancel")
                }
            }

            if (state is PhoneVoiceState.Success) {
                OutlinedButton(
                    onClick = onViewAlarms,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("View alarms")
                }
            }
        }
    }
}

@Composable
private fun TypedRequestField(
    typing: Boolean,
    answering: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    onStartTyping: () -> Unit,
    onSubmit: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val interactions = remember { MutableInteractionSource() }
    // While listening, only a real tap switches to typing. Focus alone is not enough: Android can
    // focus the field by itself (keyboard navigation, accessibility), which must not stop the mic.
    LaunchedEffect(typing) {
        if (!typing) {
            interactions.interactions.collect { interaction ->
                if (interaction is PressInteraction.Release) onStartTyping()
            }
        }
    }
    LaunchedEffect(typing) {
        if (typing) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }
    OutlinedTextField(
        value = draft,
        onValueChange = { text ->
            if (!typing) onStartTyping()
            // The field wraps long requests, but Enter (a hardware key or a keyboard without a
            // Done key) means "create", never a new line.
            onDraftChange(text.replace("\n", " ").trimEnd().takeIf { "\n" in text } ?: text)
            if ("\n" in text) onSubmit()
        },
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester),
        interactionSource = interactions,
        readOnly = !typing,
        placeholder = {
            Text(
                when {
                    !typing -> "Or type it instead"
                    answering -> "Your answer"
                    else -> "e.g. 6:30 am tomorrow, gym"
                },
                color = Palette.TextMuted,
            )
        },
        leadingIcon = {
            Icon(
                painter = painterResource(R.drawable.ic_type_alarm),
                contentDescription = null,
                tint = if (typing) Palette.Sky else Palette.TextMuted,
                modifier = Modifier.size(22.dp),
            )
        },
        maxLines = 3,
        shape = RoundedCornerShape(22.dp),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Sentences,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Palette.TextPrimary,
            unfocusedTextColor = Palette.TextPrimary,
            focusedContainerColor = Palette.Surface,
            unfocusedContainerColor = Palette.Surface,
            focusedBorderColor = Palette.Sky,
            unfocusedBorderColor = Palette.HairlineStrong,
            cursorColor = Palette.Sky,
        ),
    )
}
