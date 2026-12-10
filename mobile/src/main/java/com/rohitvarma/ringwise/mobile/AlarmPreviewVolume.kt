package com.rohitvarma.ringwise.mobile

/** Keeps the pre-preview volume across slider updates, without undoing a later volume-key change. */
internal class AlarmPreviewVolume(
    private val read: () -> Int,
    private val write: (Int) -> Unit,
) {
    private var original: Int? = null
    private var applied: Int? = null

    fun apply(index: Int) {
        if (original == null) original = read()
        write(index)
        // Android can clamp to a higher minimum than the requested index.
        applied = read()
    }

    fun restore() {
        val previous = original
        val last = applied
        original = null
        applied = null
        if (previous != null && last != null && read() == last) write(previous)
    }
}
