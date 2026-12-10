package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetScenesTest {
    @Test fun aPillarStandsTallerTheSoonerItsAlarmIs() {
        val levels = listOf(0L, 10L, 60L, 138L, 360L, 720L).map(WidgetScenes::pillarLevel)
        assertEquals(1f, levels.first(), 0.001f)
        assertTrue(levels.zipWithNext().all { (sooner, later) -> sooner > later })
    }

    @Test fun anAlarmHalfADayOffOrMoreKeepsAStub() {
        assertEquals(0.22f, WidgetScenes.pillarLevel(720), 0.001f)
        assertEquals(0.22f, WidgetScenes.pillarLevel(3000), 0.001f)
    }

    @Test fun anOverdueAlarmStandsFull() {
        assertEquals(1f, WidgetScenes.pillarLevel(-5), 0.001f)
    }

    @Test fun theDesignsThatMoveWithTheHoursOfferThatSetting() {
        for (design in listOf(UpNextDesign.METRO, UpNextDesign.BLOCK)) {
            assertNotNull(design.name, design.artSpec?.hoursLabel)
        }
    }
}
