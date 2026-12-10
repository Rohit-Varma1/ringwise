package com.rohitvarma.ringwise.mobile.widget

internal object WidgetUndoTiming {
    const val DEFAULT_SECONDS = 8
    const val MIN_SECONDS = 2
    const val MAX_SECONDS = 15

    fun seconds(value: Int): Int = value.coerceIn(MIN_SECONDS, MAX_SECONDS)
    fun millis(value: Int): Long = seconds(value) * 1000L
}
