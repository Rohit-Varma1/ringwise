package com.rohitvarma.ringwise.mobile.runtime

import android.content.Context
import com.rohitvarma.ringwise.mobile.data.AlarmDatabase
import com.rohitvarma.ringwise.mobile.data.AlarmRepository
import com.rohitvarma.ringwise.mobile.data.AutomaticAlarmBackup
import com.rohitvarma.ringwise.mobile.data.InstallIdentity
import com.rohitvarma.ringwise.mobile.data.OccurrenceRepository
import com.rohitvarma.ringwise.mobile.sync.AutomaticSyncScheduler
import java.time.Clock

object AlarmRuntime {
    fun database(context: Context): AlarmDatabase = AlarmDatabase.getInstance(context)

    fun repository(context: Context, clock: Clock = Clock.systemUTC()): AlarmRepository {
        val applicationContext = context.applicationContext
        return AlarmRepository(
            dao = database(applicationContext).alarmDao(),
            occurrenceDao = database(applicationContext).occurrenceDao(),
            occurrenceAdjustmentDao = database(applicationContext).occurrenceAdjustmentDao(),
            syncDao = database(applicationContext).syncDao(),
            clock = clock,
            deviceId = InstallIdentity(applicationContext).id(),
            onChanged = {
                AutomaticAlarmBackup.writeSafely(applicationContext)
                AutomaticSyncScheduler.enqueueNow(applicationContext)
            },
        )
    }

    fun occurrenceRepository(context: Context): OccurrenceRepository =
        OccurrenceRepository(
            dao = database(context).occurrenceDao(),
            adjustmentDao = database(context).occurrenceAdjustmentDao(),
        )

    fun reliabilityHistory(context: Context): ReliabilityHistoryRecorder =
        ReliabilityHistoryRecorder(database(context))

    fun skipController(context: Context, clock: Clock = Clock.systemUTC()): AlarmSkipController =
        AlarmSkipController(
            context = context.applicationContext,
            database = database(context),
            clock = clock,
        )

    fun upcomingAlarmController(
        context: Context,
        clock: Clock = Clock.systemUTC(),
    ): UpcomingAlarmController = UpcomingAlarmController(
        context = context.applicationContext,
        database = database(context),
        clock = clock,
    )

    fun reconciler(context: Context, clock: Clock = Clock.systemUTC()): AlarmReconciler =
        AlarmReconciler(
            context = context.applicationContext,
            database = database(context),
            clock = clock,
        )
}
