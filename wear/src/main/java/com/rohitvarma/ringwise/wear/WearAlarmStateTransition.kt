package com.rohitvarma.ringwise.wear

/** Serializes local ring starts with phone clears so neither can overtake the other. */
internal object WearAlarmStateTransition {
    fun <T> run(block: () -> T): T = synchronized(this, block)
}
