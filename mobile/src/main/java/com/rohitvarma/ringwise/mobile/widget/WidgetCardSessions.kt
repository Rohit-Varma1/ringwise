package com.rohitvarma.ringwise.mobile.widget

import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import android.app.Activity
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.mobile.data.AlarmEntityMapper
import com.rohitvarma.ringwise.mobile.data.ReliabilityEventType
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.runtime.UpcomingAlarmController
import com.rohitvarma.ringwise.mobile.runtime.planExactOccurrenceToSkip
import com.rohitvarma.ringwise.mobile.runtime.scheduleFingerprint
import kotlinx.coroutines.runBlocking
import java.time.Instant

/** Durable presentation state. Schedule changes remain immediate; only the displayed slots hold. */
internal object WidgetCardSessions {
    const val HOST_SESSION_ID = "com.rohitvarma.ringwise.option.WIDGET_SESSION_ID"
    const val HOST_VISIBLE = "com.rohitvarma.ringwise.option.WIDGET_HOST_VISIBLE"
    const val HOST_SESSION_PREFS = "ringwise_widget_host_sessions"
    private const val PREFS = "ringwise_widget_card_sessions"
    private const val UNDO_SETTLE_MILLIS = 400L

    /**
     * Upcoming alarms a widget holds: ten pages in tap-to-flip at two per page. Each card carries
     * small bitmaps and the whole collection travels in one binder update (about 1 MB), so this
     * stays bounded rather than listing every alarm.
     */
    const val CARD_LIMIT = 20

    /** How far a just-moved alarm is looked for beyond [CARD_LIMIT]. */
    private const val FOCUS_SCAN_LIMIT = 80
    @Volatile private var appVisible = false

    fun initialize(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        if (prefs.getInt("boot", -2) != boot ||
            !context.getSystemService(PowerManager::class.java).isInteractive
        ) {
            prefs.edit().clear().putInt("boot", boot).apply()
        }
        ContextCompat.registerReceiver(context, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) {
                    endAll(context)
                    RingwiseWidgetUpdater.updateAllWidgets(context)
                } else {
                    val pending = goAsync()
                    WidgetCountdownRefresh.refresh(context).invokeOnCompletion { pending.finish() }
                }
            }
        }, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        WidgetCountdownRefresh.ensureScheduled(context)
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                private var started = 0
                override fun onActivityStarted(activity: Activity) {
                    started += 1
                    appVisible = true
                    if (started == 1) endAll(context)
                }
                override fun onActivityStopped(activity: Activity) {
                    started -= 1
                    appVisible = started > 0
                    if (!appVisible) RingwiseWidgetUpdater.updateAllWidgets(context)
                }
                override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    @Synchronized
    fun beginInteraction(context: Context, widgetId: Int) {
        if (widgetId < 0) return
        val now = System.currentTimeMillis()
        val current = read(context, widgetId)
        if (current.hasExpired(now)) {
            end(context, widgetId)
            return
        }
        val session = current.beginInteraction(now, WidgetPreferences(context).load(widgetId).undoSeconds)
        write(context, widgetId, session)
        WidgetHomeSessionExpiry.schedule(context, widgetId, session.expiresAtMillis)
        RingwiseWidgetUpdater.cancelFlipReturn(context, widgetId)
    }

    @Synchronized
    fun expireHomeSession(context: Context, widgetId: Int): Boolean {
        if (!read(context, widgetId).hasExpired(System.currentTimeMillis())) return false
        end(context, widgetId)
        return true
    }

    @Synchronized
    fun recordRotatingSkip(context: Context, widgetId: Int, previousRevision: Long, skipped: AlarmOccurrence) {
        if (skipped.alarmRevision == previousRevision) return
        val session = read(context, widgetId)
        if (!session.held) return
        write(context, widgetId, session.copy(cards = session.cards.map { card ->
            if (card.alarmId == skipped.alarmId && card.actionRevision == previousRevision &&
                card.scheduledAt == skipped.scheduledAt.toEpochMilli()) {
                card.copy(occurrenceId = skipped.id, actionRevision = skipped.alarmRevision,
                    status = WidgetCardStatus.SKIPPED)
            } else card
        }))
        RingwiseWidgetUpdater.updateAllWidgets(context)
    }

    @Synchronized
    fun end(context: Context, widgetId: Int) {
        WidgetHomeSessionExpiry.cancel(context, widgetId)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove("widget_$widgetId").apply()
        WidgetAdjustPickerState.close(widgetId)
        WidgetPreferences(context).setPageIndex(widgetId, 0)
    }

    @Synchronized
    fun endAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.all.keys.filter { it.startsWith("widget_") }.forEach { key ->
            key.removePrefix("widget_").toIntOrNull()?.let { end(context, it) }
        }
    }

    /**
     * Later open/close must not re-plan every saved alarm and re-read every held occurrence.
     * Reuse the last rendered identities/statuses; real alarm mutations still go through load().
     * Missing/expired sessions and newly due cards fall back to the normal refresh.
     */
    @Synchronized
    fun loadForPresentation(context: Context, widgetId: Int): List<WidgetAlarmCard> {
        val session = read(context, widgetId)
        val held = session.cardsForPresentation(System.currentTimeMillis(), homeScreen = !isEmbeddedHost(context, widgetId))
            ?: return load(context, widgetId)
        return runBlocking { withDoneMoments(context, held) }
    }

    /**
     * A ringing alarm, then the brief moment after it is dismissed, lead the list. Both are
     * presentation-only and never held, so the alarm never vanishes and reappears.
     */
    private suspend fun withDoneMoments(
        context: Context,
        cards: List<WidgetAlarmCard>,
    ): List<WidgetAlarmCard> {
        val now = System.currentTimeMillis()
        // Refresh the moment the next alarm is due so its card turns to Ringing right away
        // instead of showing a live countdown running past zero until a later refresh.
        cards.firstOrNull { it.status == WidgetCardStatus.ACTIVE }?.effectiveAt
            ?.let { it - now }
            ?.takeIf { it in 0..WidgetProximityStyle.LIVE_COUNTDOWN_MINUTES * 60_000L }
            ?.let { RingwiseWidgetUpdater.refreshAllAfter(context, it + 1_000L, tag = "ring-start") }
        val database = AlarmRuntime.database(context)
        val recent = runCatching {
            database.reliabilityEventDao().recentOfType(
                ReliabilityEventType.DISMISSED.name, now - WidgetDoneMoments.WINDOW_MILLIS, limit = 10,
            )
        }.getOrDefault(emptyList())
        val ringingRows = runCatching {
            database.occurrenceDao().getAllActive()
                .filter { it.state == OccurrenceState.RINGING.name }
                .mapNotNull { occurrence ->
                    val alarm = database.alarmDao().getById(occurrence.alarmId) ?: return@mapNotNull null
                    WidgetDoneMoments.RingingOccurrence(
                        occurrenceId = occurrence.id,
                        alarmId = occurrence.alarmId,
                        scheduledAt = occurrence.scheduledAtEpochMilli,
                        effectiveAt = occurrence.adjustedAtEpochMilli ?: occurrence.scheduledAtEpochMilli,
                        label = alarm.alarm.label,
                    )
                }
        }.getOrDefault(emptyList())
        if (recent.isEmpty() && ringingRows.isEmpty()) return cards
        // Remove the card exactly when its moment ends rather than on the next minute tick.
        WidgetDoneMoments.millisUntilExpiry(recent, now)?.let {
            RingwiseWidgetUpdater.refreshAllAfter(context, it, tag = "done-moment")
        }
        val upcomingIds = cards.mapTo(mutableSetOf(), WidgetAlarmCard::occurrenceId)
        val done = WidgetDoneMoments.select(recent, now, upcomingOccurrenceIds = upcomingIds)
        val ringing = WidgetDoneMoments.ringing(ringingRows,
            doneOccurrenceIds = done.mapTo(upcomingIds.toMutableSet(), WidgetAlarmCard::occurrenceId))
        return ringing + done + cards
    }

    fun isHostVisible(context: Context, widgetId: Int): Boolean {
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(widgetId)
        val embedded = options.getBoolean(WidgetHeightPolicy.FREEFORM_HOST_OPTION, false) ||
            context.getSharedPreferences(HOST_SESSION_PREFS, Context.MODE_PRIVATE)
                .contains("widget_$widgetId")
        return if (embedded) options.getBoolean(HOST_VISIBLE, false) else !appVisible
    }

    /** True in GestureControl's panel, which holds its cards until the visit ends. */
    fun isEmbeddedHost(context: Context, widgetId: Int): Boolean =
        AppWidgetManager.getInstance(context).getAppWidgetOptions(widgetId)
            .getBoolean(WidgetHeightPolicy.FREEFORM_HOST_OPTION, false) ||
            context.getSharedPreferences(HOST_SESSION_PREFS, Context.MODE_PRIVATE).contains("widget_$widgetId")

    /** True once no held slots are waiting to let go, so cards sit in their time order. */
    fun isSettled(context: Context, widgetId: Int): Boolean = read(context, widgetId).expiresAtMillis == 0L

    /** Synchronized with begin/end so a late database read cannot replace a newly held list. */
    @Synchronized
    fun load(context: Context, widgetId: Int): List<WidgetAlarmCard> = runBlocking {
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(widgetId)
        val freeformHost = options.getBoolean(WidgetHeightPolicy.FREEFORM_HOST_OPTION, false)
        // Android can restore only standard widget options after a framework restart. The panel
        // sends its custom options again when opened; remember its identity during that gap.
        val embeddedHost = freeformHost || context.getSharedPreferences(HOST_SESSION_PREFS,
            Context.MODE_PRIVATE).contains("widget_$widgetId")
        val hostVisible = if (embeddedHost) {
            options.getBoolean(HOST_VISIBLE, true)
        } else !appVisible
        val canHold = hostVisible && context.getSystemService(PowerManager::class.java).isInteractive
        val session = if (canHold) read(context, widgetId) else WidgetCardSession()
        val database = AlarmRuntime.database(context)
        val controller = UpcomingAlarmController(context, database)
        // A just-moved alarm stays in the list even past the limit, so the widget can follow it.
        val fresh = WidgetMoveFocus.withFocus(widgetId,
            controller.load(limit = CARD_LIMIT).map(WidgetAlarmCard::from), limit = CARD_LIMIT) {
            controller.load(limit = FOCUS_SCAN_LIMIT).map(WidgetAlarmCard::from)
        }
        val now = Instant.now()
        val deletedAlarmIds = mutableSetOf<String>()
        val refreshedHeld = if (session.held) session.cards.map { card ->
            val alarmEntity = database.alarmDao().getById(card.alarmId)
            if (alarmEntity == null) {
                // A missing occurrence can be transient, but a missing alarm record means the
                // whole alarm was deleted. Remove all of its held occurrences during refresh.
                deletedAlarmIds += card.alarmId
                return@map card.copy(status = WidgetCardStatus.UNAVAILABLE)
            }
            val alarm = AlarmEntityMapper.toDomain(alarmEntity)
            if (!alarm.enabled || alarm.revision != card.actionRevision) {
                return@map card.copy(status = WidgetCardStatus.UNAVAILABLE)
            }
            val nextScheduledAt = NextOccurrenceCalculator.nextAfter(alarm.schedule,
                Instant.ofEpochMilli(card.scheduledAt))?.toEpochMilli()
            val occurrence = database.occurrenceDao().getById(card.occurrenceId)
            if (occurrence != null) {
                val effective = occurrence.adjustedAtEpochMilli ?: occurrence.scheduledAtEpochMilli
                val status = when {
                    effective <= now.toEpochMilli() -> WidgetCardStatus.UNAVAILABLE
                    occurrence.state == OccurrenceState.SKIPPED.name -> WidgetCardStatus.SKIPPED
                    occurrence.state in setOf("SCHEDULED", "QUEUED", "SNOOZED") -> WidgetCardStatus.ACTIVE
                    else -> WidgetCardStatus.UNAVAILABLE
                }
                card.copy(effectiveAt = effective, status = status, nextScheduledAt = nextScheduledAt)
            } else {
                val adjustment = database.occurrenceAdjustmentDao().get(card.alarmId, card.scheduledAt)
                    ?.takeIf { it.scheduleFingerprint == scheduleFingerprint(alarm) }
                val planned = planExactOccurrenceToSkip(
                    alarm, Instant.ofEpochMilli(card.scheduledAt), now, emptySet(),
                    adjustment?.adjustedAtEpochMilli?.let(Instant::ofEpochMilli),
                )
                card.copy(
                    effectiveAt = planned?.effectiveAt?.toEpochMilli() ?: card.effectiveAt,
                    status = if (planned != null) WidgetCardStatus.ACTIVE else WidgetCardStatus.UNAVAILABLE,
                    nextScheduledAt = nextScheduledAt,
                )
            }
        } else emptyList()
        val refreshed = session.refresh(fresh, refreshedHeld, homeScreen = !embeddedHost,
            nowMillis = now.toEpochMilli(), undoSeconds = WidgetPreferences(context).load(widgetId).undoSeconds,
            deletedAlarmIds = deletedAlarmIds)
        if (session.hasExpired(now.toEpochMilli()) && !embeddedHost) {
            WidgetAdjustPickerState.close(widgetId)
            WidgetPreferences(context).setPageIndex(widgetId, 0)
        }
        WidgetHomeSessionExpiry.schedule(context, widgetId, refreshed.expiresAtMillis)
        if (refreshed.expiresAtMillis > 0L) {
            // A slow refresh can read Undo before the deadline and draw it after. The expiry
            // callback then finds nothing to expire, so book a refresh just past the deadline too;
            // refreshes run in order, so it lands after any stale one still in flight.
            RingwiseWidgetUpdater.refreshAllAfter(context,
                (refreshed.expiresAtMillis - now.toEpochMilli()).coerceAtLeast(0L) + UNDO_SETTLE_MILLIS,
                tag = "undo-expiry-$widgetId")
        }
        val stored = refreshed.copy(held = canHold && refreshed.cards.isNotEmpty())
            .also { write(context, widgetId, it) }
        withDoneMoments(context, stored.cards)
    }

    /** When a home-screen widget's skipped cards move on; null in a panel, which holds them until it closes. */
    fun undoDeadline(context: Context, widgetId: Int): Long? = read(context, widgetId).expiresAtMillis.takeIf { it > 0L }

    private fun read(context: Context, widgetId: Int): WidgetCardSession =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("widget_$widgetId", null)
            ?.let { runCatching { WidgetCardSession.decode(it) }.getOrNull() } ?: WidgetCardSession()

    private fun write(context: Context, widgetId: Int, session: WidgetCardSession) {
        // apply updates the in-process preferences atomically before returning, then persists to disk.
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("widget_$widgetId", session.encode()).apply()
    }
}
