package com.rohitvarma.ringwise.mobile.announcement

import org.junit.Assert.*
import org.junit.Test

class AnnouncementControlTest {
    private var now = 1_000L

    @org.junit.Before fun fakeClock() {
        AnnouncementVoiceGate.clock = { now }
    }
    @Test fun onlyExplicitCommandsAreAccepted() {
        assertEquals(true, announcementEnabledCommand("on"))
        assertEquals(false, announcementEnabledCommand("off"))
        for (value in listOf(null, "", "toggle", "true", "OFF")) {
            assertNull(announcementEnabledCommand(value))
        }
    }
    @Test fun voiceCannotResumeUntilEveryAnnouncementOwnerReleases() {
        val first = Any()
        val second = Any()
        try {
            AnnouncementVoiceGate.hold(first)
            AnnouncementVoiceGate.hold(second)
            AnnouncementVoiceGate.release(first)
            assertTrue(AnnouncementVoiceGate.busy.value)
            AnnouncementVoiceGate.release(second)
            assertFalse(AnnouncementVoiceGate.busy.value)
        } finally {
            AnnouncementVoiceGate.release(first)
            AnnouncementVoiceGate.release(second)
        }
    }

    @Test fun voiceAudioStartsJustAfterTheNameFinishes() {
        val ring = Any()
        try {
            now = 5_000
            AnnouncementVoiceGate.hold(ring)
            assertNull("no finish time while speaking", AnnouncementVoiceGate.speechDoneAt)
            now = 8_100
            AnnouncementVoiceGate.speechDone()
            now = 8_500
            AnnouncementVoiceGate.release(ring)
            assertEquals(8_100 + AnnouncementVoiceGate.ECHO_MARGIN_MILLIS, AnnouncementVoiceGate.audioNotBefore())
        } finally {
            AnnouncementVoiceGate.release(ring)
        }
    }

    @Test fun anAnnouncementThatNeverFinishedStartsVoiceAudioWhenItsGateOpens() {
        val ring = Any()
        try {
            now = 20_000
            AnnouncementVoiceGate.hold(ring)
            now = 30_000
            AnnouncementVoiceGate.release(ring)
            assertEquals(30_000L + AnnouncementVoiceGate.ECHO_MARGIN_MILLIS, AnnouncementVoiceGate.audioNotBefore())
        } finally {
            AnnouncementVoiceGate.release(ring)
        }
    }

    @Test fun aNewAnnouncementForgetsThePreviousFinishTime() {
        val first = Any()
        val second = Any()
        try {
            AnnouncementVoiceGate.hold(first)
            AnnouncementVoiceGate.speechDone()
            AnnouncementVoiceGate.release(first)
            AnnouncementVoiceGate.hold(second)
            assertNull(AnnouncementVoiceGate.speechDoneAt)
        } finally {
            AnnouncementVoiceGate.release(first)
            AnnouncementVoiceGate.release(second)
        }
    }
}
