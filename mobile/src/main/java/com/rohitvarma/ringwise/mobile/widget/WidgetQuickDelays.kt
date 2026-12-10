package com.rohitvarma.ringwise.mobile.widget

import android.content.Context
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import kotlinx.coroutines.runBlocking

/**
 * Up Next's quick "later" chip offers each alarm's own habit: the later move used most often for
 * that alarm in the last [WINDOW_DAYS] days, once it has been used at least [MIN_USES] times.
 * Alarms without a habit keep the configured quick delay. Some alarms lean to +30m while
 * wake-up and chores lean to +15m, so a single global value suits neither.
 */
internal object WidgetQuickDelays {
    const val WINDOW_DAYS = 30L
    const val MIN_USES = 3
    private const val EVENT_LIMIT = 5_000

    /** One recorded time adjustment, as the reliability history stores it. */
    data class Move(val alarmId: String, val detail: String?, val atEpochMilli: Long)

    /** Matches the history detail written for a later move, e.g. "Moved +30 min from upcoming queue". */
    private val LATER = Regex("""^Moved \+(\d+) min\b""")

    /** Alarm id to its habitual later delay in minutes. Ties go to the delay used most recently. */
    fun habits(moves: List<Move>): Map<String, Int> = moves
        .mapNotNull { move ->
            LATER.find(move.detail.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                ?.takeIf { it > 0 }
                ?.let { minutes -> move to minutes }
        }
        .groupBy { (move, _) -> move.alarmId }
        .mapNotNull { (alarmId, uses) ->
            uses.groupBy({ (_, minutes) -> minutes }, { (move, _) -> move.atEpochMilli })
                .filterValues { it.size >= MIN_USES }
                .maxWithOrNull(compareBy({ it.value.size }, { it.value.max() }))
                ?.let { alarmId to it.key }
        }
        .toMap()

    fun load(context: Context, nowMillis: Long = System.currentTimeMillis()): Map<String, Int> = runCatching {
        val events = runBlocking {
            AlarmRuntime.database(context).reliabilityEventDao().recentOfType(
                ReliabilityEventType.ADJUSTED.name, nowMillis - WINDOW_DAYS * 86_400_000L, EVENT_LIMIT,
            )
        }
        habits(events.map { Move(it.alarmId, it.detail, it.eventAtEpochMilli) })
    }.getOrDefault(emptyMap())
}
