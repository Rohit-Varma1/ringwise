package com.rohitvarma.ringwise.wear

import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.LayoutElementBuilders.TEXT_ALIGN_CENTER
import androidx.wear.protolayout.LayoutElementBuilders.VERTICAL_ALIGN_CENTER
import androidx.wear.protolayout.TimelineBuilders.Timeline
import androidx.wear.protolayout.layout.androidImageResource
import androidx.wear.protolayout.layout.imageResource
import androidx.wear.protolayout.material3.ButtonDefaults.filledButtonColors
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.iconEdgeButton
import androidx.wear.protolayout.material3.icon
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.modifiers.LayoutModifier
import androidx.wear.protolayout.modifiers.clickable
import androidx.wear.protolayout.modifiers.contentDescription
import androidx.wear.protolayout.types.layoutString
import androidx.wear.tiles.Material3TileService
import androidx.wear.tiles.RequestBuilders.TileRequest
import androidx.wear.tiles.TileBuilders.Tile
import androidx.wear.tiles.tile

class VoiceAlarmTileService : Material3TileService() {
    override suspend fun MaterialScope.tileResponse(requestParams: TileRequest): Tile {
        val activity = ActionBuilders.AndroidActivity.Builder()
            .setPackageName(packageName)
            .setClassName(VoiceCaptureActivity::class.java.name)
            .build()
        val speakAction = clickable(
            action = ActionBuilders.LaunchAction.Builder()
                .setAndroidActivity(activity)
                .build(),
            id = "speak_alarm_direct_v4",
        )
        return tile(
            Timeline.fromLayoutElement(
                primaryLayout(
                    titleSlot = {
                        text(
                            "RINGWISE · VOICE".layoutString,
                            typography = Typography.TITLE_SMALL,
                        )
                    },
                    mainSlot = {
                        Box.Builder()
                            .setWidth(expand())
                            .setHeight(expand())
                            .setHorizontalAlignment(HORIZONTAL_ALIGN_CENTER)
                            .setVerticalAlignment(VERTICAL_ALIGN_CENTER)
                            .addContent(
                                Column.Builder()
                                    .setWidth(expand())
                                    .setHorizontalAlignment(HORIZONTAL_ALIGN_CENTER)
                                    .apply {
                                        addContent(
                                            text(
                                                "Say it.\nRingwise sets it.".layoutString,
                                                modifier = LayoutModifier.contentDescription(
                                                    "Speak your full alarm schedule",
                                                ),
                                                typography = Typography.TITLE_LARGE,
                                                maxLines = 2,
                                                alignment = TEXT_ALIGN_CENTER,
                                            ),
                                        )
                                        addContent(Spacer.Builder().setHeight(dp(6f)).build())
                                        addContent(
                                            text(
                                                "Tap mic · say time, dates & repeat".layoutString,
                                                typography = Typography.BODY_MEDIUM,
                                                maxLines = 2,
                                                alignment = TEXT_ALIGN_CENTER,
                                            ),
                                        )
                                    }
                                    .build(),
                            )
                            .build()
                    },
                    bottomSlot = {
                        iconEdgeButton(
                            onClick = speakAction,
                            colors = filledButtonColors(),
                            modifier = LayoutModifier.contentDescription("Speak an alarm"),
                            iconContent = {
                                icon(
                                    imageResource(
                                        androidImageResource(R.drawable.ic_mic_24),
                                    ),
                                )
                            },
                        )
                    },
                    onClick = speakAction,
                ),
            ),
        )
    }
}
