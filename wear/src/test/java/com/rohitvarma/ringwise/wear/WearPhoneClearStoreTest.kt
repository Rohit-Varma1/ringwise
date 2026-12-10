package com.rohitvarma.ringwise.wear

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearPhoneClearStoreTest {
    @Test
    fun `phone clear blocks the exact ringing version`() {
        assertTrue(phoneClearBlocksState(2_000L, 2_000L))
    }

    @Test
    fun `phone clear blocks an older late duplicate`() {
        assertTrue(phoneClearBlocksState(2_000L, 1_900L))
    }

    @Test
    fun `phone clear allows a newer snoozed version of the same occurrence`() {
        assertFalse(phoneClearBlocksState(2_000L, 2_001L))
    }

    @Test
    fun `phone clear blocks a legacy candidate without version identity`() {
        assertTrue(phoneClearBlocksState(2_000L, Long.MIN_VALUE))
    }

    @Test
    fun `legacy clear without version identity cannot suppress an alarm`() {
        assertFalse(phoneClearBlocksState(Long.MIN_VALUE, 2_000L))
    }
}
