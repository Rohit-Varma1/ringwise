package com.rohitvarma.ringwise.mobile

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.time.temporal.WeekFields

private val WheelRowHeight = 56.dp
private const val WHEEL_LOOP_CYCLES = 2_000

/**
 * An in-theme scroll wheel for the alarm time. Three rows are visible and the middle row is the
 * value. In 12-hour mode, scrolling the hour past 11↔12 flips AM/PM the way a clock does.
 */
@Composable
internal fun AlarmTimeWheel(
    hour: Int,
    minute: Int,
    is24Hour: Boolean,
    onTimeChange: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val currentHour by rememberUpdatedState(hour)
    val currentMinute by rememberUpdatedState(minute)
    val currentOnTimeChange by rememberUpdatedState(onTimeChange)
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(WheelRowHeight)
                .background(Palette.Sky.copy(alpha = 0.12f), RoundedCornerShape(16.dp))
                .border(1.dp, Palette.Sky.copy(alpha = 0.32f), RoundedCornerShape(16.dp)),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (is24Hour) {
                WheelColumn(
                    count = 24,
                    selected = hour,
                    looping = true,
                    label = { "%02d".format(it) },
                    name = "Hour",
                    width = 84.dp,
                    onSelected = { value, _ -> currentOnTimeChange(value, currentMinute) },
                )
            } else {
                WheelColumn(
                    count = 12,
                    selected = hour % 12,
                    looping = true,
                    label = { if (it == 0) "12" else it.toString() },
                    name = "Hour",
                    width = 84.dp,
                    onSelected = { value, cyclesCrossed ->
                        val pm = (currentHour >= 12) xor (cyclesCrossed % 2 != 0)
                        currentOnTimeChange(value + if (pm) 12 else 0, currentMinute)
                    },
                )
            }
            Text(
                ":",
                color = Palette.TextPrimary,
                fontSize = 40.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            WheelColumn(
                count = 60,
                selected = minute,
                looping = true,
                label = { "%02d".format(it) },
                name = "Minute",
                width = 84.dp,
                onSelected = { value, _ -> currentOnTimeChange(currentHour, value) },
            )
            if (!is24Hour) {
                Spacer(Modifier.width(8.dp))
                WheelColumn(
                    count = 2,
                    selected = if (hour >= 12) 1 else 0,
                    looping = false,
                    label = { if (it == 0) "AM" else "PM" },
                    name = "AM or PM",
                    width = 64.dp,
                    compactText = true,
                    onSelected = { value, _ ->
                        currentOnTimeChange(currentHour % 12 + value * 12, currentMinute)
                    },
                )
            }
        }
    }
}

/**
 * One wheel column. Looping columns repeat their values so either direction scrolls forever;
 * `cyclesCrossed` reports how many times a looping column wrapped since the last report.
 */
@Composable
private fun WheelColumn(
    count: Int,
    selected: Int,
    looping: Boolean,
    label: (Int) -> String,
    name: String,
    width: Dp,
    onSelected: (value: Int, cyclesCrossed: Int) -> Unit,
    compactText: Boolean = false,
) {
    // Non-looping columns pad each end with a blank row so the first and last values can centre.
    val itemCount = if (looping) count * WHEEL_LOOP_CYCLES else count + 2
    fun valueAt(listIndex: Int): Int =
        if (looping) Math.floorMod(listIndex, count) else (listIndex - 1).coerceIn(0, count - 1)
    fun firstIndexFor(value: Int): Int =
        if (looping) (WHEEL_LOOP_CYCLES / 2) * count + value - 1 else value

    val listState = rememberLazyListState(initialFirstVisibleItemIndex = firstIndexFor(selected))
    val rowPx = with(LocalDensity.current) { WheelRowHeight.toPx() }
    val centerIndex by remember(listState) {
        derivedStateOf { wheelCenterIndex(listState, rowPx) }
    }
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelected by rememberUpdatedState(onSelected)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var reportedIndex by remember { mutableIntStateOf(firstIndexFor(selected) + 1) }
    var following by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        snapshotFlow { centerIndex }.collect { index ->
            if (index == reportedIndex) return@collect
            if (following) {
                // Rows passed while following an outside change are not the user's picks.
                reportedIndex = index
                return@collect
            }
            val cycles = if (looping) Math.floorDiv(index, count) - Math.floorDiv(reportedIndex, count) else 0
            reportedIndex = index
            if (listState.isScrollInProgress) {
                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
            val value = valueAt(index)
            if (value != currentSelected || cycles != 0) currentOnSelected(value, cycles)
        }
    }
    // Follow outside changes (such as AM/PM flipping when the hour wraps) without fighting a drag.
    LaunchedEffect(selected) {
        if (listState.isScrollInProgress || valueAt(reportedIndex) == selected) return@LaunchedEffect
        val target = if (looping) {
            val forward = Math.floorMod(selected - valueAt(reportedIndex), count)
            reportedIndex + if (forward <= count / 2) forward else forward - count
        } else {
            selected + 1
        }
        following = true
        try {
            listState.animateScrollToItem(target - 1)
        } finally {
            following = false
            reportedIndex = centerIndex
        }
    }

    Box(
        modifier = Modifier
            .width(width)
            .height(WheelRowHeight * 3)
            .semantics {
                contentDescription = name
                stateDescription = label(valueAt(centerIndex))
            }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.28f to Color.Black,
                        0.72f to Color.Black,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
    ) {
        LazyColumn(
            state = listState,
            flingBehavior = rememberSnapFlingBehavior(listState),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(itemCount) { listIndex ->
                val blank = !looping && (listIndex == 0 || listIndex == itemCount - 1)
                val isCenter = listIndex == centerIndex
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(WheelRowHeight)
                        .then(
                            if (blank || isCenter) {
                                Modifier
                            } else {
                                Modifier.clickable {
                                    scope.launch { listState.animateScrollToItem(listIndex - 1) }
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!blank) {
                        Text(
                            label(valueAt(listIndex)),
                            color = if (isCenter) Palette.TextPrimary else Palette.TextMuted,
                            fontSize = when {
                                compactText && isCenter -> 24.sp
                                compactText -> 18.sp
                                isCenter -> 42.sp
                                else -> 26.sp
                            },
                            fontWeight = if (isCenter) FontWeight.Black else FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/** The list index in the middle of a three-row viewport, rounding to the nearer row mid-scroll. */
private fun wheelCenterIndex(state: LazyListState, rowPx: Float): Int =
    state.firstVisibleItemIndex + 1 +
        if (state.firstVisibleItemScrollOffset > rowPx / 2f) 1 else 0

/** Seven tappable day circles in the locale's week order. */
@Composable
internal fun WeekdayCircles(
    selected: Set<DayOfWeek>,
    onToggle: (DayOfWeek) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = Palette.Sky,
) {
    val locale = LocalConfiguration.current.locales[0]
    val firstDay = WeekFields.of(locale).firstDayOfWeek
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        (0L until 7L).map { firstDay.plus(it) }.forEach { day ->
            val isOn = day in selected
            // Each slot takes an equal share; the circle inside stays round on wide screens.
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Surface(
                    onClick = { onToggle(day) },
                    shape = CircleShape,
                    color = if (isOn) accent else Color.Transparent,
                    border = if (isOn) null else BorderStroke(1.dp, Palette.HairlineStrong),
                    modifier = Modifier
                        .widthIn(max = 52.dp)
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .semantics {
                            contentDescription = day.getDisplayName(TextStyle.FULL, locale)
                            this.selected = isOn
                        },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            day.getDisplayName(TextStyle.NARROW, locale),
                            color = if (isOn) readableContentColor(accent) else Palette.TextSecondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

/** A small dialog holding the time wheel, for secondary times such as an hourly window's end. */
@Composable
internal fun AlarmTimeWheelDialog(
    title: String,
    hour: Int,
    minute: Int,
    is24Hour: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
) {
    var pickedHour by remember { mutableIntStateOf(hour) }
    var pickedMinute by remember { mutableIntStateOf(minute) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.SurfaceHigh,
        titleContentColor = Palette.TextPrimary,
        shape = RoundedCornerShape(28.dp),
        title = { Text(title, fontWeight = FontWeight.Black) },
        text = {
            AlarmTimeWheel(
                hour = pickedHour,
                minute = pickedMinute,
                is24Hour = is24Hour,
                onTimeChange = { h, m ->
                    pickedHour = h
                    pickedMinute = m
                },
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(pickedHour, pickedMinute) }) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.TextSecondary) }
        },
    )
}

/** Material date picker in the app's palette, replacing the stock framework dialog. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlarmDatePickerDialog(
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    onDateSelected: (LocalDate) -> Unit,
) {
    // The picker works in UTC-midnight millis; convert at the edges so no zone shifts the day.
    val state = rememberDatePickerState(
        initialSelectedDateMillis = initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    val colors = DatePickerDefaults.colors(
        containerColor = Palette.SurfaceHigh,
        titleContentColor = Palette.TextSecondary,
        headlineContentColor = Palette.TextPrimary,
        weekdayContentColor = Palette.TextMuted,
        subheadContentColor = Palette.TextSecondary,
        navigationContentColor = Palette.TextPrimary,
        yearContentColor = Palette.TextSecondary,
        currentYearContentColor = Palette.SkyBright,
        selectedYearContentColor = Palette.OnAccent,
        selectedYearContainerColor = Palette.Sky,
        dayContentColor = Palette.TextPrimary,
        selectedDayContentColor = Palette.OnAccent,
        selectedDayContainerColor = Palette.Sky,
        todayContentColor = Palette.SkyBright,
        todayDateBorderColor = Palette.Sky,
        dividerColor = Palette.Hairline,
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        colors = colors,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { millis ->
                        onDateSelected(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    onDismiss()
                },
            ) { Text("Done", color = Palette.SkyBright, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = Palette.TextSecondary) }
        },
    ) {
        DatePicker(state = state, colors = colors)
    }
}
