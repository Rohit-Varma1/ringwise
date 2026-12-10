package com.rohitvarma.ringwise.wear

import android.text.format.DateFormat
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile

/** Glanceable next-alarm surface. Voice capture remains on [VoiceAlarmTileService]. */
class NextAlarmTileService : Material3TileService() {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        WearOfflineScheduleStore.initialize(this@NextAlarmTileService)
        WearRingingStore.initialize(this@NextAlarmTileService)
        WearNextAlarmSurfaceUpdater.initialize(this@NextAlarmTileService)
        val schedule = WearOfflineScheduleStore.displaySnapshot(this@NextAlarmTileService)
        val presentation = wearNextAlarmPresentation(
            occurrence = schedule.nextAlarm,
            ringing = WearRingingStore.state.value,
            connection = WearPhoneConnectionMonitor.refreshNow(this@NextAlarmTileService),
            hasOfflineBackup = schedule.offlineBackupOccurrence != null,
            exactAlarmReady = watchBackupExactAlarmReady(this@NextAlarmTileService),
            use24HourTime = DateFormat.is24HourFormat(this@NextAlarmTileService),
        )
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(MainActivity::class.java.name)
            .build()
        val openRingwise = clickable(
            action = ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(activity)
                .build(),
            id = "open_ringwise_next",
        )
        val detail = if (presentation.hasAlarm) {
            "${presentation.date} · ${presentation.compactStatus}"
        } else {
            presentation.compactStatus
        }

        return tile(
            Timeline.fromLayoutElement(
                primaryLayout(
                    titleSlot = {
                        text(
                            "RINGWISE · NEXT".layoutString,
                            typography = Typography.LABEL_MEDIUM,
                            maxLines = 1,
                        )
                    },
                    mainSlot = {
                        LayoutElementBuilders.Column.Builder()
                            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                            .addContent(
                                text(
                                    presentation.time.layoutString,
                                    typography = Typography.NUMERAL_MEDIUM,
                                    maxLines = 1,
                                ),
                            )
                            .addContent(
                                text(
                                    presentation.title.layoutString,
                                    typography = Typography.TITLE_MEDIUM,
                                    maxLines = 1,
                                ),
                            )
                            .addContent(
                                text(
                                    detail.layoutString,
                                    typography = Typography.BODY_EXTRA_SMALL,
                                    maxLines = 2,
                                ),
                            )
                            .build()
                    },
                    onClick = openRingwise,
                ),
            ),
        )
    }
}
