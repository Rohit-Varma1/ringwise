package com.rohitvarma.ringwise.mobile.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetTimeChangeFeedbackTest {
    @Test fun feedbackCannotMoveToAnotherRowOrOldVersionOfTheTime() {
        WidgetTimeChangeFeedback.mark(710, "alarm", 1000, 2000, now = 10)
        assertTrue(WidgetTimeChangeFeedback.matches(710, "alarm", 1000, 2000, now = 11))
        assertFalse(WidgetTimeChangeFeedback.matches(711, "alarm", 1000, 2000, now = 11))
        assertFalse(WidgetTimeChangeFeedback.matches(710, "other", 1000, 2000, now = 11))
        assertFalse(WidgetTimeChangeFeedback.matches(710, "alarm", 3000, 2000, now = 11))
        assertFalse(WidgetTimeChangeFeedback.matches(710, "alarm", 1000, 2500, now = 11))
    }

    @Test fun rapidChangesReplaceTheOldTargetAndExpiredFeedbackCannotReplay() {
        WidgetTimeChangeFeedback.mark(712, "alarm", 1000, 2000, now = 10)
        WidgetTimeChangeFeedback.mark(712, "alarm", 1000, 3000, now = 20)
        assertFalse(WidgetTimeChangeFeedback.matches(712, "alarm", 1000, 2000, now = 21))
        assertTrue(WidgetTimeChangeFeedback.matches(712, "alarm", 1000, 3000, now = 2019))
        assertFalse(WidgetTimeChangeFeedback.matches(712, "alarm", 1000, 3000, now = 2020))
    }
}
