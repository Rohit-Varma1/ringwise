package com.rohitvarma.ringwise.mobile.runtime

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.mobile.MainActivity
import java.time.Clock

class AndroidExactAlarmScheduler(
    private val context: Context,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun canScheduleExactAlarms(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()

    @SuppressLint("ScheduleExactAlarm")
    fun schedule(occurrence: AlarmOccurrence): Boolean {
        if (!canScheduleExactAlarms()) return false
        val triggerAt = maxOf(occurrence.effectiveAt.toEpochMilli(), clock.millis() + 1_000L)
        return try {
            alarmManager.setAlarmClock(
                AlarmManager.AlarmClockInfo(triggerAt, showAlarmIntent()),
                requireNotNull(fireIntent(occurrence)),
            )
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancel() {
        fireIntent(null, PendingIntent.FLAG_NO_CREATE)?.let(alarmManager::cancel)
    }

    private fun fireIntent(
        occurrence: AlarmOccurrence?,
        lookupFlag: Int = PendingIntent.FLAG_UPDATE_CURRENT,
    ): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = AlarmReceiver.ACTION_FIRE
            occurrence?.let {
                putExtra(AlarmIntents.EXTRA_OCCURRENCE_ID, it.id)
                putExtra(
                    AlarmIntents.EXTRA_EXPECTED_UPDATED_AT,
                    it.updatedAt.toEpochMilli(),
                )
            }
        }
        return PendingIntent.getBroadcast(
            context,
            FIRE_REQUEST_CODE,
            intent,
            lookupFlag or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun showAlarmIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        SHOW_REQUEST_CODE,
        Intent(context, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        ),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val FIRE_REQUEST_CODE = 41_001
        private const val SHOW_REQUEST_CODE = 41_002
    }
}
