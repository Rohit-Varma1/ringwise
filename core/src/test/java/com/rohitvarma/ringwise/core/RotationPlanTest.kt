package com.rohitvarma.ringwise.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RotationPlanTest {
    @Test
    fun twoSteps_alternateForeverAsOneAlarm() {
        val upstairs = RotationStep(
            id = "vacuum-up",
            title = "Vacuum upstairs",
        )
        val downstairs = RotationStep(
            id = "vacuum-down",
            title = "Vacuum downstairs",
        )
        val plan = RotationPlan(listOf(upstairs, downstairs))

        assertEquals(upstairs, plan.stepAt(0))
        assertEquals(downstairs, plan.stepAt(1))
        assertEquals(upstairs, plan.stepAt(2))
        assertEquals(downstairs, plan.stepAt(101))
    }

    @Test
    fun repeatCount_keepsAStepForMultipleOccurrences() {
        val shortRun = RotationStep(
            id = "short",
            title = "Short run",
            repeatCount = 2,
        )
        val longRun = RotationStep(
            id = "long",
            title = "Long run",
        )
        val plan = RotationPlan(listOf(shortRun, longRun))

        assertEquals(3L, plan.cycleLength)
        assertEquals(shortRun, plan.stepAt(0))
        assertEquals(shortRun, plan.stepAt(1))
        assertEquals(longRun, plan.stepAt(2))
        assertEquals(shortRun, plan.stepAt(3))
    }

    @Test
    fun completionMode_isAvailableForTaskBasedRotations() {
        val plan = RotationPlan(
            steps = listOf(
                RotationStep("a", "First instruction"),
                RotationStep("b", "Second instruction"),
            ),
            advanceMode = RotationAdvanceMode.ON_CONFIRMED_COMPLETION,
        )

        assertEquals(RotationAdvanceMode.ON_CONFIRMED_COMPLETION, plan.advanceMode)
    }

    @Test
    fun duplicateStepIds_areRejectedForSafeSync() {
        assertThrows(IllegalArgumentException::class.java) {
            RotationPlan(
                steps = listOf(
                    RotationStep("same-id", "First"),
                    RotationStep("same-id", "Second"),
                ),
            )
        }
    }
}
