package com.rohitvarma.ringwise.mobile

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.mobile.widget.WidgetAlarmIcon
import com.rohitvarma.ringwise.mobile.widget.WidgetProximityStyle
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Where an alarm sits in the list, by when it next rings. */
internal enum class AlarmListSection(val title: String) {
    TODAY("Today"),
    TOMORROW("Tomorrow"),
    THIS_WEEK("This week"),
    LATER("Later"),
    OFF("Off"),
    /** Still switched on but with no future ring, like a one-time alarm that already rang. */
    FINISHED("Finished"),
}

internal fun alarmListSection(enabled: Boolean, next: Instant?, now: ZonedDateTime): AlarmListSection {
    if (!enabled) return AlarmListSection.OFF
    if (next == null) return AlarmListSection.FINISHED
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), next.atZone(now.zone).toLocalDate())
    return when {
        days <= 0 -> AlarmListSection.TODAY
        days == 1L -> AlarmListSection.TOMORROW
        days < 7 -> AlarmListSection.THIS_WEEK
        else -> AlarmListSection.LATER
    }
}

/** Short countdown text: "in 3h 20m", "in 12 min", "in 2 days". */
internal fun alarmCountdownLabel(remaining: Duration): String {
    val minutes = remaining.toMinutes()
    return when {
        minutes < 1 -> "now"
        minutes < 60 -> "in $minutes min"
        minutes < 24 * 60 -> {
            val hours = minutes / 60
            val rest = minutes % 60
            if (rest == 0L) "in ${hours}h" else "in ${hours}h ${rest}m"
        }
        else -> {
            val days = (minutes + 12 * 60) / (24 * 60)
            "in $days day${if (days == 1L) "" else "s"}"
        }
    }
}

/** The same time-aware colour the widget uses: coral now, amber within the hour, periwinkle today. */
internal fun alarmUrgencyColor(minutesUntil: Long?, hourOfDay: Int): Color {
    if (minutesUntil == null) return Palette.Sky
    val argb = WidgetProximityStyle.accentArgb(minutesUntil, Palette.Sky.toArgb().toLong() and 0xFFFFFFFFL, hourOfDay)
    return Color(argb.toInt())
}

/**
 * The app's version of the widget badge: a soft halo in the alarm's category colour, a countdown
 * ring in its urgency colour that fills over the last four hours, and a gentle pulse in the final
 * minutes. Drawn live in Compose, so it animates smoothly here.
 */
@Composable
internal fun AlarmBadge(
    icon: WidgetAlarmIcon,
    minutesUntil: Long?,
    enabled: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
    hourOfDay: Int = ZonedDateTime.now().hour,
) {
    val category = if (enabled) Color(icon.tintArgb) else Palette.TextDisabled
    val urgency = alarmUrgencyColor(minutesUntil, hourOfDay)
    val progress = if (enabled && minutesUntil != null) WidgetProximityStyle.progress(minutesUntil) else 0f
    val pulsing = enabled && minutesUntil != null && minutesUntil <= WidgetProximityStyle.LIVE_COUNTDOWN_MINUTES
    val pulse = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "badgePulse")
        val value by transition.animateFloat(
            initialValue = 0.15f,
            targetValue = 0.55f,
            animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse),
            label = "badgePulseAlpha",
        )
        value
    } else {
        0f
    }
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = size.toPx() * 0.06f
            val inset = stroke / 2f + 1.dp.toPx()
            val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            if (pulse > 0f) {
                drawCircle(
                    brush = Brush.radialGradient(listOf(urgency.copy(alpha = pulse), Color.Transparent)),
                    radius = this.size.minDimension / 2f,
                )
            }
            drawCircle(color = category.copy(alpha = if (enabled) 0.18f else 0.08f), radius = arcSize.minDimension / 2f)
            drawCircle(
                color = Color.White.copy(alpha = 0.10f),
                radius = arcSize.minDimension / 2f,
                style = Stroke(stroke),
            )
            if (progress > 0f) {
                drawArc(
                    color = urgency,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
            }
        }
        Icon(
            painter = painterResource(icon.drawable),
            contentDescription = null,
            tint = category,
            modifier = Modifier.size(size * 0.46f),
        )
    }
}

/** A small tinted chip with the time left, coloured like the widget's pills. */
@Composable
internal fun AlarmCountdownChip(label: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        label,
        color = color,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** A compact glass action pill, in the same style as the widget's controls. */
@Composable
internal fun AlarmActionPill(
    label: String,
    color: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .clip(shape)
            .background(color.copy(alpha = if (enabled) 0.13f else 0.05f))
            .border(1.dp, color.copy(alpha = if (enabled) 0.32f else 0.12f), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .alpha(if (enabled) 1f else 0.5f),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let {
            Icon(painterResource(it), contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        }
        Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** Sticky section label: a small floating pill that stays readable over the cards beneath it. */
@Composable
internal fun AlarmSectionHeader(section: AlarmListSection, count: Int) {
    Box(modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp)) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Palette.Base.copy(alpha = 0.94f))
                .border(1.dp, Palette.Hairline, RoundedCornerShape(50))
                .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                section.title.uppercase(),
                color = if (section == AlarmListSection.OFF || section == AlarmListSection.FINISHED) {
                Palette.TextMuted
            } else {
                Palette.SkyBright
            },
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.8.sp,
            )
            Text(
                "$count",
                color = Palette.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Palette.SurfaceHigh)
                    .padding(horizontal = 7.dp, vertical = 1.dp),
            )
        }
    }
}

/** The collapsed row that tucks finished alarms away; tap to show or hide them. */
@Composable
internal fun FinishedAlarmsRow(count: Int, expanded: Boolean, onToggle: () -> Unit, onDeleteAll: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(shape)
            .background(Palette.SurfaceLow)
            .border(1.dp, Palette.Hairline, shape)
            .clickable(onClickLabel = if (expanded) "Hide finished alarms" else "Show finished alarms", onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            "FINISHED",
            color = Palette.TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 1.8.sp,
        )
        Text(
            "$count already rang",
            color = Palette.TextSecondary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        AlarmActionPill(label = "Delete all", color = Palette.Coral.copy(alpha = 0.85f), onClick = onDeleteAll)
        Text(
            if (expanded) "Hide" else "Show",
            color = Palette.SkyBright,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}
