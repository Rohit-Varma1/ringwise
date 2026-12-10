package com.rohitvarma.ringwise.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek

class AmdroidArchiveReaderTest {
    @Test
    fun zeroFlagsAreSelectedDays_notTheirComplement() {
        val days = decodeAmdroidDays(listOf(0, 0, 1, 1, 1, 1, 1))

        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), days)
    }

    @Test
    fun sevenZeroFlagsMeanEveryDay() {
        assertEquals(DayOfWeek.entries.toSet(), decodeAmdroidDays(List(7) { 0 }))
    }
}
