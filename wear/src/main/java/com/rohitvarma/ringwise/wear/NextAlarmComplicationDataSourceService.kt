package com.rohitvarma.ringwise.wear

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.text.format.DateFormat
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationDataTimeline
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.TimeInterval
import androidx.wear.watchface.complications.datasource.TimelineEntry
import java.time.Instant

class NextAlarmComplicationDataSourceService : ComplicationDataSourceService() {
    override fun onComplicationRequest(
        request: ComplicationRequest,
        listener: ComplicationRequestListener,
    ) {
        WearOfflineScheduleStore.initialize(this)
        WearRingingStore.initialize(this)
        WearPendingCheckStore.initialize(this)
        WearNextAlarmSurfaceUpdater.initialize(this)
        WearPhoneConnectionMonitor.refresh(this)

        val schedule = WearOfflineScheduleStore.displaySnapshot(this)
        val ringing = WearRingingStore.state.value
        val use24Hour = DateFormat.is24HourFormat(this)
        val presentation = wearNextAlarmPresentation(
            occurrence = schedule.nextAlarm,
            ringing = ringing,
            connection = WearPhoneConnectionMonitor.state.value,
            hasOfflineBackup = schedule.offlineBackupOccurrence != null,
            exactAlarmReady = watchBackupExactAlarmReady(this),
            use24HourTime = use24Hour,
        )
        val tapAction = openRingwisePendingIntent()
        val icon = alarmIcon()
        val nextAlarmData = buildNextAlarmComplicationData(
            type = request.complicationType,
            presentation = presentation,
            tapAction = tapAction,
            icon = icon,
        )
        val now = System.currentTimeMillis()
        // A waiting "Have you done it?" (or missed alarm) takes the complication's place until it
        // is answered, so it is seen on the face and is one tap from its answer. A ring comes first.
        val plan = if (ringing == null) {
            wearCheckComplicationPlan(WearPendingCheckStore.waiting(this, now), now)
        } else {
            null
        }
        if (plan == null) {
            listener.onComplicationData(nextAlarmData)
            return
        }
        fun dataFor(cue: WearCheckCue?): ComplicationData = cue?.let {
            buildCheckComplicationData(request.complicationType, it, use24Hour, tapAction, icon)
        } ?: nextAlarmData
        if (plan.later.isEmpty()) {
            listener.onComplicationData(dataFor(plan.now))
        } else {
            // The question showing now is the plain content, so a watch face that ignores timed
            // entries still shows it. A face that honours them moves on by itself when the check
            // reaches the time it rings again, without the watch waking up; the last entry runs
            // for years, so the old question does not come back.
            listener.onComplicationDataTimeline(
                ComplicationDataTimeline(
                    dataFor(plan.now),
                    plan.later.map { step ->
                        TimelineEntry(
                            TimeInterval(
                                Instant.ofEpochMilli(step.fromEpochMilli),
                                Instant.ofEpochMilli(step.untilEpochMilli),
                            ),
                            dataFor(step.cue),
                        )
                    },
                ),
            )
        }
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData =
        buildNextAlarmComplicationData(
            type = type,
            presentation = WearNextAlarmPresentation(
                hasAlarm = true,
                time = "7:30 AM",
                compactTime = "7:30AM",
                title = "Morning alarm",
                date = "Tomorrow",
                deliveryStatus = "Phone connected · Watch backup armed",
                compactStatus = "Phone + Watch ready",
                backupReady = true,
                contentDescription = "Next alarm Morning alarm, tomorrow at 7:30 AM.",
            ),
            tapAction = openRingwisePendingIntent(),
            icon = alarmIcon(),
        )

    private fun openRingwisePendingIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        OPEN_RINGWISE_REQUEST_CODE,
        Intent(this, MainActivity::class.java).apply {
            action = MainActivity.ACTION_OPEN_FROM_COMPLICATION
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun alarmIcon(): MonochromaticImage = MonochromaticImage.Builder(
        Icon.createWithResource(this, R.drawable.ic_alarm_notification),
    ).build()

    private companion object {
        const val OPEN_RINGWISE_REQUEST_CODE = 5102
    }
}

internal fun buildNextAlarmComplicationData(
    type: ComplicationType,
    presentation: WearNextAlarmPresentation,
    tapAction: PendingIntent,
    icon: MonochromaticImage,
): ComplicationData {
    val contentDescription = complicationText(
        if (presentation.hasAlarm) {
            presentation.contentDescription
        } else {
            "No alarm is currently cached on this watch. ${presentation.deliveryStatus}."
        },
    )
    return when (type) {
        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
            text = complicationText(presentation.compactTime.lowercase()),
            contentDescription = contentDescription,
        )
            .setTitle(complicationText(if (presentation.hasAlarm) presentation.title else "Ringwise"))
            .setMonochromaticImage(icon)
            .setTapAction(tapAction)
            .build()

        ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
            text = complicationText(
                if (presentation.hasAlarm) {
                    "${presentation.time} · ${presentation.title}"
                } else {
                    "No cached alarm"
                },
            ),
            contentDescription = contentDescription,
        )
            .setTitle(complicationText(presentation.date))
            .setMonochromaticImage(icon)
            .setTapAction(tapAction)
            .build()

        ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(
            monochromaticImage = icon,
            contentDescription = contentDescription,
        )
            .setTapAction(tapAction)
            .build()

        else -> NoDataComplicationData()
    }
}

/** One waiting question as the complication shows it, with how many more are waiting behind it. */
internal data class WearCheckCue(val check: WearPendingCheck, val othersWaiting: Int)

/** What the complication shows from [fromEpochMilli] until [untilEpochMilli]; a null cue is the usual next alarm. */
internal data class WearCheckCueStep(val fromEpochMilli: Long, val untilEpochMilli: Long, val cue: WearCheckCue?)

/**
 * [now]: the question to show at once. [later]: what replaces it as each "Have you done it?"
 * reaches the time it rings again: the next one waiting, then a missed alarm (it waits until
 * answered), then the usual next alarm. The last step runs for [CHECK_CUE_HORIZON_MILLIS].
 */
internal data class WearCheckComplicationPlan(val now: WearCheckCue, val later: List<WearCheckCueStep>)

/**
 * The complication's cue for the questions [waiting] at [nowEpochMilli]. Null when nothing waits.
 * Checks due at the same moment share one step (the first is named, the rest counted).
 */
internal fun wearCheckComplicationPlan(
    waiting: List<WearPendingCheck>,
    nowEpochMilli: Long,
): WearCheckComplicationPlan? {
    val ordered = waiting.filter { it.stillWaiting(nowEpochMilli) }
        .sortedWith(compareBy({ it.isMissed }, { it.dueAtEpochMilli }))
    val first = ordered.firstOrNull() ?: return null
    // The cue from each moment on: the first question still waiting then.
    fun cueFrom(epochMilli: Long): WearCheckCue? {
        val left = ordered.filter { it.stillWaiting(epochMilli) }
        return left.firstOrNull()?.let { WearCheckCue(it, left.size - 1) }
    }
    val turns = ordered.filterNot { it.isMissed }.map { it.dueAtEpochMilli }.distinct()
    val later = turns.mapIndexed { index, from ->
        WearCheckCueStep(
            fromEpochMilli = from,
            untilEpochMilli = turns.getOrNull(index + 1) ?: (from + CHECK_CUE_HORIZON_MILLIS),
            cue = cueFrom(from),
        )
    }
    return WearCheckComplicationPlan(WearCheckCue(first, ordered.size - 1), later)
}

/** Long enough that the face is refreshed many times over before the last step could end. */
internal const val CHECK_CUE_HORIZON_MILLIS = 5L * 365 * 24 * 60 * 60_000L

internal fun wearCheckCueShortText(cue: WearCheckCue): String = if (cue.check.isMissed) "Missed" else "Done?"

internal fun wearCheckCueLongText(cue: WearCheckCue): String =
    if (cue.check.isMissed) "Missed · ${cue.check.title}" else "Done? · ${cue.check.title}"

internal fun wearCheckCueDetail(cue: WearCheckCue, use24HourTime: Boolean): String {
    val more = if (cue.othersWaiting > 0) " · +${cue.othersWaiting} more" else ""
    return if (cue.check.isMissed) {
        "Rang ${wearAlarmTimeText(cue.check.effectiveAtEpochMilli, use24HourTime)}$more"
    } else {
        "Asks again ${wearAlarmTimeText(cue.check.dueAtEpochMilli, use24HourTime)}$more"
    }
}

internal fun buildCheckComplicationData(
    type: ComplicationType,
    cue: WearCheckCue,
    use24HourTime: Boolean,
    tapAction: PendingIntent,
    icon: MonochromaticImage,
): ComplicationData {
    val detail = wearCheckCueDetail(cue, use24HourTime)
    val contentDescription = complicationText(
        if (cue.check.isMissed) {
            "Missed alarm ${cue.check.title}. $detail. Tap to answer."
        } else {
            "Have you done ${cue.check.title}? $detail. Tap to answer."
        },
    )
    return when (type) {
        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
            text = complicationText(wearCheckCueShortText(cue)),
            contentDescription = contentDescription,
        )
            .setTitle(complicationText(cue.check.title))
            .setMonochromaticImage(icon)
            .setTapAction(tapAction)
            .build()

        ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
            text = complicationText(wearCheckCueLongText(cue)),
            contentDescription = contentDescription,
        )
            .setTitle(complicationText(detail))
            .setMonochromaticImage(icon)
            .setTapAction(tapAction)
            .build()

        ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(
            monochromaticImage = icon,
            contentDescription = contentDescription,
        )
            .setTapAction(tapAction)
            .build()

        else -> NoDataComplicationData()
    }
}

private fun complicationText(value: String): ComplicationText =
    PlainComplicationText.Builder(value).build()
