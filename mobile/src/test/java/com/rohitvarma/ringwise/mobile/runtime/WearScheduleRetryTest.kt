package com.rohitvarma.ringwise.mobile.runtime

import com.rohitvarma.ringwise.mobile.runtime.WearScheduleRetry.Armed
import com.rohitvarma.ringwise.mobile.runtime.WearScheduleRetry.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class WearScheduleRetryTest {
    @Test
    fun theArmedRetryRunsAndBooksTheNextFirst() {
        assertEquals(Decision.Run(Armed(4, 1)), WearScheduleRetry.decide(Armed(4, 0), Armed(4, 0), retries = 3))
        assertEquals(Decision.Run(Armed(4, 2)), WearScheduleRetry.decide(Armed(4, 1), Armed(4, 1), retries = 3))
    }

    @Test
    fun theLastRetryRunsWithNothingAfterIt() {
        assertEquals(Decision.Run(null), WearScheduleRetry.decide(Armed(4, 2), Armed(4, 2), retries = 3))
    }

    @Test
    fun aRetryFromAnOlderCycleDoesNothing() {
        assertEquals(Decision.Ignore, WearScheduleRetry.decide(Armed(5, 0), Armed(4, 0)))
        assertEquals(Decision.Ignore, WearScheduleRetry.decide(Armed(5, 0), Armed(4, 2)))
    }

    @Test
    fun aRetryAlreadyReplacedInItsCycleDoesNothing() {
        assertEquals(Decision.Ignore, WearScheduleRetry.decide(Armed(4, 2), Armed(4, 1)))
    }

    private class MemoryStore : WearScheduleRetry.Store {
        override var lastGeneration = 0L
        override var armed: Armed? = null
    }

    @Test
    fun aCycleStartedAfterAClearNeverReusesANumber() {
        // The counter bug: a cleared cycle used to restart numbering at 1, so a retry still in
        // flight from the old cycle could be taken for the new one.
        val book = WearScheduleRetry.Book(MemoryStore(), retries = 3)
        val first = book.startCycle()
        book.clear()
        val second = book.startCycle()
        assertEquals(Armed(1, 0), first)
        assertEquals(Armed(2, 0), second)
        assertEquals(Decision.Ignore, book.begin(first))
        assertEquals(Decision.Run(Armed(2, 1)), book.begin(second))
    }

    @Test
    fun aRetryStoresItsSuccessorBeforeAnyOfItsWork() {
        val store = MemoryStore()
        val book = WearScheduleRetry.Book(store, retries = 3)
        val armed = book.startCycle()
        book.begin(armed)
        // Were the retry cut short here, the successor is what a restart finds.
        assertEquals(Armed(1, 1), store.armed)
        assertEquals(Decision.Ignore, book.begin(armed))
    }

    @Test
    fun aClearedCycleIgnoresItsOwnLateRetry() {
        val book = WearScheduleRetry.Book(MemoryStore(), retries = 3)
        val armed = book.startCycle()
        book.clear()
        assertEquals(Decision.Ignore, book.begin(armed))
    }

    @Test
    fun aRetryWithNothingArmedDoesNothing() {
        // The cycle was cleared by a send that went through, or ran out.
        assertEquals(Decision.Ignore, WearScheduleRetry.decide(null, Armed(4, 0)))
    }
}
