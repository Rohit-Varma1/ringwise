package com.rohitvarma.ringwise.mobile.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.rohitvarma.ringwise.mobile.R
import com.rohitvarma.ringwise.mobile.runtime.AlarmRuntime
import com.rohitvarma.ringwise.mobile.tasks.GoogleTasksRefreshScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class WidgetActionReceiver : BroadcastReceiver() {

    private val receiverScope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val pendingResult = goAsync()
        // Android gives this process one widget tap at a time: the next waits until this one is
        // handed back. An action hands it back once its result is drawn and its alarm scheduling
        // is settled, so the tick on that result (see [finishUndo]) is not held up by the Wear
        // snapshot, the backup or a second redraw. Later calls do nothing, and it never throws.
        val handedBack = java.util.concurrent.atomic.AtomicBoolean()
        val handBack: () -> Unit = {
            if (handedBack.compareAndSet(false, true)) {
                runCatching { pendingResult.finish() }
                    .onFailure { android.util.Log.e("RingwiseWidget", "Handing a widget tap back failed", it) }
            }
        }
        // Only the tick may run beside an earlier action's remaining work. Everything else takes
        // its turn as it did when each tap was held to the very end, so an older redraw can never
        // undo a newer flip, look ahead or delay grid.
        val takesTurn = intent.action != ACTION_FINISH_UNDO
        android.util.Log.d(
            "RingwiseWidget",
            "receiver action=${intent.action} widget=" +
                "${intent.getIntExtra(EXTRA_APPWIDGET_ID, -1)} " +
                "alarm=${intent.getStringExtra(EXTRA_ALARM_ID)}",
        )

        receiverScope.launch {
            // A turn that never comes would end in Android blaming the app for a late broadcast.
            // The owner tells a turn won at the very moment the wait ran out from one not won.
            val turn = Any()
            if (takesTurn) kotlinx.coroutines.withTimeoutOrNull(TURN_WAIT_MILLIS) { turns.lock(turn) }
            val hasTurn = takesTurn && turns.holdsLock(turn)
            try {
                if (takesTurn && !hasTurn) {
                    android.util.Log.w("RingwiseWidget", "No turn for ${intent.action} after ${TURN_WAIT_MILLIS}ms")
                    // A tap is not run out of turn: it could be undone by the older work it did not
                    // wait for. Upkeep the system sends (a repair, a timed return or expiry) still
                    // runs, since dropping it would leave something stale and it changes no order.
                    if (intent.action !in UPKEEP_ACTIONS) {
                        showActionMessage(context, "Ringwise is still finishing the last change. Try again.")
                        return@launch
                    }
                }
                if (intent.action in setOf(ACTION_SKIP_OCCURRENCE, ACTION_UNDO_OCCURRENCE,
                        ACTION_ADJUST_ALARM, ACTION_UNDO_MOVE, ACTION_OPEN_ADJUST_PICKER, ACTION_SET_ADJUST_MODE, ACTION_TOGGLE_ALARM)) {
                    WidgetCardSessions.beginInteraction(context, intent.getIntExtra(EXTRA_APPWIDGET_ID, -1))
                }
                when (intent.action) {
                    ACTION_RECOVER_ACTION_FEEDBACK -> {
                        // The process may have died after committing the edit but before rescheduling
                        // the alarm. Repair scheduling and all widgets, not just the progress pill.
                        try {
                            AlarmRuntime.reconciler(context).reconcile()
                        } catch (error: Exception) {
                            android.util.Log.e("RingwiseWidget", "Widget action recovery failed", error)
                        } finally {
                            val widgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, -1)
                            val manager = AppWidgetManager.getInstance(context)
                            if (RingwiseWidgetKinds.isCollection(manager, widgetId)) {
                                RingwiseWidgetUpdater.updateWidget(context, manager, widgetId, isCompact = true).join()
                            }
                        }
                    }
                    ACTION_FLIP_RETURN -> RingwiseWidgetUpdater.returnToFirstPage(context,
                        intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID),
                        dueAt = intent.getLongExtra(EXTRA_RETURN_DUE_AT, 0L).takeIf { it > 0L })
                    // The first-page chip on a later page: back to the first alarm now.
                    ACTION_RETURN_FIRST -> RingwiseWidgetUpdater.flipToFirst(context,
                        intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID))
                    ACTION_EXPIRE_HOME_SESSION -> WidgetHomeSessionExpiry.expire(context,
                        intent.getIntExtra(EXTRA_APPWIDGET_ID, -1))
                    ACTION_FINISH_UNDO -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            // The redraw takes most of a second, so show the tap at once.
                            RingwiseWidgetUpdater.flashTapFeedback(context, appWidgetId)
                            finishUndo(context, appWidgetId)
                        }
                    }
                    ACTION_SKIP_OCCURRENCE, ACTION_UNDO_OCCURRENCE -> {
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        val scheduled = intent.getLongExtra(EXTRA_SCHEDULED_AT_EPOCH_MILLI, -1L)
                        val revision = intent.getLongExtra(EXTRA_ALARM_REVISION, -1L)
                        val widgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, -1)
                        if (alarmId != null && scheduled > 0 && revision >= 0) {
                            val skipping = intent.action == ACTION_SKIP_OCCURRENCE
                            var changed = false
                            withActionFeedback(context, widgetId, alarmId, scheduled,
                                if (skipping) WidgetPendingAction.SKIP else WidgetPendingAction.UNDO,
                                // Show the committed skip immediately; scheduling, the Wear snapshot
                                // and the backup (about a second) follow once the card has updated.
                                // The tap is handed back when scheduling is settled, not before.
                                // A skip's reschedule redraws once its Undo ends (the rim comes with
                                // the result); an Undo of it shows no tick, so redraws at once.
                                resultGlass = skipping,
                                afterVisible = {
                                    if (changed && skipping) RingwiseWidgetUpdater.holdingSkipRedraw(context, widgetId) {
                                        AlarmRuntime.reconciler(context).reconcile(onScheduleSettled = handBack)
                                    } else if (changed) {
                                        AlarmRuntime.reconciler(context).reconcile(onScheduleSettled = handBack)
                                    }
                                }) {
                                val controller = AlarmRuntime.skipController(context)
                                val instant = java.time.Instant.ofEpochMilli(scheduled)
                                val occurrence = if (skipping) {
                                    controller.skipOccurrence(alarmId, instant, revision, reconcile = false)
                                } else {
                                    controller.undoSkipOccurrence(alarmId, instant, revision, reconcile = false)
                                }
                                changed = occurrence != null
                                if (occurrence != null && skipping) {
                                    WidgetCardSessions.beginInteraction(context, widgetId)
                                    WidgetCardSessions.recordRotatingSkip(context, widgetId, revision, occurrence)
                                } else if (occurrence == null) {
                                    showActionMessage(context, "That occurrence is no longer available.")
                                }
                            }
                        }
                    }
                    ACTION_TOGGLE_ALARM -> {
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        if (alarmId != null) {
                            val enabled = intent.getBooleanExtra(EXTRA_ENABLED, false)
                            val repository = AlarmRuntime.repository(context)
                            repository.setEnabled(alarmId, enabled)
                            // reconcile() already refreshes every widget, so no separate update here.
                            AlarmRuntime.reconciler(context).reconcile()
                            GoogleTasksRefreshScheduler.enqueue(context, alarmId)
                        }
                    }
                    ACTION_REQUEST_SKIP_CONFIRM -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        val isCompact = intent.getBooleanExtra(EXTRA_IS_COMPACT, true)
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && alarmId != null) {
                            WidgetInlineConfirmState.requestConfirm(appWidgetId, alarmId, timeoutSeconds = 6)
                            val appWidgetManager = AppWidgetManager.getInstance(context)
                            RingwiseWidgetUpdater.updateWidget(context, appWidgetManager, appWidgetId, isCompact)

                            // Automatically revert back after 5 seconds if not confirmed
                            RingwiseWidgetUpdater.scheduleRevertInlineConfirm(
                                context = context.applicationContext,
                                appWidgetId = appWidgetId,
                                alarmId = alarmId,
                                isCompact = isCompact,
                                delayMillis = 5000L,
                            )
                        }
                    }
                    ACTION_CANCEL_SKIP_CONFIRM -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        val isCompact = intent.getBooleanExtra(EXTRA_IS_COMPACT, true)
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            WidgetInlineConfirmState.clear(appWidgetId)
                            val appWidgetManager = AppWidgetManager.getInstance(context)
                            RingwiseWidgetUpdater.updateWidget(context, appWidgetManager, appWidgetId, isCompact)
                        }
                    }
                    ACTION_SKIP_NEXT -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        if (alarmId != null) {
                            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                WidgetInlineConfirmState.clear(appWidgetId)
                                RingwiseWidgetUpdater.flashTapFeedback(context, appWidgetId)
                                // Arm Undo before the skip so the refresh that skipNext triggers
                                // already renders the Undo pill, saving a second widget render.
                                WidgetSkipUndoState.mark(appWidgetId, alarmId, WidgetPreferences(context).load(appWidgetId).undoSeconds)
                            }
                            val startedAt = android.os.SystemClock.elapsedRealtime()
                            // skipNext already reconciles and refreshes every widget, so running
                            // either again here just doubled the tap-to-feedback latency.
                            AlarmRuntime.skipController(context).skipNext(alarmId)
                            android.util.Log.d(
                                "RingwiseWidget",
                                "skip finished in ${android.os.SystemClock.elapsedRealtime() - startedAt}ms",
                            )

                            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                RingwiseWidgetUpdater.scheduleSkipUndoExpiry(
                                    context = context.applicationContext,
                                    appWidgetId = appWidgetId,
                                    delayMillis = WidgetUndoTiming.millis(WidgetPreferences(context).load(appWidgetId).undoSeconds),
                                )
                            }
                        }
                    }
                    ACTION_UNDO_SKIP -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        if (alarmId != null) {
                            if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                                WidgetSkipUndoState.clear(appWidgetId)
                                RingwiseWidgetUpdater.flashTapFeedback(context, appWidgetId)
                            }
                            // undoNextSkip reconciles and refreshes the widgets when it restores.
                            val restored = AlarmRuntime.skipController(context).undoNextSkip(alarmId)
                            if (restored == null) {
                                // Nothing left to restore: refresh once so the pill returns to Skip.
                                RingwiseWidgetUpdater.updateAllWidgets(context)
                            }
                            val message = if (restored != null) {
                                "Skip undone"
                            } else {
                                "Nothing left to undo"
                            }
                            kotlinx.coroutines.withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    ACTION_OPEN_ADJUST_PICKER, ACTION_SET_ADJUST_MODE -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        val scheduledAtEpochMilli = intent.getLongExtra(EXTRA_SCHEDULED_AT_EPOCH_MILLI, -1L)
                        val effectiveAtEpochMilli = intent.getLongExtra(EXTRA_EFFECTIVE_AT_EPOCH_MILLI, -1L)
                        if (
                            appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
                            alarmId != null &&
                            scheduledAtEpochMilli > 0L &&
                            effectiveAtEpochMilli > 0L
                        ) {
                            if (WidgetActionFeedback.state.isRunning(alarmId, scheduledAtEpochMilli)) return@launch
                            if (intent.action == ACTION_SET_ADJUST_MODE) {
                                val mode = intent.getStringExtra(EXTRA_ADJUST_MODE)?.let {
                                    runCatching { WidgetAdjustMode.valueOf(it) }.getOrNull()
                                } ?: return@launch
                                if (!WidgetAdjustPickerState.switchMode(appWidgetId, alarmId,
                                        scheduledAtEpochMilli, mode)) return@launch
                            } else {
                                WidgetAdjustPickerState.open(appWidgetId, alarmId, scheduledAtEpochMilli = scheduledAtEpochMilli)
                            }
                            RingwiseWidgetUpdater.showAdjustPicker(
                                context = context,
                                appWidgetId = appWidgetId,
                                alarmId = alarmId,
                                scheduledAtEpochMilli = scheduledAtEpochMilli,
                                effectiveAtEpochMilli = effectiveAtEpochMilli,
                                alarmRevision = intent.getLongExtra(EXTRA_ALARM_REVISION, -1L),
                                alarmLabel = intent.getStringExtra(EXTRA_ALARM_LABEL).orEmpty(),
                                nextScheduledAt = intent.getLongExtra(EXTRA_NEXT_SCHEDULED_AT_EPOCH_MILLI, -1L)
                                    .takeIf { it > 0L },
                                accentArgb = if (intent.hasExtra(EXTRA_ACCENT_ARGB)) {
                                    intent.getIntExtra(EXTRA_ACCENT_ARGB, 0)
                                } else {
                                    null
                                },
                            )

                            // Auto-close so a card tapped and then abandoned does not sit in picker mode.
                            val closeDelay = if (WidgetAdjustPickerState.mode(
                                    appWidgetId, alarmId, scheduledAtEpochMilli,
                                ) == WidgetAdjustMode.DELETE_CONFIRM
                            ) WidgetAdjustPickerState.DELETE_CONFIRM_AUTO_CLOSE_MILLIS
                            else WidgetAdjustPickerState.AUTO_CLOSE_MILLIS
                            RingwiseWidgetUpdater.scheduleAdjustPickerAutoClose(
                                context = context.applicationContext,
                                appWidgetId = appWidgetId,
                                alarmId = alarmId,
                                scheduledAtEpochMilli = scheduledAtEpochMilli,
                                delayMillis = closeDelay,
                            )
                        }
                    }
                    ACTION_DELETE_ALARM -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        val scheduledAt = intent.getLongExtra(EXTRA_SCHEDULED_AT_EPOCH_MILLI, -1L)
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID && alarmId != null &&
                            scheduledAt > 0L &&
                            WidgetAdjustPickerState.isOpen(appWidgetId, alarmId, scheduledAt) &&
                            WidgetAdjustPickerState.mode(appWidgetId, alarmId, scheduledAt) == WidgetAdjustMode.DELETE_CONFIRM &&
                            !WidgetActionFeedback.state.isRunning(alarmId, scheduledAt)
                        ) {
                            val operation = WidgetActionFeedback.state.begin(
                                appWidgetId, alarmId, scheduledAt, WidgetPendingAction.DELETE,
                                now = android.os.SystemClock.elapsedRealtime(),
                                recoveryMillis = WidgetActionFeedbackState.DELETE_RECOVERY_MILLIS,
                            ) ?: return@launch
                            try {
                                if (!WidgetAdjustPickerState.extendForPendingAction(
                                        appWidgetId, alarmId, scheduledAt,
                                    )) return@launch
                                WidgetActionRecovery.schedule(context, operation)
                                RingwiseWidgetUpdater.cancelAdjustPickerAutoClose(appWidgetId)
                                RingwiseWidgetUpdater.showAdjustPicker(
                                    context = context,
                                    appWidgetId = appWidgetId,
                                    alarmId = alarmId,
                                    scheduledAtEpochMilli = scheduledAt,
                                    effectiveAtEpochMilli = intent.getLongExtra(
                                        EXTRA_EFFECTIVE_AT_EPOCH_MILLI, scheduledAt,
                                    ),
                                    alarmRevision = intent.getLongExtra(EXTRA_ALARM_REVISION, -1L),
                                    accentArgb = if (intent.hasExtra(EXTRA_ACCENT_ARGB)) {
                                        intent.getIntExtra(EXTRA_ACCENT_ARGB, 0)
                                    } else null,
                                    alarmLabel = intent.getStringExtra(EXTRA_ALARM_LABEL).orEmpty(),
                                )
                                val result = AlarmRuntime.upcomingAlarmController(context).delete(alarmId)
                                if (!result.changed) RingwiseWidgetUpdater.updateAllWidgets(context)
                                showActionMessage(context, result.message)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                android.util.Log.e("RingwiseWidget", "Widget alarm deletion failed", error)
                                showActionMessage(context, "Alarm deletion failed. Please try again.")
                            } finally {
                                WidgetActionFeedback.state.finish(operation)
                                WidgetActionRecovery.cancel(context, operation)
                                if (WidgetAdjustPickerState.isOpen(appWidgetId, alarmId, scheduledAt) &&
                                    WidgetAdjustPickerState.mode(appWidgetId, alarmId, scheduledAt) ==
                                    WidgetAdjustMode.DELETE_CONFIRM
                                ) {
                                    WidgetAdjustPickerState.close(appWidgetId)
                                    runCatching {
                                        RingwiseWidgetUpdater.refreshActionFeedback(
                                            context, appWidgetId, reloadCards = true,
                                        )
                                    }.onFailure {
                                        android.util.Log.e("RingwiseWidget", "Delete feedback cleanup failed", it)
                                    }
                                }
                            }
                        }
                    }
                    ACTION_CLOSE_ADJUST_PICKER -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        val scheduledAt = intent.getLongExtra(EXTRA_SCHEDULED_AT_EPOCH_MILLI, -1L)
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
                            (alarmId == null || scheduledAt <= 0L ||
                                !WidgetActionFeedback.state.isRunning(alarmId, scheduledAt))
                        ) {
                            WidgetAdjustPickerState.close(appWidgetId)
                            RingwiseWidgetUpdater.hideAdjustPicker(context, appWidgetId)
                        }
                    }
                    ACTION_ADJUST_ALARM -> {
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        val scheduledAtEpochMilli = intent.getLongExtra(EXTRA_SCHEDULED_AT_EPOCH_MILLI, -1L)
                        val deltaMinutes = intent.getIntExtra(EXTRA_DELTA_MINUTES, 0)
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        if (alarmId != null && scheduledAtEpochMilli > 0L && deltaMinutes != 0) {
                            val kind = if (intent.getBooleanExtra(EXTRA_ADJUST_FROM_PICKER, false)) {
                                WidgetPendingAction.PICKER_ADJUST
                            } else WidgetPendingAction.QUICK_ADJUST
                            var moved = false
                            var redrawAfter = false
                            withActionFeedback(context, appWidgetId, alarmId, scheduledAtEpochMilli,
                                kind, deltaMinutes, onVisible = handBack,
                                showMoveResult = {
                                    redrawAfter = RingwiseWidgetUpdater.showMoveResult(context, appWidgetId, moved)
                                },
                                afterVisible = {
                                    if (redrawAfter) followMove(context, appWidgetId)
                                    // The move is drawn; now reschedule, sync the Watch and back up.
                                    if (moved) RingwiseWidgetUpdater.coveringMoveReschedule(context, appWidgetId) {
                                        AlarmRuntime.reconciler(context).reconcile()
                                    }
                                }) {
                                val result = AlarmRuntime.upcomingAlarmController(context).adjust(
                                    alarmId = alarmId,
                                    scheduledAtEpochMilli = scheduledAtEpochMilli,
                                    deltaMinutes = deltaMinutes,
                                    expectedRevision = intent.getLongExtra(EXTRA_ALARM_REVISION, -1L).takeIf { it >= 0 },
                                    reconcile = false,
                                )
                                if (result.changed && result.effectiveAtEpochMilli != null) {
                                    moved = true
                                    WidgetTimeChangeFeedback.mark(appWidgetId, alarmId,
                                        scheduledAtEpochMilli, result.effectiveAtEpochMilli)
                                    // Follow the alarm if the move carries it to another page.
                                    WidgetMoveFocus.mark(appWidgetId, alarmId, scheduledAtEpochMilli)
                                    // Offer Undo for this move alone; an earlier, kept move stays.
                                    WidgetMoveUndo.mark(appWidgetId, alarmId, scheduledAtEpochMilli,
                                        fromEffectiveAt = result.effectiveAtEpochMilli - deltaMinutes * 60_000L,
                                        toEffectiveAt = result.effectiveAtEpochMilli)
                                    RingwiseWidgetUpdater.scheduleMoveUndoExpiry(context, appWidgetId,
                                        WidgetMoveFocus.WINDOW_MILLIS)
                                }
                                showActionMessage(context, result.message)
                            }
                        }
                    }
                    ACTION_UNDO_MOVE -> {
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        val scheduledAtEpochMilli = intent.getLongExtra(EXTRA_SCHEDULED_AT_EPOCH_MILLI, -1L)
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        if (alarmId != null && scheduledAtEpochMilli > 0L) {
                            val move = WidgetMoveUndo.take(appWidgetId, alarmId, scheduledAtEpochMilli)
                            if (move == null) {
                                // The window passed between drawing Undo and the tap: put Skip back.
                                showActionMessage(context, "Nothing left to undo")
                                RingwiseWidgetUpdater.refreshActionFeedback(context, appWidgetId, reloadCards = true)
                                return@launch
                            }
                            var moved = false
                            var redrawAfter = false
                            withActionFeedback(context, appWidgetId, alarmId, scheduledAtEpochMilli,
                                WidgetPendingAction.UNDO, move.deltaMinutes, onVisible = handBack,
                                showMoveResult = {
                                    redrawAfter = RingwiseWidgetUpdater.showMoveResult(context, appWidgetId, moved)
                                },
                                afterVisible = {
                                    if (redrawAfter) followMove(context, appWidgetId)
                                    // The move is drawn; now reschedule, sync the Watch and back up.
                                    if (moved) RingwiseWidgetUpdater.coveringMoveReschedule(context, appWidgetId) {
                                        AlarmRuntime.reconciler(context).reconcile()
                                    }
                                }) {
                                // Step back to the time before this move only, and only if nothing
                                // else has changed the alarm since.
                                val result = AlarmRuntime.upcomingAlarmController(context).adjust(
                                    alarmId = alarmId,
                                    scheduledAtEpochMilli = scheduledAtEpochMilli,
                                    deltaMinutes = move.deltaMinutes,
                                    expectedRevision = intent.getLongExtra(EXTRA_ALARM_REVISION, -1L).takeIf { it >= 0 },
                                    expectedCurrentEpochMilli = move.toEffectiveAt,
                                    reconcile = false,
                                )
                                if (result.changed && result.effectiveAtEpochMilli != null) {
                                    moved = true
                                    WidgetTimeChangeFeedback.mark(appWidgetId, alarmId,
                                        scheduledAtEpochMilli, result.effectiveAtEpochMilli)
                                    // Follow it back to the page it came from.
                                    WidgetMoveFocus.mark(appWidgetId, alarmId, scheduledAtEpochMilli)
                                    showActionMessage(context, "Move undone")
                                } else {
                                    showActionMessage(context, result.message)
                                }
                            }
                        }
                    }
                    ACTION_RESTORE_ALARM -> {
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        val scheduledAtEpochMilli = intent.getLongExtra(EXTRA_SCHEDULED_AT_EPOCH_MILLI, -1L)
                        val controller = AlarmRuntime.upcomingAlarmController(context)
                        // restore() reconciles and refreshes widgets itself when it changes anything.
                        if (alarmId != null && scheduledAtEpochMilli > 0L) {
                            val result = controller.restore(alarmId, scheduledAtEpochMilli)
                            kotlinx.coroutines.withContext(Dispatchers.Main) {
                                android.widget.Toast.makeText(context, result.message, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        } else if (alarmId != null) {
                            val db = AlarmRuntime.database(context)
                            val active = db.occurrenceDao().getAllActive().filter { it.alarmId == alarmId && it.adjustedAtEpochMilli != null }
                            for (occ in active) {
                                controller.restore(alarmId, occ.scheduledAtEpochMilli)
                            }
                        } else {
                            val db = AlarmRuntime.database(context)
                            val activeWithAdjustments = db.occurrenceDao().getAllActive().filter { it.adjustedAtEpochMilli != null }
                            for (occ in activeWithAdjustments) {
                                controller.restore(occ.alarmId, occ.scheduledAtEpochMilli)
                            }
                        }
                    }
                    ACTION_PAGE_PREV -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            val prefs = WidgetPreferences(context)
                            val currentIndex = prefs.getPageIndex(appWidgetId)
                            val queueSize = intent.getIntExtra(EXTRA_QUEUE_SIZE, 1)
                            if (queueSize > 1) {
                                val safeCurrent = if (currentIndex in 0 until queueSize) currentIndex else 0
                                val newIndex = (safeCurrent - 1 + queueSize) % queueSize
                                prefs.setPageIndex(appWidgetId, newIndex)
                                val appWidgetManager = AppWidgetManager.getInstance(context)
                                val isCompact = intent.getBooleanExtra(EXTRA_IS_COMPACT, false)
                                RingwiseWidgetUpdater.updateWidget(context, appWidgetManager, appWidgetId, isCompact)
                            }
                        }
                    }
                    ACTION_PAGE_NEXT -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            val prefs = WidgetPreferences(context)
                            val currentIndex = prefs.getPageIndex(appWidgetId)
                            val queueSize = intent.getIntExtra(EXTRA_QUEUE_SIZE, 1)
                            if (queueSize > 1) {
                                val safeCurrent = if (currentIndex in 0 until queueSize) currentIndex else 0
                                val newIndex = (safeCurrent + 1) % queueSize
                                prefs.setPageIndex(appWidgetId, newIndex)
                                val appWidgetManager = AppWidgetManager.getInstance(context)
                                val isCompact = intent.getBooleanExtra(EXTRA_IS_COMPACT, false)
                                RingwiseWidgetUpdater.updateWidget(context, appWidgetManager, appWidgetId, isCompact)
                            }
                        }
                    }
                    ACTION_REFRESH_WIDGETS -> {
                        RingwiseWidgetUpdater.updateAllWidgets(context)
                    }
                    ACTION_OPEN_APP -> {
                        val alarmId = intent.getStringExtra(EXTRA_ALARM_ID)
                        android.util.Log.d("RingwiseWidget", "open app from widget alarm=$alarmId")
                        val mainIntent = if (alarmId != null) {
                            com.rohitvarma.ringwise.mobile.MainActivity.openAlarmIntent(context, alarmId)
                        } else {
                            Intent(context, com.rohitvarma.ringwise.mobile.MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            }
                        }
                        context.startActivity(mainIntent)
                    }
                    ACTION_OPEN_SETTINGS -> {
                        val appWidgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        val settingsIntent = Intent(context, WidgetConfigureActivity::class.java).apply {
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(settingsIntent)
                    }
                    ACTION_FLIP_NEXT -> {
                        val appWidgetId = intent.getIntExtra(EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                            val prefs = WidgetPreferences(context)
                            // The card was rendered from the current layout, so its fill-in intent is
                            // only valid while the widget is still in tap-to-flip mode.
                            val loaded = prefs.load(appWidgetId)
                            if (loaded.navigationMode == WidgetNavigationMode.TAP_FLIP) {
                                val target = intent.getIntExtra(EXTRA_TARGET_POSITION, 0)
                                android.util.Log.d(
                                    "RingwiseWidget",
                                    "flip next widget=$appWidgetId target=$target peek=${loaded.peekReturnSeconds}s",
                                )
                                RingwiseWidgetUpdater.flipTo(context, appWidgetId, target,
                                    returnMillis = loaded.peekReturnSeconds * 1000L)
                            } else {
                                android.util.Log.d("RingwiseWidget", "flip ignored widget=$appWidgetId mode=${loaded.navigationMode}")
                            }
                        }
                    }
                }
            } finally {
                if (hasTurn) turns.unlock(turn)
                handBack()
            }
        }
    }

    private suspend fun withActionFeedback(context: Context, widgetId: Int, alarmId: String,
        scheduledAt: Long, action: WidgetPendingAction, deltaMinutes: Int = 0,
        onVisible: () -> Unit = {},
        afterVisible: suspend () -> Unit = {},
        /** For a move: draws its result in place of the plain refresh (see [RingwiseWidgetUpdater.showMoveResult]). */
        showMoveResult: (() -> Unit)? = null,
        /** Repaint the rim with the result too, for an action that may change the next alarm. */
        resultGlass: Boolean = false,
        perform: suspend () -> Unit) {
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val operation = WidgetActionFeedback.state.begin(widgetId, alarmId, scheduledAt, action,
            deltaMinutes, startedAt) ?: return
        var completed = false
        try {
            if (showMoveResult != null) RingwiseWidgetUpdater.beginMove(context, widgetId)
            // Arm recovery before publishing a spinner. The callback survives provider process death.
            WidgetActionRecovery.schedule(context, operation)
            WidgetAdjustPickerState.close(widgetId)
            val setupAt = android.os.SystemClock.elapsedRealtime()
            RingwiseWidgetUpdater.showPendingFeedback(context, widgetId, alarmId, scheduledAt)
            val spinnerAt = android.os.SystemClock.elapsedRealtime()
            perform()
            android.util.Log.d("RingwiseWidget", "action=$action setup=${setupAt - startedAt}ms " +
                "spinner=${spinnerAt - setupAt}ms work=${android.os.SystemClock.elapsedRealtime() - spinnerAt}ms")
            completed = true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.e("RingwiseWidget", "Widget action failed: $action", error)
            // A write may have succeeded before reconciliation failed; do not claim it was undone.
            showActionMessage(context, "Couldn't confirm the update. Open Ringwise to check.")
        } finally {
            WidgetActionFeedback.state.finish(operation)
            // Reconciliation queues its own refresh asynchronously. Read committed state here so
            // completion cannot put the old Skip/clock back after removing the progress indicator.
            runCatching {
                if (showMoveResult != null) {
                    try {
                        showMoveResult()
                    } finally {
                        // Never leaves the widget's redraws skipped, even if drawing the result failed.
                        RingwiseWidgetUpdater.endMove(context, widgetId)
                    }
                } else {
                    RingwiseWidgetUpdater.refreshActionFeedback(context, widgetId, reloadCards = true,
                        refreshGlass = resultGlass && completed)
                }
                android.util.Log.d("RingwiseWidget", "action=$action visible in " +
                    "${android.os.SystemClock.elapsedRealtime() - startedAt}ms")
                if (completed) {
                    // Deferred work runs after the result is on screen. The recovery callback stays
                    // armed until it finishes, so an interruption still repairs scheduling.
                    // [onVisible] lets the next tap in. Only the tick runs beside this work; any
                    // other tap waits for its turn (see [onReceive]).
                    onVisible()
                    afterVisible()
                    WidgetActionRecovery.cancel(context, operation)
                }
            }.onFailure { android.util.Log.e("RingwiseWidget", "Action feedback cleanup failed", it) }
        }
    }

    /**
     * The move's own refresh ran inside adjust(), before the move was marked. Render once more so a
     * move that keeps its place settles now (the widget opens its page and starts its Undo window)
     * instead of waiting out [WidgetMoveFocus.WINDOW_MILLIS]; a held move settles when its slots let go.
     * Only when its result redraw could not do this in place: see [RingwiseWidgetUpdater.showMoveResult].
     */
    private suspend fun followMove(context: Context, appWidgetId: Int) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        RingwiseWidgetUpdater.updateWidget(context, AppWidgetManager.getInstance(context),
            appWidgetId, isCompact = true).join()
    }

    /**
     * The tick: while a home-screen card offers Undo, its Adjust chip shows a tick, and a tap on it
     * ends the wait. This gives up the Undo and shows the first alarm again at once. The skip or
     * move itself was applied by the first tap and is kept. Held cards let go as they would at the
     * deadline. A moved alarm is not followed to its new page: that would start a peek's wait, and
     * the tick is there to end the waiting.
     *
     * Every tick tap counts, however soon after the Undo was drawn. A rule that ignored taps in
     * the first 0.3 s dropped real ones: a tick can be on screen and tapped within 0.1 s.
     */
    private suspend fun finishUndo(context: Context, appWidgetId: Int) {
        WidgetMoveUndo.clear(appWidgetId)
        WidgetMoveFocus.consume(appWidgetId)
        WidgetCardSessions.end(context, appWidgetId)
        // Their Undo is gone, so their timed refreshes would only rebuild the card under a later
        // tap. Dropped now, before anything newer (a move the tick ran beside) books its own.
        RingwiseWidgetUpdater.cancelUndoExpiryRefreshes(appWidgetId)
        // From a later page the first alarm's card is already there to flip to.
        RingwiseWidgetUpdater.returnToFirstPage(context, appWidgetId)
        RingwiseWidgetUpdater.updateWidget(context, AppWidgetManager.getInstance(context),
            appWidgetId, isCompact = true).join()
        // A move's own follow-up redraw may have been part-way through and put its page back.
        RingwiseWidgetUpdater.returnToFirstPage(context, appWidgetId)
    }

    /**
     * Shows the message without waiting for it. Waiting held the result redraw back by up to a
     * second whenever the main thread was busy, while the message itself changes nothing drawn.
     */
    private fun showActionMessage(context: Context, message: String) {
        val appContext = context.applicationContext
        val postedAt = android.os.SystemClock.elapsedRealtime()
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.util.Log.d("RingwiseWidget", "message shown after " +
                "${android.os.SystemClock.elapsedRealtime() - postedAt}ms")
            android.widget.Toast.makeText(appContext, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        /** Held by every handler but the tick's, from its start to the end of its remaining work. */
        private val turns = kotlinx.coroutines.sync.Mutex()

        /**
         * How long a tap waits for an earlier action's remaining work before it is refused. That
         * work normally takes about a second; the Wear publish's wait is capped at five seconds,
         * but loading, the backup and redraws are not, and an earlier action may itself be waiting
         * for the alarm lock. Kept well inside the time Android allows a receiver.
         */
        private const val TURN_WAIT_MILLIS = 8_000L

        /** Sent by timers, not taps; these run even when their turn does not come. */
        private val UPKEEP_ACTIONS by lazy {
            setOf(ACTION_RECOVER_ACTION_FEEDBACK, ACTION_EXPIRE_HOME_SESSION, ACTION_FLIP_RETURN, ACTION_REFRESH_WIDGETS)
        }

        const val ACTION_RECOVER_ACTION_FEEDBACK = "com.rohitvarma.ringwise.widget.ACTION_RECOVER_ACTION_FEEDBACK"
        const val ACTION_EXPIRE_HOME_SESSION = "com.rohitvarma.ringwise.widget.ACTION_EXPIRE_HOME_SESSION"
        const val ACTION_FLIP_RETURN = "com.rohitvarma.ringwise.widget.ACTION_FLIP_RETURN"
        const val EXTRA_RETURN_DUE_AT = "com.rohitvarma.ringwise.widget.EXTRA_RETURN_DUE_AT"
        const val ACTION_FINISH_UNDO = "com.rohitvarma.ringwise.widget.ACTION_FINISH_UNDO"
        const val ACTION_RETURN_FIRST = "com.rohitvarma.ringwise.widget.ACTION_RETURN_FIRST"
        const val ACTION_TOGGLE_ALARM = "com.rohitvarma.ringwise.widget.ACTION_TOGGLE_ALARM"
        const val ACTION_REQUEST_SKIP_CONFIRM = "com.rohitvarma.ringwise.widget.ACTION_REQUEST_SKIP_CONFIRM"
        const val ACTION_CANCEL_SKIP_CONFIRM = "com.rohitvarma.ringwise.widget.ACTION_CANCEL_SKIP_CONFIRM"
        const val ACTION_CONFIRM_TOGGLE_OFF = "com.rohitvarma.ringwise.widget.ACTION_CONFIRM_TOGGLE_OFF"
        const val ACTION_CANCEL_TOGGLE_OFF = "com.rohitvarma.ringwise.widget.ACTION_CANCEL_TOGGLE_OFF"
        const val ACTION_SKIP_NEXT = "com.rohitvarma.ringwise.widget.ACTION_SKIP_NEXT"
        const val ACTION_ADJUST_ALARM = "com.rohitvarma.ringwise.widget.ACTION_ADJUST_ALARM"
        const val ACTION_OPEN_ADJUST_PICKER = "com.rohitvarma.ringwise.widget.ACTION_OPEN_ADJUST_PICKER"
        const val ACTION_SET_ADJUST_MODE = "com.rohitvarma.ringwise.widget.ACTION_SET_ADJUST_MODE"
        const val ACTION_CLOSE_ADJUST_PICKER = "com.rohitvarma.ringwise.widget.ACTION_CLOSE_ADJUST_PICKER"
        const val ACTION_DELETE_ALARM = "com.rohitvarma.ringwise.widget.ACTION_DELETE_ALARM"
        const val ACTION_RESTORE_ALARM = "com.rohitvarma.ringwise.widget.ACTION_RESTORE_ALARM"
        const val ACTION_PAGE_PREV = "com.rohitvarma.ringwise.widget.ACTION_PAGE_PREV"
        const val ACTION_PAGE_NEXT = "com.rohitvarma.ringwise.widget.ACTION_PAGE_NEXT"
        const val ACTION_REFRESH_WIDGETS = "com.rohitvarma.ringwise.widget.ACTION_REFRESH_WIDGETS"
        const val ACTION_OPEN_APP = "com.rohitvarma.ringwise.widget.ACTION_OPEN_APP"
        const val ACTION_OPEN_SETTINGS = "com.rohitvarma.ringwise.widget.ACTION_OPEN_SETTINGS"
        const val ACTION_FLIP_NEXT = "com.rohitvarma.ringwise.widget.ACTION_FLIP_NEXT"
        const val ACTION_UNDO_SKIP = "com.rohitvarma.ringwise.widget.ACTION_UNDO_SKIP"
        const val ACTION_SKIP_OCCURRENCE = "com.rohitvarma.ringwise.widget.ACTION_SKIP_OCCURRENCE"
        const val ACTION_UNDO_OCCURRENCE = "com.rohitvarma.ringwise.widget.ACTION_UNDO_OCCURRENCE"
        const val ACTION_UNDO_MOVE = "com.rohitvarma.ringwise.widget.ACTION_UNDO_MOVE"

        // Short keys: every page of the widget carries several of these intents in one update, which Android caps
        // (2026-11-01: long keys helped push it over and the widget froze after a tick). The widget id keeps its long
        // key because timers set by an earlier install still carry it.
        const val EXTRA_ALARM_ID = "aid"
        const val EXTRA_ALARM_REVISION = "rev"
        const val EXTRA_ENABLED = "on"
        const val EXTRA_APPWIDGET_ID = "extra_appwidget_id"
        const val EXTRA_IS_COMPACT = "cmp"
        const val EXTRA_SCHEDULED_AT_EPOCH_MILLI = "sch"
        const val EXTRA_EFFECTIVE_AT_EPOCH_MILLI = "eff"
        const val EXTRA_NEXT_SCHEDULED_AT_EPOCH_MILLI = "nxt"
        const val EXTRA_ACCENT_ARGB = "acc"
        const val EXTRA_ALARM_LABEL = "lbl"
        const val EXTRA_DELTA_MINUTES = "dm"
        const val EXTRA_ADJUST_FROM_PICKER = "pk"
        const val EXTRA_ADJUST_MODE = "am"
        const val EXTRA_QUEUE_SIZE = "qs"
        const val EXTRA_TARGET_POSITION = "tp"
    }
}
