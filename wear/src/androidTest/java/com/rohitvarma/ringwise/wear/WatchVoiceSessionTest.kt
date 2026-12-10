package com.rohitvarma.ringwise.wear

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.platform.app.InstrumentationRegistry
import com.rohitvarma.ringwise.core.RingingVoiceCommand
import com.rohitvarma.ringwise.core.RingingVoiceController
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.Assume.assumeTrue

/** Uses the production Compose ownership path, but never opens a mic or changes saved alarms. */
class WatchVoiceSessionTest {
    @get:Rule val compose = createComposeRule()
    private val owner = object : LifecycleOwner {
        val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
    }
    private val state = mutableStateOf(WearRingingState(
        occurrenceId = "voice-owner-test", alarmRevision = 1,
        expectedUpdatedAtEpochMilli = 100, effectiveAtEpochMilli = 1_000,
        title = "Test", snoozeChoicesMinutes = listOf(10), changedAtEpochMilli = 100,
    ))
    private val allowed = mutableStateOf(true)
    private val enabled = mutableStateOf(true)
    private val shown = mutableStateOf(true)
    private val sessions = mutableListOf<FakeSession>()
    private val deliveredRevisions = mutableListOf<Long>()

    private class FakeSession(val deliver: (RingingVoiceCommand) -> Boolean) : WatchVoiceSession {
        var starts = 0
        var stops = 0
        private var active = false
        override fun start(reason: String) {
            if (!active) starts++
            active = true
        }
        override fun stop(reason: String) {
            if (active) stops++
            active = false
        }
    }

    private fun show() {
        compose.runOnUiThread { owner.registry.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                if (shown.value) {
                    val snapshot = state.value
                    rememberWatchVoiceSession(snapshot, enabled.value, allowed.value, onCommand = {
                        deliveredRevisions += snapshot.expectedUpdatedAtEpochMilli
                        true
                    }) { _, deliver ->
                        FakeSession(deliver).also(sessions::add)
                    }
                }
            }
        }
    }

    @Test fun phoneTimestampRefreshKeepsMicSessionAndUsesLatestActionRevision() {
        show()
        compose.runOnIdle {
            assertEquals(1, sessions.single().starts)
            state.value = state.value.copy(expectedUpdatedAtEpochMilli = 200, changedAtEpochMilli = 200)
        }
        compose.runOnIdle {
            assertEquals(1, sessions.size)
            assertEquals(1, sessions.single().starts)
            assertEquals(0, sessions.single().stops)
            assertTrue(sessions.single().deliver(RingingVoiceCommand.Snooze(30)))
            assertEquals(listOf(200L), deliveredRevisions)
        }
    }

    @Test fun editedAlarmRerungTimeAndDifferentOccurrenceReplaceOwner() {
        show()
        compose.runOnIdle { state.value = state.value.copy(alarmRevision = 2) }
        compose.runOnIdle {
            assertEquals(2, sessions.size)
            assertEquals(1, sessions[0].stops)
            state.value = state.value.copy(effectiveAtEpochMilli = 2_000)
        }
        compose.runOnIdle {
            assertEquals(3, sessions.size)
            assertEquals(1, sessions[1].stops)
            state.value = state.value.copy(occurrenceId = "next-voice-owner-test")
        }
        compose.runOnIdle {
            assertEquals(4, sessions.size)
            assertEquals(1, sessions[2].stops)
            shown.value = false
        }
        compose.runOnIdle { assertEquals(1, sessions[3].stops) }
    }

    @Test fun briefPauseKeepsTheSessionButRefusesCommandsUntilResumed() {
        show()
        compose.runOnIdle { owner.registry.currentState = Lifecycle.State.STARTED }
        compose.runOnIdle {
            assertEquals(0, sessions.single().stops)
            assertFalse(sessions.single().deliver(RingingVoiceCommand.Dismiss))
            assertTrue(deliveredRevisions.isEmpty())
            owner.registry.currentState = Lifecycle.State.RESUMED
        }
        compose.runOnIdle {
            assertEquals(1, sessions.single().starts)
            assertTrue(sessions.single().deliver(RingingVoiceCommand.Dismiss))
        }
        // Past the grace: the cancelled stop must not fire later.
        Thread.sleep(800)
        compose.runOnIdle { assertEquals(0, sessions.single().stops) }
    }

    @Test fun pauseActionInFlightAndOptOutStopListeningUntilAllowedAgain() {
        show()
        compose.runOnIdle { owner.registry.currentState = Lifecycle.State.STARTED }
        compose.waitUntil(timeoutMillis = 3_000) { sessions.single().stops == 1 }
        compose.runOnIdle {
            assertEquals(1, sessions.single().stops)
            owner.registry.currentState = Lifecycle.State.RESUMED
        }
        compose.runOnIdle {
            assertEquals(2, sessions.single().starts)
            allowed.value = false
        }
        compose.runOnIdle {
            assertEquals(2, sessions.single().stops)
            assertEquals(2, sessions.single().starts)
            allowed.value = true
        }
        compose.runOnIdle {
            assertEquals(3, sessions.single().starts)
            enabled.value = false
        }
        compose.runOnIdle {
            assertEquals(3, sessions.single().stops)
            assertEquals(3, sessions.single().starts)
        }
    }

    @Test fun explicitStartupProbeExercisesProductionTimingLogsWithoutAlarmActions() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("voiceProbe") == "true")
        compose.setContent { }
        val ready = CountDownLatch(1)
        lateinit var controller: RingingVoiceController
        compose.runOnIdle {
            controller = RingingVoiceController(
                InstrumentationRegistry.getInstrumentation().targetContext,
                onStatus = { if (it == "Listening · snooze / dismiss") ready.countDown() },
                onCommand = { false },
            )
            controller.start("Watch startup diagnostic probe")
        }
        try {
            assertTrue("Production recognizer did not become ready", ready.await(15, TimeUnit.SECONDS))
        } finally {
            compose.runOnIdle { controller.stop("Watch startup diagnostic probe finished") }
        }
    }
}
