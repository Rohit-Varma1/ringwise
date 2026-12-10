package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WearRingCrownTest {
    private class Recorder(val uses: Boolean = true) : WearRingCrown.Listener {
        val turns = mutableListOf<Pair<Float, Long>>()
        override fun onTurn(pixels: Float, eventUptime: Long): Boolean {
            turns += pixels to eventUptime
            return uses
        }
    }

    @Before fun reset() = WearRingCrown.clearHeld()

    @Test fun turnsGoToTheNewestListenerAndBackWhenItLeaves() {
        val screen = Recorder()
        val list = Recorder()
        WearRingCrown.add(screen, nowUptime = 0L)
        assertTrue(WearRingCrown.turned(50f, 10L))
        WearRingCrown.add(list, nowUptime = 20L)
        assertTrue(WearRingCrown.turned(-30f, 30L))
        WearRingCrown.remove(list)
        assertTrue(WearRingCrown.turned(5f, 40L))
        assertEquals(listOf(50f to 10L, 5f to 40L), screen.turns)
        assertEquals(listOf(-30f to 30L), list.turns)
        WearRingCrown.remove(screen)
    }

    @Test fun aListenerThatDoesNotUseTheTurnLeavesItForNormalScrolling() {
        val screen = Recorder(uses = false)
        WearRingCrown.add(screen, nowUptime = 0L)
        assertFalse(WearRingCrown.turned(50f, 10L))
        WearRingCrown.remove(screen)
    }

    @Test fun turnsBeforeTheScreenDrewAreReplayedToItOnce() {
        assertTrue(WearRingCrown.turned(20f, 100L))
        assertTrue(WearRingCrown.turned(25f, 180L))
        val screen = Recorder()
        WearRingCrown.add(screen, nowUptime = 400L)
        // One turn of the summed size, stamped with when the crown first moved.
        assertEquals(listOf(45f to 100L), screen.turns)
        WearRingCrown.remove(screen)
        val later = Recorder()
        WearRingCrown.add(later, nowUptime = 500L)
        assertTrue(later.turns.isEmpty())
        WearRingCrown.remove(later)
    }

    @Test fun anOldHeldTurnIsDropped() {
        WearRingCrown.turned(60f, 100L)
        val screen = Recorder()
        WearRingCrown.add(screen, nowUptime = 100L + WearRingCrown.HELD_TURN_MAX_AGE_MS + 1)
        assertTrue(screen.turns.isEmpty())
        WearRingCrown.remove(screen)
    }

    @Test fun aHeldTurnAfterALongPauseStartsAgainFromZero() {
        WearRingCrown.turned(60f, 100L)
        WearRingCrown.turned(10f, 100L + WearRingCrown.HELD_TURN_MAX_AGE_MS + 50)
        val screen = Recorder()
        WearRingCrown.add(screen, nowUptime = 100L + WearRingCrown.HELD_TURN_MAX_AGE_MS + 60)
        assertEquals(listOf(10f to 100L + WearRingCrown.HELD_TURN_MAX_AGE_MS + 50), screen.turns)
        WearRingCrown.remove(screen)
    }
}
