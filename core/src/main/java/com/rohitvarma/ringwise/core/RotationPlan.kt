package com.rohitvarma.ringwise.core

/**
 * A repeating sequence of messages or instructions attached to one alarm.
 *
 * For example, a daily alarm can rotate between "Vacuum upstairs" and
 * "Vacuum downstairs" without requiring two independently managed alarms.
 * The persisted alarm owns the current rotation position; each generated
 * occurrence snapshots its selected step so snoozing and device sync cannot
 * accidentally change the instruction that is already ringing.
 */
data class RotationPlan(
    val steps: List<RotationStep>,
    val advanceMode: RotationAdvanceMode = RotationAdvanceMode.EACH_OCCURRENCE,
) {
    val cycleLength: Long = steps.sumOf { it.repeatCount.toLong() }

    init {
        require(steps.size >= 2) { "A rotation plan needs at least two steps" }
        require(steps.map(RotationStep::id).distinct().size == steps.size) {
            "Rotation step IDs must be unique"
        }
    }

    /**
     * Returns the step for a zero-based rotation [position]. Positions count
     * occurrence slots rather than list indices so a step may repeat multiple
     * times before the plan advances.
     */
    fun stepAt(position: Long): RotationStep {
        require(position >= 0) { "Rotation position cannot be negative" }
        var slot = position % cycleLength
        for (step in steps) {
            if (slot < step.repeatCount.toLong()) return step
            slot -= step.repeatCount.toLong()
        }
        error("Rotation plan has no step for position $position")
    }
}

data class RotationStep(
    val id: String,
    val title: String,
    val details: String? = null,
    val repeatCount: Int = 1,
) {
    init {
        require(id.isNotBlank()) { "Rotation step ID cannot be blank" }
        require(title.isNotBlank()) { "Rotation step title cannot be blank" }
        require(repeatCount > 0) { "Rotation step repeat count must be positive" }
    }
}

/** Controls which event moves the alarm's persisted rotation cursor. */
enum class RotationAdvanceMode {
    /** Advance for every generated schedule occurrence, whether completed or missed. */
    EACH_OCCURRENCE,

    /** Keep the same step until the user explicitly confirms the task is complete. */
    ON_CONFIRMED_COMPLETION,

    /** Advance only from an explicit user action. */
    MANUAL,
}
