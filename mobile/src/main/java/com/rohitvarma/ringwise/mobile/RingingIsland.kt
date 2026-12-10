package com.rohitvarma.ringwise.mobile

import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.State
import androidx.compose.ui.input.pointer.PointerInputEventHandler
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.rohitvarma.ringwise.mobile.data.BannerAppearance
import com.rohitvarma.ringwise.mobile.data.BannerSnoozeSlide
import kotlinx.coroutines.delay
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class IslandMode { REST, FILL, FAN, PULL }

private sealed interface FirstPhase {
    data object Tap : FirstPhase
    data object Moved : FirstPhase
    data object Lost : FirstPhase
}

/** Island resting width, as drafted. It widens to the screen only while the Fill slide is in use. */
private val REST_WIDTH = 300.dp
private val ISLAND_HEIGHT = 50.dp

/** How far apart the rolling lengths sit in the Roll slide. */
private val PULL_ROW = 28.dp

/** The island oozes down to this height while rolling: five lengths show at once. */
private val PULL_HEIGHT = 150.dp
private val ISLAND_SHAPE = RoundedCornerShape(26.dp)
private val ISLAND_FILL = Color(0xFF060608)
private val ON_CORAL = Color(0xFF1A0A08)
internal val URGENCY_CORAL = Color(0xFFFF6F61)

/** Hold this long on +30 to open the Fill or Roll slide without moving. */
private const val FILL_HOLD_MS = 380L

/** The Fan opens sooner, because its choices are the hint. */
private const val FAN_HOLD_MS = 150L

/** Let go this soon without moving, even after the Fan has opened, and it still counts as a tap. */
private const val FAN_TAP_MS = 400L

/** Room under the stretched island for its overshoot as it oozes out. */
private val PULL_OVERSHOOT = 14.dp

/** A firmer click than the Fill's light tick, one for every length the wheel notches into. */
private const val ROLL_TICK = HapticFeedbackConstants.KEYBOARD_TAP

/** How long "Snoozed 30 min" stays before the island slides away. */
private const val CONFIRM_MS = 1000L

/**
 * The unlocked ringing banner: a black island under the camera with a coral glow. A tap on the
 * snooze button snoozes the last length; a press and slide picks another (Fill, Fan or Roll, see
 * [BannerSnoozeSlide]). Delete lives on the full ring screen, reached by tapping the time.
 */
@Composable
internal fun RingingIsland(
    time: String,
    title: String,
    choices: List<Int>,
    lastMinutes: Int,
    snoozeAllowed: Boolean,
    listening: Boolean,
    appearance: BannerAppearance,
    confirmation: String?,
    onSnooze: (Int) -> Unit,
    onDismiss: () -> Unit,
    onExpand: () -> Unit,
    onGone: () -> Unit,
    /**
     * True when the island is alone in its own window, which must grow for the Fan and for Roll.
     * False inside a page: they then draw over what is below instead of pushing it down.
     */
    growsWindow: Boolean = true,
) {
    val accent = if (appearance.urgencyAccent) URGENCY_CORAL else Palette.Sky
    val onAccent = if (appearance.urgencyAccent) ON_CORAL else Palette.OnAccent
    val density = LocalDensity.current
    val view = LocalView.current
    val lastIndex = choices.indexOf(lastMinutes).coerceAtLeast(0)

    // One holder for everything the gesture writes, so the gesture handler can be created once and
    // never restarts mid-slide (Compose restarts pointerInput whenever its handler changes).
    val g = remember { IslandGesture(lastIndex) }
    var mode by g::mode
    var fillPosition by g::fillPosition
    var cancel by g::cancel
    var fanHot by g::fanHot
    var fanVector by g::fanVector
    var fanCentre by g::fanCentre
    val sent by g::sent
    val fanSlots = remember(choices.size) { BannerSnooze.fanLayout(choices.size) }
    val coordinates = g.coordinates

    val motion = rememberInfiniteTransition(label = "island")
    val breath by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath",
    )
    val beatRamp by motion.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(1700, easing = LinearEasing), RepeatMode.Restart),
        label = "beat",
    )
    val bars = listOf(430, 620, 510).map { ms ->
        motion.animateFloat(0.3f, 1f, infiniteRepeatable(tween(ms, easing = LinearEasing), RepeatMode.Reverse), label = "bar$ms")
    }
    val beat = if (appearance.heartbeat) heartBeat(beatRamp) else beatRamp

    val fanOpen = remember { Animatable(0f) }
    LaunchedEffect(mode) {
        if (mode == IslandMode.FAN) {
            fanOpen.snapTo(0f)
            fanOpen.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow))
        } else {
            fanOpen.snapTo(0f)
        }
    }

    // After a snooze or dismiss goes through: say so, then slide away.
    val leave = remember { Animatable(0f) }
    LaunchedEffect(confirmation) {
        if (confirmation != null) {
            mode = IslandMode.REST
            delay(CONFIRM_MS)
            leave.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
            onGone()
        }
    }

    LaunchedEffect(sent) {
        if (sent > 0) {
            delay(2_000)
            if (confirmation == null) g.reset(lastIndex)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val fullWidth = maxWidth - 16.dp
        val restWidth = min(REST_WIDTH, fullWidth)
        val fullWidthDp = fullWidth.value
        val width by animateDpAsState(
            targetValue = if (mode == IslandMode.FILL && confirmation == null) fullWidth else restWidth,
            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            label = "width",
        )
        val rowAlpha by animateFloatAsState(
            when {
                confirmation != null -> 0f
                mode == IslandMode.FILL || mode == IslandMode.PULL -> 0f
                else -> 1f
            },
            // The slides and the confirmation hide the row at once, so nothing cross-fades over the time.
            if (mode == IslandMode.FILL || mode == IslandMode.PULL || confirmation != null) snap() else tween(180),
            label = "rowAlpha",
        )
        val wantsRoll = mode == IslandMode.PULL && confirmation == null
        // Growing the banner's window holds its frames back for close to half a second, so the
        // room for Roll is asked for at the press (g.room): the window grows during the hold,
        // and the island stretches only once it has, two frames after the new size.
        var laidOutPx by remember { mutableIntStateOf(0) }
        val roomPx = with(density) { (14.dp + PULL_HEIGHT + PULL_OVERSHOOT + 26.dp).roundToPx() }
        var windowReady by remember { mutableStateOf(false) }
        val hasRoom = (wantsRoll || g.room) && laidOutPx >= roomPx - 1
        LaunchedEffect(hasRoom) {
            if (hasRoom) {
                repeat(2) { withFrameNanos { } }
                windowReady = true
            } else {
                windowReady = false
            }
        }
        val rolling = wantsRoll && (!growsWindow || windowReady)
        val height by animateDpAsState(
            targetValue = if (rolling) PULL_HEIGHT else ISLAND_HEIGHT,
            // Out with a soft overshoot, like a drop stretching; back in quickly and cleanly.
            animationSpec = if (rolling) spring(dampingRatio = 0.55f, stiffness = 300f)
            else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium),
            label = "height",
        )
        val reach = when {
            !growsWindow -> 0.dp
            mode == IslandMode.FAN -> BannerSnooze.fanReachBelowDp(fanSlots).dp
            // Held until the island is back to its resting height, so its way in is not cut off.
            // Whatever the island has not stretched into yet, so the window stays one size.
            wantsRoll || g.room || height > ISLAND_HEIGHT + 0.5.dp ->
                (PULL_HEIGHT + PULL_OVERSHOOT - height).coerceAtLeast(0.dp)
            else -> 0.dp
        }
        val inputs = rememberUpdatedState(
            GestureInputs(
                slide = appearance.snoozeSlide,
                choices = choices,
                lastIndex = lastIndex,
                lastMinutes = lastMinutes,
                fullWidthDp = fullWidthDp,
                confirmation = confirmation,
                fanSlots = fanSlots,
                onSnooze = onSnooze,
            ),
        )
        val gesture = remember(g, view) { PointerInputEventHandler { islandGesture(g, inputs, view) } }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { laidOutPx = it.height }
                // Inside a page the island keeps its resting height in the layout and stretches
                // over whatever is below it.
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(maxHeight = Constraints.Infinity))
                    val rest = (14.dp + ISLAND_HEIGHT + 26.dp).roundToPx()
                    layout(placeable.width, if (growsWindow) placeable.height else minOf(placeable.height, rest)) {
                        placeable.place(0, 0)
                    }
                }
                // Room on every side for the glow to fade out inside the window, so it never ends
                // in a hard edge. The Fan and Roll grow the window down only while they are open.
                .padding(top = 14.dp, bottom = 26.dp + reach)
                .onGloballyPositioned { coordinates[0] = it }
                .offset { IntOffset(0, (-leave.value * 110.dp.toPx()).roundToInt()) }
                .alpha(1f - leave.value),
            contentAlignment = Alignment.TopCenter,
        ) {
            // Soft coral glow. Blur needs Android 12; older phones keep only the thin rim.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val glow = if (appearance.breathingHalo) 0.26f + 0.24f * breath else 0.38f
                Box(
                    modifier = Modifier
                        .width(width)
                        .height(height)
                        .blur(11.dp, BlurredEdgeTreatment.Unbounded)
                        .background(accent.copy(alpha = glow), ISLAND_SHAPE),
                )
            }
            Box(
                modifier = Modifier
                    .width(width)
                    .height(height)
                    .clip(ISLAND_SHAPE)
                    .background(ISLAND_FILL)
                    .border(1.dp, accent.copy(alpha = 0.40f), ISLAND_SHAPE),
            ) {
                Row(
                    // Its resting height even while the island is stretched for Roll, so the
                    // snooze button under the thumb stays where it was pressed.
                    modifier = Modifier.fillMaxWidth().height(ISLAND_HEIGHT).padding(8.dp).alpha(rowAlpha),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Badge(accent, beat, listening && appearance.voiceEqualiser, bars.map { it.value })
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .alpha(if (mode == IslandMode.FAN) 0.35f else 1f)
                            .clickable(enabled = confirmation == null && mode == IslandMode.REST, onClick = onExpand),
                    ) {
                        Text(
                            text = timeText(time),
                            color = Palette.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            lineHeight = 18.sp,
                        )
                        Text(
                            text = title,
                            color = Palette.TextPrimary.copy(alpha = 0.66f),
                            fontSize = 12.sp,
                            lineHeight = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (snoozeAllowed && choices.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .height(34.dp)
                                .clip(RoundedCornerShape(100.dp))
                                .background(accent.copy(alpha = 0.16f))
                                .onGloballyPositioned { coordinates[1] = it }
                                .semantics {
                                    role = Role.Button
                                    contentDescription = "Snooze ${BannerSnooze.confirmation(lastMinutes).removePrefix("Snoozed ")}"
                                    onClick { onSnooze(lastMinutes); true }
                                    customActions = choices.map { minutes ->
                                        CustomAccessibilityAction("Snooze ${BannerSnooze.confirmation(minutes).removePrefix("Snoozed ")}") {
                                            onSnooze(minutes); true
                                        }
                                    }
                                }
                                .pointerInput(Unit, gesture)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = BannerSnooze.button(lastMinutes),
                                color = accent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(accent)
                            .clickable(enabled = confirmation == null && mode == IslandMode.REST, onClick = onDismiss)
                            .semantics { contentDescription = "Dismiss" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "✕", color = onAccent, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }

                if (mode == IslandMode.FILL && confirmation == null) {
                    FillLayer(
                        choices = choices,
                        position = fillPosition,
                        cancel = cancel,
                        islandWidthDp = width.value,
                        accent = accent,
                        onAccent = onAccent,
                    )
                }

                if (mode == IslandMode.PULL && confirmation == null) {
                    // A quick spring, so a climb rolls into place instead of jumping; following
                    // the thumb it is too stiff to notice.
                    val rolled by animateFloatAsState(
                        fillPosition,
                        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh),
                        label = "roll",
                    )
                    PullLayer(
                        choices = choices,
                        position = fillPosition,
                        shown = rolled,
                        cancel = cancel,
                        accent = accent,
                    )
                }

                if (confirmation != null) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(22.dp).clip(CircleShape).background(accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("✓", color = onAccent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        Text(
                            text = confirmation,
                            color = Palette.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }

            if (mode == IslandMode.FAN && confirmation == null) {
                FanLayer(
                    choices = choices,
                    slots = fanSlots,
                    centre = fanCentre,
                    vector = fanVector,
                    hot = fanHot,
                    lastIndex = lastIndex,
                    progress = fanOpen.value,
                    accent = accent,
                    onAccent = onAccent,
                )
            }
        }
    }
}

@Composable
private fun Badge(accent: Color, beat: Float, bars: Boolean, levels: List<Float>) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .drawBehind {
                drawCircle(
                    color = accent.copy(alpha = 0.32f * (1f - beat)),
                    radius = (16f + 11f * beat).dp.toPx(),
                )
            }
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        if (bars) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
                levels.forEach { level ->
                    Box(
                        modifier = Modifier
                            .width(3.5.dp)
                            .height((6f + 11f * level).dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(accent),
                    )
                }
            }
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_alarm_notification),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Coral fill up to the chosen length, with every length written along the island. */
@Composable
private fun FillLayer(
    choices: List<Int>,
    position: Float,
    cancel: Boolean,
    islandWidthDp: Float,
    accent: Color,
    onAccent: Color,
) {
    val count = choices.size
    val chosen = BannerSnooze.fillIndex(position, count)
    val inner = islandWidthDp - 2 * BannerSnooze.FILL_INSET_DP
    val fraction = if (count <= 1) 1f else position / (count - 1)
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .width((2 * BannerSnooze.FILL_INSET_DP + fraction * inner).dp)
                .fillMaxHeight()
                .alpha(if (cancel) 0.25f else 1f)
                .clip(ISLAND_SHAPE)
                .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.55f), accent))),
        )
        choices.forEachIndexed { index, minutes ->
            val on = index == chosen && !cancel
            val under = index < chosen || (on)
            Text(
                text = BannerSnooze.label(minutes),
                color = when {
                    on -> onAccent
                    under && !cancel -> onAccent.copy(alpha = 0.55f)
                    else -> Palette.TextPrimary.copy(alpha = 0.5f)
                },
                fontSize = if (on) 19.sp else 15.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    val centreX = BannerSnooze.fillMarkX(index, count, islandWidthDp).dp.toPx()
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place(
                            (centreX - placeable.width / 2f).roundToInt(),
                            ((constraints.maxHeight - placeable.height) / 2f).roundToInt(),
                        )
                    }
                },
            )
        }
    }
}

/**
 * The lengths as a picker wheel that rolls with the thumb: push up and longer lengths come up
 * from below, pull down and shorter ones come down from above. The chosen one sits in a band in
 * the middle with two neighbours showing on each side. A track on the right has a dot that moves
 * the same way.
 */
@Composable
private fun PullLayer(
    choices: List<Int>,
    position: Float,
    shown: Float,
    cancel: Boolean,
    accent: Color,
) {
    val count = choices.size
    val chosen = BannerSnooze.fillIndex(position, count)
    val fraction = if (count <= 1) 1f else shown / (count - 1)
    Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(128.dp)
                .height(PULL_ROW + 4.dp)
                .clip(RoundedCornerShape(100.dp))
                .background(accent.copy(alpha = if (cancel) 0.06f else 0.16f)),
        )
        Text(
            text = if (cancel) "Let go\nto cancel" else "Snooze",
            color = Palette.TextPrimary.copy(alpha = 0.6f),
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 20.dp),
        )
        if (!cancel) {
            if (chosen < count - 1) {
                Text(
                    text = "↑ more",
                    color = Palette.TextPrimary.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 34.dp).offset(y = (-PULL_ROW)),
                )
            }
            if (chosen > 0) {
                Text(
                    text = "↓ less",
                    color = Palette.TextPrimary.copy(alpha = 0.45f),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 34.dp).offset(y = PULL_ROW),
                )
            }
            // Longer lengths sit above, shorter below: the thumb moves toward the one it wants.
            choices.forEachIndexed { index, minutes ->
                val away = index - shown
                val far = kotlin.math.abs(away)
                if (far < 3.2f) {
                    Text(
                        text = BannerSnooze.pullLabel(minutes),
                        color = if (index == chosen) accent else Palette.TextPrimary,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset { IntOffset(0, (-away * PULL_ROW.toPx()).roundToInt()) }
                            .scale(1f - 0.2f * far.coerceAtMost(1f))
                            .alpha((1f - 0.36f * far).coerceIn(0.1f, 1f)),
                    )
                }
            }
        }
        Canvas(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 19.dp)
                .width(6.dp)
                .height(104.dp)
                .alpha(if (cancel) 0.25f else 1f),
        ) {
            val x = size.width / 2
            val dot = size.width / 2
            drawLine(accent.copy(alpha = 0.30f), Offset(x, dot), Offset(x, size.height - dot), 2.dp.toPx(), StrokeCap.Round)
            drawCircle(accent, dot, Offset(x, dot + (1f - fraction) * (size.height - 2 * dot)))
        }
    }
}

/** Snooze lengths popped out round the thumb, with a thread pointing where it is flicking. */
@Composable
private fun FanLayer(
    choices: List<Int>,
    slots: List<BannerSnooze.FanSlot>,
    centre: Offset,
    vector: Offset,
    hot: Int?,
    lastIndex: Int,
    progress: Float,
    accent: Color,
    onAccent: Color,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val distance = hypot(vector.x, vector.y)
            if (distance > 6f) {
                val length = minOf(distance, 110f).dp.toPx()
                val angle = atan2(vector.y, vector.x)
                val end = centre + Offset(kotlin.math.cos(angle) * length, kotlin.math.sin(angle) * length)
                drawLine(
                    brush = Brush.linearGradient(listOf(accent.copy(alpha = 0f), accent.copy(alpha = 0.85f)), start = centre, end = end),
                    start = centre,
                    end = end,
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        val chip = BannerSnooze.FAN_CHIP_DP.dp
        slots.forEach { slot ->
            val (ox, oy) = BannerSnooze.fanOffset(slot)
            val isHot = hot == slot.index
            val shown = progress.coerceIn(0f, 1.2f)
            Box(
                modifier = Modifier
                    .offset {
                        val half = chip.toPx() / 2
                        IntOffset(
                            (centre.x + ox.dp.toPx() * shown - half).roundToInt(),
                            (centre.y + oy.dp.toPx() * shown - half).roundToInt(),
                        )
                    }
                    .size(chip)
                    .scale((0.4f + 0.6f * progress.coerceIn(0f, 1f)) * if (isHot) 1.14f else 1f)
                    .alpha(progress.coerceIn(0f, 1f))
                    .clip(CircleShape)
                    .background(if (isHot) accent else Color(0xF00C0C10))
                    .border(
                        width = if (slot.index == lastIndex) 1.5.dp else 1.dp,
                        color = if (slot.index == lastIndex) accent else accent.copy(alpha = 0.40f),
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = BannerSnooze.label(choices[slot.index]),
                    color = if (isHot) onAccent else Palette.TextPrimary,
                    fontSize = if (choices[slot.index] >= 60) 13.sp else 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** "7:30 AM" with the AM set small, as in the draft. */
private fun timeText(time: String) = buildAnnotatedString {
    val split = time.lastIndexOf(' ')
    if (split <= 0) {
        append(time)
    } else {
        append(time.substring(0, split))
        withStyle(SpanStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary.copy(alpha = 0.7f))) {
            append(" " + time.substring(split + 1))
        }
    }
}

/**
 * One heartbeat cycle: a strong thump, a partial recovery, a second lighter thump, then rest.
 * Kept as a pure function of a linear 0..1 ramp.
 */
internal fun heartBeat(t: Float): Float = when {
    t < 0.09f -> t / 0.09f
    t < 0.19f -> 1f - (t - 0.09f) / 0.10f * 0.85f
    t < 0.28f -> 0.15f + (t - 0.19f) / 0.09f * 0.70f
    t < 0.41f -> 0.85f - (t - 0.28f) / 0.13f * 0.85f
    else -> 0f
}.coerceIn(0f, 1f)

/** Everything the snooze gesture changes. Lives across recompositions. */
private class IslandGesture(startIndex: Int) {
    var mode by mutableStateOf(IslandMode.REST)
    /** Position along the lengths, shared by Fill and Roll (only one is ever open). */
    var fillPosition by mutableFloatStateOf(startIndex.toFloat())
    var cancel by mutableStateOf(false)
    var fanHot by mutableStateOf<Int?>(null)
    var fanVector by mutableStateOf(Offset.Zero)
    var fanCentre by mutableStateOf(Offset.Zero)

    /** Roll: the snooze button is pressed, so the window should already make room below. */
    var room by mutableStateOf(false)

    /** Bumped when a slide sends a snooze; if it never goes through, the island returns to rest. */
    var sent by mutableIntStateOf(0)

    /** 0 = the island's container, 1 = the snooze button. */
    val coordinates = arrayOfNulls<LayoutCoordinates>(2)

    fun reset(lastIndex: Int) {
        mode = IslandMode.REST
        room = false
        cancel = false
        fanHot = null
        fanVector = Offset.Zero
        fillPosition = lastIndex.toFloat()
    }
}

/** The latest values the gesture reads, refreshed every composition without restarting it. */
private class GestureInputs(
    val slide: BannerSnoozeSlide,
    val choices: List<Int>,
    val lastIndex: Int,
    val lastMinutes: Int,
    val fullWidthDp: Float,
    val confirmation: String?,
    val fanSlots: List<BannerSnooze.FanSlot>,
    val onSnooze: (Int) -> Unit,
)

/**
 * Tap: snooze the last length. Hold or slide: open Fill, Fan or Roll and pick a length, or cancel.
 * Whatever ends the gesture (lift, cancel, or the handler being torn down), the island returns to
 * rest unless a snooze was sent.
 */
private suspend fun PointerInputScope.islandGesture(
    g: IslandGesture,
    inputs: State<GestureInputs>,
    view: View,
) {
    awaitEachGesture {
        val down = awaitFirstDown()
        // Read at the press, not before it: the slide may have been switched since the last one.
        val at = inputs.value
        if (at.confirmation != null || at.choices.isEmpty()) return@awaitEachGesture
        down.consume()
        if (at.slide == BannerSnoozeSlide.PULL) g.room = true
        val button = g.coordinates[1] ?: return@awaitEachGesture
        val start = button.localToWindow(down.position)
        val slop = viewConfiguration.touchSlop
        val slide = at.slide
        val first = withTimeoutOrNull(if (slide == BannerSnoozeSlide.FAN) FAN_HOLD_MS else FILL_HOLD_MS) {
            var phase: FirstPhase? = null
            while (phase == null) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                phase = when {
                    change == null -> FirstPhase.Lost
                    !change.pressed -> { change.consume(); FirstPhase.Tap }
                    // Consumed so a scrolling screen behind the island (Settings' Try it) leaves the slide alone.
                    (button.localToWindow(change.position) - start).getDistance() > slop -> { change.consume(); FirstPhase.Moved }
                    else -> null
                }
            }
            phase
        }
        when (first) {
            FirstPhase.Tap -> {
                inputs.value.onSnooze(inputs.value.lastMinutes)
                // The room stays while "Snoozed" shows; if the snooze never lands it is given back.
                if (g.room) g.sent++
                return@awaitEachGesture
            }
            FirstPhase.Lost -> { g.room = false; return@awaitEachGesture }
            else -> Unit // held or slid: open the slide
        }
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val lastIndex = at.lastIndex
        val choices = at.choices
        g.cancel = false
        g.fanHot = null
        g.fanVector = Offset.Zero
        g.fillPosition = lastIndex.toFloat()
        if (slide == BannerSnoozeSlide.FAN) {
            val container = g.coordinates[0]
            val size = button.size
            if (container != null) {
                g.fanCentre = container.localPositionOf(button, Offset(size.width / 2f, size.height / 2f))
            }
            g.mode = IslandMode.FAN
        } else if (slide == BannerSnoozeSlide.PULL) {
            g.mode = IslandMode.PULL
        } else {
            g.mode = IslandMode.FILL
        }
        var lastStep = lastIndex
        var moved = first == FirstPhase.Moved
        var finished = false
        // Roll only: the position and thumb height it is measured from (moved along whenever an
        // end stops it or it climbs, so turning back takes effect at once), and whether the thumb
        // is at the top of the screen, where the length climbs by itself.
        var base = lastIndex.toFloat()
        var baseDy = 0f
        var lastDy = 0f
        var climbing = false
        var climbAt = 0L
        try {
            while (true) {
                // A real thumb never stops sending small moves, so the climb runs to its own clock
                // instead of waiting for a quiet moment.
                val wait = climbAt - SystemClock.uptimeMillis()
                val event = when {
                    !climbing -> awaitPointerEvent()
                    wait <= 0L -> null
                    else -> withTimeoutOrNull(wait) { awaitPointerEvent() }
                }
                if (event == null) {
                    climbAt = SystemClock.uptimeMillis() + BannerSnooze.PULL_CLIMB_MS
                    // Still at the top of the screen: one more length, until the longest.
                    if (lastStep < choices.size - 1) {
                        g.fillPosition = BannerSnooze.pullClimb(g.fillPosition, choices.size)
                        base = g.fillPosition
                        baseDy = lastDy
                        lastStep = BannerSnooze.fillIndex(g.fillPosition, choices.size)
                        view.performHapticFeedback(ROLL_TICK)
                    }
                    continue
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val now = (g.coordinates[1] ?: button).localToWindow(change.position)
                val dx = (now.x - start.x) / density
                val dy = (now.y - start.y) / density
                if (hypot(dx, dy) * density > slop) moved = true
                if (!change.pressed) {
                    change.consume()
                    val snooze = inputs.value.onSnooze
                    if (slide == BannerSnoozeSlide.FAN) {
                        val pick = g.fanHot
                        val held = change.uptimeMillis - down.uptimeMillis
                        when {
                            pick != null -> { snooze(choices[pick]); g.sent++; finished = true }
                            !moved && held < FAN_TAP_MS -> { snooze(inputs.value.lastMinutes); finished = true }
                        }
                    } else if (!g.cancel) {
                        snooze(choices[BannerSnooze.fillIndex(g.fillPosition, choices.size)])
                        g.sent++
                        finished = true
                    }
                    break
                }
                change.consume()
                if (slide == BannerSnoozeSlide.FAN) {
                    g.fanVector = Offset(dx, dy)
                    val pick = BannerSnooze.fanPick(at.fanSlots, dx, dy)
                    if (pick != null && pick != g.fanHot) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    g.fanHot = pick
                } else if (slide == BannerSnoozeSlide.PULL) {
                    g.cancel = BannerSnooze.pullCancels(dx)
                    val screenY = (g.coordinates[1] ?: button).localToScreen(change.position).y / density
                    val climbs = BannerSnooze.pullClimbs(screenY) && !g.cancel
                    if (climbs && !climbing) climbAt = SystemClock.uptimeMillis() + BannerSnooze.PULL_CLIMB_MS
                    climbing = climbs
                    g.fillPosition = BannerSnooze.pullAdvance(base, dy - baseDy, choices.size)
                    if (g.fillPosition == 0f || g.fillPosition == (choices.size - 1).toFloat()) {
                        base = g.fillPosition
                        baseDy = dy
                    }
                    lastDy = dy
                    val step = BannerSnooze.fillIndex(g.fillPosition, choices.size)
                    if (step != lastStep) {
                        lastStep = step
                        view.performHapticFeedback(ROLL_TICK)
                    }
                } else {
                    g.cancel = dy < -BannerSnooze.CANCEL_UP_DP
                    g.fillPosition = BannerSnooze.fillPosition(lastIndex, dx, inputs.value.fullWidthDp, choices.size)
                    val step = BannerSnooze.fillIndex(g.fillPosition, choices.size)
                    if (step != lastStep) {
                        lastStep = step
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
            }
        } finally {
            if (!finished) g.reset(lastIndex)
        }
    }
}
