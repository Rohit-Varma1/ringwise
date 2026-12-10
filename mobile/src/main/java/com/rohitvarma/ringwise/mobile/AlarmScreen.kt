package com.rohitvarma.ringwise.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import com.rohitvarma.ringwise.mobile.runtime.OneOffCarryForward
import com.rohitvarma.ringwise.mobile.widget.WidgetProximityStyle
import androidx.compose.runtime.produceState
import com.rohitvarma.ringwise.mobile.widget.WidgetAlarmIcons
import com.rohitvarma.ringwise.mobile.widget.widgetAdjustmentLabel
import com.rohitvarma.ringwise.mobile.data.WidgetAdjustmentConfiguration
import java.time.ZonedDateTime
import java.time.Duration
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.DialogProperties
import com.rohitvarma.ringwise.core.AlarmDefinition
import com.rohitvarma.ringwise.core.AlarmOccurrence
import com.rohitvarma.ringwise.core.DateOverflowPolicy
import com.rohitvarma.ringwise.core.GoogleTaskLink
import com.rohitvarma.ringwise.core.MonthlyPattern
import com.rohitvarma.ringwise.core.NextOccurrenceCalculator
import com.rohitvarma.ringwise.core.OccurrencePlanner
import com.rohitvarma.ringwise.core.OccurrenceState
import com.rohitvarma.ringwise.core.RecurrenceRule
import com.rohitvarma.ringwise.core.RotationAdvanceMode
import com.rohitvarma.ringwise.core.RotationPlan
import com.rohitvarma.ringwise.core.RotationStep
import com.rohitvarma.ringwise.core.Schedule
import com.rohitvarma.ringwise.core.WakeConfirmationMode
import com.rohitvarma.ringwise.mobile.data.AlarmImportMode
import com.rohitvarma.ringwise.mobile.data.AlarmSoundConfiguration
import com.rohitvarma.ringwise.mobile.data.AlarmSoundType
import com.rohitvarma.ringwise.mobile.data.AlarmVibrationConfiguration
import com.rohitvarma.ringwise.mobile.data.AppThemeConfiguration
import com.rohitvarma.ringwise.mobile.data.AppThemeColorCodec
import com.rohitvarma.ringwise.mobile.data.AppThemePreset
import com.rohitvarma.ringwise.mobile.data.AppUpdateInfo
import com.rohitvarma.ringwise.mobile.data.GradualVolumeConfiguration
import com.rohitvarma.ringwise.mobile.data.OccurrenceAdjustmentEntity
import com.rohitvarma.ringwise.mobile.data.RingingTimeoutConfiguration
import com.rohitvarma.ringwise.mobile.data.BannerAppearance
import com.rohitvarma.ringwise.mobile.data.BannerAppearancePreferences
import com.rohitvarma.ringwise.mobile.data.BannerSnoozeSlide
import com.rohitvarma.ringwise.mobile.data.RingingPresentationMode
import com.rohitvarma.ringwise.mobile.data.RingingPresentationPreferences
import com.rohitvarma.ringwise.mobile.data.SnoozeConfiguration
import com.rohitvarma.ringwise.mobile.data.SnoozePreferences
import com.rohitvarma.ringwise.mobile.data.UpcomingAdjustmentPreferences
import com.rohitvarma.ringwise.mobile.data.WakeConfirmationConfiguration
import com.rohitvarma.ringwise.mobile.data.nextOccurrenceForAlarm
import com.rohitvarma.ringwise.mobile.sync.FirstSyncConflictResolution
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Central design palette. Values keep the app's existing sky / amber / coral identity
 * but are tuned into cohesive layered tokens so surfaces, accents and text stay consistent.
 */
internal object Palette {
    private var configuration: AppThemeConfiguration = AppThemeConfiguration.DEFAULT

    fun applyTheme(value: AppThemeConfiguration) {
        configuration = AppThemeConfiguration.create(
            preset = value.preset,
            primaryArgb = value.primaryArgb,
            accentArgb = value.accentArgb,
        )
    }

    val preset: AppThemePreset get() = configuration.preset

    private val surfaces: ThemeSurfaces
        get() = when (configuration.preset) {
            AppThemePreset.COSMIC_INK -> ThemeSurfaces(
                0xFF1B123A, 0xFF060A19, 0xFF090C20, 0xFF15162D,
                0xFF1D1D38, 0xFF292640, 0xFF403456, 0xFF62557D,
            )
            AppThemePreset.RETRO_ARCADE -> ThemeSurfaces(
                0xFF32102E, 0xFF080E27, 0xFF100D24, 0xFF23132D,
                0xFF2D193A, 0xFF392448, 0xFF613353, 0xFF895473,
            )
            AppThemePreset.JADE_GARDEN -> ThemeSurfaces(
                0xFF12342D, 0xFF071512, 0xFF0A1916, 0xFF122922,
                0xFF1C332C, 0xFF29433A, 0xFF405A4C, 0xFF64806B,
            )
            AppThemePreset.NORTHERN_LIGHTS -> ThemeSurfaces(
                0xFF0B1B2E, 0xFF03070F, 0xFF060D18, 0xFF0B1624,
                0xFF111E2E, 0xFF18283A, 0xFF22384A, 0xFF305068,
            )
            AppThemePreset.SAKURA_NIGHT -> ThemeSurfaces(
                0xFF2A1426, 0xFF0C0710, 0xFF140A13, 0xFF1E101C,
                0xFF281626, 0xFF341E31, 0xFF472A43, 0xFF63405D,
            )
            AppThemePreset.DEEP_SEA -> ThemeSurfaces(
                0xFF06283A, 0xFF020A12, 0xFF04121C, 0xFF081B28,
                0xFF0D2433, 0xFF132E40, 0xFF1C4055, 0xFF285A74,
            )
            AppThemePreset.GOLDEN_DUNES -> ThemeSurfaces(
                0xFF2A1A10, 0xFF0C0806, 0xFF140D09, 0xFF1E140E,
                0xFF281B13, 0xFF34241A, 0xFF4A3424, 0xFF684A32,
            )
            AppThemePreset.PRISM_PARTY -> ThemeSurfaces(
                0xFF1B2442, 0xFF0B1025, 0xFF11172B, 0xFF1D263C,
                0xFF283148, 0xFF344056, 0xFF4B526C, 0xFF6E7395,
            )
            AppThemePreset.MIDNIGHT, AppThemePreset.CUSTOM -> ThemeSurfaces(
                inkTop = 0xFF0C1524,
                inkBottom = 0xFF05090F,
                base = 0xFF080E17,
                surfaceLow = 0xFF0F1826,
                surface = 0xFF141E2C,
                surfaceHigh = 0xFF1B2636,
                hairline = 0xFF233242,
                hairlineStrong = 0xFF31465C,
            )
            AppThemePreset.NEON_BERRY -> ThemeSurfaces(
                inkTop = 0xFF240B24,
                inkBottom = 0xFF08050D,
                base = 0xFF110811,
                surfaceLow = 0xFF1B0E1C,
                surface = 0xFF241326,
                surfaceHigh = 0xFF301A33,
                hairline = 0xFF432445,
                hairlineStrong = 0xFF603064,
            )
            AppThemePreset.SUNSET -> ThemeSurfaces(
                inkTop = 0xFF291211,
                inkBottom = 0xFF090607,
                base = 0xFF150B0B,
                surfaceLow = 0xFF211110,
                surface = 0xFF2B1716,
                surfaceHigh = 0xFF39201E,
                hairline = 0xFF4B2B27,
                hairlineStrong = 0xFF684038,
            )
            AppThemePreset.OCEAN -> ThemeSurfaces(
                inkTop = 0xFF082231,
                inkBottom = 0xFF03090E,
                base = 0xFF06131B,
                surfaceLow = 0xFF0A202B,
                surface = 0xFF0F2A37,
                surfaceHigh = 0xFF183847,
                hairline = 0xFF234959,
                hairlineStrong = 0xFF32657A,
            )
            AppThemePreset.FOREST -> ThemeSurfaces(
                inkTop = 0xFF0A241B,
                inkBottom = 0xFF030A07,
                base = 0xFF07150F,
                surfaceLow = 0xFF0D2118,
                surface = 0xFF132C21,
                surfaceHigh = 0xFF1B3A2C,
                hairline = 0xFF28503D,
                hairlineStrong = 0xFF397057,
            )
            AppThemePreset.AURORA -> ThemeSurfaces(
                inkTop = 0xFF082728,
                inkBottom = 0xFF070713,
                base = 0xFF081517,
                surfaceLow = 0xFF0D2224,
                surface = 0xFF132D30,
                surfaceHigh = 0xFF1B3B3F,
                hairline = 0xFF285054,
                hairlineStrong = 0xFF397177,
            )
            AppThemePreset.LAVENDER_HAZE -> ThemeSurfaces(
                inkTop = 0xFF211638,
                inkBottom = 0xFF090711,
                base = 0xFF120D1D,
                surfaceLow = 0xFF1B1429,
                surface = 0xFF251B35,
                surfaceHigh = 0xFF322647,
                hairline = 0xFF46355F,
                hairlineStrong = 0xFF624B82,
            )
            AppThemePreset.ROSE_GOLD -> ThemeSurfaces(
                inkTop = 0xFF2B141D,
                inkBottom = 0xFF0C0709,
                base = 0xFF180D12,
                surfaceLow = 0xFF221219,
                surface = 0xFF2E1922,
                surfaceHigh = 0xFF3D232D,
                hairline = 0xFF54313C,
                hairlineStrong = 0xFF744754,
            )
            AppThemePreset.CITRUS_POP -> ThemeSurfaces(
                inkTop = 0xFF2A1B08,
                inkBottom = 0xFF0B0905,
                base = 0xFF171106,
                surfaceLow = 0xFF21180A,
                surface = 0xFF2C210E,
                surfaceHigh = 0xFF3A2D15,
                hairline = 0xFF50401F,
                hairlineStrong = 0xFF705A2D,
            )
            AppThemePreset.MIAMI_NIGHTS -> ThemeSurfaces(
                inkTop = 0xFF2B0A26,
                inkBottom = 0xFF05050D,
                base = 0xFF130810,
                surfaceLow = 0xFF211020,
                surface = 0xFF2C142A,
                surfaceHigh = 0xFF3B1B39,
                hairline = 0xFF52274F,
                hairlineStrong = 0xFF75366F,
            )
            AppThemePreset.ULTRAVIOLET -> ThemeSurfaces(
                inkTop = 0xFF1E1040,
                inkBottom = 0xFF050611,
                base = 0xFF100A20,
                surfaceLow = 0xFF19112E,
                surface = 0xFF24183D,
                surfaceHigh = 0xFF332252,
                hairline = 0xFF47316B,
                hairlineStrong = 0xFF654894,
            )
            AppThemePreset.CHERRY_NOIR -> ThemeSurfaces(
                inkTop = 0xFF300B18,
                inkBottom = 0xFF080507,
                base = 0xFF18080F,
                surfaceLow = 0xFF240D16,
                surface = 0xFF31131D,
                surfaceHigh = 0xFF411B28,
                hairline = 0xFF582735,
                hairlineStrong = 0xFF7A394A,
            )
            AppThemePreset.EMERALD_LUXE -> ThemeSurfaces(
                inkTop = 0xFF06271E,
                inkBottom = 0xFF030907,
                base = 0xFF061510,
                surfaceLow = 0xFF0C211A,
                surface = 0xFF102E24,
                surfaceHigh = 0xFF193C30,
                hairline = 0xFF245344,
                hairlineStrong = 0xFF34745D,
            )
            AppThemePreset.CYBER_LIME -> ThemeSurfaces(
                inkTop = 0xFF20280A,
                inkBottom = 0xFF070805,
                base = 0xFF111407,
                surfaceLow = 0xFF1A1F0C,
                surface = 0xFF232A10,
                surfaceHigh = 0xFF303918,
                hairline = 0xFF424E22,
                hairlineStrong = 0xFF5E6E31,
            )
        }

    // Ink & surface layers (deepest → highest)
    val InkTop: Color get() = Color(surfaces.inkTop)
    val InkBottom: Color get() = Color(surfaces.inkBottom)
    val Base: Color get() = Color(surfaces.base)
    val SurfaceLow: Color get() = Color(surfaces.surfaceLow)
    val Surface: Color get() = Color(surfaces.surface)
    val SurfaceHigh: Color get() = Color(surfaces.surfaceHigh)

    // Hairlines
    val Hairline: Color get() = Color(surfaces.hairline)
    val HairlineStrong: Color get() = Color(surfaces.hairlineStrong)

    // Accents
    val Sky: Color get() = Color(configuration.primaryArgb)
    val SkyBright: Color get() = Sky.lightened(0.20f)
    val Amber: Color get() = Color(configuration.accentArgb)
    val AmberSoft: Color get() = Amber.lightened(0.14f)
    val Coral = Color(0xFFFF9DA5)
    val Mint = Color(0xFF8DE4C1)

    // Text
    val TextPrimary = Color(0xFFF1F5FB)
    val TextSecondary = Color(0xFFAEB7C8)
    val TextMuted = Color(0xFF6F7C91)
    val TextDisabled = Color(0xFF8794A5)

    // On-accent (for filled controls)
    val OnAccent: Color get() = readableContentColor(Sky)
    val OnSecondary: Color get() = readableContentColor(Amber)

    val AppBackground: Brush get() = Brush.verticalGradient(listOf(InkTop, InkBottom))
}

private data class ThemeSurfaces(
    val inkTop: Long,
    val inkBottom: Long,
    val base: Long,
    val surfaceLow: Long,
    val surface: Long,
    val surfaceHigh: Long,
    val hairline: Long,
    val hairlineStrong: Long,
)

private fun Color.lightened(amount: Float): Color = Color(
    red = red + (1f - red) * amount,
    green = green + (1f - green) * amount,
    blue = blue + (1f - blue) * amount,
    alpha = alpha,
)

internal fun readableContentColor(background: Color): Color {
    fun linear(value: Float): Double = if (value <= 0.04045f) {
        value / 12.92
    } else {
        Math.pow((value + 0.055) / 1.055, 2.4)
    }
    val luminance = 0.2126 * linear(background.red) +
        0.7152 * linear(background.green) +
        0.0722 * linear(background.blue)
    val whiteContrast = 1.05 / (luminance + 0.05)
    val darkContrast = (luminance + 0.05) / 0.05
    return if (darkContrast >= whiteContrast) Color(0xFF06121B) else Color.White
}

internal fun ringwiseColorScheme() = darkColorScheme(
    primary = Palette.Sky,
    onPrimary = Palette.OnAccent,
    secondary = Palette.Amber,
    onSecondary = Palette.OnSecondary,
    tertiary = Palette.Mint,
    background = Palette.Base,
    onBackground = Palette.TextPrimary,
    surface = Palette.Surface,
    onSurface = Palette.TextPrimary,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.TextSecondary,
    outline = Palette.HairlineStrong,
    outlineVariant = Palette.Hairline,
    error = Palette.Coral,
)

private const val DELETE_UNDO_SECONDS = 8

internal fun enqueuePendingDeletion(
    pendingAlarmIds: List<String>,
    alarmId: String,
): List<String> = if (alarmId in pendingAlarmIds) {
    pendingAlarmIds
} else {
    pendingAlarmIds + alarmId
}

internal fun enqueuePendingDeletions(
    pendingAlarmIds: List<String>,
    alarmIds: Iterable<String>,
): List<String> = alarmIds.fold(pendingAlarmIds, ::enqueuePendingDeletion)

internal fun selectedAfterLongPress(
    selectedAlarmIds: Set<String>,
    alarmId: String,
): Set<String> = selectedAlarmIds + alarmId

internal fun removePendingDeletion(
    pendingAlarmIds: List<String>,
    alarmId: String,
): List<String> = pendingAlarmIds.filterNot { it == alarmId }

data class AlarmSetupState(
    val notificationsReady: Boolean,
    val exactAlarmsReady: Boolean,
    val fullScreenReady: Boolean,
    val appearOnTopReady: Boolean,
) {
    val allReady: Boolean
        get() = notificationsReady && exactAlarmsReady && fullScreenReady && appearOnTopReady
}

data class SyncSetupUiState(
    val accountStateKnown: Boolean = true,
    val authenticationEnabled: Boolean,
    val transportEnabled: Boolean,
    val automaticSyncEnabled: Boolean,
    val ringOnThisDevice: Boolean,
    val otherRingingDeviceNames: List<String>,
    val deviceName: String,
    val pendingChangeCount: Int,
    val pendingConflictCount: Int,
    val accountEmail: String?,
    val busy: Boolean,
    val message: String?,
    val automaticStatus: String?,
    val lastChangeSyncStatus: String?,
    val lastSuccessfulCloudSyncAtEpochMilli: Long?,
    val preview: FirstSyncPreviewUiState?,
)

internal fun shouldShowCloudRestoreOnboarding(
    alarmsEmpty: Boolean,
    accountEmail: String?,
): Boolean = alarmsEmpty && accountEmail == null

data class FirstSyncPreviewUiState(
    val alarmUploadCount: Int,
    val tombstoneUploadCount: Int,
    val downloadCount: Int,
    val phoneDeletionCount: Int,
    val identicalCount: Int,
    val conflictCount: Int,
    val rejectedCount: Int,
    val safeAfterReview: Boolean,
    val conflicts: List<FirstSyncConflictUiState>,
)

data class FirstSyncConflictUiState(
    val recordId: String,
    val phoneLabel: String,
    val cloudLabel: String,
    val phoneDeleted: Boolean,
    val cloudDeleted: Boolean,
    val phoneRevision: Long,
    val cloudRevision: Long,
)

data class AlarmImportUiState(
    val alarmCount: Int,
    val newAlarmCount: Int,
    val matchingAlarmCount: Int,
    val exportedAt: Instant,
    val snoozeChoiceCount: Int,
    val sourceName: String,
    val dateLabel: String,
    val details: List<String>,
)

enum class SetupRequirement {
    NOTIFICATIONS,
    EXACT_ALARMS,
    FULL_SCREEN,
    APPEAR_ON_TOP,
}

enum class ScheduleKind(
    val title: String,
    val description: String,
) {
    DAILY("Daily", "Every day, alternate days, or any N-day interval"),
    WEEKLY("Weekly", "Choose weekdays and repeat every N weeks"),
    MONTHLY("Monthly", "Choose one or several calendar dates, or an ordinal weekday"),
    YEARLY("Yearly", "Choose a month and one or several calendar dates"),
    SPECIFIC_DATES("Specific dates", "Choose several individual calendar dates in one alarm"),
    HOURLY("Hourly window", "Repeat every N hours between a start and end time"),
    FIXED_INTERVAL("Repeating interval", "Repeat every N minutes from a start time"),
    ON_OFF("On / off cycle", "Repeat a block of active days followed by rest days"),
    COUNTDOWN("Countdown", "Ring after a duration measured from when you save"),
    ONCE("One-time", "Ring at this time on or after the selected start date"),
}

private val ScheduleKindPickerOrder = listOf(
    ScheduleKind.DAILY,
    ScheduleKind.WEEKLY,
    ScheduleKind.MONTHLY,
    ScheduleKind.YEARLY,
    ScheduleKind.ONCE,
    ScheduleKind.SPECIFIC_DATES,
    ScheduleKind.HOURLY,
    ScheduleKind.FIXED_INTERVAL,
    ScheduleKind.ON_OFF,
    ScheduleKind.COUNTDOWN,
)

private enum class AlarmListFilter(val title: String) {
    ALL("All"),
    ACTIVE("Active"),
    INACTIVE("Off"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    MONTHLY("Monthly"),
    YEARLY("Yearly"),
    ONE_TIME("One-time"),
    ADVANCED("Advanced"),
}

enum class ScheduleEndMode {
    FOREVER,
    ON_DATE,
    AFTER_COUNT,
}

enum class MonthlyPatternKind {
    DAY_OF_MONTH,
    NTH_WEEKDAY,
}

data class RotationStepDraft(
    val id: String,
    val title: String,
    val details: String? = null,
    val repeatCount: Int = 1,
)

private val RotationStepsStateSaver = Saver<
    MutableState<List<RotationStepDraft>>,
    ArrayList<String>,
    >(
    save = { state ->
        ArrayList(
            state.value.flatMap { step ->
                listOf(
                    step.id,
                    step.title,
                    step.details.orEmpty(),
                    step.repeatCount.toString(),
                )
            },
        )
    },
    restore = { saved ->
        mutableStateOf(
            saved.chunked(4).mapNotNull { fields ->
                if (fields.size != 4) return@mapNotNull null
                RotationStepDraft(
                    id = fields[0],
                    title = fields[1],
                    details = fields[2].ifEmpty { null },
                    repeatCount = fields[3].toIntOrNull()?.coerceAtLeast(1) ?: 1,
                )
            },
        )
    },
)

data class AlarmDraft(
    val label: String,
    val hour: Int,
    val minute: Int,
    val scheduleKind: ScheduleKind,
    val interval: Int,
    val selectedDays: Set<DayOfWeek>,
    val onDays: Int,
    val offDays: Int,
    val rotationEnabled: Boolean,
    val firstStep: String,
    val secondStep: String,
    val startDate: LocalDate = LocalDate.now(),
    val endMode: ScheduleEndMode = ScheduleEndMode.FOREVER,
    val endDateInclusive: LocalDate? = null,
    val maxOccurrences: Int? = null,
    val monthlyPatternKind: MonthlyPatternKind = MonthlyPatternKind.DAY_OF_MONTH,
    val monthlyDaysOfMonth: Set<Int> = setOf(startDate.dayOfMonth),
    val monthlyWeekOrdinal: Int = 1,
    val monthlyDayOfWeek: DayOfWeek = startDate.dayOfWeek,
    /** Days after (or, negative, before) the Nth weekday: 1 after the 2nd Saturday is its Sunday. */
    val monthlyDayOffset: Int = 0,
    val yearlyMonth: Month = startDate.month,
    val yearlyDayOfMonth: Int = startDate.dayOfMonth,
    val yearlyDaysOfMonth: Set<Int> = setOf(yearlyDayOfMonth),
    val overflowPolicy: DateOverflowPolicy = DateOverflowPolicy.CLAMP_TO_LAST_DAY,
    val specificDates: Set<LocalDate> = setOf(startDate),
    val hourlyEndHour: Int = 23,
    val hourlyEndMinute: Int = 59,
    val fixedIntervalMinutes: Int = 15,
    val countdownMinutes: Int = 10,
    val sourceRotationPlan: RotationPlan? = null,
    val rotationSteps: List<RotationStepDraft> = emptyList(),
    val nextRotationStepIdOverride: String? = null,
    val googleTasksEnabled: Boolean = false,
    val sourceGoogleTaskLink: GoogleTaskLink? = null,
    val wakeConfirmationMode: WakeConfirmationMode = WakeConfirmationMode.USE_APP_SETTING,
) {
    fun toSchedule(
        now: Instant,
        zoneId: ZoneId,
    ): Schedule {
        val localNow = now.atZone(zoneId)
        val today = localNow.toLocalDate()
        val time = LocalTime.of(hour, minute)
        val rule = when (scheduleKind) {
            ScheduleKind.DAILY -> RecurrenceRule.Daily(time, everyDays = interval.coerceAtLeast(1))
            ScheduleKind.WEEKLY -> RecurrenceRule.Weekly(
                time = time,
                days = selectedDays.ifEmpty { setOf(today.dayOfWeek) },
                everyWeeks = interval.coerceAtLeast(1),
            )
            ScheduleKind.MONTHLY -> RecurrenceRule.Monthly(
                time = time,
                pattern = when (monthlyPatternKind) {
                    MonthlyPatternKind.DAY_OF_MONTH -> MonthlyPattern.DaysOfMonth(
                        days = monthlyDaysOfMonth.filterTo(linkedSetOf()) { it in 1..31 }
                            .ifEmpty { setOf(startDate.dayOfMonth) },
                        overflowPolicy = overflowPolicy,
                    )
                    MonthlyPatternKind.NTH_WEEKDAY -> MonthlyPattern.NthWeekday(
                        ordinal = monthlyWeekOrdinal.takeIf { it == -1 }?.let { -1 }
                            ?: monthlyWeekOrdinal.coerceIn(1, 5),
                        dayOfWeek = monthlyDayOfWeek,
                        dayOffset = monthlyDayOffset.coerceIn(-6, 6),
                    )
                },
                everyMonths = interval.coerceAtLeast(1),
            )
            ScheduleKind.YEARLY -> RecurrenceRule.Yearly(
                time = time,
                month = yearlyMonth,
                daysOfMonth = yearlyDaysOfMonth.filterTo(linkedSetOf()) { it in 1..31 }
                    .ifEmpty { setOf(yearlyDayOfMonth.coerceIn(1, 31)) },
                everyYears = interval.coerceAtLeast(1),
                overflowPolicy = overflowPolicy,
            )
            ScheduleKind.SPECIFIC_DATES -> RecurrenceRule.SpecificDates(
                time = time,
                dates = specificDates.ifEmpty { setOf(startDate) },
            )
            ScheduleKind.HOURLY -> RecurrenceRule.HourlyWindow(
                startTime = time,
                endTimeInclusive = maxOf(
                    time,
                    LocalTime.of(hourlyEndHour, hourlyEndMinute),
                ),
                everyHours = interval.coerceAtLeast(1),
                days = selectedDays.ifEmpty { DayOfWeek.entries.toSet() },
            )
            ScheduleKind.FIXED_INTERVAL -> RecurrenceRule.FixedInterval(
                startTime = time,
                everyMinutes = fixedIntervalMinutes.coerceAtLeast(1),
            )
            ScheduleKind.ON_OFF -> RecurrenceRule.OnOffCycle(
                time = time,
                onDays = onDays.coerceAtLeast(1),
                offDays = offDays.coerceAtLeast(1),
            )
            ScheduleKind.COUNTDOWN -> {
                val unroundedTarget = now
                    .plusSeconds(countdownMinutes.coerceAtLeast(1) * 60L)
                    .atZone(zoneId)
                val target = if (unroundedTarget.second == 0 && unroundedTarget.nano == 0) {
                    unroundedTarget
                } else {
                    unroundedTarget.plusMinutes(1).withSecond(0).withNano(0)
                }
                RecurrenceRule.Once(target.toLocalDate(), target.toLocalTime())
            }
            ScheduleKind.ONCE -> {
                val earliestDate = maxOf(startDate, today)
                val date = if (
                    earliestDate > today || time > localNow.toLocalTime()
                ) {
                    earliestDate
                } else {
                    today.plusDays(1)
                }
                RecurrenceRule.Once(date, time)
            }
        }
        val scheduleStartDate = if (scheduleKind == ScheduleKind.COUNTDOWN) {
            (rule as RecurrenceRule.Once).date
        } else {
            startDate
        }
        val hasConfigurableEnd = scheduleKind != ScheduleKind.ONCE &&
            scheduleKind != ScheduleKind.COUNTDOWN
        return Schedule(
            zoneId = zoneId,
            startDate = scheduleStartDate,
            rule = rule,
            endDateInclusive = if (
                hasConfigurableEnd && endMode == ScheduleEndMode.ON_DATE
            ) {
                maxOf(endDateInclusive ?: scheduleStartDate, scheduleStartDate)
            } else {
                null
            },
            maxOccurrences = if (
                hasConfigurableEnd && endMode == ScheduleEndMode.AFTER_COUNT
            ) {
                maxOccurrences?.coerceAtLeast(1) ?: 1
            } else {
                null
            },
        )
    }

    fun toAlarmDefinition(
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): AlarmDefinition {
        return AlarmDefinition(
            id = UUID.randomUUID().toString(),
            label = label.trim().ifBlank { "Alarm" },
            enabled = true,
            schedule = toSchedule(now, zoneId),
            rotationPlan = toRotationPlan(),
            googleTaskLink = if (googleTasksEnabled) {
                sourceGoogleTaskLink ?: GoogleTaskLink()
            } else {
                null
            },
            wakeConfirmationMode = wakeConfirmationMode,
            createdAt = now,
            updatedAt = now,
        )
    }

    fun toUpdatedAlarmDefinition(
        existing: AlarmDefinition,
        now: Instant = Instant.now(),
        pendingRotationStepId: String? = null,
    ): AlarmDefinition {
        val rotationPlan = toRotationPlan()
        return existing.copy(
            label = label.trim().ifBlank { "Alarm" },
            schedule = toSchedule(now, existing.schedule.zoneId).copy(
                excludedDates = existing.schedule.excludedDates,
            ),
            rotationPlan = rotationPlan,
            rotationPosition = when {
                rotationPlan == null -> 0
                nextRotationStepIdOverride != null ->
                    rotationPlan.positionForStep(nextRotationStepIdOverride)
                        ?: existing.rotationPosition
                pendingRotationStepId != null ->
                    rotationPlan.positionForStep(pendingRotationStepId)
                        ?: existing.rotationPosition
                else -> existing.rotationPosition
            },
            googleTaskLink = if (googleTasksEnabled) {
                existing.googleTaskLink ?: sourceGoogleTaskLink ?: GoogleTaskLink()
            } else {
                null
            },
            wakeConfirmationMode = wakeConfirmationMode,
            revision = existing.revision + 1,
            updatedAt = maxOf(now, existing.createdAt),
        )
    }

    private fun toRotationPlan(): RotationPlan? {
        if (!rotationEnabled) return null
        return RotationPlan(
            steps = editableRotationSteps().map { step ->
                RotationStep(
                    id = step.id,
                    title = step.title.trim(),
                    details = step.details,
                    repeatCount = step.repeatCount.coerceAtLeast(1),
                )
            },
            advanceMode = sourceRotationPlan?.advanceMode
                ?: RotationAdvanceMode.EACH_OCCURRENCE,
        )
    }

    fun editableRotationSteps(): List<RotationStepDraft> = rotationSteps.ifEmpty {
        listOf(
            RotationStepDraft("step-1", firstStep),
            RotationStepDraft("step-2", secondStep),
        )
    }

    private fun RotationPlan.positionForStep(stepId: String): Long? {
        var position = 0L
        for (step in steps) {
            if (step.id == stepId) return position
            position += step.repeatCount
        }
        return null
    }

    companion object {
        fun fromAlarmDefinition(alarm: AlarmDefinition): AlarmDraft {
            val schedule = alarm.schedule
            val rule = schedule.rule
            val time = when (rule) {
                is RecurrenceRule.Once -> rule.time
                is RecurrenceRule.Daily -> rule.time
                is RecurrenceRule.Weekly -> rule.time
                is RecurrenceRule.Monthly -> rule.time
                is RecurrenceRule.Yearly -> rule.time
                is RecurrenceRule.SpecificDates -> rule.time
                is RecurrenceRule.HourlyWindow -> rule.startTime
                is RecurrenceRule.FixedInterval -> rule.startTime
                is RecurrenceRule.OnOffCycle -> rule.time
            }
            val monthlyPattern = (rule as? RecurrenceRule.Monthly)?.pattern
            val rotationPlan = alarm.rotationPlan
            return AlarmDraft(
                label = alarm.label,
                hour = time.hour,
                minute = time.minute,
                scheduleKind = when (rule) {
                    is RecurrenceRule.Once -> ScheduleKind.ONCE
                    is RecurrenceRule.Daily -> ScheduleKind.DAILY
                    is RecurrenceRule.Weekly -> ScheduleKind.WEEKLY
                    is RecurrenceRule.Monthly -> ScheduleKind.MONTHLY
                    is RecurrenceRule.Yearly -> ScheduleKind.YEARLY
                    is RecurrenceRule.SpecificDates -> ScheduleKind.SPECIFIC_DATES
                    is RecurrenceRule.HourlyWindow -> ScheduleKind.HOURLY
                    is RecurrenceRule.FixedInterval -> ScheduleKind.FIXED_INTERVAL
                    is RecurrenceRule.OnOffCycle -> ScheduleKind.ON_OFF
                },
                interval = when (rule) {
                    is RecurrenceRule.Daily -> rule.everyDays
                    is RecurrenceRule.Weekly -> rule.everyWeeks
                    is RecurrenceRule.Monthly -> rule.everyMonths
                    is RecurrenceRule.Yearly -> rule.everyYears
                    is RecurrenceRule.HourlyWindow -> rule.everyHours
                    else -> 1
                },
                selectedDays = when (rule) {
                    is RecurrenceRule.Weekly -> rule.days
                    is RecurrenceRule.HourlyWindow -> rule.days
                    else -> setOf(schedule.startDate.dayOfWeek)
                },
                onDays = (rule as? RecurrenceRule.OnOffCycle)?.onDays ?: 1,
                offDays = (rule as? RecurrenceRule.OnOffCycle)?.offDays ?: 1,
                rotationEnabled = rotationPlan != null,
                firstStep = rotationPlan?.steps?.getOrNull(0)?.title.orEmpty(),
                secondStep = rotationPlan?.steps?.getOrNull(1)?.title.orEmpty(),
                startDate = schedule.startDate,
                endMode = when {
                    schedule.maxOccurrences != null -> ScheduleEndMode.AFTER_COUNT
                    schedule.endDateInclusive != null -> ScheduleEndMode.ON_DATE
                    else -> ScheduleEndMode.FOREVER
                },
                endDateInclusive = schedule.endDateInclusive,
                maxOccurrences = schedule.maxOccurrences,
                monthlyPatternKind = if (monthlyPattern is MonthlyPattern.NthWeekday) {
                    MonthlyPatternKind.NTH_WEEKDAY
                } else {
                    MonthlyPatternKind.DAY_OF_MONTH
                },
                monthlyDaysOfMonth = when (monthlyPattern) {
                    is MonthlyPattern.DayOfMonth -> setOf(monthlyPattern.day)
                    is MonthlyPattern.DaysOfMonth -> monthlyPattern.days
                    else -> setOf(schedule.startDate.dayOfMonth)
                },
                monthlyWeekOrdinal = (monthlyPattern as? MonthlyPattern.NthWeekday)?.ordinal ?: 1,
                monthlyDayOfWeek = (monthlyPattern as? MonthlyPattern.NthWeekday)?.dayOfWeek
                    ?: schedule.startDate.dayOfWeek,
                monthlyDayOffset = (monthlyPattern as? MonthlyPattern.NthWeekday)?.dayOffset ?: 0,
                yearlyMonth = (rule as? RecurrenceRule.Yearly)?.month ?: schedule.startDate.month,
                yearlyDayOfMonth = (rule as? RecurrenceRule.Yearly)?.dayOfMonth
                    ?: schedule.startDate.dayOfMonth,
                yearlyDaysOfMonth = (rule as? RecurrenceRule.Yearly)?.daysOfMonth
                    ?: setOf(schedule.startDate.dayOfMonth),
                overflowPolicy = when (rule) {
                    is RecurrenceRule.Monthly -> when (val pattern = rule.pattern) {
                        is MonthlyPattern.DayOfMonth -> pattern.overflowPolicy
                        is MonthlyPattern.DaysOfMonth -> pattern.overflowPolicy
                        is MonthlyPattern.NthWeekday -> DateOverflowPolicy.CLAMP_TO_LAST_DAY
                    }
                    is RecurrenceRule.Yearly -> rule.overflowPolicy
                    else -> DateOverflowPolicy.CLAMP_TO_LAST_DAY
                },
                specificDates = (rule as? RecurrenceRule.SpecificDates)?.dates
                    ?: setOf(schedule.startDate),
                hourlyEndHour = (rule as? RecurrenceRule.HourlyWindow)?.endTimeInclusive?.hour
                    ?: 23,
                hourlyEndMinute = (rule as? RecurrenceRule.HourlyWindow)?.endTimeInclusive?.minute
                    ?: 59,
                fixedIntervalMinutes = (rule as? RecurrenceRule.FixedInterval)?.everyMinutes ?: 15,
                sourceRotationPlan = rotationPlan,
                rotationSteps = rotationPlan?.steps?.map { step ->
                    RotationStepDraft(
                        id = step.id,
                        title = step.title,
                        details = step.details,
                        repeatCount = step.repeatCount,
                    )
                }.orEmpty(),
                googleTasksEnabled = alarm.googleTaskLink != null,
                sourceGoogleTaskLink = alarm.googleTaskLink,
                wakeConfirmationMode = alarm.wakeConfirmationMode,
            )
        }
    }
}

@Composable
fun RingwiseApp(
    alarms: List<AlarmDefinition>,
    activeOccurrence: AlarmOccurrence?,
    activeOccurrences: List<AlarmOccurrence>,
    occurrenceAdjustments: List<OccurrenceAdjustmentEntity>,
    skippedOccurrences: List<AlarmOccurrence>,
    missedOccurrences: List<AlarmOccurrence>,
    setupState: AlarmSetupState,
    snoozeConfiguration: SnoozeConfiguration,
    upcomingAdjustmentMinutes: Int,
    widgetAdjustmentConfiguration: WidgetAdjustmentConfiguration,
    gradualVolumeConfiguration: GradualVolumeConfiguration,
    alarmVibrationConfiguration: AlarmVibrationConfiguration,
    alarmSoundConfiguration: AlarmSoundConfiguration,
    alarmSoundTitle: String,
    appThemeConfiguration: AppThemeConfiguration,
    wakeConfirmationConfiguration: WakeConfirmationConfiguration,
    ringingTimeoutConfiguration: RingingTimeoutConfiguration,
    syncSetupState: SyncSetupUiState,
    googleTasksAccountEmail: String?,
    googleTasksBusy: Boolean,
    googleTasksMessage: String?,
    requestedAlarmDraft: AlarmDraft?,
    onRequestedAlarmDraftConsumed: () -> Unit,
    requestedDeviceRingingSettings: Boolean,
    onRequestedDeviceRingingSettingsConsumed: () -> Unit,
    requestedEditAlarmId: String?,
    onRequestedEditAlarmConsumed: () -> Unit,
    onRequestSetup: (SetupRequirement) -> Unit,
    onCreateAlarm: (AlarmDraft) -> Unit,
    onUpdateAlarm: (AlarmDefinition, AlarmDraft) -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onSkipNext: (String) -> Unit,
    onUndoSkip: (String) -> Unit,
    onRestoreAdjustment: (String, Long) -> Unit = { _, _ -> },
    onMissedDone: (AlarmOccurrence) -> Unit,
    onMissedRemind: (AlarmOccurrence) -> Unit,
    onBulkSetEnabled: (Set<String>, Boolean) -> Unit,
    onDelete: (String, () -> Unit) -> Unit,
    onSaveSnoozeConfiguration: (SnoozeConfiguration) -> Unit,
    onSaveUpcomingAdjustment: (Int) -> Unit,
    onSaveWidgetAdjustments: (WidgetAdjustmentConfiguration) -> Unit,
    onSaveGradualVolume: (GradualVolumeConfiguration) -> Unit,
    onSaveAlarmVibration: (AlarmVibrationConfiguration) -> Unit,
    onChooseAlarmSound: (AlarmSoundType) -> Unit,
    onSaveAlarmSound: (AlarmSoundConfiguration) -> Unit,
    onSaveAppTheme: (AppThemeConfiguration) -> Unit,
    onSaveWakeConfirmation: (WakeConfirmationConfiguration) -> Unit,
    onSaveRingingTimeout: (RingingTimeoutConfiguration) -> Unit,
    onConnectGoogle: () -> Unit,
    onConnectGoogleTasks: () -> Unit,
    onDisconnectGoogleTasks: () -> Unit,
    onDisconnectGoogle: () -> Unit,
    onPreviewFirstSync: () -> Unit,
    onRunAutomaticSync: () -> Unit,
    onSetRingOnThisDevice: (Boolean) -> Unit,
    onApplyFirstSync: (Boolean, Map<String, FirstSyncConflictResolution>) -> Unit,
    transferBusy: Boolean,
    transferMessage: String?,
    importPreview: AlarmImportUiState?,
    onExport: () -> Unit,
    onChooseImport: () -> Unit,
    onChooseLegacyImport: () -> Unit,
    onDismissImport: () -> Unit,
    onConfirmImport: (AlarmImportMode, Boolean) -> Unit,
    onOpenVoiceAlarm: () -> Unit,
    onOpenReliabilityHistory: () -> Unit,
    appUpdateState: AppUpdateUiState,
    onCheckForUpdates: () -> Unit,
    onGetUpdate: (AppUpdateInfo) -> Unit,
    onDismissUpdateBanner: (AppUpdateInfo) -> Unit,
    onSetUpdateNotifications: (Boolean) -> Unit,
) {
    var editorVisible by rememberSaveable { mutableStateOf(false) }
    var settingsVisible by rememberSaveable { mutableStateOf(false) }
    var openCloudSyncSettingsRequested by rememberSaveable { mutableStateOf(false) }
    var themeEditorVisible by rememberSaveable { mutableStateOf(false) }
    var editingAlarmId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSkipAlarmId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteCandidateAlarmId by rememberSaveable { mutableStateOf<String?>(null) }
    var bulkDeleteCandidateAlarmIds by rememberSaveable {
        mutableStateOf<List<String>>(emptyList())
    }
    var pendingDeleteAlarmIds by rememberSaveable {
        mutableStateOf<List<String>>(emptyList())
    }
    // When each pending deletion started (elapsed realtime), and one shared clock for the banner.
    var deleteStartedAtByAlarmId by remember {
        mutableStateOf(emptyMap<String, Long>())
    }
    val deleteClock by produceState(android.os.SystemClock.elapsedRealtime(), pendingDeleteAlarmIds.isNotEmpty()) {
        while (pendingDeleteAlarmIds.isNotEmpty()) {
            value = android.os.SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    var deleteCommitStartedAlarmIds by remember {
        mutableStateOf(emptySet<String>())
    }
    var firstSyncConfirmationVisible by rememberSaveable { mutableStateOf(false) }
    var firstSyncConflictResolutions by remember {
        mutableStateOf(emptyMap<String, FirstSyncConflictResolution>())
    }
    var alarmSearchQuery by rememberSaveable { mutableStateOf("") }
    var alarmListFilter by rememberSaveable { mutableStateOf(AlarmListFilter.ALL) }
    var alarmSearchVisible by rememberSaveable { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedAlarmIds by remember { mutableStateOf(emptySet<String>()) }
    val visibleAlarms = remember(alarms, alarmSearchQuery, alarmListFilter) {
        alarms.filter { alarm ->
            alarm.matchesSearch(alarmSearchQuery) && alarm.matchesFilter(alarmListFilter)
        }
    }
    var finishedExpanded by rememberSaveable { mutableStateOf(false) }
    // True when the bulk delete came from the Finished row, so the dialog can say so.
    var bulkDeleteFinished by rememberSaveable { mutableStateOf(false) }
    // Each card's next ring, and the Today / Tomorrow / This week / Later / Off grouping built from it.
    val nextByAlarm = remember(visibleAlarms, activeOccurrences, occurrenceAdjustments, skippedOccurrences) {
        val now = Instant.now()
        visibleAlarms.associate { alarm ->
            alarm.id to nextOccurrenceForCard(
                alarm = alarm,
                activeOccurrences = activeOccurrences,
                occurrenceAdjustments = occurrenceAdjustments,
                skippedOccurrences = skippedOccurrences,
                after = now,
            )
        }
    }
    val sections = remember(visibleAlarms, nextByAlarm) {
        val now = ZonedDateTime.now()
        visibleAlarms.groupBy { alarm -> alarmListSection(alarm.enabled, nextByAlarm[alarm.id]?.effectiveAt, now) }
    }
    val editingAlarm = editingAlarmId?.let { id -> alarms.firstOrNull { it.id == id } }
    val pendingDeleteAlarm = pendingDeleteAlarmIds
        .asReversed()
        .firstNotNullOfOrNull { id -> alarms.firstOrNull { it.id == id } }
    val showCloudRestoreOnboarding = shouldShowCloudRestoreOnboarding(
        alarmsEmpty = alarms.isEmpty(),
        accountEmail = syncSetupState.accountEmail,
    )
    LaunchedEffect(requestedAlarmDraft) {
        if (requestedAlarmDraft != null) {
            settingsVisible = false
            selectionMode = false
            selectedAlarmIds = emptySet()
            editingAlarmId = null
            editorVisible = true
        }
    }
    LaunchedEffect(requestedDeviceRingingSettings) {
        if (requestedDeviceRingingSettings) {
            editorVisible = false
            themeEditorVisible = false
            selectionMode = false
            selectedAlarmIds = emptySet()
            openCloudSyncSettingsRequested = true
            settingsVisible = true
            onRequestedDeviceRingingSettingsConsumed()
        }
    }
    LaunchedEffect(requestedEditAlarmId, alarms) {
        // On a cold start the list is still loading; wait until the requested alarm arrives so the
        // editor never opens as a blank new alarm.
        val alarmId = requestedEditAlarmId ?: return@LaunchedEffect
        if (alarms.none { it.id == alarmId }) return@LaunchedEffect
        settingsVisible = false
        themeEditorVisible = false
        selectionMode = false
        selectedAlarmIds = emptySet()
        editingAlarmId = alarmId
        editorVisible = true
        onRequestedEditAlarmConsumed()
    }
    LaunchedEffect(syncSetupState.preview) {
        firstSyncConflictResolutions = emptyMap()
        firstSyncConfirmationVisible = false
    }
    pendingDeleteAlarmIds.forEach { alarmId ->
        key(alarmId) {
            LaunchedEffect(alarmId) {
                // Record the start once and wait out the undo window. Undo removes this key, which
                // cancels the wait; no per-second state is written, so a bulk delete of many
                // alarms does not recompose the whole screen for every one of them every second.
                if (alarmId !in deleteStartedAtByAlarmId) {
                    deleteStartedAtByAlarmId = deleteStartedAtByAlarmId +
                        (alarmId to android.os.SystemClock.elapsedRealtime())
                }
                val startedAt = deleteStartedAtByAlarmId.getValue(alarmId)
                delay((DELETE_UNDO_SECONDS * 1_000L - (android.os.SystemClock.elapsedRealtime() - startedAt))
                    .coerceAtLeast(0L))
                if (alarmId !in pendingDeleteAlarmIds) return@LaunchedEffect
                deleteCommitStartedAlarmIds = deleteCommitStartedAlarmIds + alarmId
                onDelete(alarmId) {
                    pendingDeleteAlarmIds = removePendingDeletion(
                        pendingDeleteAlarmIds,
                        alarmId,
                    )
                    deleteStartedAtByAlarmId =
                        deleteStartedAtByAlarmId - alarmId
                    deleteCommitStartedAlarmIds = deleteCommitStartedAlarmIds - alarmId
                }
            }
        }
    }
    BackHandler(enabled = themeEditorVisible) {
        themeEditorVisible = false
    }
    BackHandler(enabled = settingsVisible && !themeEditorVisible) {
        settingsVisible = false
    }
    BackHandler(enabled = selectionMode && !settingsVisible) {
        selectionMode = false
        selectedAlarmIds = emptySet()
    }
    val colorScheme = ringwiseColorScheme()
    MaterialTheme(colorScheme = colorScheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = colorScheme.background) {
            if (showCloudRestoreOnboarding) {
                CloudRestoreOnboarding(
                    busy = syncSetupState.busy,
                    message = syncSetupState.message,
                    onContinueWithGoogle = onConnectGoogle,
                )
            } else if (themeEditorVisible) {
                AppThemeScreen(
                    configuration = appThemeConfiguration,
                    onBack = { themeEditorVisible = false },
                    onSave = onSaveAppTheme,
                )
            } else if (settingsVisible) {
                SettingsScreen(
                    appThemeConfiguration = appThemeConfiguration,
                    wakeConfirmationConfiguration = wakeConfirmationConfiguration,
                    ringingTimeoutConfiguration = ringingTimeoutConfiguration,
                    snoozeConfiguration = snoozeConfiguration,
                    upcomingAdjustmentMinutes = upcomingAdjustmentMinutes,
                    widgetAdjustmentConfiguration = widgetAdjustmentConfiguration,
                    gradualVolumeConfiguration = gradualVolumeConfiguration,
                    alarmVibrationConfiguration = alarmVibrationConfiguration,
                    alarmSoundConfiguration = alarmSoundConfiguration,
                    alarmSoundTitle = alarmSoundTitle,
                    syncSetupState = syncSetupState,
                    googleTasksAccountEmail = googleTasksAccountEmail,
                    googleTasksBusy = googleTasksBusy,
                    googleTasksMessage = googleTasksMessage,
                    transferBusy = transferBusy,
                    transferMessage = transferMessage,
                    openCloudSyncRequested = openCloudSyncSettingsRequested,
                    onOpenCloudSyncRequestConsumed = {
                        openCloudSyncSettingsRequested = false
                    },
                    onBack = { settingsVisible = false },
                    onOpenAppTheme = { themeEditorVisible = true },
                    onSaveWakeConfirmation = onSaveWakeConfirmation,
                    onSaveRingingTimeout = onSaveRingingTimeout,
                    onSaveSnooze = onSaveSnoozeConfiguration,
                    onSaveUpcomingAdjustment = onSaveUpcomingAdjustment,
                    onSaveWidgetAdjustments = onSaveWidgetAdjustments,
                    onSaveGradualVolume = onSaveGradualVolume,
                    onSaveAlarmVibration = onSaveAlarmVibration,
                    onChooseAlarmSound = onChooseAlarmSound,
                    onSaveAlarmSound = onSaveAlarmSound,
                    onConnectGoogle = onConnectGoogle,
                    onConnectGoogleTasks = onConnectGoogleTasks,
                    onDisconnectGoogleTasks = onDisconnectGoogleTasks,
                    onDisconnectGoogle = onDisconnectGoogle,
                    onPreviewFirstSync = onPreviewFirstSync,
                    onRunAutomaticSync = onRunAutomaticSync,
                    onSetRingOnThisDevice = onSetRingOnThisDevice,
                    onRequestApplyFirstSync = { firstSyncConfirmationVisible = true },
                    conflictResolutions = firstSyncConflictResolutions,
                    onResolveConflict = { recordId, resolution ->
                        firstSyncConflictResolutions = firstSyncConflictResolutions +
                            (recordId to resolution)
                    },
                    onExport = onExport,
                    onImport = onChooseImport,
                    onLegacyImport = onChooseLegacyImport,
                    onOpenReliabilityHistory = onOpenReliabilityHistory,
                    appUpdateState = appUpdateState,
                    onCheckForUpdates = onCheckForUpdates,
                    onGetUpdate = onGetUpdate,
                    onSetUpdateNotifications = onSetUpdateNotifications,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .themeBackdrop(ambient = ambientMotionAllowed()),
                ) {
                    ThemeAmbience()
                    LazyColumn(
                        modifier = Modifier
                            .statusBarsPadding()
                            .navigationBarsPadding(),
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            top = 20.dp,
                            end = 20.dp,
                            bottom = 112.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RingwiseLogo(size = 54.dp, cornerRadius = 17.dp)
                                Column(Modifier.padding(start = 14.dp)) {
                                    Text(
                                        text = "Ringwise",
                                        color = Palette.TextPrimary,
                                        fontSize = 32.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = (-0.5).sp,
                                    )
                                    Text(
                                        text = "Complex schedules. Calm control.",
                                        color = Palette.TextSecondary,
                                        fontSize = 13.sp,
                                    )
                                }
                            }
                            Surface(
                                onClick = {
                                    selectionMode = false
                                    selectedAlarmIds = emptySet()
                                    settingsVisible = true
                                },
                                color = Palette.SurfaceHigh,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, Palette.Hairline),
                            ) {
                                Text(
                                    "Settings",
                                    color = Palette.SkyBright,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.3.sp,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                                )
                            }
                        }
                    }
                    homeCloudNotice(
                        accountStateKnown = syncSetupState.accountStateKnown,
                        accountConnected = syncSetupState.accountEmail != null,
                        automaticSyncEnabled = syncSetupState.automaticSyncEnabled,
                    )?.let { notice ->
                        item {
                            CloudConnectionBanner(
                                notice = notice,
                                ringOnThisDevice = syncSetupState.ringOnThisDevice,
                                onOpenSettings = {
                                    selectionMode = false
                                    selectedAlarmIds = emptySet()
                                    openCloudSyncSettingsRequested = true
                                    settingsVisible = true
                                },
                            )
                        }
                    }
                    item {
                        NextAlarmCard(
                            occurrence = activeOccurrence,
                            alarms = alarms,
                            onRestoreAdjustment = activeOccurrence?.takeIf { it.adjustedAt != null }?.let { occ ->
                                { onRestoreAdjustment(occ.alarmId, occ.scheduledAt.toEpochMilli()) }
                            },
                        )
                    }
                    if (syncSetupState.automaticSyncEnabled && !syncSetupState.ringOnThisDevice) {
                        item {
                            RingDisabledBanner(
                                busy = syncSetupState.busy,
                                onEnable = { onSetRingOnThisDevice(true) },
                                onOpenSettings = {
                                    selectionMode = false
                                    selectedAlarmIds = emptySet()
                                    openCloudSyncSettingsRequested = true
                                    settingsVisible = true
                                },
                            )
                        }
                    }
                    if (
                        syncSetupState.automaticSyncEnabled &&
                        syncSetupState.ringOnThisDevice &&
                        syncSetupState.otherRingingDeviceNames.isNotEmpty()
                    ) {
                        item {
                            MultipleRingingPhonesBanner(
                                otherDeviceNames = syncSetupState.otherRingingDeviceNames,
                                busy = syncSetupState.busy,
                                onMakeViewOnly = { onSetRingOnThisDevice(false) },
                                onOpenSettings = {
                                    selectionMode = false
                                    selectedAlarmIds = emptySet()
                                    openCloudSyncSettingsRequested = true
                                    settingsVisible = true
                                },
                            )
                        }
                    }
                    if (!setupState.allReady) {
                        item { SetupCard(setupState, onRequestSetup) }
                    }
                    if (missedOccurrences.isNotEmpty()) {
                        item {
                            MissedAlarmFollowUpsCard(
                                occurrences = missedOccurrences,
                                alarms = alarms,
                                onDone = onMissedDone,
                                onRemind = onMissedRemind,
                            )
                        }
                    }
                    val bannerUpdate = appUpdateState.bannerUpdate
                    if (
                        bannerUpdate != null &&
                        activeOccurrences.none { it.state == OccurrenceState.RINGING }
                    ) {
                        item(key = "app-update-banner") {
                            AppUpdateBanner(
                                update = bannerUpdate,
                                installedVersionName = appUpdateState.installedVersionName,
                                onGetUpdate = { onGetUpdate(bannerUpdate) },
                                onNotNow = { onDismissUpdateBanner(bannerUpdate) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                    item {
                        AlarmListHeader(
                            visibleAlarmCount = visibleAlarms.size,
                            totalAlarmCount = alarms.size,
                            searchVisible = alarmSearchVisible,
                            searchActive = alarmSearchQuery.isNotBlank() ||
                                alarmListFilter != AlarmListFilter.ALL,
                            selectionMode = selectionMode,
                            selectedCount = selectedAlarmIds.size,
                            onToggleSearch = { alarmSearchVisible = !alarmSearchVisible },
                            onStartSelection = { selectionMode = true },
                            onCancelSelection = {
                                selectionMode = false
                                selectedAlarmIds = emptySet()
                            },
                        )
                    }
                    if (!selectionMode && alarms.isNotEmpty() && alarmSearchVisible) {
                        item {
                            AlarmSearchAndFilters(
                                query = alarmSearchQuery,
                                selectedFilter = alarmListFilter,
                                resultCount = visibleAlarms.size,
                                totalCount = alarms.size,
                                onQueryChange = { alarmSearchQuery = it },
                                onFilterChange = { alarmListFilter = it },
                                onClear = {
                                    alarmSearchQuery = ""
                                    alarmListFilter = AlarmListFilter.ALL
                                },
                            )
                        }
                    }
                    if (selectionMode && visibleAlarms.isNotEmpty()) {
                        item {
                            BulkAlarmActions(
                                selectedCount = selectedAlarmIds.size,
                                allSelected = visibleAlarms.all { it.id in selectedAlarmIds },
                                onToggleAll = {
                                    val visibleIds = visibleAlarms.mapTo(mutableSetOf(), AlarmDefinition::id)
                                    selectedAlarmIds = if (visibleIds.all(selectedAlarmIds::contains)) {
                                        selectedAlarmIds - visibleIds
                                    } else {
                                        selectedAlarmIds + visibleIds
                                    }
                                },
                                onSetEnabled = { enabled ->
                                    if (selectedAlarmIds.isNotEmpty()) {
                                        onBulkSetEnabled(selectedAlarmIds, enabled)
                                        selectionMode = false
                                        selectedAlarmIds = emptySet()
                                    }
                                },
                                onDelete = {
                                    bulkDeleteFinished = false
                                    bulkDeleteCandidateAlarmIds = selectedAlarmIds
                                        .filter { selectedId ->
                                            alarms.any { alarm -> alarm.id == selectedId } &&
                                                selectedId !in pendingDeleteAlarmIds
                                        }
                                },
                            )
                        }
                    }
                    if (alarms.isEmpty()) {
                        item {
                            EmptyAlarmCard(
                                onCreate = {
                                    editingAlarmId = null
                                    editorVisible = true
                                },
                            )
                        }
                    } else if (visibleAlarms.isEmpty()) {
                        item {
                            NoMatchingAlarmsCard(
                                onClear = {
                                    alarmSearchQuery = ""
                                    alarmListFilter = AlarmListFilter.ALL
                                },
                            )
                        }
                    } else {
                        // Group by when each alarm next rings; a moved or skipped alarm glides to
                        // its new place instead of jumping.
                        AlarmListSection.entries.forEach { section ->
                            val sectionAlarms = sections[section].orEmpty()
                            if (sectionAlarms.isEmpty()) return@forEach
                            // Finished alarms stay tucked away unless asked for, or while searching.
                            val collapsible = section == AlarmListSection.FINISHED && !alarmSearchVisible
                            if (collapsible) {
                                item(key = "section-finished-toggle") {
                                    FinishedAlarmsRow(
                                        count = sectionAlarms.size,
                                        expanded = finishedExpanded,
                                        onToggle = { finishedExpanded = !finishedExpanded },
                                        onDeleteAll = {
                                            bulkDeleteFinished = true
                                            bulkDeleteCandidateAlarmIds = sectionAlarms.map(AlarmDefinition::id)
                                        },
                                    )
                                }
                                if (!finishedExpanded) return@forEach
                            } else {
                                stickyHeader(key = "section-${section.name}") {
                                    AlarmSectionHeader(section, sectionAlarms.size)
                                }
                            }
                            items(sectionAlarms, key = AlarmDefinition::id) { alarm ->
                                val restorableSkip = OccurrencePlanner.nextRestorableSkip(
                                    alarm = alarm,
                                    occurrences = skippedOccurrences,
                                    after = Instant.now(),
                                )
                                val nextOccurrence = nextByAlarm[alarm.id]
                                AlarmCard(
                                    alarm = alarm,
                                    restorableSkip = restorableSkip,
                                    nextOccurrence = nextOccurrence,
                                    selectionMode = selectionMode,
                                    selected = alarm.id in selectedAlarmIds,
                                    onToggleSelection = {
                                        selectedAlarmIds = if (alarm.id in selectedAlarmIds) {
                                            selectedAlarmIds - alarm.id
                                        } else {
                                            selectedAlarmIds + alarm.id
                                        }
                                    },
                                    onLongPressSelection = {
                                        selectionMode = true
                                        selectedAlarmIds = selectedAfterLongPress(
                                            selectedAlarmIds,
                                            alarm.id,
                                        )
                                    },
                                    onEdit = {
                                        editingAlarmId = alarm.id
                                        editorVisible = true
                                    },
                                    onSkipNext = { pendingSkipAlarmId = alarm.id },
                                    onUndoSkip = { onUndoSkip(alarm.id) },
                                    onRestoreAdjustment = {
                                        nextOccurrence?.takeIf { it.adjustedAt != null }?.let { occ ->
                                            onRestoreAdjustment(alarm.id, occ.scheduledAt.toEpochMilli())
                                        }
                                    },
                                    onSetEnabled = onSetEnabled,
                                    pendingDeletion = alarm.id in pendingDeleteAlarmIds,
                                    deleteEnabled = alarm.id !in pendingDeleteAlarmIds,
                                    onDelete = { deleteCandidateAlarmId = alarm.id },
                                    modifier = Modifier.animateItem(),
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            "Sorted by next ring time · Phone and watch controls ready",
                            color = Palette.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                    }
                    if (!selectionMode) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .navigationBarsPadding()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SmallFloatingActionButton(
                                onClick = onOpenVoiceAlarm,
                                shape = CircleShape,
                                containerColor = Palette.SurfaceHigh,
                                contentColor = Palette.SkyBright,
                                modifier = Modifier.semantics {
                                    contentDescription = "Create alarm by voice"
                                },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_voice_alarm),
                                    contentDescription = null,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            ExtendedFloatingActionButton(
                                onClick = {
                                    editingAlarmId = null
                                    selectedAlarmIds = emptySet()
                                    editorVisible = true
                                },
                                shape = RoundedCornerShape(20.dp),
                                containerColor = Palette.Sky,
                                contentColor = Palette.OnAccent,
                            ) {
                                Text(
                                    "＋  Alarm",
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.3.sp,
                                )
                            }
                        }
                    }
                    pendingDeleteAlarm?.let { alarm ->
                        DeleteUndoBanner(
                            alarm = alarm,
                            pendingCount = pendingDeleteAlarmIds.size,
                            secondsRemaining = deleteStartedAtByAlarmId[alarm.id]?.let { startedAt ->
                                val elapsed = deleteClock - startedAt
                                ((DELETE_UNDO_SECONDS * 1_000L - elapsed + 999L) / 1_000L)
                                    .toInt().coerceIn(0, DELETE_UNDO_SECONDS)
                            } ?: DELETE_UNDO_SECONDS,
                            committing = alarm.id in deleteCommitStartedAlarmIds,
                            onUndo = {
                                pendingDeleteAlarmIds = removePendingDeletion(
                                    pendingDeleteAlarmIds,
                                    alarm.id,
                                )
                                deleteStartedAtByAlarmId =
                                    deleteStartedAtByAlarmId - alarm.id
                                deleteCommitStartedAlarmIds =
                                    deleteCommitStartedAlarmIds - alarm.id
                            },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(start = 20.dp, end = 20.dp, bottom = 94.dp),
                        )
                    }
                }
            }
            // Drawn over the list rather than in place of it, so closing keeps the list's scroll spot.
            AnimatedVisibility(
                visible = editorVisible,
                enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { it / 10 },
                exit = ExitTransition.None,
            ) {
                val editingNext = remember(editingAlarm, activeOccurrences, occurrenceAdjustments, skippedOccurrences) {
                    editingAlarm?.let { alarm ->
                        nextOccurrenceForCard(
                            alarm = alarm,
                            activeOccurrences = activeOccurrences,
                            occurrenceAdjustments = occurrenceAdjustments,
                            skippedOccurrences = skippedOccurrences,
                            after = Instant.now(),
                        )
                    }
                }
                val editingSkip = remember(editingAlarm, skippedOccurrences) {
                    editingAlarm?.let { alarm ->
                        OccurrencePlanner.nextRestorableSkip(
                            alarm = alarm,
                            occurrences = skippedOccurrences,
                            after = Instant.now(),
                        )
                    }
                }
                AlarmEditorScreen(
                    initialDraft = requestedAlarmDraft
                        ?: editingAlarm?.let(AlarmDraft::fromAlarmDefinition),
                    editing = editingAlarm != null,
                    alarmEnabled = editingAlarm?.enabled ?: true,
                    nextOccurrence = editingNext,
                    restorableSkip = editingSkip,
                    onRestoreAdjustment = {
                        val alarm = editingAlarm
                        val moved = editingNext?.takeIf { it.adjustedAt != null }
                        if (alarm != null && moved != null) {
                            onRestoreAdjustment(alarm.id, moved.scheduledAt.toEpochMilli())
                        }
                    },
                    onUndoSkip = { editingAlarm?.let { onUndoSkip(it.id) } },
                    googleTasksAccountEmail = googleTasksAccountEmail,
                    googleTasksBusy = googleTasksBusy,
                    googleTasksMessage = googleTasksMessage,
                    onConnectGoogleTasks = onConnectGoogleTasks,
                    onDismiss = {
                        editorVisible = false
                        editingAlarmId = null
                        if (requestedAlarmDraft != null) onRequestedAlarmDraftConsumed()
                    },
                    onSave = { draft ->
                        if (editingAlarm != null) {
                            onUpdateAlarm(editingAlarm, draft)
                        } else {
                            onCreateAlarm(draft)
                        }
                        editorVisible = false
                        editingAlarmId = null
                        if (requestedAlarmDraft != null) onRequestedAlarmDraftConsumed()
                    },
                )
            }
        }
        pendingSkipAlarmId
            ?.let { id -> alarms.firstOrNull { it.id == id } }
            ?.let { alarm ->
                AlertDialog(
                    onDismissRequest = { pendingSkipAlarmId = null },
                    title = { Text("Skip next alarm?") },
                    text = {
                        Text(
                            "Skip the next occurrence of “${alarm.label}”? " +
                                "The recurring alarm stays enabled.",
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                onSkipNext(alarm.id)
                                pendingSkipAlarmId = null
                            },
                        ) { Text("Skip next") }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingSkipAlarmId = null }) { Text("Cancel") }
                    },
                )
            }
        deleteCandidateAlarmId
            ?.let { id -> alarms.firstOrNull { it.id == id } }
            ?.let { alarm ->
                AlertDialog(
                    onDismissRequest = { deleteCandidateAlarmId = null },
                    title = { Text("Delete this alarm?") },
                    text = {
                        Text(
                            "Delete ${ruleTime(alarm.schedule.rule)} “${alarm.label}”? " +
                                "This removes the entire schedule. You will have " +
                                "$DELETE_UNDO_SECONDS seconds to undo, and you can " +
                                "continue deleting other alarms.",
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                pendingDeleteAlarmIds = enqueuePendingDeletion(
                                    pendingDeleteAlarmIds,
                                    alarm.id,
                                )
                                deleteCommitStartedAlarmIds =
                                    deleteCommitStartedAlarmIds - alarm.id
                                deleteCandidateAlarmId = null
                            },
                        ) { Text("Delete alarm") }
                    },
                    dismissButton = {
                        TextButton(onClick = { deleteCandidateAlarmId = null }) {
                            Text("Keep alarm")
                        }
                    },
                )
            }
        if (bulkDeleteCandidateAlarmIds.isNotEmpty()) {
            val candidateIds = bulkDeleteCandidateAlarmIds.filter { candidateId ->
                alarms.any { alarm -> alarm.id == candidateId } &&
                    candidateId !in pendingDeleteAlarmIds
            }
            if (candidateIds.isEmpty()) {
                LaunchedEffect(Unit) { bulkDeleteCandidateAlarmIds = emptyList()
                bulkDeleteFinished = false }
            } else {
                AlertDialog(
                    onDismissRequest = { bulkDeleteCandidateAlarmIds = emptyList()
                bulkDeleteFinished = false },
                    title = {
                        Text(
                            when {
                                bulkDeleteFinished && candidateIds.size == 1 -> "Delete 1 finished alarm?"
                                bulkDeleteFinished -> "Delete ${candidateIds.size} finished alarms?"
                                candidateIds.size == 1 -> "Delete selected alarm?"
                                else -> "Delete ${candidateIds.size} selected alarms?"
                            },
                        )
                    },
                    text = {
                        Text(
                            "This removes the entire selected schedule${if (candidateIds.size == 1) "" else "s"}. " +
                                "You will have $DELETE_UNDO_SECONDS seconds to undo each deletion.",
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                pendingDeleteAlarmIds = enqueuePendingDeletions(
                                    pendingDeleteAlarmIds,
                                    candidateIds,
                                )
                                deleteCommitStartedAlarmIds =
                                    deleteCommitStartedAlarmIds - candidateIds.toSet()
                                bulkDeleteCandidateAlarmIds = emptyList()
                bulkDeleteFinished = false
                                selectionMode = false
                                selectedAlarmIds = emptySet()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Palette.Coral,
                                contentColor = Palette.OnAccent,
                            ),
                        ) {
                            Text(if (candidateIds.size == 1) "Delete alarm" else "Delete alarms")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { bulkDeleteCandidateAlarmIds = emptyList()
                bulkDeleteFinished = false }) {
                            Text("Keep alarms")
                        }
                    },
                )
            }
        }
        importPreview?.let { preview ->
            ImportPreviewDialog(
                preview = preview,
                busy = transferBusy,
                onDismiss = onDismissImport,
                onConfirm = onConfirmImport,
            )
        }
        if (firstSyncConfirmationVisible) {
            FirstSyncConfirmationDialog(
                preview = syncSetupState.preview,
                conflictResolutions = firstSyncConflictResolutions,
                automaticSyncEnabled = syncSetupState.automaticSyncEnabled,
                ringOnThisDevice = syncSetupState.ringOnThisDevice,
                onDismiss = { firstSyncConfirmationVisible = false },
                onConfirm = { ringOnThisDevice ->
                    firstSyncConfirmationVisible = false
                    onApplyFirstSync(ringOnThisDevice, firstSyncConflictResolutions)
                },
            )
        }
    }
}

@Composable
private fun CloudRestoreOnboarding(
    busy: Boolean,
    message: String?,
    onContinueWithGoogle: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .themeBackdrop()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 28.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        RingwiseLogo(size = 88.dp, cornerRadius = 28.dp)
        Spacer(Modifier.height(24.dp))
        Text(
            "Bring back your alarms",
            color = Palette.TextPrimary,
            fontSize = 30.sp,
            fontWeight = FontWeight.Black,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            "Sign in with the same Google account and Ringwise will restore your cloud alarms automatically.",
            color = Palette.TextSecondary,
            fontSize = 15.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onContinueWithGoogle,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(50),
        ) {
            Text(
                if (busy) "Connecting…" else "Continue with Google",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
        message?.let { status ->
            Spacer(Modifier.height(14.dp))
            Text(
                status,
                color = Palette.Amber,
                fontSize = 12.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    appThemeConfiguration: AppThemeConfiguration,
    wakeConfirmationConfiguration: WakeConfirmationConfiguration,
    ringingTimeoutConfiguration: RingingTimeoutConfiguration,
    snoozeConfiguration: SnoozeConfiguration,
    upcomingAdjustmentMinutes: Int,
    widgetAdjustmentConfiguration: WidgetAdjustmentConfiguration,
    gradualVolumeConfiguration: GradualVolumeConfiguration,
    alarmVibrationConfiguration: AlarmVibrationConfiguration,
    alarmSoundConfiguration: AlarmSoundConfiguration,
    alarmSoundTitle: String,
    syncSetupState: SyncSetupUiState,
    googleTasksAccountEmail: String?,
    googleTasksBusy: Boolean,
    googleTasksMessage: String?,
    transferBusy: Boolean,
    transferMessage: String?,
    openCloudSyncRequested: Boolean,
    onOpenCloudSyncRequestConsumed: () -> Unit,
    onBack: () -> Unit,
    onOpenAppTheme: () -> Unit,
    onSaveWakeConfirmation: (WakeConfirmationConfiguration) -> Unit,
    onSaveRingingTimeout: (RingingTimeoutConfiguration) -> Unit,
    onSaveSnooze: (SnoozeConfiguration) -> Unit,
    onSaveUpcomingAdjustment: (Int) -> Unit,
    onSaveWidgetAdjustments: (WidgetAdjustmentConfiguration) -> Unit,
    onSaveGradualVolume: (GradualVolumeConfiguration) -> Unit,
    onSaveAlarmVibration: (AlarmVibrationConfiguration) -> Unit,
    onChooseAlarmSound: (AlarmSoundType) -> Unit,
    onSaveAlarmSound: (AlarmSoundConfiguration) -> Unit,
    onConnectGoogle: () -> Unit,
    onConnectGoogleTasks: () -> Unit,
    onDisconnectGoogleTasks: () -> Unit,
    onDisconnectGoogle: () -> Unit,
    onPreviewFirstSync: () -> Unit,
    onRunAutomaticSync: () -> Unit,
    onSetRingOnThisDevice: (Boolean) -> Unit,
    onRequestApplyFirstSync: () -> Unit,
    conflictResolutions: Map<String, FirstSyncConflictResolution>,
    onResolveConflict: (String, FirstSyncConflictResolution) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onLegacyImport: () -> Unit,
    onOpenReliabilityHistory: () -> Unit,
    appUpdateState: AppUpdateUiState,
    onCheckForUpdates: () -> Unit,
    onGetUpdate: (AppUpdateInfo) -> Unit,
    onSetUpdateNotifications: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var alarmStyle by remember { mutableStateOf(RingingPresentationPreferences(context).load()) }
    var launcherIcon by remember { mutableStateOf(LauncherIconSwitcher.current(context)) }
    var destinationName by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsQuery by rememberSaveable { mutableStateOf("") }
    // Re-read when a sub-page closes, since the announcement page saves straight to preferences.
    val announcementEnabled = remember(destinationName) {
        com.rohitvarma.ringwise.mobile.announcement.AnnouncementPreferences(context).enabled
    }
    val destination = destinationName?.let { savedName ->
        runCatching { SettingsDestination.valueOf(savedName) }.getOrNull()
    }
    LaunchedEffect(openCloudSyncRequested) {
        if (openCloudSyncRequested) {
            destinationName = SettingsDestination.CLOUD_SYNC.name
            onOpenCloudSyncRequestConsumed()
        }
    }
    BackHandler(enabled = destination != null) {
        destinationName = null
    }

    if (destination != null) {
        SettingsDetailScreen(
            title = destination.title,
            onBack = { destinationName = null },
        ) {
            when (destination) {
                SettingsDestination.SOUND_AND_VOLUME -> Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SoundAndVolumeCard(
                        configuration = alarmSoundConfiguration,
                        soundTitle = alarmSoundTitle,
                        onChooseSound = onChooseAlarmSound,
                        onSave = onSaveAlarmSound,
                    )
                    GradualVolumeCard(
                        configuration = gradualVolumeConfiguration,
                        soundConfiguration = alarmSoundConfiguration,
                        onSave = onSaveGradualVolume,
                    )
                    AlarmVibrationCard(
                        configuration = alarmVibrationConfiguration,
                        gradualVolumeEnabled = gradualVolumeConfiguration.enabled && alarmSoundConfiguration.enabled,
                        onSave = onSaveAlarmVibration,
                    )
                }

                SettingsDestination.ANNOUNCEMENT -> com.rohitvarma.ringwise.mobile.announcement.AnnouncementSettings()

                SettingsDestination.SNOOZE -> SnoozeSettingsCards(
                    configuration = snoozeConfiguration,
                    onSave = onSaveSnooze,
                )

                SettingsDestination.WAKE_CONFIRMATION -> WakeConfirmationSettingsCard(
                    configuration = wakeConfirmationConfiguration,
                    onSave = onSaveWakeConfirmation,
                )

                SettingsDestination.AUTO_STOP_RINGING -> RingingTimeoutSettingsCard(
                    configuration = ringingTimeoutConfiguration,
                    onSave = onSaveRingingTimeout,
                )

                SettingsDestination.ALARM_STYLE -> AlarmStyleCard(
                    selected = alarmStyle,
                    onSelect = { mode ->
                        alarmStyle = mode
                        RingingPresentationPreferences(context).save(mode)
                    },
                )

                SettingsDestination.UPCOMING_ADJUSTMENTS -> UpcomingAdjustmentCard(
                    selectedMinutes = upcomingAdjustmentMinutes,
                    onSelect = onSaveUpcomingAdjustment,
                )

                SettingsDestination.WIDGET_ADJUSTMENTS -> WidgetAdjustmentSettingsCards(
                    configuration = widgetAdjustmentConfiguration,
                    onSave = onSaveWidgetAdjustments,
                )

                SettingsDestination.VOICE_SHORTCUTS -> VoiceShortcutsSettingsCard()

                SettingsDestination.APP_ICON -> AppIconPickerCard(
                    selected = launcherIcon,
                    onSelect = { icon ->
                        LauncherIconSwitcher.apply(context, icon)
                        launcherIcon = icon
                    },
                )

                SettingsDestination.CLOUD_SYNC -> SyncSettingsCard(
                    state = syncSetupState,
                    onConnectGoogle = onConnectGoogle,
                    onDisconnectGoogle = onDisconnectGoogle,
                    onPreviewFirstSync = onPreviewFirstSync,
                    onRunAutomaticSync = onRunAutomaticSync,
                    onSetRingOnThisDevice = onSetRingOnThisDevice,
                    onRequestApplyFirstSync = onRequestApplyFirstSync,
                    conflictResolutions = conflictResolutions,
                    onResolveConflict = onResolveConflict,
                )

                SettingsDestination.GOOGLE_TASKS -> GoogleTasksSettingsCard(
                    accountEmail = googleTasksAccountEmail,
                    busy = googleTasksBusy,
                    message = googleTasksMessage,
                    onConnect = onConnectGoogleTasks,
                    onDisconnect = onDisconnectGoogleTasks,
                )

                SettingsDestination.BACKUP -> BackupCard(
                    busy = transferBusy,
                    message = transferMessage,
                    onExport = onExport,
                    onImport = onImport,
                    onLegacyImport = onLegacyImport,
                )
            }
        }
        return
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .themeBackdrop(),
    ) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = {
                LargeTopAppBar(
                    title = {
                        Text(
                            "Settings",
                            color = Palette.TextPrimary,
                            fontWeight = FontWeight.Black,
                            letterSpacing = (-0.5).sp,
                        )
                    },
                    navigationIcon = { CircleBackButton(onBack) },
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Palette.SurfaceLow,
                        navigationIconContentColor = Palette.TextPrimary,
                        titleContentColor = Palette.TextPrimary,
                    ),
                )
            },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = innerPadding.calculateTopPadding() + 4.dp,
                    bottom = innerPadding.calculateBottomPadding() + 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    SettingsSearchField(query = settingsQuery, onQueryChange = { settingsQuery = it })
                }
                // Every row keeps its search entry, so typing filters rows (and their options'
                // keywords) and hides sections with nothing left.
                val settingsSections: List<Pair<String, List<Pair<SettingsSearchEntry, @Composable () -> Unit>>>> = listOf(
                    "APPEARANCE" to listOf(
                        SettingsSearchEntry.APP_THEME to @Composable {
                            SettingsNavigationRow(
                                glyph = "🎨",
                                tint = Color(appThemeConfiguration.primaryArgb),
                                title = "App theme",
                                summary = appThemeConfiguration.preset.displayName,
                                onClick = onOpenAppTheme,
                                trailingContent = {
                                    ThemeColorDot(
                                        Color(appThemeConfiguration.primaryArgb),
                                        "Primary color",
                                    )
                                    Spacer(Modifier.width(7.dp))
                                    ThemeColorDot(
                                        Color(appThemeConfiguration.accentArgb),
                                        "Accent color",
                                    )
                                },
                            )
                        },
                        SettingsSearchEntry.APP_ICON to @Composable {
                            SettingsNavigationRow(
                                glyph = "⌂",
                                tint = Palette.Amber,
                                title = "App icon",
                                summary = launcherIcon.displayName,
                                onClick = { destinationName = SettingsDestination.APP_ICON.name },
                                trailingContent = { LauncherIconPreview(launcherIcon, size = 30.dp) },
                            )
                        },
                    ),
                    "RINGING" to listOf(
                        SettingsSearchEntry.ALARM_STYLE to @Composable {
                            SettingsNavigationRow(
                                glyph = "🔔",
                                tint = Palette.SkyBright,
                                title = "Alarm style",
                                summary = alarmStyle.summary(),
                                onClick = { destinationName = SettingsDestination.ALARM_STYLE.name },
                            )
                        },
                        SettingsSearchEntry.SOUND to @Composable {
                            SettingsNavigationRow(
                                glyph = "🔊",
                                tint = Palette.Sky,
                                title = "Sound & vibration",
                                summary = soundAndVibrationSummary(
                                    sound = alarmSoundConfiguration,
                                    soundTitle = alarmSoundTitle,
                                    ramp = gradualVolumeConfiguration,
                                    vibration = alarmVibrationConfiguration,
                                ),
                                onClick = {
                                    destinationName = SettingsDestination.SOUND_AND_VOLUME.name
                                },
                            )
                        },
                        SettingsSearchEntry.ANNOUNCE to @Composable {
                            SettingsNavigationRow(
                                glyph = "🗣️",
                                tint = Palette.Sky,
                                title = "Announce alarm name",
                                summary = if (announcementEnabled) "On" else "Off",
                                onClick = { destinationName = SettingsDestination.ANNOUNCEMENT.name },
                            )
                        },
                        SettingsSearchEntry.VOICE_CONTROLS to @Composable {
                            SettingsNavigationRow(
                                glyph = "🎙",
                                tint = Palette.SkyBright,
                                title = "Voice controls",
                                summary = "Voice snooze and dismiss, shortcuts",
                                onClick = {
                                    destinationName = SettingsDestination.VOICE_SHORTCUTS.name
                                },
                            )
                        },
                    ),
                    "SNOOZE & TIMING" to listOf(
                        SettingsSearchEntry.SNOOZE to @Composable {
                            SettingsNavigationRow(
                                glyph = "😴",
                                tint = Palette.Mint,
                                title = "Smart snooze",
                                summary = "${snoozeConfiguration.choices.size} choices · " +
                                    (snoozeConfiguration.maxSnoozes?.let { "max $it" } ?: "unlimited"),
                                onClick = { destinationName = SettingsDestination.SNOOZE.name },
                            )
                        },
                        SettingsSearchEntry.FOLLOW_UP to @Composable {
                            SettingsNavigationRow(
                                glyph = "☀️",
                                tint = Palette.Amber,
                                title = "Follow-up check",
                                summary = if (wakeConfirmationConfiguration.enabled) {
                                    "Re-ring after ${wakeConfirmationConfiguration.delayMinutes} min · " +
                                        "up to ${wakeConfirmationConfiguration.maxReringAttempts}×"
                                } else {
                                    "Off"
                                },
                                onClick = {
                                    destinationName = SettingsDestination.WAKE_CONFIRMATION.name
                                },
                            )
                        },
                        SettingsSearchEntry.AUTO_STOP to @Composable {
                            SettingsNavigationRow(
                                glyph = "⏹️",
                                tint = Palette.Coral,
                                title = "Auto-stop ringing",
                                summary = "After ${ringingTimeoutConfiguration.minutes} min, then marked missed",
                                onClick = {
                                    destinationName = SettingsDestination.AUTO_STOP_RINGING.name
                                },
                            )
                        },
                        SettingsSearchEntry.WIDGET_ADJUSTMENTS to @Composable {
                            SettingsNavigationRow(
                                glyph = "⏱️",
                                tint = Palette.SkyBright,
                                title = "Widget adjustments",
                                summary = "Earlier, Later & ${widgetAdjustmentLabel(widgetAdjustmentConfiguration.quickLaterMinutes)} shortcut",
                                onClick = {
                                    destinationName = SettingsDestination.WIDGET_ADJUSTMENTS.name
                                },
                            )
                        },
                        SettingsSearchEntry.UPCOMING_ADJUSTMENTS to @Composable {
                            SettingsNavigationRow(
                                glyph = "⏱️",
                                tint = Palette.SkyBright,
                                title = "Notification nudge",
                                summary = "−/+ $upcomingAdjustmentMinutes min on the upcoming alarm",
                                onClick = {
                                    destinationName = SettingsDestination.UPCOMING_ADJUSTMENTS.name
                                },
                            )
                        },
                    ),
                    "CONNECTED & PROTECTED" to listOf(
                        SettingsSearchEntry.CLOUD_SYNC to @Composable {
                            SettingsNavigationRow(
                                glyph = "☁️",
                                tint = Palette.SkyBright,
                                title = "Cloud sync",
                                summary = cloudSyncSettingsSummary(syncSetupState),
                                summaryColor = when {
                                    syncSetupState.pendingConflictCount > 0 -> Palette.Amber
                                    syncSetupState.automaticSyncEnabled -> Palette.Mint
                                    else -> Palette.TextSecondary
                                },
                                onClick = {
                                    destinationName = SettingsDestination.CLOUD_SYNC.name
                                },
                            )
                        },
                        SettingsSearchEntry.GOOGLE_TASKS to @Composable {
                            SettingsNavigationRow(
                                glyph = "✓",
                                tint = Palette.Mint,
                                title = "Google Tasks",
                                summary = if (googleTasksAccountEmail == null) "Not connected" else "Connected",
                                summaryColor = if (googleTasksAccountEmail == null) {
                                    Palette.TextSecondary
                                } else {
                                    Palette.Mint
                                },
                                onClick = {
                                    destinationName = SettingsDestination.GOOGLE_TASKS.name
                                },
                            )
                        },
                        SettingsSearchEntry.HISTORY to @Composable {
                            SettingsNavigationRow(
                                glyph = "🕘",
                                tint = Palette.Mint,
                                title = "History & reliability",
                                summary = "Missed alarms and diagnostics",
                                onClick = onOpenReliabilityHistory,
                            )
                        },
                        SettingsSearchEntry.BACKUP to @Composable {
                            SettingsNavigationRow(
                                glyph = "📦",
                                tint = Palette.Amber,
                                title = "Backup & transfer",
                                summary = "Export, import, Heavy Sleeper",
                                onClick = {
                                    destinationName = SettingsDestination.BACKUP.name
                                },
                            )
                        },
                    ),
                    "ABOUT" to listOf(
                        SettingsSearchEntry.APP_UPDATES to @Composable {
                            AppUpdateSettingsRow(
                                state = appUpdateState,
                                onCheck = onCheckForUpdates,
                                onGetUpdate = onGetUpdate,
                            )
                        },
                        SettingsSearchEntry.UPDATE_NOTIFICATIONS to @Composable {
                            AppUpdateNotificationsRow(
                                enabled = appUpdateState.notificationsEnabled,
                                onEnabledChange = onSetUpdateNotifications,
                            )
                        },
                    ),
                )
                var anySettingShown = false
                settingsSections.forEach { (label, rows) ->
                    val visibleRows = rows.filter { (entry, _) -> entry.matches(settingsQuery) }
                    if (visibleRows.isEmpty()) return@forEach
                    anySettingShown = true
                    item(key = "settings-label-$label") { SettingsSectionLabel(label) }
                    item(key = "settings-card-$label") {
                        SettingsGroupCard {
                            visibleRows.forEachIndexed { index, (_, row) ->
                                if (index > 0) SettingsGroupDivider()
                                row()
                            }
                        }
                    }
                }
                if (!anySettingShown) {
                    item {
                        Text(
                            "No settings match “${settingsQuery.trim()}”. Try a word like snooze, volume or watch.",
                            color = Palette.TextSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

private enum class SettingsDestination(val title: String) {
    SOUND_AND_VOLUME("Sound & vibration"),
    ANNOUNCEMENT("Announce alarm name"),
    SNOOZE("Smart snooze"),
    WAKE_CONFIRMATION("Follow-up check"),
    AUTO_STOP_RINGING("Auto-stop ringing"),
    ALARM_STYLE("Alarm style"),
    UPCOMING_ADJUSTMENTS("Notification nudge"),
    WIDGET_ADJUSTMENTS("Widget adjustments"),
    VOICE_SHORTCUTS("Voice controls"),
    APP_ICON("App icon"),
    CLOUD_SYNC("Cloud sync"),
    GOOGLE_TASKS("Google Tasks"),
    BACKUP("Backup & transfer"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDetailScreen(
    title: String,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .themeBackdrop(),
    ) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = { SettingsPageTopBar(title, onBack, scrollBehavior) },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    bottom = innerPadding.calculateBottomPadding() + 32.dp,
                ),
            ) {
                item { content() }
            }
        }
    }
}

/** Compact bar for Settings sub-pages, so short pages keep their content near the top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPageTopBar(
    title: String,
    onBack: () -> Unit,
    scrollBehavior: TopAppBarScrollBehavior,
) {
    TopAppBar(
        title = {
            Text(
                title,
                color = Palette.TextPrimary,
                fontWeight = FontWeight.Black,
                fontSize = 22.sp,
                letterSpacing = (-0.3).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            Box(Modifier.padding(start = 8.dp, end = 4.dp)) { CircleBackButton(onBack) }
        },
        scrollBehavior = scrollBehavior,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = Palette.SurfaceLow,
            navigationIconContentColor = Palette.TextPrimary,
            titleContentColor = Palette.TextPrimary,
        ),
    )
}

@Composable
private fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = SettingsCardShape,
        color = Palette.Surface,
        border = BorderStroke(1.dp, Palette.Hairline),
    ) {
        Column(content = content)
    }
}

@Composable
private fun SettingsNavigationRow(
    glyph: String,
    tint: Color,
    title: String,
    summary: String,
    onClick: () -> Unit,
    summaryColor: Color = Palette.TextSecondary,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingLeadingIcon(glyph = glyph, tint = tint)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Text(
                title,
                color = Palette.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                lineHeight = 20.sp,
            )
            // An explicit line height stops the theme's roomy body spacing from pushing a
            // summary's lines apart; one line keeps every row the same height.
            Text(
                summary,
                color = summaryColor,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailingContent != null) {
            Spacer(Modifier.width(8.dp))
            trailingContent()
        }
        Spacer(Modifier.width(8.dp))
        SettingChevron()
    }
}

@Composable
private fun SettingsSearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        placeholder = { Text("Search settings", color = Palette.TextMuted) },
        leadingIcon = {
            Icon(
                painterResource(R.drawable.ic_setting_search),
                contentDescription = null,
                tint = Palette.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        },
        trailingIcon = if (query.isNotEmpty()) {
            { TextButton(onClick = { onQueryChange("") }) { Text("Clear", color = Palette.SkyBright, fontSize = 12.sp) } }
        } else null,
        shape = RoundedCornerShape(18.dp),
        colors = ringwiseTextFieldColors(),
    )
}

@Composable
private fun SettingsGroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 76.dp),
        color = Palette.Hairline,
    )
}

private fun formatSettingsDuration(seconds: Int): String =
    if (seconds < 60) "${seconds}s" else "${seconds / 60} min"

/** "Default (Fresh Morning)" reads as just "Fresh Morning" in summaries. */
internal fun alarmToneName(soundTitle: String): String =
    Regex("""^Default \((.+)\)$""").find(soundTitle)?.groupValues?.get(1) ?: soundTitle

private fun soundAndVibrationSummary(
    sound: AlarmSoundConfiguration,
    soundTitle: String,
    ramp: GradualVolumeConfiguration,
    vibration: AlarmVibrationConfiguration,
): String {
    val parts = mutableListOf<String>()
    if (sound.enabled) {
        parts += alarmToneName(soundTitle)
        parts += if (sound.useSystemVolume) "phone volume" else "${sound.volumePercent}%"
        if (ramp.enabled) parts += "ramp ${formatSettingsDuration(ramp.durationSeconds)}"
    } else {
        parts += "Sound off"
    }
    parts += if (vibration.enabled) "vibrate" else "no vibration"
    return parts.joinToString(" · ")
}

private fun cloudSyncSettingsSummary(state: SyncSetupUiState): String = when {
    state.pendingConflictCount > 0 ->
        "Needs attention · ${state.pendingConflictCount} conflict" +
            if (state.pendingConflictCount == 1) "" else "s"
    state.automaticSyncEnabled -> "Automatic sync active"
    state.accountEmail != null -> "Connected · Finish setting up this phone"
    else -> "Not connected"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppThemeScreen(
    configuration: AppThemeConfiguration,
    onBack: () -> Unit,
    onSave: (AppThemeConfiguration) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    var primaryText by rememberSaveable(configuration.preset, configuration.primaryArgb) {
        mutableStateOf(
            AppThemeColorCodec.format(
                if (configuration.preset == AppThemePreset.CUSTOM) {
                    configuration.primaryArgb
                } else {
                    AppThemePreset.CUSTOM.primaryArgb
                },
            ),
        )
    }
    var accentText by rememberSaveable(configuration.preset, configuration.accentArgb) {
        mutableStateOf(
            AppThemeColorCodec.format(
                if (configuration.preset == AppThemePreset.CUSTOM) {
                    configuration.accentArgb
                } else {
                    AppThemePreset.CUSTOM.accentArgb
                },
            ),
        )
    }
    val customPrimary = AppThemeColorCodec.parse(primaryText)
    val customAccent = AppThemeColorCodec.parse(accentText)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .themeBackdrop(),
    ) {
        Scaffold(
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = { SettingsPageTopBar("App theme", onBack, scrollBehavior) },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    end = 20.dp,
                    top = innerPadding.calculateTopPadding() + 4.dp,
                    bottom = innerPadding.calculateBottomPadding() + 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(
                        "Pick a whole mood: illustrated worlds, colorful classics, or your own palette.",
                        color = Palette.TextSecondary,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                    )
                }
                item {
                    ThemePreviewCard(
                        primary = if (configuration.preset == AppThemePreset.CUSTOM) {
                            customPrimary?.let(::Color) ?: Color(configuration.primaryArgb)
                        } else {
                            Color(configuration.primaryArgb)
                        },
                        accent = if (configuration.preset == AppThemePreset.CUSTOM) {
                            customAccent?.let(::Color) ?: Color(configuration.accentArgb)
                        } else {
                            Color(configuration.accentArgb)
                        },
                    )
                }
                val presets = AppThemePreset.entries.filterNot { it == AppThemePreset.CUSTOM }
                listOf(
                    "ILLUSTRATED WORLDS" to presets.filter { it.hasIllustratedScene },
                    "COLOR PALETTES" to presets.filterNot { it.hasIllustratedScene },
                ).forEach { (label, group) ->
                    item(key = "label-$label") { SettingsSectionLabel(label) }
                    // Two tiles per row keeps ~25 themes to a couple of screens.
                    group.chunked(2).forEach { pair ->
                        item(key = pair.joinToString("-") { it.name }) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                pair.forEach { preset ->
                                    ThemePresetTile(
                                        preset = preset,
                                        selected = configuration.preset == preset,
                                        onSelect = {
                                            onSave(AppThemeConfiguration.fromPreset(preset))
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                item { SettingsSectionLabel("MAKE YOUR OWN") }
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = if (configuration.preset == AppThemePreset.CUSTOM) {
                                    2.dp
                                } else {
                                    1.dp
                                },
                                color = if (configuration.preset == AppThemePreset.CUSTOM) {
                                    Palette.Sky
                                } else {
                                    Palette.HairlineStrong
                                },
                                shape = RoundedCornerShape(24.dp),
                            )
                            .background(Palette.Surface, RoundedCornerShape(24.dp))
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SettingCardHeader(
                            glyph = "✦",
                            tint = customPrimary?.let(::Color) ?: Palette.Sky,
                            title = "Custom colors",
                            subtitle = "Enter any six-digit hex colors",
                            trailing = if (configuration.preset == AppThemePreset.CUSTOM) {
                                {
                                    Text(
                                        "ACTIVE",
                                        color = Palette.Mint,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black,
                                    )
                                }
                            } else {
                                null
                            },
                        )
                        OutlinedTextField(
                            value = primaryText,
                            onValueChange = { primaryText = it.take(7) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Primary color") },
                            placeholder = { Text("#E91E63") },
                            singleLine = true,
                            isError = customPrimary == null,
                            supportingText = if (customPrimary == null) {
                                { Text("Use # followed by six hex digits") }
                            } else {
                                null
                            },
                            leadingIcon = {
                                ThemeColorDot(
                                    color = customPrimary?.let(::Color) ?: Palette.SurfaceHigh,
                                    description = "Custom primary preview",
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            colors = ringwiseTextFieldColors(),
                        )
                        OutlinedTextField(
                            value = accentText,
                            onValueChange = { accentText = it.take(7) },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Accent color") },
                            placeholder = { Text("#FFEA00") },
                            singleLine = true,
                            isError = customAccent == null,
                            supportingText = if (customAccent == null) {
                                { Text("Use # followed by six hex digits") }
                            } else {
                                null
                            },
                            leadingIcon = {
                                ThemeColorDot(
                                    color = customAccent?.let(::Color) ?: Palette.SurfaceHigh,
                                    description = "Custom accent preview",
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                            colors = ringwiseTextFieldColors(),
                        )
                        Button(
                            onClick = {
                                onSave(
                                    AppThemeConfiguration.custom(
                                        primaryArgb = requireNotNull(customPrimary),
                                        accentArgb = requireNotNull(customAccent),
                                    ),
                                )
                            },
                            enabled = customPrimary != null && customAccent != null,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Apply custom colors")
                        }
                    }
                }
                item {
                    OutlinedButton(
                        onClick = { onSave(AppThemeConfiguration.DEFAULT) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Restore Midnight theme")
                    }
                }
                item {
                    Text(
                        "Ringwise stays in dark mode for dependable nighttime readability. Success, warning and delete colors remain consistent in every theme.",
                        color = Palette.TextMuted,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewCard(primary: Color, accent: Color) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.linearGradient(
                    listOf(primary.copy(alpha = 0.24f), Palette.SurfaceHigh),
                ),
                RoundedCornerShape(28.dp),
            )
            .border(1.dp, primary.copy(alpha = 0.55f), RoundedCornerShape(28.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "7:30 AM",
                color = Palette.TextPrimary,
                fontSize = 31.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier.weight(1f),
            )
            Surface(color = primary, shape = RoundedCornerShape(50)) {
                Text(
                    "ON",
                    color = readableContentColor(primary),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        Text(
            "Wake up beautifully",
            color = Palette.TextPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp,
        )
        Text("Every day · Forever", color = Palette.TextSecondary, fontSize = 13.sp)
        Text(
            "Next occurrence · Tomorrow",
            color = accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun ThemePresetTile(
    preset: AppThemePreset,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = Color(preset.primaryArgb)
    val accent = Color(preset.accentArgb)
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onSelect)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) primary else Palette.Hairline,
                shape = shape,
            )
            .background(Palette.Surface, shape)
            .padding(10.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = preset.displayName + if (selected) ", selected" else ""
            },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(14.dp))
                .then(
                    if (preset.hasIllustratedScene) {
                        Modifier.themeBackdrop(preset)
                    } else {
                        Modifier.background(
                            Brush.linearGradient(
                                listOf(
                                    lerp(Palette.SurfaceHigh, primary, 0.55f),
                                    lerp(Palette.SurfaceHigh, accent, 0.45f),
                                ),
                            ),
                        )
                    },
                ),
        ) {
            Row(
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                ThemeColorDot(primary, "${preset.displayName} primary color", size = 16)
                ThemeColorDot(accent, "${preset.displayName} accent color", size = 16)
            }
            if (selected) {
                Surface(
                    color = primary,
                    shape = CircleShape,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "✓",
                            color = readableContentColor(primary),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black,
                        )
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = 4.dp)) {
            Text(
                preset.displayName,
                color = Palette.TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                preset.description,
                color = Palette.TextSecondary,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ThemeColorDot(
    color: Color,
    description: String,
    size: Int = 22,
) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .background(color, CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
            .semantics { contentDescription = description },
    )
}

@Composable
private fun GoogleTasksSettingsCard(
    accountEmail: String?,
    busy: Boolean,
    message: String?,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingCardHeader(
            glyph = "✓",
            tint = Palette.Mint,
            title = "Google Tasks",
            subtitle = if (accountEmail == null) "Optional all-day task for selected alarms" else "Connected",
            subtitleColor = if (accountEmail == null) Palette.TextSecondary else Palette.Mint,
            trailing = {
                Surface(
                    color = if (accountEmail == null) Palette.SurfaceLow else Color(0xFF18332F),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        if (accountEmail == null) "OFF" else "READY",
                        color = if (accountEmail == null) Palette.TextMuted else Palette.Mint,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            },
        )
        accountEmail?.let {
            Text(
                it,
                color = Palette.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            "Turn it on per alarm. Google Tasks gets one all-day task for the next alarm date; Ringwise keeps the exact time and recurrence.",
            color = Palette.TextSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
        if (accountEmail == null) {
            Button(
                onClick = onConnect,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (busy) "Connecting…" else "Connect Google Tasks")
            }
        } else {
            HorizontalDivider(color = Palette.Hairline)
            DestructiveTextButton(
                label = if (busy) "Disconnecting…" else "Disconnect Google Tasks",
                enabled = !busy,
                confirmTitle = "Disconnect Google Tasks?",
                confirmText = "Alarms keep their settings, but no new tasks are added to Google Tasks.",
                onClick = onDisconnect,
            )
        }
        message?.let {
            Text(
                it,
                color = if (accountEmail == null && it.contains("failed", true)) {
                    Palette.Amber
                } else {
                    Palette.Mint
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun CircleBackButton(onBack: () -> Unit) {
    Surface(
        onClick = onBack,
        shape = CircleShape,
        color = Palette.SurfaceHigh,
        border = BorderStroke(1.dp, Palette.Hairline),
        modifier = Modifier
            .size(42.dp)
            .semantics { contentDescription = "Back" },
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_back),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = Palette.SkyBright,
            )
        }
    }
}

/** Rounded tonal leading icon used in settings rows (emoji glyph on an accent-tinted chip). */
@Composable
internal fun SettingLeadingIcon(glyph: String, tint: Color) {
    SettingsGlyphTile(glyph = glyph, tint = tint)
}

/**
 * Shared header row for a settings card: leading icon chip, title + subtitle,
 * and an optional trailing slot (switch, chevron, or status).
 */
@Composable
internal fun SettingCardHeader(
    glyph: String,
    tint: Color,
    title: String,
    subtitle: String?,
    subtitleColor: Color = Palette.TextSecondary,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingLeadingIcon(glyph, tint)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp),
        ) {
            Text(title, color = Palette.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 20.sp)
            if (subtitle != null) {
                Text(subtitle, color = subtitleColor, fontSize = 13.sp, lineHeight = 17.sp)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(10.dp))
            trailing()
        }
    }
}

@Composable
private fun SettingChevron() {
    Text("›", color = Palette.TextMuted, fontSize = 26.sp, fontWeight = FontWeight.Bold)
}

@Composable
private fun SyncSettingsCard(
    state: SyncSetupUiState,
    onConnectGoogle: () -> Unit,
    onDisconnectGoogle: () -> Unit,
    onPreviewFirstSync: () -> Unit,
    onRunAutomaticSync: () -> Unit,
    onSetRingOnThisDevice: (Boolean) -> Unit,
    onRequestApplyFirstSync: () -> Unit,
    conflictResolutions: Map<String, FirstSyncConflictResolution>,
    onResolveConflict: (String, FirstSyncConflictResolution) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "☁️",
            tint = Palette.SkyBright,
            title = "Cloud sync",
            subtitle = when {
                state.automaticSyncEnabled -> "Alarms sync automatically"
                state.accountEmail != null && state.preview != null ->
                    "Ready to set up this phone"
                state.accountEmail != null -> "Google account connected"
                else -> "Use the same alarms on every phone"
            },
            subtitleColor = if (state.accountEmail != null) Palette.Mint else Palette.Amber,
            trailing = {
                Surface(
                    color = lerp(Palette.SurfaceHigh, Palette.Sky, 0.20f),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        syncBadgeLabel(
                            accountStateKnown = state.accountStateKnown,
                            automaticSyncEnabled = state.automaticSyncEnabled,
                            accountConnected = state.accountEmail != null,
                            busy = state.busy,
                            pendingChangeCount = state.pendingChangeCount,
                            pendingConflictCount = state.pendingConflictCount,
                            lastSuccessfulSyncAtEpochMilli =
                                state.lastSuccessfulCloudSyncAtEpochMilli,
                        ),
                        color = Palette.SkyBright,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            },
        )
        if (state.accountEmail == null) {
            Text(
                "Sign in once. Ringwise will find your cloud alarms automatically and keep this phone view-only until you choose to let it ring.",
                color = Palette.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
            )
            Button(
                onClick = onConnectGoogle,
                enabled = state.accountStateKnown && state.authenticationEnabled && !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (state.busy) "Connecting…" else "Sign in with Google")
            }
        } else {
            Text(
                "${state.accountEmail}  ·  ${state.deviceName}",
                color = Palette.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
            )
            if (state.automaticSyncEnabled) {
                DeviceRingingCard(
                    enabled = state.ringOnThisDevice,
                    busy = state.busy,
                    onSetEnabled = onSetRingOnThisDevice,
                )
                // The header and badge already say it is up to date; only waiting changes need a line.
                if (state.pendingChangeCount > 0) {
                    Text(
                        "${state.pendingChangeCount} change${if (state.pendingChangeCount == 1) "" else "s"} waiting for sync.",
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                Text(
                    state.lastSuccessfulCloudSyncAtEpochMilli?.let { syncedAt ->
                        formatLastSuccessfulCloudSync(syncedAt)
                    } ?: "No successful cloud sync recorded yet.",
                    color = if (state.lastSuccessfulCloudSyncAtEpochMilli == null) {
                        Palette.Amber
                    } else {
                        Palette.Mint
                    },
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedButton(
                    onClick = onRunAutomaticSync,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.busy) "Syncing…" else "Sync now")
                }
                if (state.pendingConflictCount > 0) {
                    state.preview?.let { preview ->
                        FirstSyncSetupSummary(preview)
                        preview.conflicts.forEach { conflict ->
                            FirstSyncConflictCard(
                                conflict = conflict,
                                selected = conflictResolutions[conflict.recordId],
                                onSelect = { resolution ->
                                    onResolveConflict(conflict.recordId, resolution)
                                },
                            )
                        }
                        val allConflictsResolved = preview.conflicts.all {
                            conflictResolutions.containsKey(it.recordId)
                        }
                        if (
                            state.transportEnabled &&
                            preview.rejectedCount == 0 &&
                            allConflictsResolved
                        ) {
                            Button(
                                onClick = onRequestApplyFirstSync,
                                enabled = !state.busy,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Apply selected ${if (preview.conflicts.size == 1) "copy" else "copies"}")
                            }
                        }
                    } ?: Button(
                        onClick = onPreviewFirstSync,
                        enabled = state.authenticationEnabled && !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (state.busy) {
                                "Checking…"
                            } else {
                                "Review ${state.pendingConflictCount} conflict" +
                                    if (state.pendingConflictCount == 1) "" else "s"
                            },
                        )
                    }
                }
            } else {
                state.preview?.let { preview ->
                    FirstSyncSetupSummary(preview)
                    preview.conflicts.forEach { conflict ->
                        FirstSyncConflictCard(
                            conflict = conflict,
                            selected = conflictResolutions[conflict.recordId],
                            onSelect = { resolution ->
                                onResolveConflict(conflict.recordId, resolution)
                            },
                        )
                    }
                    val allConflictsResolved = preview.conflicts.all {
                        conflictResolutions.containsKey(it.recordId)
                    }
                    if (
                        state.transportEnabled &&
                        preview.rejectedCount == 0 &&
                        allConflictsResolved
                    ) {
                        Button(
                            onClick = onRequestApplyFirstSync,
                            enabled = !state.busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Set up this phone")
                        }
                    }
                } ?: run {
                    Text(
                        if (state.busy) {
                            "Checking your cloud alarms…"
                        } else {
                            "Ringwise could not finish the automatic cloud check. Your phone alarms have not been changed."
                        },
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    Button(
                        onClick = onPreviewFirstSync,
                        enabled = state.authenticationEnabled && !state.busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.busy) "Checking…" else "Try cloud check again")
                    }
                }
            }
        }
        state.message?.let { message ->
            val attentionMessage = listOf("failed", "stopped", "paused", "could not", "did not finish")
                .any { marker -> message.contains(marker, ignoreCase = true) }
            Text(
                message,
                color = if (attentionMessage) {
                    Palette.Amber
                } else {
                    Palette.Mint
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
        if (state.pendingConflictCount > 0 && state.preview == null) {
            Text(
                "${state.pendingConflictCount} conflict(s) are isolated. Other verified alarms keep syncing.",
                color = Palette.Amber,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        val visibleStatus = if (state.pendingConflictCount > 0) {
            state.automaticStatus
        } else {
            state.lastChangeSyncStatus ?: state.automaticStatus
        }
        visibleStatus?.let { status ->
            Text(
                status,
                color = Palette.SkyBright,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 2,
            )
        }
        CloudConnectionDetails()
        if (state.accountEmail != null) {
            HorizontalDivider(color = Palette.Hairline)
            DestructiveTextButton(
                label = "Disconnect Google account",
                enabled = !state.busy,
                confirmTitle = "Disconnect Google account?",
                confirmText = "Alarms on this phone stay as they are, but they stop syncing with your cloud and other devices.",
                onClick = onDisconnectGoogle,
            )
        }
    }
}

/** Quiet, clearly destructive action kept at the bottom of a card; it asks before acting. */
@Composable
private fun DestructiveTextButton(
    label: String,
    enabled: Boolean,
    confirmTitle: String,
    confirmText: String,
    onClick: () -> Unit,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { confirming = true }, enabled = enabled) {
        Text(
            label,
            color = if (enabled) Palette.Coral else Palette.TextMuted,
            fontWeight = FontWeight.Bold,
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(confirmTitle) },
            text = { Text(confirmText) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onClick()
                }) { Text("Disconnect", color = Palette.Coral, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CloudConnectionDetails() {
    var expanded by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf("Loading saved connection details…") }
    val context = LocalContext.current
    LaunchedEffect(expanded) {
        if (expanded) report = com.rohitvarma.ringwise.mobile.sync.CloudConnectionDiagnostics.report()
    }
    TextButton(onClick = { expanded = true }) { Text("Connection details") }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text("Connection details") },
            text = {
                Text(report, modifier = Modifier.heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()), fontSize = 12.sp)
            },
            confirmButton = { TextButton(onClick = { expanded = false }) { Text("Close") } },
            dismissButton = {
                TextButton(onClick = {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Ringwise connection details", report))
                }) { Text("Copy details") }
            },
        )
    }
}

@Composable
private fun DeviceRingingCard(
    enabled: Boolean,
    busy: Boolean,
    onSetEnabled: (Boolean) -> Unit,
) {
    Surface(
        color = if (enabled) Color(0xFF18332F) else Color(0xFF222E35),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            if (enabled) Color(0xFF397466) else Color(0xFF3B5058),
        ),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Ring on this device", color = Palette.TextPrimary, fontWeight = FontWeight.Bold)
                Text(
                    if (enabled) {
                        "This phone will sound and vibrate for synced alarms."
                    } else {
                        "View-only · alarms stay visible but silent on this phone."
                    },
                    color = Palette.TextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
            Switch(
                checked = enabled,
                enabled = !busy,
                onCheckedChange = onSetEnabled,
                colors = ringwiseSwitchColors(),
            )
        }
    }
}

@Composable
private fun FirstSyncConfirmationDialog(
    preview: FirstSyncPreviewUiState?,
    conflictResolutions: Map<String, FirstSyncConflictResolution>,
    automaticSyncEnabled: Boolean,
    ringOnThisDevice: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit,
) {
    if (
        preview == null ||
        preview.rejectedCount > 0 ||
        preview.conflicts.any { it.recordId !in conflictResolutions }
    ) return
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (automaticSyncEnabled) "Apply sync choices?" else "Set up this phone?")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (automaticSyncEnabled) {
                    Text(
                        "Ringwise will apply your selected ${if (preview.conflicts.size == 1) "copy" else "copies"} " +
                            "and resume normal sync.",
                    )
                } else {
                    Text(
                        when {
                            preview.downloadCount > 0 && preview.alarmUploadCount == 0 ->
                                "${preview.downloadCount} cloud alarms will be added to this phone."
                            preview.downloadCount == 0 && preview.alarmUploadCount > 0 ->
                                "${preview.alarmUploadCount} phone alarms will be added to your cloud."
                            else ->
                                "Ringwise will add ${preview.downloadCount} cloud alarms here and " +
                                    "upload ${preview.alarmUploadCount} phone alarms."
                        },
                    )
                }
                if (preview.tombstoneUploadCount + preview.phoneDeletionCount > 0) {
                    Text(
                        "It also contains ${preview.tombstoneUploadCount} cloud deletion records " +
                            "and ${preview.phoneDeletionCount} confirmed phone deletions.",
                        color = Palette.Amber,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (preview.conflicts.isNotEmpty()) {
                    Text(
                        "Your choices for ${preview.conflicts.size} rare alarm conflict" +
                            if (preview.conflicts.size == 1) " are included." else "s are included.",
                        color = Palette.SkyBright,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    if (automaticSyncEnabled) {
                        "Ring on this device stays ${if (ringOnThisDevice) "on" else "off"}."
                    } else {
                        "Choose whether this phone should ring. You can change this anytime in Settings."
                    },
                )
            }
        },
        confirmButton = {
            if (automaticSyncEnabled) {
                Button(
                    onClick = { onConfirm(ringOnThisDevice) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Apply choices")
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { onConfirm(true) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Set up & ring here")
                    }
                    OutlinedButton(
                        onClick = { onConfirm(false) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Set up view-only")
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        properties = DialogProperties(dismissOnClickOutside = false),
    )
}

@Composable
private fun FirstSyncConflictCard(
    conflict: FirstSyncConflictUiState,
    selected: FirstSyncConflictResolution?,
    onSelect: (FirstSyncConflictResolution) -> Unit,
) {
    Surface(
        color = Color(0xFF2D2418),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Color(0xFF765D35)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Rare alarm conflict", color = Palette.TextPrimary, fontWeight = FontWeight.Bold)
            Text(
                "Phone · ${conflict.phoneLabel} · revision ${conflict.phoneRevision}",
                color = Palette.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
            Text(
                "Cloud · ${conflict.cloudLabel} · revision ${conflict.cloudRevision}",
                color = Palette.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = { onSelect(FirstSyncConflictResolution.KEEP_PHONE) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (selected == FirstSyncConflictResolution.KEEP_PHONE) {
                            "✓ Keep phone"
                        } else {
                            "Keep phone"
                        },
                    )
                }
                OutlinedButton(
                    onClick = { onSelect(FirstSyncConflictResolution.USE_CLOUD) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        if (selected == FirstSyncConflictResolution.USE_CLOUD) {
                            "✓ Use cloud"
                        } else {
                            "Use cloud"
                        },
                    )
                }
            }
            if (conflict.phoneDeleted || conflict.cloudDeleted) {
                Text(
                    "One copy is a deletion. Nothing changes until you apply the reviewed choice.",
                    color = Palette.Amber,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun FirstSyncSetupSummary(preview: FirstSyncPreviewUiState) {
    Surface(
        color = Color(0xFF122D2D),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            1.dp,
            if (preview.safeAfterReview) Color(0xFF397466) else Color(0xFF8C5E3C),
        ),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                if (preview.safeAfterReview) "Cloud alarms found" else "Needs your attention",
                color = Palette.TextPrimary,
                fontWeight = FontWeight.Bold,
            )
            Text(
                when {
                    preview.downloadCount > 0 && preview.alarmUploadCount == 0 ->
                        "${preview.downloadCount} alarms are ready to add to this phone."
                    preview.downloadCount == 0 && preview.alarmUploadCount > 0 ->
                        "${preview.alarmUploadCount} alarms are ready to save to your cloud."
                    preview.downloadCount + preview.alarmUploadCount == 0 ->
                        "This phone and your cloud already match (${preview.identicalCount} alarms)."
                    else ->
                        "${preview.downloadCount} alarms will come to this phone and " +
                            "${preview.alarmUploadCount} will be saved to your cloud."
                },
                color = Palette.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
            if (preview.rejectedCount > 0) {
                Text(
                    "${preview.rejectedCount} invalid cloud record${if (preview.rejectedCount == 1) "" else "s"} blocked setup safely.",
                    color = Palette.Amber,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            if (preview.tombstoneUploadCount + preview.phoneDeletionCount > 0) {
                Text(
                    "Includes ${preview.tombstoneUploadCount + preview.phoneDeletionCount} deletion change${if (preview.tombstoneUploadCount + preview.phoneDeletionCount == 1) "" else "s"}.",
                    color = Palette.Amber,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
    }
}

@Composable
private fun GradualVolumeCard(
    configuration: GradualVolumeConfiguration,
    soundConfiguration: AlarmSoundConfiguration,
    onSave: (GradualVolumeConfiguration) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SettingCardHeader(
            glyph = "📈",
            tint = Palette.Amber,
            title = "Gradually increase volume",
            subtitle = if (!soundConfiguration.enabled) {
                "Saved for when alarm sound is on"
            } else if (configuration.enabled) {
                "Starts quietly, then gets louder"
            } else {
                "Off · starts at full volume"
            },
            trailing = {
                Switch(
                    checked = configuration.enabled,
                    onCheckedChange = { enabled -> onSave(configuration.copy(enabled = enabled)) },
                    colors = ringwiseSwitchColors(),
                )
            },
        )
        if (configuration.enabled) {
            SettingsSubheading("Time to reach full volume")
            SettingsChipRow {
                GradualVolumeConfiguration.SUPPORTED_DURATIONS_SECONDS.forEach { seconds ->
                    RingwiseFilterChip(
                        selected = configuration.durationSeconds == seconds,
                        onClick = { onSave(configuration.copy(durationSeconds = seconds)) },
                        label = { Text(if (seconds < 60) "${seconds}s" else "${seconds / 60} min") },
                    )
                }
            }
        }
        Text(
            if (soundConfiguration.useSystemVolume) {
                "Finishes at your phone’s alarm volume."
            } else {
                "Finishes at your ${soundConfiguration.volumePercent}% custom volume."
            },
            color = Palette.TextMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun AlarmVibrationCard(
    configuration: AlarmVibrationConfiguration,
    gradualVolumeEnabled: Boolean,
    onSave: (AlarmVibrationConfiguration) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var previewPlaying by remember { mutableStateOf(false) }
    val preview = remember(context) { AlarmVibrationPreview(context) { previewPlaying = it } }
    DisposableEffect(preview, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) preview.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            preview.stop()
        }
    }
    LaunchedEffect(configuration.enabled) {
        if (!configuration.enabled) preview.stop()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "📳",
            tint = Palette.Mint,
            title = "Phone vibration",
            subtitle = if (configuration.enabled) {
                "${vibrationDurationLabel(configuration.pulseMillis)} pulse · " +
                    "${vibrationDurationLabel(configuration.pauseMillis)} pause"
            } else {
                "Off · the phone will not vibrate for alarms."
            },
            trailing = {
                Switch(
                    checked = configuration.enabled,
                    onCheckedChange = { enabled -> onSave(configuration.copy(enabled = enabled)) },
                    colors = ringwiseSwitchColors(),
                )
            },
        )
        if (configuration.enabled) {
            Text(
                "Vibration pulse",
                color = Palette.TextPrimary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            SettingsChipRow {
                AlarmVibrationConfiguration.SUPPORTED_PULSE_MILLIS.forEach { milliseconds ->
                    RingwiseFilterChip(
                        selected = configuration.pulseMillis == milliseconds,
                        onClick = {
                            val updated = configuration.copy(pulseMillis = milliseconds)
                            onSave(updated)
                            preview.play(updated)
                        },
                        label = { Text(vibrationDurationLabel(milliseconds)) },
                    )
                }
            }
            Text(
                "Pause between pulses",
                color = Palette.TextPrimary,
                fontSize = 13.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            SettingsChipRow {
                AlarmVibrationConfiguration.SUPPORTED_PAUSE_MILLIS.forEach { milliseconds ->
                    RingwiseFilterChip(
                        selected = configuration.pauseMillis == milliseconds,
                        onClick = {
                            val updated = configuration.copy(pauseMillis = milliseconds)
                            onSave(updated)
                            preview.play(updated)
                        },
                        label = { Text(vibrationDurationLabel(milliseconds)) },
                    )
                }
            }
            Text(
                "Tap an option to feel three pulses.",
                color = Palette.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
            OutlinedButton(onClick = {
                if (previewPlaying) preview.stop() else preview.play(configuration)
            }) {
                Text(if (previewPlaying) "Stop preview" else "Preview vibration")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Wait for full volume",
                        color = Palette.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (gradualVolumeEnabled) {
                            "Start vibrating only after the gentle volume ramp finishes."
                        } else {
                            "Saved for when alarm sound and Gradually increase volume are both on."
                        },
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = configuration.delayUntilFullVolume,
                    onCheckedChange = { delayed ->
                        onSave(configuration.copy(delayUntilFullVolume = delayed))
                    },
                    colors = ringwiseSwitchColors(),
                )
            }
        }
        Text(
            "Phone only; the watch has its own vibration.",
            color = Palette.TextMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun WakeConfirmationSettingsCard(
    configuration: WakeConfirmationConfiguration,
    onSave: (WakeConfirmationConfiguration) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "☀️",
            tint = Palette.Amber,
            title = "Follow-up check",
            subtitle = if (configuration.enabled) {
                "Re-ring after ${configuration.delayMinutes} min · up to ${configuration.maxReringAttempts} times"
            } else {
                "Off · alarms can opt in"
            },
            trailing = {
                Switch(
                    checked = configuration.enabled,
                    onCheckedChange = { enabled ->
                        onSave(configuration.copy(enabled = enabled))
                    },
                    colors = ringwiseSwitchColors(),
                )
            },
        )
        Text(
            "Re-ring delay",
            color = Palette.TextPrimary,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        SettingsChipRow {
            WakeConfirmationConfiguration.SUPPORTED_DELAY_MINUTES.forEach { minutes ->
                RingwiseFilterChip(
                    selected = configuration.delayMinutes == minutes,
                    onClick = { onSave(configuration.copy(delayMinutes = minutes)) },
                    label = { Text("$minutes min") },
                )
            }
        }
        Text(
            "Maximum re-rings",
            color = Palette.TextPrimary,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WakeConfirmationConfiguration.SUPPORTED_RERING_ATTEMPTS.forEach { attempts ->
                RingwiseFilterChip(
                    selected = configuration.maxReringAttempts == attempts,
                    onClick = {
                        onSave(configuration.copy(maxReringAttempts = attempts))
                    },
                    label = { Text(attempts.toString()) },
                )
            }
        }
        Text(
            "After Dismiss, Ringwise asks whether the task is done. Confirm from the notification, or the alarm rings again. Snooze never starts it.",
            color = Palette.TextMuted,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

@Composable
private fun RingingTimeoutSettingsCard(
    configuration: RingingTimeoutConfiguration,
    onSave: (RingingTimeoutConfiguration) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingCardHeader(
            glyph = "⏹️",
            tint = Palette.Coral,
            title = "Auto-stop ringing",
            subtitle = "Stop sound and vibration after ${configuration.minutes} minutes",
        )
        Text(
            "Maximum ringing time",
            color = Palette.TextPrimary,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
        )
        SettingsChipRow {
            RingingTimeoutConfiguration.SUPPORTED_MINUTES.forEach { minutes ->
                RingwiseFilterChip(
                    selected = configuration.minutes == minutes,
                    onClick = {
                        onSave(RingingTimeoutConfiguration.create(minutes))
                    },
                    label = { Text("$minutes min") },
                )
            }
        }
        Text(
            "Without Snooze or Dismiss, ringing stops here, the alarm is marked Missed and Done / Remind is offered. Applies from the next alarm.",
            color = Palette.TextMuted,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )
    }
}

private fun vibrationDurationLabel(milliseconds: Int): String = when {
    milliseconds >= 1_000 && milliseconds % 1_000 == 0 -> "${milliseconds / 1_000}s"
    milliseconds >= 1_000 && milliseconds % 100 == 0 -> "${milliseconds / 1_000}.${milliseconds % 1_000 / 100}s"
    else -> "${milliseconds}ms"
}

@Composable
private fun SoundAndVolumeCard(
    configuration: AlarmSoundConfiguration,
    soundTitle: String,
    onChooseSound: (AlarmSoundType) -> Unit,
    onSave: (AlarmSoundConfiguration) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var previewPlaying by remember { mutableStateOf(false) }
    val preview = remember(context) { AlarmSoundPreview(context) { previewPlaying = it } }
    DisposableEffect(preview, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) preview.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            preview.stop()
        }
    }
    LaunchedEffect(configuration.enabled, configuration.useSystemVolume, configuration.type, configuration.uriString) {
        preview.stop()
    }
    var soundTypeDialogVisible by rememberSaveable { mutableStateOf(false) }
    var sliderValue by remember(configuration.volumePercent) {
        mutableFloatStateOf(configuration.volumePercent.toFloat())
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "🔊",
            tint = Palette.Sky,
            title = "Alarm sound",
            subtitle = if (configuration.enabled) "Plays when an alarm rings"
                else "Off · alarms will not play sound on this phone",
            trailing = {
                Switch(
                    checked = configuration.enabled,
                    onCheckedChange = { onSave(configuration.copy(enabled = it)) },
                    colors = ringwiseSwitchColors(),
                )
            },
        )
        if (configuration.enabled) {
            HorizontalDivider(color = Palette.Hairline)
            // The tone reads as a row you can tap, like the rows on the main Settings list.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { soundTypeDialogVisible = true }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    SettingsSubheading("Tone")
                    Text(
                        "${alarmToneName(soundTitle)} · ${configuration.type.displayName}",
                        color = Palette.SkyBright,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                SettingChevron()
            }
            SettingsSubheading("Alarm volume")
            SettingsChipRow {
                RingwiseFilterChip(
                    selected = configuration.useSystemVolume,
                    onClick = { onSave(configuration.copy(useSystemVolume = true)) },
                    label = { Text("Phone volume") },
                )
                RingwiseFilterChip(
                    selected = !configuration.useSystemVolume,
                    onClick = { onSave(configuration.copy(useSystemVolume = false)) },
                    label = { Text("Custom volume") },
                )
            }
            if (configuration.useSystemVolume) {
                SettingsHint("Rings at your phone’s alarm volume.")
            } else Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsSubheading("Custom alarm volume")
                Text(
                    "${sliderValue.roundToInt()}%",
                    color = Palette.SkyBright,
                    fontWeight = FontWeight.Bold,
                )
            }
            // Only a custom volume needs the slider; hiding it avoids a greyed-out control.
            if (!configuration.useSystemVolume) Slider(
                value = sliderValue,
                onValueChange = {
                    sliderValue = it
                    preview.play(configuration.copy(volumePercent = it.roundToInt()))
                },
                onValueChangeFinished = {
                    onSave(configuration.copy(volumePercent = sliderValue.roundToInt()))
                    preview.finishAfter()
                },
                valueRange = AlarmSoundConfiguration.MIN_VOLUME_PERCENT.toFloat()..
                    AlarmSoundConfiguration.MAX_VOLUME_PERCENT.toFloat(),
                steps = AlarmSoundConfiguration.MAX_VOLUME_PERCENT -
                    AlarmSoundConfiguration.MIN_VOLUME_PERCENT - 1,
                colors = ringwiseSliderColors(),
            )
            if (!configuration.useSystemVolume) {
                SettingsHint("Drag to hear your tone. Very low levels can be quieter than the phone’s lowest step.")
            }
            OutlinedButton(shape = RoundedCornerShape(50), onClick = {
                if (previewPlaying) preview.stop() else preview.play(configuration, 2_000)
            }) {
                Text(if (previewPlaying) "Stop preview" else "Preview sound")
            }
            if (!configuration.useSystemVolume) {
                SettingsHint("Your system alarm volume is restored after each alarm.")
            }
        }
    }
    if (soundTypeDialogVisible && configuration.enabled) {
        AlertDialog(
            onDismissRequest = { soundTypeDialogVisible = false },
            title = { Text("Choose sound type") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            soundTypeDialogVisible = false
                            onChooseSound(AlarmSoundType.ALARM)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Alarm")
                    }
                    OutlinedButton(
                        onClick = {
                            soundTypeDialogVisible = false
                            onChooseSound(AlarmSoundType.RINGTONE)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Ringtone")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { soundTypeDialogVisible = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun WidgetAdjustmentSettingsCards(
    configuration: WidgetAdjustmentConfiguration,
    onSave: (WidgetAdjustmentConfiguration) -> Unit,
) {
    val latest by rememberUpdatedState(configuration)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsHint("Applies to all Ringwise widgets. Each tap moves the displayed occurrence; your repeating schedule stays the same.")
        WidgetAdjustmentChoicesCard(
            title = "Earlier choices",
            choices = configuration.earlierMinutes,
            earlier = true,
            limit = WidgetAdjustmentConfiguration.MAX_EARLIER_CHOICES,
            onChange = { change ->
                onSave(WidgetAdjustmentConfiguration.create(
                    change(latest.earlierMinutes), latest.laterMinutes, latest.quickLaterMinutes,
                ))
            },
        )
        WidgetAdjustmentChoicesCard(
            title = "Later choices",
            choices = configuration.laterMinutes,
            earlier = false,
            limit = WidgetAdjustmentConfiguration.MAX_LATER_CHOICES,
            onChange = { change ->
                onSave(WidgetAdjustmentConfiguration.create(
                    latest.earlierMinutes, change(latest.laterMinutes), latest.quickLaterMinutes,
                ))
            },
        )
        Column(
            modifier = Modifier.fillMaxWidth().settingsCard(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingCardHeader(
                glyph = "⚡",
                tint = Palette.SkyBright,
                title = "Quick shortcut",
                subtitle = "The one-tap Later button beside Adjust · currently ${widgetAdjustmentLabel(configuration.quickLaterMinutes)}",
            )
            var customText by rememberSaveable { mutableStateOf("") }
            val custom = customText.toIntOrNull()
            val saveQuick: (Int) -> Unit = { minutes ->
                onSave(WidgetAdjustmentConfiguration.create(
                    latest.earlierMinutes, latest.laterMinutes, minutes,
                ))
                customText = ""
            }
            SettingsChipRow {
                (listOf(5, 10, 15, 30, 60) + configuration.quickLaterMinutes).distinct().sorted().forEach { minutes ->
                    RingwiseFilterChip(
                        selected = minutes == configuration.quickLaterMinutes,
                        onClick = { saveQuick(minutes) },
                        label = { Text(widgetAdjustmentLabel(minutes)) },
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = customText,
                    onValueChange = { customText = it.onlyDigits().take(4) },
                    label = { Text("Shortcut minutes") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = ringwiseTextFieldColors(),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = custom != null && custom in 1..WidgetAdjustmentConfiguration.MAX_MINUTES &&
                        custom != configuration.quickLaterMinutes,
                    onClick = { saveQuick(requireNotNull(custom)) },
                ) { Text("Save") }
            }
            SettingsHint("1–${WidgetAdjustmentConfiguration.MAX_MINUTES} minutes (up to 24 hours).")
        }
        TextButton(
            onClick = { onSave(WidgetAdjustmentConfiguration.DEFAULT) },
            enabled = configuration != WidgetAdjustmentConfiguration.DEFAULT,
        ) { Text("Reset widget adjustments") }
    }
}

@Composable
private fun WidgetAdjustmentChoicesCard(
    title: String,
    choices: List<Int>,
    earlier: Boolean,
    limit: Int,
    onChange: ((List<Int>) -> List<Int>) -> Unit,
) {
    var customText by rememberSaveable { mutableStateOf("") }
    val custom = customText.toIntOrNull()
    val full = choices.size >= limit
    val canRemove = choices.size > 1
    fun label(minutes: Int) = widgetAdjustmentLabel(if (earlier) -minutes else minutes)
    Column(
        modifier = Modifier.fillMaxWidth().settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = if (earlier) "⏪" else "⏩",
            tint = Palette.SkyBright,
            title = title,
            subtitle = "${choices.size} of $limit · tap a choice to remove it",
        )
        SettingsChipRow {
            choices.forEach { minutes ->
                RingwiseFilterChip(
                    selected = true,
                    onClick = { onChange { current -> if (current.size > 1) current - minutes else current } },
                    label = {
                        Text(
                            label(minutes) + if (canRemove) "  ✕" else "",
                            modifier = Modifier.semantics {
                                contentDescription = "$minutes minutes ${if (earlier) "earlier" else "later"}" +
                                    if (canRemove) ", tap to remove" else ", keep at least one choice"
                            },
                        )
                    },
                )
            }
        }
        if (!canRemove) SettingsHint("Keep at least one choice.")
        if (full) {
            SettingsHint("Remove a choice to add another.")
        } else {
            SettingsSubheading("Add")
            SettingsChipRow {
                (listOf(5, 10, 15, 30, 45, 60, 90, 120, 180, 240) +
                    if (earlier) emptyList() else listOf(360, 480, 720, 1440))
                    .filterNot(choices::contains).forEach { minutes ->
                    RingwiseFilterChip(
                        selected = false,
                        onClick = { onChange { current -> if (current.size < limit) current + minutes else current } },
                        label = { Text(label(minutes)) },
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = customText,
                    onValueChange = { customText = it.onlyDigits().take(4) },
                    label = { Text(if (earlier) "Earlier minutes" else "Later minutes") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    colors = ringwiseTextFieldColors(),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = custom != null && custom in 1..WidgetAdjustmentConfiguration.MAX_MINUTES && custom !in choices,
                    onClick = {
                        val minutes = requireNotNull(custom)
                        onChange { current -> if (current.size < limit) current + minutes else current }
                        customText = ""
                    },
                ) { Text("Add") }
            }
            SettingsHint("Enter 1–${WidgetAdjustmentConfiguration.MAX_MINUTES} minutes; the ${if (earlier) "minus" else "plus"} sign is added automatically.")
        }
    }
}

@Composable
private fun UpcomingAdjustmentCard(
    selectedMinutes: Int,
    onSelect: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "⏱️",
            tint = Palette.SkyBright,
            title = "Nudge step",
            subtitle = "How far −/+ on the upcoming-alarm notification moves it. Tap again to move further.",
        )
        SettingsChipRow {
            UpcomingAdjustmentPreferences.SUPPORTED_MINUTES.forEach { minutes ->
                RingwiseFilterChip(
                    selected = selectedMinutes == minutes,
                    onClick = { onSelect(minutes) },
                    label = { Text("$minutes min") },
                )
            }
        }
    }
}

private fun RingingPresentationMode.displayName(): String = when (this) {
    RingingPresentationMode.FULL_SCREEN -> "Full screen"
    RingingPresentationMode.POPUP_CARD -> "Sleek banner"
    RingingPresentationMode.NOTIFICATION_ONLY -> "Notification only"
}

private fun RingingPresentationMode.summary(): String = when (this) {
    RingingPresentationMode.FULL_SCREEN -> "Full screen takeover"
    RingingPresentationMode.POPUP_CARD -> "Sleek top banner"
    RingingPresentationMode.NOTIFICATION_ONLY -> "Heads-up notification"
}

private fun RingingPresentationMode.explanation(): String = when (this) {
    RingingPresentationMode.FULL_SCREEN ->
        "The alarm takes the whole screen, including over the lock screen. The default."
    RingingPresentationMode.POPUP_CARD ->
        "A small black island at the top of the screen. Tap snooze for your last length, or " +
            "press and slide it to pick another. The rest of the screen stays visible, and " +
            "Android's own heads-up is suppressed."
    RingingPresentationMode.NOTIFICATION_ONLY ->
        "No takeover at all. A heads-up notification carries the snooze and dismiss actions."
}

/**
 * A live copy of the ringing banner with the user's own snooze lengths, so a snooze slide can be
 * felt before an alarm rings. It only shows what would happen; no alarm or setting is touched.
 */
@Composable
private fun BannerTryIt(appearance: BannerAppearance) {
    val context = LocalContext.current
    val configuration = remember { SnoozePreferences(context).load() }
    var lastMinutes by remember {
        mutableIntStateOf(configuration.lastUsedMinutes ?: configuration.choices.first())
    }
    var confirmation by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableIntStateOf(0) }
    // A fresh island each round: the one that slid away after "Snoozed" stays gone. It sits above
    // the text under it, which the Fan and Roll open over instead of pushing the page about.
    Box(modifier = Modifier.zIndex(1f)) { key(round) {
        RingingIsland(
            growsWindow = false,
            time = "7:30 AM",
            title = "Test alarm",
            choices = configuration.choices,
            lastMinutes = lastMinutes,
            snoozeAllowed = true,
            listening = false,
            appearance = appearance,
            confirmation = confirmation,
            // As on a real ring, the length just picked becomes the one a tap uses next.
            onSnooze = { minutes ->
                lastMinutes = minutes
                confirmation = BannerSnooze.confirmation(minutes)
            },
            onDismiss = { confirmation = "Dismissed" },
            onExpand = {},
            onGone = {
                confirmation = null
                round++
            },
        )
    } }
}

@Composable
private fun AlarmStyleCard(
    selected: RingingPresentationMode,
    onSelect: (RingingPresentationMode) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "🔔",
            tint = Palette.SkyBright,
            title = "How alarms take over",
            subtitle = "For every alarm. Snooze and Dismiss are always there.",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RingingPresentationMode.values().forEach { mode ->
                AlarmStylePreviewCard(
                    mode = mode,
                    selected = selected == mode,
                    onClick = { onSelect(mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Text(
            text = selected.explanation(),
            color = Palette.TextPrimary.copy(alpha = 0.62f),
            fontSize = 12.sp,
            lineHeight = 16.sp,
        )

        val context = LocalContext.current
        var appearance by remember { mutableStateOf(BannerAppearancePreferences(context).load()) }
        val update: (BannerAppearance) -> Unit = { next ->
            appearance = next
            BannerAppearancePreferences(context).save(next)
        }

        if (selected == RingingPresentationMode.POPUP_CARD) {
            HorizontalDivider(color = Palette.Hairline)
            Text(
                text = "BANNER LOOK",
                color = Palette.SkyBright,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.3.sp,
            )
            SettingsChipRow {
                BannerLookChip("Halo", appearance.breathingHalo) {
                    update(appearance.copy(breathingHalo = it))
                }
                BannerLookChip("Heartbeat", appearance.heartbeat) {
                    update(appearance.copy(heartbeat = it))
                }
                BannerLookChip("Voice bars", appearance.voiceEqualiser) {
                    update(appearance.copy(voiceEqualiser = it))
                }
                BannerLookChip("Coral when ringing", appearance.urgencyAccent) {
                    update(appearance.copy(urgencyAccent = it))
                }
                BannerLookChip("Full screen when locked", appearance.fullScreenWhenLocked) {
                    update(appearance.copy(fullScreenWhenLocked = it))
                }
            }
            Text(
                text = "SNOOZE SLIDE",
                color = Palette.SkyBright,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.3.sp,
            )
            SettingsChipRow {
                BannerLookChip("Fill", appearance.snoozeSlide == BannerSnoozeSlide.FILL) {
                    update(appearance.copy(snoozeSlide = BannerSnoozeSlide.FILL))
                }
                BannerLookChip("Fan", appearance.snoozeSlide == BannerSnoozeSlide.FAN) {
                    update(appearance.copy(snoozeSlide = BannerSnoozeSlide.FAN))
                }
                BannerLookChip("Roll", appearance.snoozeSlide == BannerSnoozeSlide.PULL) {
                    update(appearance.copy(snoozeSlide = BannerSnoozeSlide.PULL))
                }
            }
            Text(
                text = when (appearance.snoozeSlide) {
                    BannerSnoozeSlide.FILL -> "Press and slide the snooze button: the banner fills up " +
                        "to your thumb, with your snooze lengths along it. Slide up off it to cancel."
                    BannerSnoozeSlide.FAN -> "Press the snooze button: your snooze lengths fan out " +
                        "round your thumb. Flick toward one. Let go in the middle to cancel."
                    BannerSnoozeSlide.PULL -> "Press the snooze button and push up for longer or pull " +
                        "down for shorter. On a ringing alarm, where the banner is at the top of the " +
                        "screen, it keeps climbing once your thumb gets there. Slide off to the left to cancel."
                },
                color = Palette.TextPrimary.copy(alpha = 0.5f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
            Text(
                text = "TRY IT",
                color = Palette.SkyBright,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.3.sp,
            )
            BannerTryIt(appearance)
            Text(
                text = "Tap, or press and slide, the + button on this banner. Nothing is really snoozed.",
                color = Palette.TextPrimary.copy(alpha = 0.5f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
            Text(
                text = "With Full screen when locked on, a locked phone still rings full screen; the " +
                    "banner is for when you are using it.",
                color = Palette.TextPrimary.copy(alpha = 0.5f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

/** A tappable mini phone that shows how each alarm style appears. */
@Composable
private fun AlarmStylePreviewCard(
    mode: RingingPresentationMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick)
            .border(if (selected) 2.dp else 1.dp, if (selected) Palette.Sky else Palette.Hairline, shape)
            .background(if (selected) lerp(Palette.SurfaceLow, Palette.Sky, 0.10f) else Palette.SurfaceLow, shape)
            .padding(vertical = 12.dp, horizontal = 8.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = mode.displayName() + if (selected) ", selected" else ""
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val phoneShape = RoundedCornerShape(10.dp)
        Box(
            modifier = Modifier
                .size(width = 50.dp, height = 88.dp)
                .clip(phoneShape)
                .background(
                    if (mode == RingingPresentationMode.FULL_SCREEN) {
                        Brush.verticalGradient(listOf(lerp(Palette.Surface, Palette.Sky, 0.55f), lerp(Palette.Surface, Palette.Sky, 0.25f)))
                    } else {
                        Brush.verticalGradient(listOf(Palette.SurfaceHigh, Palette.Surface))
                    },
                )
                .border(1.5.dp, Palette.HairlineStrong, phoneShape),
        ) {
            when (mode) {
                RingingPresentationMode.FULL_SCREEN -> Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(width = 26.dp, height = 7.dp).background(Palette.TextPrimary, RoundedCornerShape(2.dp)))
                    Box(Modifier.size(width = 18.dp, height = 3.dp).background(Palette.TextSecondary, RoundedCornerShape(2.dp)))
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Box(Modifier.size(width = 14.dp, height = 6.dp).background(Palette.Mint, RoundedCornerShape(3.dp)))
                        Box(Modifier.size(width = 14.dp, height = 6.dp).background(Palette.Coral, RoundedCornerShape(3.dp)))
                    }
                }
                RingingPresentationMode.POPUP_CARD -> Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 7.dp)
                        .size(width = 36.dp, height = 10.dp)
                        .background(Palette.Sky, RoundedCornerShape(50)),
                )
                RingingPresentationMode.NOTIFICATION_ONLY -> Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                        .size(width = 42.dp, height = 18.dp)
                        .background(Palette.TextSecondary.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
                        .padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Box(Modifier.size(width = 24.dp, height = 3.dp).background(Palette.TextPrimary, RoundedCornerShape(2.dp)))
                    Box(Modifier.size(width = 16.dp, height = 3.dp).background(Palette.TextSecondary, RoundedCornerShape(2.dp)))
                }
            }
        }
        Text(
            when (mode) {
                RingingPresentationMode.FULL_SCREEN -> "Full screen"
                RingingPresentationMode.POPUP_CARD -> "Banner"
                RingingPresentationMode.NOTIFICATION_ONLY -> "Notification"
            },
            color = if (selected) Palette.SkyBright else Palette.TextSecondary,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@Composable
private fun BannerLookChip(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    RingwiseFilterChip(
        selected = on,
        onClick = { onChange(!on) },
        label = { Text(label) },
    )
}

@Composable
private fun SettingsSectionLabel(label: String) {
    Text(
        label,
        color = lerp(Palette.TextSecondary, Palette.SkyBright, 0.35f),
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.3.sp,
        modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 0.dp),
    )
}

@Composable
private fun BackupCard(
    busy: Boolean,
    message: String?,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onLegacyImport: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "📦",
            tint = Palette.Amber,
            title = "Backup & move between phones",
            subtitle = "Save to Drive or any folder. Import previews conflicts and never deletes alarms.",
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onExport,
                enabled = !busy,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (busy) "Working…" else "Export")
            }
            OutlinedButton(
                onClick = onImport,
                enabled = !busy,
                modifier = Modifier.weight(1f),
            ) {
                Text("Import")
            }
        }
        OutlinedButton(
            onClick = onLegacyImport,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Import from Heavy Sleeper (.zip)")
        }
        message?.let {
            Text(
                it,
                color = if (it.startsWith("Import failed") || it.startsWith("Export failed")) {
                    Palette.Coral
                } else {
                    Palette.Mint
                },
                fontSize = 12.sp,
                lineHeight = 16.sp,
            )
        }
    }
}

@Composable
private fun ImportPreviewDialog(
    preview: AlarmImportUiState,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (AlarmImportMode, Boolean) -> Unit,
) {
    var selectedModeName by rememberSaveable(preview.exportedAt) {
        mutableStateOf(AlarmImportMode.UPDATE_MATCHING.name)
    }
    var restoreSnoozeSettings by rememberSaveable(preview.exportedAt) { mutableStateOf(true) }
    val selectedMode = AlarmImportMode.valueOf(selectedModeName)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Review ${preview.sourceName}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "${preview.alarmCount} alarms in backup · ${preview.newAlarmCount} new · ${preview.matchingAlarmCount} matching",
                    color = Palette.TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${preview.dateLabel} ${preview.exportedAt.atZone(ZoneId.systemDefault()).format(IMPORT_DATE_FORMAT)}",
                    color = Palette.TextSecondary,
                    fontSize = 12.sp,
                )
                preview.details.forEach { detail ->
                    Text(
                        detail,
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                    )
                }
                ImportModeCard(
                    title = "Update matching alarms",
                    description = "Keep all other alarms. Matching backup IDs are updated; new alarms are added.",
                    selected = selectedMode == AlarmImportMode.UPDATE_MATCHING,
                    onClick = { selectedModeName = AlarmImportMode.UPDATE_MATCHING.name },
                )
                ImportModeCard(
                    title = "Keep both",
                    description = "Import every alarm as a fresh independent copy. Nothing existing is changed.",
                    selected = selectedMode == AlarmImportMode.KEEP_BOTH,
                    onClick = { selectedModeName = AlarmImportMode.KEEP_BOTH.name },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Restore alarm behavior", fontWeight = FontWeight.Bold)
                        Text(
                            "${preview.snoozeChoiceCount} snooze choices plus notification, sound, volume, vibration, auto-stop, and theme settings",
                            color = Palette.TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    Switch(
                        checked = restoreSnoozeSettings,
                        onCheckedChange = { restoreSnoozeSettings = it },
                        colors = ringwiseSwitchColors(),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = { onConfirm(selectedMode, restoreSnoozeSettings) },
            ) {
                Text("Import ${preview.alarmCount}")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ImportModeCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = if (selected) Palette.Surface else Palette.SurfaceLow,
        border = BorderStroke(
            1.dp,
            if (selected) Palette.Sky else Palette.Hairline,
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(title, color = Palette.TextPrimary, fontWeight = FontWeight.Bold)
            Text(description, color = Palette.TextSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun NextAlarmCard(
    occurrence: AlarmOccurrence?,
    alarms: List<AlarmDefinition>,
    onRestoreAdjustment: (() -> Unit)? = null,
) {
    val alarm = occurrence?.let { next -> alarms.firstOrNull { it.id == next.alarmId } }
    val shape = RoundedCornerShape(30.dp)
    val displayZone = alarm?.schedule?.zoneId ?: ZoneId.systemDefault()
    val context = LocalContext.current
    val icon = remember(alarm?.id, alarm?.label) {
        alarm?.let { WidgetAlarmIcons(context).load(it.id, it.label) }
            ?: com.rohitvarma.ringwise.mobile.widget.WidgetAlarmIcon.ALARM
    }
    // A live clock: every second in the final minutes, every half minute otherwise.
    val now by produceState(Instant.now(), occurrence?.effectiveAt) {
        while (true) {
            value = Instant.now()
            val left = occurrence?.let { Duration.between(value, it.effectiveAt) }
            delay(if (left != null && left.toMinutes() < WidgetProximityStyle.LIVE_COUNTDOWN_MINUTES) 1_000L else 30_000L)
        }
    }
    val remaining = occurrence?.let { Duration.between(now, it.effectiveAt) }
    val minutesUntil = remaining?.toMinutes()
    val hour = now.atZone(displayZone).hour
    val urgency = alarmUrgencyColor(minutesUntil, hour)
    val category = Color(icon.tintArgb)
    val glow by animateColorAsState(if (occurrence == null) Palette.Sky else urgency, tween(600), label = "heroGlow")
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(
                        lerp(Palette.SurfaceHigh, glow, 0.30f),
                        lerp(Palette.Surface, category, 0.10f),
                        lerp(Palette.SurfaceLow, glow, 0.08f),
                    ),
                ),
                shape = shape,
            )
            .border(1.dp, glow.copy(alpha = 0.50f), shape)
            .padding(horizontal = 22.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "NEXT ALARM",
                color = Palette.SkyBright,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.sp,
            )
            if (occurrence?.adjustedAt != null) {
                StatusPill(label = "Adjusted", active = true)
            }
        }
        if (occurrence == null) {
            Text(
                "Your schedule is clear",
                color = Palette.TextPrimary,
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold,
            )
            Text("Create or enable an alarm to begin", color = Palette.TextSecondary, fontSize = 14.sp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AlarmBadge(
                    icon = icon,
                    minutesUntil = minutesUntil,
                    enabled = true,
                    size = 64.dp,
                    hourOfDay = hour,
                )
                Column(modifier = Modifier.padding(start = 16.dp).weight(1f)) {
                    Text(
                        occurrence.effectiveAt.atZone(displayZone).format(TIME_FORMAT),
                        color = Palette.TextPrimary,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-0.8).sp,
                        maxLines = 1,
                    )
                    Text(
                        occurrence.effectiveAt.atZone(displayZone).format(HERO_DAY_FORMAT),
                        color = Palette.TextSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                remaining?.let { left ->
                    val live = left.toMinutes() < WidgetProximityStyle.LIVE_COUNTDOWN_MINUTES && !left.isNegative
                    AlarmCountdownChip(
                        if (live) "%d:%02d".format(left.toMinutes(), left.seconds % 60) else alarmCountdownLabel(left),
                        urgency,
                    )
                }
            }
            Text(
                occurrence.rotationStep?.title ?: alarm?.label.orEmpty(),
                color = lerp(Palette.TextPrimary, category, 0.35f),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
            )
            if (occurrence.adjustedAt != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Normally ${occurrence.scheduledAt.atZone(displayZone).format(TIME_FORMAT)}",
                        color = Palette.TextSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (onRestoreAdjustment != null) {
                        TextButton(
                            onClick = onRestoreAdjustment,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                "Restore normal time",
                                color = Palette.Mint,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(label: String, active: Boolean) {
    Surface(
        color = if (active) Color(0x2634D399) else Color(0x1FFFFFFF),
        shape = RoundedCornerShape(50),
        border = BorderStroke(
            1.dp,
            if (active) Color(0x665DE0B3) else Color(0x335B6B7D),
        ),
    ) {
        Text(
            label,
            color = if (active) Color(0xFFA7F3D0) else Palette.TextSecondary,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
internal fun CloudConnectionBanner(
    notice: HomeCloudNotice,
    ringOnThisDevice: Boolean,
    onOpenSettings: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(lerp(Palette.Surface, Palette.Amber, 0.08f), shape)
            .border(1.dp, Palette.Amber.copy(alpha = 0.4f), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (notice == HomeCloudNotice.SIGNED_OUT) "Google Cloud is not signed in"
            else "Cloud setup is incomplete",
            color = Palette.AmberSoft,
            fontWeight = FontWeight.Bold,
        )
        Text(
            if (notice == HomeCloudNotice.SIGNED_OUT)
                "Alarms and changes from your other devices are not syncing here. " +
                    "Sign in with the same Google account to reconnect."
            else "Your Google account is connected, but alarms are not syncing on this phone yet. " +
                "Finish cloud setup to connect your alarms.",
            color = Palette.TextSecondary,
            fontSize = 13.sp,
        )
        Text(
            if (ringOnThisDevice) "Alarms already saved on this phone can still ring."
            else "Ringing is off on this phone. The alarms shown here will stay silent.",
            color = Palette.AmberSoft,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        OutlinedButton(onClick = onOpenSettings, shape = RoundedCornerShape(50)) {
            Text("Open cloud settings", color = Palette.SkyBright)
        }
    }
}

@Composable
private fun RingDisabledBanner(
    busy: Boolean,
    onEnable: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF2A2117), shape)
            .border(1.dp, Color(0xFF765D35), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🔕", fontSize = 16.sp)
            Spacer(Modifier.width(8.dp))
            Text(
                "Alarms won't ring on this device",
                color = Palette.AmberSoft,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            "This phone is synced as view-only, so these alarms are shown but stay silent here. " +
                "Turn on ringing to hear them on this device.",
            color = Palette.TextSecondary,
            fontSize = 13.sp,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onEnable,
                enabled = !busy,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Amber,
                    contentColor = Palette.OnAccent,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Text(if (busy) "Turning on…" else "Turn on ringing", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(50),
            ) {
                Text("Settings")
            }
        }
    }
}

@Composable
private fun MultipleRingingPhonesBanner(
    otherDeviceNames: List<String>,
    busy: Boolean,
    onMakeViewOnly: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val otherPhones = if (otherDeviceNames.size == 1) {
        otherDeviceNames.first()
    } else {
        "${otherDeviceNames.size} other phones"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF2A2117), shape)
            .border(1.dp, Color(0xFF9A6A36), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("📱", fontSize = 16.sp)
            Spacer(Modifier.width(8.dp))
            Text(
                "Another phone will also ring",
                color = Palette.AmberSoft,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            "$otherPhones is also enabled. Keep ringing on only for the phone you want active, " +
                "or leave both enabled intentionally.",
            color = Palette.TextSecondary,
            fontSize = 13.sp,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onMakeViewOnly,
                enabled = !busy,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.Amber,
                    contentColor = Palette.OnAccent,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    if (busy) "Updating…" else "Make this phone view-only",
                    fontWeight = FontWeight.Bold,
                )
            }
            OutlinedButton(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(50),
            ) {
                Text("Settings")
            }
        }
    }
}

@Composable
private fun SetupCard(
    state: AlarmSetupState,
    onRequestSetup: (SetupRequirement) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF2A2117), RoundedCornerShape(22.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Finish alarm setup", color = Palette.AmberSoft, fontWeight = FontWeight.Bold)
        Text(
            "These Android permissions let alarms ring on time and take over locked or unlocked screens.",
            color = Palette.TextSecondary,
            fontSize = 13.sp,
        )
        if (!state.notificationsReady) {
            SetupButton("Allow alarm notifications") {
                onRequestSetup(SetupRequirement.NOTIFICATIONS)
            }
        }
        if (!state.exactAlarmsReady) {
            SetupButton("Allow exact alarms") { onRequestSetup(SetupRequirement.EXACT_ALARMS) }
        }
        if (!state.fullScreenReady) {
            SetupButton("Allow full-screen alarms") {
                onRequestSetup(SetupRequirement.FULL_SCREEN)
            }
        }
        if (!state.appearOnTopReady) {
            SetupButton("Allow Ringwise to appear on top") {
                onRequestSetup(SetupRequirement.APPEAR_ON_TOP)
            }
        }
    }
}

@Composable
private fun SetupButton(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(label)
    }
}

@Composable
private fun MissedAlarmFollowUpsCard(
    occurrences: List<AlarmOccurrence>,
    alarms: List<AlarmDefinition>,
    onDone: (AlarmOccurrence) -> Unit,
    onRemind: (AlarmOccurrence) -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF2B1820), shape)
            .border(1.dp, Color(0xFF75414D), shape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Needs your attention",
                    color = Palette.Coral,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Black,
                )
                Text(
                    if (occurrences.size == 1) {
                        "One alarm rang without a response."
                    } else {
                        "${occurrences.size} alarms rang without a response."
                    },
                    color = Palette.TextSecondary,
                    fontSize = 13.sp,
                )
            }
            StatusPill(
                label = "${occurrences.size} missed",
                active = false,
            )
        }
        occurrences.forEachIndexed { index, occurrence ->
            val alarm = alarms.firstOrNull { it.id == occurrence.alarmId }
            val zone = alarm?.schedule?.zoneId ?: ZoneId.systemDefault()
            if (index > 0) {
                HorizontalDivider(color = Color(0xFF57303A))
            }
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(
                    occurrence.rotationStep?.title ?: alarm?.label ?: "Alarm",
                    color = Palette.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "Missed ${occurrence.effectiveAt.atZone(zone).format(NEXT_TIME_FORMAT)}",
                    color = Palette.TextSecondary,
                    fontSize = 13.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = { onDone(occurrence) },
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Palette.Mint,
                            contentColor = Palette.OnAccent,
                        ),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Done", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onRemind(occurrence) },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, Palette.Amber),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Remind 10 min", color = Palette.AmberSoft)
                    }
                }
            }
        }
    }
}

@Composable
private fun SnoozeSettingsCards(
    configuration: SnoozeConfiguration,
    onSave: (SnoozeConfiguration) -> Unit,
) {
    val choices = configuration.choices
    val latest by rememberUpdatedState(configuration)
    val saveChoices: (Collection<Int>) -> Unit = { updated ->
        onSave(
            SnoozeConfiguration.create(
                choices = updated,
                lastUsedMinutes = latest.lastUsedMinutes,
                maxSnoozes = latest.maxSnoozes,
            ),
        )
    }
    var customMinutesText by rememberSaveable { mutableStateOf("") }
    val customMinutes = customMinutesText.toIntOrNull()
    val full = choices.size >= SnoozeConfiguration.MAX_CHOICES
    val canAddCustom = customMinutes != null && customMinutes in 1..180 &&
        customMinutes !in choices && !full
    val canRemove = choices.size > SnoozeConfiguration.MIN_CHOICES

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .settingsCard(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SettingCardHeader(
                glyph = "😴",
                tint = Palette.Mint,
                title = "Snooze choices",
                subtitle = "${choices.size} of ${SnoozeConfiguration.MAX_CHOICES} · offered when you tap Snooze",
            )
            SettingsChipRow {
                choices.forEach { minutes ->
                    RingwiseFilterChip(
                        selected = true,
                        onClick = { if (latest.choices.size > SnoozeConfiguration.MIN_CHOICES) saveChoices(latest.choices - minutes) },
                        label = {
                            Text(
                                if (canRemove) "$minutes min  ✕" else "$minutes min",
                                modifier = Modifier.semantics {
                                    contentDescription = if (canRemove) {
                                        "$minutes minutes, tap to remove"
                                    } else {
                                        "$minutes minutes"
                                    }
                                },
                            )
                        },
                    )
                }
            }
            if (!canRemove) {
                SettingsHint("Keep at least ${SnoozeConfiguration.MIN_CHOICES} choices.")
            }
            val quickAdds = SnoozeConfiguration.SUPPORTED_CHOICES.filterNot(choices::contains)
            if (!full) {
                if (quickAdds.isNotEmpty()) {
                    SettingsSubheading("Add")
                    SettingsChipRow {
                        quickAdds.forEach { minutes ->
                            RingwiseFilterChip(
                                selected = false,
                                onClick = { saveChoices(latest.choices + minutes) },
                                label = { Text("+ $minutes min") },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = customMinutesText,
                        onValueChange = { customMinutesText = it.onlyDigits().take(3) },
                        placeholder = { Text("Other minutes") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        colors = ringwiseTextFieldColors(),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = canAddCustom,
                        onClick = {
                            saveChoices(latest.choices + requireNotNull(customMinutes))
                            customMinutesText = ""
                        },
                    ) {
                        Text("Add")
                    }
                }
            } else {
                SettingsHint("The list is full. Remove a choice to add another.")
            }
            configuration.lastUsedMinutes?.let { usual ->
                SettingsHint("Last used: $usual min")
            }
        }

        SnoozeMaximumCard(configuration, onSave)
    }
}

@Composable
private fun SnoozeMaximumCard(
    configuration: SnoozeConfiguration,
    onSaveConfiguration: (SnoozeConfiguration) -> Unit,
) {
    val maxSnoozes = configuration.maxSnoozes
    // Always rebuild from the latest configuration, so changing the maximum never restores an
    // older list of choices.
    val latest by rememberUpdatedState(configuration)
    val onSave: (Int?) -> Unit = { maximum ->
        onSaveConfiguration(
            SnoozeConfiguration.create(
                choices = latest.choices,
                lastUsedMinutes = latest.lastUsedMinutes,
                maxSnoozes = maximum,
            ),
        )
    }
    var customSelected by rememberSaveable {
        mutableStateOf(maxSnoozes != null && maxSnoozes !in SnoozeConfiguration.QUICK_MAX_SNOOZES)
    }
    var customText by rememberSaveable {
        mutableStateOf(
            maxSnoozes?.takeUnless(SnoozeConfiguration.QUICK_MAX_SNOOZES::contains)?.toString().orEmpty(),
        )
    }
    val customValue = customText.toIntOrNull()
    val customValid = customValue != null &&
        customValue in SnoozeConfiguration.MIN_MAX_SNOOZES..SnoozeConfiguration.MAX_MAX_SNOOZES
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .settingsCard(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SettingCardHeader(
            glyph = "⏹️",
            tint = Palette.Coral,
            title = "Maximum snoozes",
            subtitle = if (maxSnoozes == null) "Unlimited" else "$maxSnoozes per alarm",
        )
        SettingsChipRow {
            RingwiseFilterChip(
                selected = !customSelected && maxSnoozes == null,
                onClick = {
                    customSelected = false
                    onSave(null)
                },
                label = { Text("Unlimited") },
            )
            SnoozeConfiguration.QUICK_MAX_SNOOZES.forEach { maximum ->
                RingwiseFilterChip(
                    selected = !customSelected && maxSnoozes == maximum,
                    onClick = {
                        customSelected = false
                        onSave(maximum)
                    },
                    label = { Text(maximum.toString()) },
                )
            }
            RingwiseFilterChip(
                selected = customSelected,
                onClick = {
                    customSelected = true
                    if (customValid) onSave(customValue)
                },
                label = { Text(if (customSelected && customValid) "Custom · $customValue" else "Custom") },
            )
        }
        if (customSelected) {
            OutlinedTextField(
                value = customText,
                onValueChange = {
                    customText = it.onlyDigits().take(2)
                    customText.toIntOrNull()
                        ?.takeIf { value ->
                            value in SnoozeConfiguration.MIN_MAX_SNOOZES..SnoozeConfiguration.MAX_MAX_SNOOZES
                        }
                        ?.let(onSave)
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("For example, 4 or 7") },
                supportingText = if (customText.isNotEmpty() && !customValid) {
                    {
                        Text(
                            "Enter ${SnoozeConfiguration.MIN_MAX_SNOOZES}–${SnoozeConfiguration.MAX_MAX_SNOOZES}.",
                        )
                    }
                } else {
                    null
                },
                isError = customText.isNotEmpty() && !customValid,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = ringwiseTextFieldColors(),
            )
        }
        SettingsHint("After the limit, only Dismiss is offered on the phone, notification and watch.")
    }
}

/** Bold label above a group of options inside a settings card. */
@Composable
internal fun SettingsSubheading(text: String) {
    Text(text, color = Palette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
}

/** One quiet line of guidance at the bottom of a settings card. */
@Composable
internal fun SettingsHint(text: String, color: Color = Palette.TextMuted) {
    Text(text, color = color, fontSize = 12.sp, lineHeight = 16.sp)
}

@Composable
private fun EmptyAlarmCard(onCreate: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onCreate)
            .background(Palette.Surface, RoundedCornerShape(22.dp))
            .padding(22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Create your first alarm", color = Palette.TextPrimary, fontWeight = FontWeight.Bold)
        Text(
            "Daily, interval, weekday, on/off, and rotating plans are ready.",
            color = Palette.TextSecondary,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun NoMatchingAlarmsCard(onClear: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.SurfaceLow, RoundedCornerShape(22.dp))
            .border(1.dp, Palette.Hairline, RoundedCornerShape(22.dp))
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("No matching alarms", color = Palette.TextPrimary, fontWeight = FontWeight.Bold)
        Text(
            "Try another search or clear the current filter.",
            color = Palette.TextSecondary,
            fontSize = 13.sp,
        )
        TextButton(onClick = onClear) {
            Text("Show all alarms", color = Palette.Sky)
        }
    }
}

@Composable
private fun AlarmSearchAndFilters(
    query: String,
    selectedFilter: AlarmListFilter,
    resultCount: Int,
    totalCount: Int,
    onQueryChange: (String) -> Unit,
    onFilterChange: (AlarmListFilter) -> Unit,
    onClear: () -> Unit,
) {
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        searchFocusRequester.requestFocus()
        keyboardController?.show()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.SurfaceLow, RoundedCornerShape(20.dp))
            .border(1.dp, Palette.Hairline, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("Search alarms") },
            placeholder = { Text("Label, time, or schedule") },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(searchFocusRequester),
            trailingIcon = {
                if (query.isNotEmpty()) {
                    Text(
                        "Clear",
                        color = Palette.Sky,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onQueryChange("") }
                            .padding(8.dp),
                    )
                }
            },
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AlarmListFilter.entries.forEach { filter ->
                RingwiseFilterChip(
                    selected = filter == selectedFilter,
                    onClick = { onFilterChange(filter) },
                    label = { Text(filter.title) },
                )
            }
        }
        if (query.isNotBlank() || selectedFilter != AlarmListFilter.ALL) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "$resultCount of $totalCount alarms",
                    color = Palette.TextSecondary,
                    fontSize = 12.sp,
                )
                TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("Reset", color = Palette.AmberSoft, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun AlarmListHeader(
    visibleAlarmCount: Int,
    totalAlarmCount: Int,
    searchVisible: Boolean,
    searchActive: Boolean,
    selectionMode: Boolean,
    selectedCount: Int,
    onToggleSearch: () -> Unit,
    onStartSelection: () -> Unit,
    onCancelSelection: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = when {
                selectionMode -> "$selectedCount SELECTED"
                totalAlarmCount == 0 -> "YOUR ALARMS"
                visibleAlarmCount != totalAlarmCount ->
                    "YOUR ALARMS · $visibleAlarmCount OF $totalAlarmCount"
                else -> "YOUR ALARMS · $totalAlarmCount"
            },
            color = Palette.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!selectionMode && totalAlarmCount > 0) {
                TextButton(onClick = onToggleSearch) {
                    Text(
                        when {
                            searchVisible -> "Done"
                            searchActive -> "Filtered"
                            else -> "Find"
                        },
                        color = if (searchActive) Palette.AmberSoft else Palette.Sky,
                    )
                }
            }
            if (visibleAlarmCount > 0) {
                TextButton(onClick = if (selectionMode) onCancelSelection else onStartSelection) {
                    Text(if (selectionMode) "Cancel" else "Select")
                }
            }
        }
    }
}

@Composable
private fun BulkAlarmActions(
    selectedCount: Int,
    allSelected: Boolean,
    onToggleAll: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.Surface, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (selectedCount == 0) "Tap alarms to select them" else "$selectedCount alarms selected",
                color = Palette.TextSecondary,
                fontSize = 13.sp,
            )
            TextButton(onClick = onToggleAll) {
                Text(if (allSelected) "Clear all" else "Select all")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { onSetEnabled(true) },
                enabled = selectedCount > 0,
                modifier = Modifier.weight(1f),
            ) {
                Text("Enable")
            }
            OutlinedButton(
                onClick = { onSetEnabled(false) },
                enabled = selectedCount > 0,
                modifier = Modifier.weight(1f),
            ) {
                Text("Disable")
            }
        }
        OutlinedButton(
            onClick = onDelete,
            enabled = selectedCount > 0,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.Coral),
            border = BorderStroke(1.dp, Palette.Coral.copy(alpha = 0.72f)),
        ) {
            Text(
                when (selectedCount) {
                    0 -> "Delete selected"
                    1 -> "Delete selected alarm"
                    else -> "Delete $selectedCount alarms"
                },
            )
        }
    }
}

@Composable
private fun AlarmCard(
    alarm: AlarmDefinition,
    restorableSkip: AlarmOccurrence?,
    nextOccurrence: AlarmOccurrence?,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelection: () -> Unit,
    onLongPressSelection: () -> Unit,
    onEdit: () -> Unit,
    onSkipNext: () -> Unit,
    onUndoSkip: () -> Unit,
    onRestoreAdjustment: () -> Unit = {},
    onSetEnabled: (String, Boolean) -> Unit,
    pendingDeletion: Boolean,
    deleteEnabled: Boolean,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // The same category symbol and colour the widget shows, so each alarm is recognisable here too.
    val icon = remember(alarm.id, alarm.label) { WidgetAlarmIcons(context).load(alarm.id, alarm.label) }
    val category = Color(icon.tintArgb)
    val now = ZonedDateTime.now()
    val minutesUntil = nextOccurrence?.takeIf { alarm.enabled }
        ?.let { Duration.between(now.toInstant(), it.effectiveAt).toMinutes() }
    val urgency = alarmUrgencyColor(minutesUntil, now.hour)
    val shape = RoundedCornerShape(26.dp)
    val tint by animateColorAsState(
        targetValue = when {
            selected -> Palette.Sky
            pendingDeletion -> Palette.Coral
            alarm.enabled -> category
            else -> Color.Transparent
        },
        animationSpec = tween(350),
        label = "alarmCardTint",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            selected -> Palette.Sky
            pendingDeletion -> Palette.Coral.copy(alpha = 0.55f)
            alarm.enabled -> lerp(Palette.Hairline, category, 0.28f)
            else -> Palette.Hairline
        },
        animationSpec = tween(350),
        label = "alarmCardBorder",
    )
    val primaryText by animateColorAsState(
        if (alarm.enabled) Palette.TextPrimary else Palette.TextDisabled, tween(350), label = "alarmCardText",
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                enabled = !pendingDeletion,
                onClickLabel = if (selectionMode) "Toggle alarm selection" else "Edit alarm",
                onClick = if (selectionMode) onToggleSelection else onEdit,
                onLongClickLabel = "Select alarm",
                onLongClick = onLongPressSelection,
            )
            .background(
                // A soft wash of the alarm's colour from the top-left corner over the glass surface.
                brush = Brush.linearGradient(
                    listOf(
                        lerp(Palette.Surface, tint, if (alarm.enabled || selected || pendingDeletion) 0.13f else 0f),
                        Palette.SurfaceLow,
                        if (alarm.enabled) Palette.SurfaceLow else Palette.Base,
                    ),
                ),
                shape = shape,
            )
            .border(1.dp, borderColor, shape)
            .padding(start = 14.dp, top = 14.dp, end = 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AlarmBadge(
                icon = icon,
                minutesUntil = minutesUntil,
                enabled = alarm.enabled && !pendingDeletion,
                size = 46.dp,
                hourOfDay = now.hour,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, end = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        ruleTime(alarm.schedule.rule),
                        color = primaryText,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-0.5).sp,
                        maxLines = 1,
                    )
                    if (minutesUntil != null && !pendingDeletion) {
                        AlarmCountdownChip(alarmCountdownLabel(Duration.ofMinutes(minutesUntil)), urgency)
                    }
                }
                Text(
                    alarm.label,
                    color = primaryText,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                )
            }
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = { onToggleSelection() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = Palette.Sky,
                        uncheckedColor = Palette.HairlineStrong,
                        checkmarkColor = Palette.OnAccent,
                    ),
                )
            } else {
                Switch(
                    checked = alarm.enabled,
                    enabled = !pendingDeletion,
                    onCheckedChange = { onSetEnabled(alarm.id, it) },
                    colors = ringwiseSwitchColors(),
                )
            }
        }
        // Schedule and the next ring, on one quiet line under the headline.
        Text(
            buildString {
                append(scheduleSummary(alarm.schedule))
                if (alarm.enabled) {
                    append(" · ")
                    append(
                        nextOccurrence?.effectiveAt?.atZone(alarm.schedule.zoneId)?.format(NEXT_TIME_FORMAT)
                            ?.let { "Next $it" } ?: "No future occurrence",
                    )
                }
            },
            color = if (alarm.enabled && nextOccurrence == null) Palette.AmberSoft
            else if (alarm.enabled) Palette.TextSecondary else Palette.TextDisabled,
            fontSize = 12.sp,
            maxLines = 2,
        )
        alarm.rotationPlan?.let { plan ->
            nextOccurrence?.rotationStep?.let { step ->
                Text(
                    "Next instruction · ${step.title}",
                    color = Palette.AmberSoft,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                )
            }
            Text(
                "Cycle · ${rotationPlanCyclePreview(plan)}",
                color = Palette.TextSecondary,
                fontSize = 12.sp,
                maxLines = 2,
            )
        }
        AnimatedVisibility(visible = !selectionMode && restorableSkip != null) {
            restorableSkip?.let { skip ->
                AlarmStatusStrip(
                    text = "Skipped " + skip.effectiveAt.atZone(alarm.schedule.zoneId).format(NEXT_TIME_FORMAT),
                    color = Palette.AmberSoft,
                    actionLabel = "Undo",
                    onAction = onUndoSkip,
                )
            }
        }
        AnimatedVisibility(visible = !selectionMode && nextOccurrence?.adjustedAt != null) {
            nextOccurrence?.takeIf { it.adjustedAt != null }?.let { moved ->
                AlarmStatusStrip(
                    text = "Moved to " + moved.effectiveAt.atZone(alarm.schedule.zoneId).format(TIME_FORMAT) +
                        " (was " + moved.scheduledAt.atZone(alarm.schedule.zoneId).format(TIME_FORMAT) + ")",
                    color = Palette.Mint,
                    actionLabel = "Restore",
                    onAction = onRestoreAdjustment,
                )
            }
        }
        if (!selectionMode && pendingDeletion) {
            Text(
                "Pending deletion · Undo below",
                color = Palette.Coral,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        } else if (!selectionMode) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (alarm.enabled && nextOccurrence != null) {
                    AlarmActionPill(
                        label = "Skip next",
                        color = Palette.AmberSoft,
                        icon = R.drawable.ic_widget_skip,
                        onClick = onSkipNext,
                    )
                }
                WidgetAlarmIconPickerButton(alarm.id, alarm.label, category.takeIf { alarm.enabled } ?: Palette.Sky)
                Spacer(Modifier.weight(1f))
                AlarmActionPill(
                    label = "Delete",
                    color = Palette.Coral.copy(alpha = 0.85f),
                    onClick = onDelete,
                    enabled = deleteEnabled,
                )
            }
        }
    }
}

/** A tinted strip for a skipped or moved occurrence, with its undo action on the right. */
@Composable
private fun AlarmStatusStrip(text: String, color: Color, actionLabel: String, onAction: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(color.copy(alpha = 0.10f))
            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = color, fontSize = 12.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text(actionLabel, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun ringwiseSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = Palette.OnAccent,
    checkedTrackColor = Palette.Sky,
    checkedBorderColor = Palette.Sky,
    uncheckedThumbColor = Palette.TextSecondary,
    uncheckedTrackColor = Palette.SurfaceHigh,
    uncheckedBorderColor = Palette.HairlineStrong,
)

@Composable
private fun ringwiseChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = Palette.SurfaceLow,
    labelColor = Palette.TextSecondary,
    selectedContainerColor = lerp(Palette.SurfaceHigh, Palette.Sky, 0.25f),
    selectedLabelColor = Palette.SkyBright,
)

/** Consistently themed filter chip used everywhere in the app. */
@Composable
private fun RingwiseFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        shape = RoundedCornerShape(50),
        colors = ringwiseChipColors(),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = Palette.Hairline,
            selectedBorderColor = Palette.Sky.copy(alpha = 0.65f),
        ),
        modifier = modifier,
    )
}

/** Slider without the per-step tick dots, in the app's accent colours. */
@Composable
internal fun ringwiseSliderColors() = SliderDefaults.colors(
    thumbColor = Palette.SkyBright,
    activeTrackColor = Palette.Sky,
    inactiveTrackColor = Palette.SurfaceHigh,
    activeTickColor = Color.Transparent,
    inactiveTickColor = Color.Transparent,
)

/** Settings option chips wrap onto more lines, so no choice hides past the card edge. */
@Composable
private fun SettingsChipRow(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        content = content,
    )
}

@Composable
private fun ringwiseTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Palette.TextPrimary,
    unfocusedTextColor = Palette.TextPrimary,
    cursorColor = Palette.Sky,
    focusedBorderColor = Palette.Sky,
    unfocusedBorderColor = Palette.HairlineStrong,
    focusedLabelColor = Palette.Sky,
    unfocusedLabelColor = Palette.TextMuted,
    focusedContainerColor = Palette.SurfaceLow,
    unfocusedContainerColor = Palette.SurfaceLow,
)

/** Shared card surface used across settings and info cards for a consistent look. */
internal val SettingsCardShape = RoundedCornerShape(22.dp)

internal fun Modifier.settingsCard(): Modifier = this
    .background(
        if (Palette.preset.hasIllustratedScene) Brush.linearGradient(listOf(
            lerp(Palette.Surface, Palette.Sky, 0.06f), Palette.Surface,
            lerp(Palette.Surface, Palette.Amber, 0.04f),
        )) else Brush.linearGradient(listOf(Palette.Surface, Palette.Surface)),
        SettingsCardShape,
    )
    .border(1.dp, Palette.Hairline, SettingsCardShape)
    .padding(18.dp)

@Composable
private fun DeleteUndoBanner(
    alarm: AlarmDefinition,
    pendingCount: Int,
    secondsRemaining: Int,
    committing: Boolean,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color(0xFF301D24),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, Color(0xFF7A3C4A)),
        shadowElevation = 12.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (committing) {
                        "Deleting alarm…"
                    } else if (pendingCount > 1) {
                        "$pendingCount alarms queued · latest deletes in $secondsRemaining seconds"
                    } else {
                        "Deleting in $secondsRemaining seconds"
                    },
                    color = Palette.TextPrimary,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "${ruleTime(alarm.schedule.rule)} · ${alarm.label}",
                    color = Palette.Coral,
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
            TextButton(onClick = onUndo, enabled = !committing) {
                Text(
                    if (pendingCount > 1) "Undo latest" else "Undo",
                    color = Palette.Sky,
                    fontWeight = FontWeight.Black,
                )
            }
        }
    }
}

/** A date picker the editor has asked for; the picked date goes to [onPicked]. */
private class EditorDateRequest(val initial: LocalDate, val onPicked: (LocalDate) -> Unit)

/**
 * Full-screen alarm editor. [nextOccurrence] and [restorableSkip] describe the saved alarm's
 * upcoming ring (with any one-off move or skip applied) and are null for a new alarm.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmEditorScreen(
    initialDraft: AlarmDraft? = null,
    editing: Boolean = false,
    alarmEnabled: Boolean = true,
    nextOccurrence: AlarmOccurrence? = null,
    restorableSkip: AlarmOccurrence? = null,
    onRestoreAdjustment: () -> Unit = {},
    onUndoSkip: () -> Unit = {},
    googleTasksAccountEmail: String?,
    googleTasksBusy: Boolean,
    googleTasksMessage: String?,
    onConnectGoogleTasks: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (AlarmDraft) -> Unit,
) {
    val context = LocalContext.current
    val is24Hour = remember { android.text.format.DateFormat.is24HourFormat(context) }
    val editorNow = remember { Instant.now() }
    val editorZone = remember { ZoneId.systemDefault() }
    val initialDate = remember(initialDraft) {
        initialDraft?.startDate ?: LocalDate.now(editorZone)
    }
    val initialTime = remember(initialDraft) {
        initialDraft?.let { LocalTime.of(it.hour, it.minute) } ?: LocalTime.now().plusMinutes(5)
    }
    var label by rememberSaveable(initialDraft) { mutableStateOf(initialDraft?.label ?: "Alarm") }
    var hour by rememberSaveable(initialDraft) { mutableStateOf(initialTime.hour) }
    var minute by rememberSaveable(initialDraft) { mutableStateOf(initialTime.minute) }
    var scheduleKindName by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.scheduleKind?.name ?: ScheduleKind.ONCE.name)
    }
    var intervalText by rememberSaveable(initialDraft) {
        mutableStateOf((initialDraft?.interval ?: 1).toString())
    }
    var selectedDayNames by rememberSaveable(initialDraft) {
        mutableStateOf(
            initialDraft?.selectedDays?.mapTo(linkedSetOf(), DayOfWeek::name)
                ?: setOf(LocalDate.now().dayOfWeek.name),
        )
    }
    var onDaysText by rememberSaveable(initialDraft) {
        mutableStateOf((initialDraft?.onDays ?: 1).toString())
    }
    var offDaysText by rememberSaveable(initialDraft) {
        mutableStateOf((initialDraft?.offDays ?: 1).toString())
    }
    var startDateEpochDay by rememberSaveable(initialDraft) {
        mutableStateOf(initialDate.toEpochDay())
    }
    var endModeName by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.endMode?.name ?: ScheduleEndMode.FOREVER.name)
    }
    var endDateEpochDay by rememberSaveable(initialDraft) {
        mutableStateOf(
            (initialDraft?.endDateInclusive ?: initialDate.plusMonths(1)).toEpochDay(),
        )
    }
    var maxOccurrencesText by rememberSaveable(initialDraft) {
        mutableStateOf((initialDraft?.maxOccurrences ?: 10).toString())
    }
    var monthlyPatternName by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.monthlyPatternKind?.name ?: MonthlyPatternKind.DAY_OF_MONTH.name)
    }
    var monthlyDaysCsv by rememberSaveable(initialDraft) {
        mutableStateOf(
            (initialDraft?.monthlyDaysOfMonth ?: setOf(initialDate.dayOfMonth))
                .sorted()
                .joinToString(","),
        )
    }
    var monthlyOrdinal by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.monthlyWeekOrdinal ?: 1)
    }
    var monthlyDayName by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.monthlyDayOfWeek?.name ?: initialDate.dayOfWeek.name)
    }
    var monthlyDayOffset by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.monthlyDayOffset ?: 0)
    }
    var yearlyMonthName by rememberSaveable(initialDraft) {
        mutableStateOf((initialDraft?.yearlyMonth ?: initialDate.month).name)
    }
    var yearlyDaysCsv by rememberSaveable(initialDraft) {
        mutableStateOf(
            (initialDraft?.yearlyDaysOfMonth ?: setOf(initialDate.dayOfMonth))
                .sorted()
                .joinToString(","),
        )
    }
    var specificDateEpochDaysCsv by rememberSaveable(initialDraft) {
        mutableStateOf(
            (initialDraft?.specificDates ?: setOf(initialDate))
                .joinToString(",") { it.toEpochDay().toString() },
        )
    }
    var hourlyEndHour by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.hourlyEndHour ?: 23)
    }
    var hourlyEndMinute by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.hourlyEndMinute ?: 59)
    }
    var fixedIntervalMinutesText by rememberSaveable(initialDraft) {
        mutableStateOf((initialDraft?.fixedIntervalMinutes ?: 15).toString())
    }
    var countdownHoursText by rememberSaveable(initialDraft) {
        mutableStateOf(((initialDraft?.countdownMinutes ?: 10) / 60).toString())
    }
    var countdownMinutesText by rememberSaveable(initialDraft) {
        mutableStateOf(((initialDraft?.countdownMinutes ?: 10) % 60).toString())
    }
    var overflowPolicyName by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.overflowPolicy?.name ?: DateOverflowPolicy.CLAMP_TO_LAST_DAY.name)
    }
    var rotationEnabled by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.rotationEnabled ?: false)
    }
    var rotationSteps by rememberSaveable(initialDraft, saver = RotationStepsStateSaver) {
        mutableStateOf(
            initialDraft?.editableRotationSteps() ?: listOf(
                RotationStepDraft(UUID.randomUUID().toString(), ""),
                RotationStepDraft(UUID.randomUUID().toString(), ""),
            ),
        )
    }
    var nextRotationStepIdOverride by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.nextRotationStepIdOverride)
    }
    var recurrencePickerExpanded by rememberSaveable(initialDraft) { mutableStateOf(false) }
    var scheduleOptionsExpanded by rememberSaveable(initialDraft) { mutableStateOf(false) }
    var previewExpanded by rememberSaveable(initialDraft) { mutableStateOf(false) }
    var discardConfirmVisible by rememberSaveable(initialDraft) { mutableStateOf(false) }
    var hourlyEndPickerVisible by rememberSaveable(initialDraft) { mutableStateOf(false) }
    var dateRequest by remember(initialDraft) { mutableStateOf<EditorDateRequest?>(null) }
    var rotationExpanded by rememberSaveable(initialDraft) { mutableStateOf(false) }
    var googleTasksExpanded by rememberSaveable(initialDraft) { mutableStateOf(false) }
    var googleTasksEnabled by rememberSaveable(initialDraft) {
        mutableStateOf(initialDraft?.googleTasksEnabled ?: false)
    }
    var wakeConfirmationExpanded by rememberSaveable(initialDraft) { mutableStateOf(false) }
    var wakeConfirmationModeName by rememberSaveable(initialDraft) {
        mutableStateOf(
            initialDraft?.wakeConfirmationMode?.name
                ?: WakeConfirmationMode.USE_APP_SETTING.name,
        )
    }
    val scheduleKind = ScheduleKind.valueOf(scheduleKindName)
    val time = LocalTime.of(hour, minute)
    val startDate = LocalDate.ofEpochDay(startDateEpochDay)
    val endMode = ScheduleEndMode.valueOf(endModeName)
    val endDate = LocalDate.ofEpochDay(endDateEpochDay)
    val yearlyMonth = Month.valueOf(yearlyMonthName)
    val yearlyDays = yearlyDaysCsv
        .split(',')
        .mapNotNull(String::toIntOrNull)
        .filterTo(sortedSetOf()) { it in 1..31 }
    val specificDates = specificDateEpochDaysCsv
        .split(',')
        .mapNotNull(String::toLongOrNull)
        .mapTo(sortedSetOf(), LocalDate::ofEpochDay)
    val monthlyDays = monthlyDaysCsv
        .split(',')
        .mapNotNull(String::toIntOrNull)
        .filterTo(sortedSetOf()) { it in 1..31 }
    val hourlyEndTime = LocalTime.of(hourlyEndHour, hourlyEndMinute)
    val countdownHours = countdownHoursText.toIntOrNull() ?: 0
    val countdownMinutePart = countdownMinutesText.toIntOrNull() ?: 0
    val countdownTotalMinutes = countdownHours * 60 + countdownMinutePart
    val scheduleCanSave = when (scheduleKind) {
        ScheduleKind.MONTHLY -> monthlyPatternName != MonthlyPatternKind.DAY_OF_MONTH.name ||
            monthlyDays.isNotEmpty()
        ScheduleKind.YEARLY -> yearlyDays.isNotEmpty()
        ScheduleKind.SPECIFIC_DATES -> specificDates.isNotEmpty()
        ScheduleKind.WEEKLY -> selectedDayNames.isNotEmpty()
        ScheduleKind.HOURLY -> selectedDayNames.isNotEmpty() && hourlyEndTime >= time
        ScheduleKind.FIXED_INTERVAL ->
            (fixedIntervalMinutesText.toIntOrNull() ?: 0) in 1..10_080
        ScheduleKind.COUNTDOWN -> countdownMinutePart in 0..59 && countdownTotalMinutes > 0
        else -> true
    }
    val rotationCanSave = !rotationEnabled || (
        rotationSteps.size >= 2 &&
            rotationSteps.all { it.title.isNotBlank() && it.repeatCount > 0 }
        )
    val canSave = scheduleCanSave && rotationCanSave &&
        (!googleTasksEnabled || googleTasksAccountEmail != null)

    fun currentDraft(): AlarmDraft = AlarmDraft(
        label = label,
        hour = hour,
        minute = minute,
        scheduleKind = scheduleKind,
        interval = intervalText.toIntOrNull()?.coerceAtLeast(1) ?: 1,
        selectedDays = selectedDayNames.mapTo(linkedSetOf(), DayOfWeek::valueOf),
        onDays = onDaysText.toIntOrNull()?.coerceAtLeast(1) ?: 1,
        offDays = offDaysText.toIntOrNull()?.coerceAtLeast(1) ?: 1,
        rotationEnabled = rotationEnabled,
        firstStep = rotationSteps.getOrNull(0)?.title.orEmpty(),
        secondStep = rotationSteps.getOrNull(1)?.title.orEmpty(),
        startDate = startDate,
        endMode = endMode,
        endDateInclusive = endDate,
        maxOccurrences = maxOccurrencesText.toIntOrNull()?.coerceAtLeast(1) ?: 1,
        monthlyPatternKind = MonthlyPatternKind.valueOf(monthlyPatternName),
        monthlyDaysOfMonth = monthlyDays,
        monthlyWeekOrdinal = monthlyOrdinal,
        monthlyDayOfWeek = DayOfWeek.valueOf(monthlyDayName),
        monthlyDayOffset = monthlyDayOffset,
        yearlyMonth = yearlyMonth,
        yearlyDayOfMonth = yearlyDays.firstOrNull() ?: startDate.dayOfMonth,
        yearlyDaysOfMonth = yearlyDays,
        overflowPolicy = DateOverflowPolicy.valueOf(overflowPolicyName),
        specificDates = specificDates,
        hourlyEndHour = hourlyEndHour,
        hourlyEndMinute = hourlyEndMinute,
        fixedIntervalMinutes = fixedIntervalMinutesText.toIntOrNull()?.coerceAtLeast(1) ?: 15,
        countdownMinutes = countdownTotalMinutes.coerceAtLeast(1),
        sourceRotationPlan = initialDraft?.sourceRotationPlan,
        rotationSteps = rotationSteps,
        nextRotationStepIdOverride = nextRotationStepIdOverride,
        googleTasksEnabled = googleTasksEnabled,
        sourceGoogleTaskLink = initialDraft?.sourceGoogleTaskLink,
        wakeConfirmationMode = WakeConfirmationMode.valueOf(wakeConfirmationModeName),
    )

    val currentSchedule = runCatching { currentDraft().toSchedule(editorNow, editorZone) }.getOrNull()
    val preview = currentSchedule?.let { nextOccurrencePreview(it, editorNow) }
        ?: NextOccurrencePreview(emptyList(), hasMore = false)
    val scheduleSummary = currentSchedule?.let { schedule ->
        scheduleSummary(schedule, editorNow.atZone(editorZone).toLocalDate())
    } ?: scheduleKind.description
    val rotationSummary = if (rotationEnabled) {
        "${rotationSteps.size} steps · ${rotationCyclePreview(rotationSteps)}"
    } else {
        "Off · Use the same instruction every time"
    }
    val googleTasksSummary = when {
        googleTasksEnabled && googleTasksAccountEmail != null ->
            "On · All-day task for the next alarm date"
        googleTasksEnabled -> "Connect Google to finish"
        else -> "Off"
    }
    val wakeConfirmationSummary = when (
        WakeConfirmationMode.valueOf(wakeConfirmationModeName)
    ) {
        WakeConfirmationMode.USE_APP_SETTING -> "Use app setting"
        WakeConfirmationMode.ALWAYS -> "Always confirm after dismiss"
        WakeConfirmationMode.NEVER -> "Never"
    }

    // Compared with the live draft so Close and Back only ask before throwing edits away.
    val pristineDraft = remember(initialDraft) { currentDraft() }
    val dirty = currentDraft() != pristineDraft
    // A pending skip or move survives saving while its ring is still in the edited schedule (the
    // reconciler carries it to the new revision), so both are judged against the live draft.
    val skippedRing = restorableSkip?.takeIf { editing }
    val movedRing = nextOccurrence?.takeIf { editing && it.adjustedAt != null }
    val skipKept = skippedRing != null && currentSchedule != null &&
        OneOffCarryForward.ringStillScheduled(currentSchedule, skippedRing.scheduledAt)
    val moveKept = movedRing != null && currentSchedule != null &&
        OneOffCarryForward.moveStillValid(currentSchedule, movedRing.scheduledAt, movedRing.effectiveAt)
    val skipLost = skippedRing != null && currentSchedule != null && !skipKept
    val moveLost = movedRing != null && currentSchedule != null && !moveKept
    // Unedited, the saved alarm's own next ring is exact. With edits, show what saving produces.
    val upcomingAfterSave = (
        preview.occurrences
            .filterNot { skipKept && it == skippedRing?.scheduledAt }
            .filterNot { moveKept && it == movedRing?.scheduledAt }
            .map { it to false } +
            listOfNotNull(movedRing?.takeIf { moveKept }?.let { it.effectiveAt to true })
        ).minByOrNull { it.first }
    val showSavedNextRing = editing && !dirty && nextOccurrence != null
    val nextRing = if (showSavedNextRing) nextOccurrence?.effectiveAt else upcomingAfterSave?.first
    val nextRingMoved = if (showSavedNextRing) {
        nextOccurrence?.adjustedAt != null
    } else {
        upcomingAfterSave?.second == true
    }
    var countdownNow by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            countdownNow = Instant.now()
        }
    }
    val requestClose = { if (dirty) discardConfirmVisible = true else onDismiss() }
    BackHandler { requestClose() }
    fun selectKind(selectedKind: ScheduleKind) {
        if (selectedKind == ScheduleKind.FIXED_INTERVAL && scheduleKind != ScheduleKind.FIXED_INTERVAL) {
            endModeName = ScheduleEndMode.AFTER_COUNT.name
            maxOccurrencesText = "4"
        }
        scheduleKindName = selectedKind.name
        recurrencePickerExpanded = false
    }
    fun toggleDay(day: DayOfWeek) {
        selectedDayNames = if (day.name in selectedDayNames) {
            selectedDayNames - day.name
        } else {
            selectedDayNames + day.name
        }
    }
    val selectedDays = selectedDayNames.mapTo(mutableSetOf(), DayOfWeek::valueOf)
    val hasScheduleOptions = scheduleKind != ScheduleKind.ONCE && scheduleKind != ScheduleKind.COUNTDOWN
    val intervalUnit = when (scheduleKind) {
        ScheduleKind.DAILY -> "day"
        ScheduleKind.WEEKLY -> "week"
        ScheduleKind.MONTHLY -> "month"
        ScheduleKind.YEARLY -> "year"
        else -> null
    }
    val scheduleOptionsSummary = listOfNotNull(
        intervalUnit?.let { unit ->
            val every = intervalText.toIntOrNull()?.coerceAtLeast(1) ?: 1
            if (every == 1) "Every $unit" else "Every $every ${unit}s"
        },
        "Starts ${startDate.format(SHORT_DATE_FORMAT)}",
        when (endMode) {
            ScheduleEndMode.FOREVER -> "No end"
            ScheduleEndMode.ON_DATE -> "Ends ${endDate.format(SHORT_DATE_FORMAT)}"
            ScheduleEndMode.AFTER_COUNT -> "Stops after ${maxOccurrencesText.ifBlank { "1" }}"
        },
    ).joinToString(" · ")

    if (recurrencePickerExpanded) {
        RecurrencePickerDialog(
            selected = scheduleKind,
            startOnAdvanced = true,
            onDismiss = { recurrencePickerExpanded = false },
            onSelect = ::selectKind,
        )
    }
    dateRequest?.let { request ->
        AlarmDatePickerDialog(
            initialDate = request.initial,
            onDismiss = { dateRequest = null },
            onDateSelected = request.onPicked,
        )
    }
    if (hourlyEndPickerVisible) {
        AlarmTimeWheelDialog(
            title = "Window ends",
            hour = hourlyEndHour,
            minute = hourlyEndMinute,
            is24Hour = is24Hour,
            onDismiss = { hourlyEndPickerVisible = false },
            onConfirm = { pickedHour, pickedMinute ->
                hourlyEndHour = pickedHour
                hourlyEndMinute = pickedMinute
                hourlyEndPickerVisible = false
            },
        )
    }
    if (discardConfirmVisible) {
        AlertDialog(
            onDismissRequest = { discardConfirmVisible = false },
            containerColor = Palette.SurfaceHigh,
            titleContentColor = Palette.TextPrimary,
            textContentColor = Palette.TextSecondary,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Discard changes?", fontWeight = FontWeight.Black) },
            text = {
                Text(if (editing) "Your edits to this alarm won't be saved." else "This alarm won't be created.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        discardConfirmVisible = false
                        onDismiss()
                    },
                ) { Text("Discard", color = Palette.Coral, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { discardConfirmVisible = false }) { Text("Keep editing") }
            },
        )
    }

    // A Surface, unlike a bare Box, stops touches reaching the alarm list underneath.
    Surface(modifier = Modifier.fillMaxSize(), color = Palette.Base) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .themeBackdrop()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 20.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = requestClose,
                    shape = CircleShape,
                    color = Palette.SurfaceHigh,
                    border = BorderStroke(1.dp, Palette.Hairline),
                    modifier = Modifier
                        .size(42.dp)
                        .semantics { contentDescription = "Close" },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = null,
                            modifier = Modifier.size(22.dp),
                            tint = Palette.TextPrimary,
                        )
                    }
                }
                Text(
                    if (editing) "Edit alarm" else "New alarm",
                    color = Palette.TextPrimary,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.5).sp,
                    modifier = Modifier.padding(start = 14.dp),
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Spacer(Modifier.height(2.dp))
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Alarm name") },
                    singleLine = true,
                    colors = ringwiseTextFieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (scheduleKind != ScheduleKind.COUNTDOWN) {
                    AlarmTimeWheel(
                        hour = hour,
                        minute = minute,
                        is24Hour = is24Hour,
                        onTimeChange = { pickedHour, pickedMinute ->
                            hour = pickedHour
                            minute = pickedMinute
                        },
                        modifier = Modifier
                            .background(Palette.SurfaceLow, RoundedCornerShape(24.dp))
                            .border(1.dp, Palette.Hairline, RoundedCornerShape(24.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
                if (skipKept) {
                    skippedRing?.let { skip ->
                        AlarmStatusStrip(
                            text = "Skipping " + skip.effectiveAt.atZone(editorZone).format(NEXT_TIME_FORMAT),
                            color = Palette.AmberSoft,
                            actionLabel = "Undo",
                            onAction = onUndoSkip,
                        )
                    }
                }
                if (moveKept) {
                    movedRing?.let { moved ->
                        AlarmStatusStrip(
                            text = "Next ring moved to " + moved.effectiveAt.atZone(editorZone).format(TIME_FORMAT) +
                                " (was " + moved.scheduledAt.atZone(editorZone).format(TIME_FORMAT) + ")",
                            color = Palette.Mint,
                            actionLabel = "Restore",
                            onAction = onRestoreAdjustment,
                        )
                    }
                }
                if (skipLost || moveLost) {
                    Text(
                        when {
                            skipLost && moveLost ->
                                "Saving cancels the skip and the move, because this change removes those rings."
                            skipLost -> "Saving cancels the skip, because this change removes the ring you skipped."
                            else -> "Saving cancels the move, because this change removes the ring you moved."
                        },
                        color = Palette.AmberSoft,
                        fontSize = 12.sp,
                    )
                }
                Text(
                    "REPEAT",
                    color = Palette.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    EditorRepeatKinds.forEach { kind ->
                        RingwiseFilterChip(
                            selected = scheduleKind == kind,
                            onClick = { selectKind(kind) },
                            label = { Text(if (kind == ScheduleKind.ONCE) "Once" else kind.title) },
                        )
                    }
                    val advancedSelected = scheduleKind !in EditorRepeatKinds
                    RingwiseFilterChip(
                        selected = advancedSelected,
                        onClick = { recurrencePickerExpanded = true },
                        label = { Text(if (advancedSelected) "${scheduleKind.title} ›" else "More…") },
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    when (scheduleKind) {
                                ScheduleKind.DAILY -> Text(
                                    scheduleSummary,
                                    color = Palette.TextSecondary,
                                    fontSize = 12.sp,
                                )
                                ScheduleKind.WEEKLY -> {
                                    WeekdayCircles(selected = selectedDays, onToggle = ::toggleDay)
                                    if (selectedDays.isEmpty()) {
                                        Text("Choose at least one day", color = Palette.Coral, fontSize = 12.sp)
                                    }
                                }
                                ScheduleKind.MONTHLY -> {
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        MonthlyPatternKind.entries.forEach { pattern ->
                                            RingwiseFilterChip(
                                                selected = monthlyPatternName == pattern.name,
                                                onClick = { monthlyPatternName = pattern.name },
                                                label = {
                                                    Text(
                                                        if (pattern == MonthlyPatternKind.DAY_OF_MONTH) {
                                                            "Days of month"
                                                        } else {
                                                            "Nth weekday"
                                                        },
                                                    )
                                                },
                                            )
                                        }
                                    }
                                    if (monthlyPatternName == MonthlyPatternKind.DAY_OF_MONTH.name) {
                                        Text(
                                            "Days of month",
                                            color = Palette.TextSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            if (monthlyDays.isEmpty()) {
                                                "Choose at least one date"
                                            } else {
                                                "Rings on ${monthlyDays.joinToString(", ")} each active month"
                                            },
                                            color = if (monthlyDays.isEmpty()) Palette.Coral else Palette.TextMuted,
                                            fontSize = 11.sp,
                                        )
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            (1..31).chunked(6).forEach { dateRow ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                ) {
                                                    dateRow.forEach { day ->
                                                        RingwiseFilterChip(
                                                            selected = day in monthlyDays,
                                                            onClick = {
                                                                val updated = monthlyDays.toMutableSet().apply {
                                                                    if (!add(day)) remove(day)
                                                                }
                                                                monthlyDaysCsv = updated.sorted().joinToString(",")
                                                            },
                                                            label = { Text(day.toString()) },
                                                            modifier = Modifier.weight(1f),
                                                        )
                                                    }
                                                    repeat(6 - dateRow.size) {
                                                        Spacer(Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }
                                        OverflowPolicySelector(
                                            selectedName = overflowPolicyName,
                                            onSelected = { overflowPolicyName = it.name },
                                            shortLabel = "short months",
                                        )
                                    } else {
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            listOf(1, 2, 3, 4, 5, -1).forEach { ordinal ->
                                                RingwiseFilterChip(
                                                    selected = monthlyOrdinal == ordinal,
                                                    onClick = { monthlyOrdinal = ordinal },
                                                    label = {
                                                        Text(if (ordinal == -1) "Last" else ordinalLabel(ordinal))
                                                    },
                                                )
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            DayOfWeek.entries.forEach { day ->
                                                RingwiseFilterChip(
                                                    selected = monthlyDayName == day.name,
                                                    onClick = { monthlyDayName = day.name },
                                                    label = { Text(day.name.take(3).lowercase().replaceFirstChar(Char::uppercase)) },
                                                )
                                            }
                                        }
                                        // Ring on that day, or the day after / before it ("Sunday
                                        // after the 2nd Saturday" is the second weekend's Sunday).
                                        val anchorDay = DayOfWeek.valueOf(monthlyDayName)
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            (listOf(0, 1, -1) + listOf(monthlyDayOffset).filter { it !in -1..1 })
                                                .forEach { offset ->
                                                    RingwiseFilterChip(
                                                        selected = monthlyDayOffset == offset,
                                                        onClick = { monthlyDayOffset = offset },
                                                        label = { Text(monthlyShiftChipLabel(offset, anchorDay)) },
                                                    )
                                                }
                                        }
                                    }
                                }
                                ScheduleKind.YEARLY -> {
                                    Text(
                                        "MONTH",
                                        color = Palette.TextSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Month.entries.forEach { month ->
                                            RingwiseFilterChip(
                                                selected = yearlyMonthName == month.name,
                                                onClick = { yearlyMonthName = month.name },
                                                label = {
                                                    Text(
                                                        month.name.take(3).lowercase()
                                                            .replaceFirstChar(Char::uppercase),
                                                    )
                                                },
                                            )
                                        }
                                    }
                                    Text(
                                        "Dates in ${yearlyMonth.name.lowercase().replaceFirstChar(Char::uppercase)}",
                                        color = Palette.TextSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        if (yearlyDays.isEmpty()) {
                                            "Choose at least one date"
                                        } else {
                                            "Rings every year on ${yearlyDays.joinToString(", ")}"
                                        },
                                        color = if (yearlyDays.isEmpty()) Palette.Coral else Palette.TextMuted,
                                        fontSize = 11.sp,
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        (1..31).chunked(6).forEach { dateRow ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                dateRow.forEach { day ->
                                                    RingwiseFilterChip(
                                                        selected = day in yearlyDays,
                                                        onClick = {
                                                            val updated = yearlyDays.toMutableSet().apply {
                                                                if (!add(day)) remove(day)
                                                            }
                                                            yearlyDaysCsv = updated.sorted().joinToString(",")
                                                        },
                                                        label = { Text(day.toString()) },
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                }
                                                repeat(6 - dateRow.size) {
                                                    Spacer(Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }
                                    OverflowPolicySelector(
                                        selectedName = overflowPolicyName,
                                        onSelected = { overflowPolicyName = it.name },
                                        shortLabel = "non-leap years",
                                    )
                                }
                                ScheduleKind.SPECIFIC_DATES -> {
                                    specificDates.forEach { date ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(Palette.SurfaceLow, RoundedCornerShape(14.dp))
                                                .padding(start = 14.dp, end = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                date.format(DATE_FORMAT),
                                                color = Palette.TextPrimary,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.weight(1f),
                                            )
                                            TextButton(
                                                onClick = {
                                                    specificDateEpochDaysCsv = (specificDates - date)
                                                        .joinToString(",") { it.toEpochDay().toString() }
                                                },
                                            ) {
                                                Text("Remove", color = Palette.Coral)
                                            }
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            val pickerStart = specificDates.lastOrNull()?.plusDays(1)
                                                ?: maxOf(startDate, initialDate)
                                            dateRequest = EditorDateRequest(pickerStart) { picked ->
                                                specificDateEpochDaysCsv = (specificDates + picked)
                                                    .sorted()
                                                    .joinToString(",") { it.toEpochDay().toString() }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text("+ Add another date")
                                    }
                                }
                                ScheduleKind.HOURLY -> {
                                    NumberField(
                                        value = intervalText,
                                        onValueChange = { intervalText = it.onlyDigits() },
                                        label = "Repeat every N hours",
                                    )
                                    DateSettingButton(
                                        label = "Window ends",
                                        value = hourlyEndTime.format(TIME_FORMAT),
                                        onClick = { hourlyEndPickerVisible = true },
                                    )
                                    Text(
                                        "ACTIVE WEEKDAYS",
                                        color = Palette.TextSecondary,
                                        fontSize = 11.sp,
                                    )
                                    WeekdayCircles(selected = selectedDays, onToggle = ::toggleDay)
                                    if (hourlyEndTime < time) {
                                        Text(
                                            "End time must be at or after the alarm start time.",
                                            color = Palette.Coral,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                                ScheduleKind.FIXED_INTERVAL -> {
                                    NumberField(
                                        value = fixedIntervalMinutesText,
                                        onValueChange = { fixedIntervalMinutesText = it.onlyDigits() },
                                        label = "Repeat every N minutes",
                                    )
                                    Text(
                                        "The first alarm uses the time above. Choose After count below for a finite sequence, such as four alarms fifteen minutes apart.",
                                        color = Palette.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                    if (!scheduleCanSave) {
                                        Text(
                                            "Enter an interval from 1 minute through 7 days.",
                                            color = Palette.Coral,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                                ScheduleKind.ON_OFF -> Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    NumberField(
                                        value = onDaysText,
                                        onValueChange = { onDaysText = it.onlyDigits() },
                                        label = "Days on",
                                        modifier = Modifier.weight(1f),
                                    )
                                    NumberField(
                                        value = offDaysText,
                                        onValueChange = { offDaysText = it.onlyDigits() },
                                        label = "Days off",
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                ScheduleKind.COUNTDOWN -> {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        NumberField(
                                            value = countdownHoursText,
                                            onValueChange = { countdownHoursText = it.onlyDigits() },
                                            label = "Hours",
                                            modifier = Modifier.weight(1f),
                                        )
                                        NumberField(
                                            value = countdownMinutesText,
                                            onValueChange = { countdownMinutesText = it.onlyDigits() },
                                            label = "Minutes (0–59)",
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (!scheduleCanSave) {
                                        Text(
                                            "Enter a duration of at least one minute; the minute part must be 0–59.",
                                            color = Palette.Coral,
                                            fontSize = 12.sp,
                                        )
                                    }
                                    Text(
                                        "The alarm is saved as a durable one-time alarm, so it survives restarts.",
                                        color = Palette.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                                ScheduleKind.ONCE -> {
                                    DateSettingButton(
                                        label = "Date",
                                        value = startDate.format(DATE_FORMAT),
                                        onClick = {
                                            dateRequest = EditorDateRequest(startDate) { picked ->
                                                startDateEpochDay = picked.toEpochDay()
                                                if (endDate < picked) endDateEpochDay = picked.toEpochDay()
                                            }
                                        },
                                    )
                                    Text(
                                        "If that date is today and the time has passed, it rings tomorrow.",
                                        color = Palette.TextMuted,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                }
                if (hasScheduleOptions) {
                    EditorOptionGroup {
                        EditorOptionRow(
                            title = "More schedule options",
                            summary = scheduleOptionsSummary,
                            expanded = scheduleOptionsExpanded,
                            onToggle = { scheduleOptionsExpanded = !scheduleOptionsExpanded },
                        ) {
                            intervalUnit?.let { unit ->
                                NumberField(
                                    value = intervalText,
                                    onValueChange = { intervalText = it.onlyDigits() },
                                    label = "Repeat every N ${unit}s",
                                )
                            }
                            DateSettingButton(
                                label = "Starts",
                                value = startDate.format(DATE_FORMAT),
                                onClick = {
                                    dateRequest = EditorDateRequest(startDate) { picked ->
                                        startDateEpochDay = picked.toEpochDay()
                                        if (endDate < picked) endDateEpochDay = picked.toEpochDay()
                                    }
                                },
                            )
                            Text("ENDS", color = Palette.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ScheduleEndMode.entries.forEach { mode ->
                                    RingwiseFilterChip(
                                        selected = endMode == mode,
                                        onClick = { endModeName = mode.name },
                                        label = {
                                            Text(
                                                when (mode) {
                                                    ScheduleEndMode.FOREVER -> "Forever"
                                                    ScheduleEndMode.ON_DATE -> "On date"
                                                    ScheduleEndMode.AFTER_COUNT -> "After count"
                                                },
                                            )
                                        },
                                    )
                                }
                            }
                            when (endMode) {
                                ScheduleEndMode.FOREVER -> Text(
                                    "No end date. The schedule continues until you turn it off.",
                                    color = Palette.TextSecondary,
                                    fontSize = 12.sp,
                                )
                                ScheduleEndMode.ON_DATE -> DateSettingButton(
                                    label = "Last active date",
                                    value = endDate.format(DATE_FORMAT),
                                    onClick = {
                                        dateRequest = EditorDateRequest(endDate) { picked ->
                                            endDateEpochDay = maxOf(picked, startDate).toEpochDay()
                                        }
                                    },
                                )
                                ScheduleEndMode.AFTER_COUNT -> NumberField(
                                    value = maxOccurrencesText,
                                    onValueChange = { maxOccurrencesText = it.onlyDigits() },
                                    label = "Stop after N occurrences",
                                )
                            }
                        }
                    }
                }
                EditorOptionGroup {
                EditorOptionRow(
                    title = "Follow-up check",
                    summary = wakeConfirmationSummary,
                    expanded = wakeConfirmationExpanded,
                    onToggle = { wakeConfirmationExpanded = !wakeConfirmationExpanded },
                ) {
                    WakeConfirmationMode.entries.forEach { mode ->
                        val selected = wakeConfirmationModeName == mode.name
                        val title = when (mode) {
                            WakeConfirmationMode.USE_APP_SETTING -> "Use app setting"
                            WakeConfirmationMode.ALWAYS -> "Always"
                            WakeConfirmationMode.NEVER -> "Never"
                        }
                        val description = when (mode) {
                            WakeConfirmationMode.USE_APP_SETTING ->
                                "Follow the master Follow-up check switch in Settings."
                            WakeConfirmationMode.ALWAYS ->
                                "After Dismiss, require confirmation even if the master switch is off."
                            WakeConfirmationMode.NEVER ->
                                "Dismiss ends this alarm without a follow-up check."
                        }
                        Surface(
                            onClick = { wakeConfirmationModeName = mode.name },
                            color = if (selected) {
                                Palette.Amber.copy(alpha = 0.18f)
                            } else {
                                Palette.SurfaceLow
                            },
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(
                                1.dp,
                                if (selected) Palette.Amber else Palette.Hairline,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    if (selected) "✓" else "○",
                                    color = if (selected) Palette.AmberSoft else Palette.TextMuted,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        title,
                                        color = Palette.TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        description,
                                        color = Palette.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        "Delay and retry count come from Settings. This runs only after Dismiss—not after Snooze.",
                        color = Palette.TextMuted,
                        fontSize = 11.sp,
                    )
                }
                EditorOptionRow(
                    title = "Google Tasks",
                    summary = googleTasksSummary,
                    expanded = googleTasksExpanded,
                    onToggle = { googleTasksExpanded = !googleTasksExpanded },
                    showDivider = true,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Text("Also add to Google Tasks", fontWeight = FontWeight.Bold)
                            Text(
                                "Creates one all-day task on the next alarm date. Ringwise still handles the exact time.",
                                color = Palette.TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Switch(
                            checked = googleTasksEnabled,
                            enabled = !googleTasksBusy,
                            onCheckedChange = { enabled ->
                                googleTasksEnabled = enabled
                                if (enabled && googleTasksAccountEmail == null) {
                                    onConnectGoogleTasks()
                                }
                            },
                            colors = ringwiseSwitchColors(),
                        )
                    }
                    if (googleTasksAccountEmail != null) {
                        Text(
                            "Connected · $googleTasksAccountEmail",
                            color = Palette.Mint,
                            fontSize = 12.sp,
                        )
                    } else if (googleTasksEnabled) {
                        Button(
                            onClick = onConnectGoogleTasks,
                            enabled = !googleTasksBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (googleTasksBusy) "Connecting…" else "Connect Google Tasks")
                        }
                    }
                    googleTasksMessage?.let { message ->
                        Text(
                            message,
                            color = if (googleTasksAccountEmail != null) Palette.Mint else Palette.Amber,
                            fontSize = 12.sp,
                        )
                    }
                    Text(
                        "The exact alarm time and recurrence are included in the task details. One task is updated instead of creating duplicates.",
                        color = Palette.TextMuted,
                        fontSize = 12.sp,
                    )
                }
                EditorOptionRow(
                    title = "Rotating plan",
                    summary = rotationSummary,
                    expanded = rotationExpanded,
                    onToggle = { rotationExpanded = !rotationExpanded },
                    showDivider = true,
                ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Use rotating instructions", fontWeight = FontWeight.Bold)
                        Text("Cycle through two or more labels", fontSize = 12.sp)
                    }
                    Switch(
                        checked = rotationEnabled,
                        onCheckedChange = { rotationEnabled = it },
                        colors = ringwiseSwitchColors(),
                    )
                }
                if (rotationEnabled) {
                    Text(
                        if (editing) {
                            "Keep the current cycle, or choose which step the next ring should use."
                        } else {
                            "The next scheduled ring starts with Step 1."
                        },
                        color = Palette.SkyBright,
                        fontSize = 12.sp,
                    )
                    rotationSteps.forEachIndexed { index, step ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Palette.SurfaceLow, RoundedCornerShape(18.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "STEP ${index + 1}",
                                    color = Palette.Sky,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Row {
                                    if (index > 0) {
                                        TextButton(
                                            onClick = {
                                                rotationSteps = rotationSteps.toMutableList().apply {
                                                    add(index - 1, removeAt(index))
                                                }
                                            },
                                        ) { Text("↑") }
                                    }
                                    if (index < rotationSteps.lastIndex) {
                                        TextButton(
                                            onClick = {
                                                rotationSteps = rotationSteps.toMutableList().apply {
                                                    add(index + 1, removeAt(index))
                                                }
                                            },
                                        ) { Text("↓") }
                                    }
                                    if (rotationSteps.size > 2) {
                                        TextButton(
                                            onClick = {
                                                rotationSteps = rotationSteps - step
                                                if (nextRotationStepIdOverride == step.id) {
                                                    nextRotationStepIdOverride = null
                                                }
                                            },
                                        ) {
                                            Text("Remove", color = Palette.Coral)
                                        }
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = step.title,
                                onValueChange = { title ->
                                    rotationSteps = rotationSteps.toMutableList().apply {
                                        this[index] = step.copy(title = title)
                                    }
                                },
                                label = { Text("Instruction") },
                                placeholder = {
                                    Text(
                                        if (index == 0) {
                                            "Example: Vacuum upstairs"
                                        } else {
                                            "Example: Vacuum downstairs"
                                        },
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text("Repeat consecutively", color = Palette.TextPrimary, fontSize = 13.sp)
                                    Text(
                                        if (step.repeatCount == 1) "1 ring" else "${step.repeatCount} rings",
                                        color = Palette.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RotationCountButton(
                                        label = "−",
                                        enabled = step.repeatCount > 1,
                                        onClick = {
                                            rotationSteps = rotationSteps.toMutableList().apply {
                                                this[index] = step.copy(repeatCount = step.repeatCount - 1)
                                            }
                                        },
                                    )
                                    Text(
                                        step.repeatCount.toString(),
                                        color = Palette.TextPrimary,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                    )
                                    RotationCountButton(
                                        label = "+",
                                        enabled = step.repeatCount < MAX_ROTATION_REPEATS,
                                        onClick = {
                                            rotationSteps = rotationSteps.toMutableList().apply {
                                                this[index] = step.copy(repeatCount = step.repeatCount + 1)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    OutlinedButton(
                        enabled = rotationSteps.size < MAX_ROTATION_STEPS,
                        onClick = {
                            rotationSteps = rotationSteps + RotationStepDraft(
                                id = UUID.randomUUID().toString(),
                                title = "",
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("+ Add rotation step")
                    }
                    if (editing) {
                        Text(
                            "NEXT RING SHOULD USE",
                            color = Palette.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            (listOf<Pair<String?, String>>(null to "Continue cycle") +
                                rotationSteps.mapIndexed { index, step ->
                                    step.id to "Step ${index + 1}"
                                }).forEach { (stepId, title) ->
                                RingwiseFilterChip(
                                    selected = nextRotationStepIdOverride == stepId,
                                    onClick = { nextRotationStepIdOverride = stepId },
                                    label = { Text(title) },
                                )
                            }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Palette.SurfaceLow, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "CYCLE PREVIEW",
                            color = Palette.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            nextRotationStepIdOverride?.let { selectedId ->
                                val selectedIndex = rotationSteps.indexOfFirst { it.id == selectedId }
                                val selectedStep = rotationSteps.getOrNull(selectedIndex)
                                val selectedLabel = selectedStep?.title?.ifBlank {
                                    "Step ${selectedIndex + 1}"
                                } ?: "selected step"
                                "Next ring: $selectedLabel"
                            } ?: if (editing) {
                                    "Next ring continues the saved cycle"
                                } else {
                                    "Next ring: ${rotationSteps.first().title.ifBlank { "Step 1" }}"
                                },
                            color = Palette.AmberSoft,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            rotationCyclePreview(rotationSteps),
                            color = Palette.SkyBright,
                            fontSize = 12.sp,
                        )
                        Text(
                            "Snoozing does not move to the next step.",
                            color = Palette.TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
                }
                }
                Spacer(Modifier.height(12.dp))
            }
            Surface(
                color = Palette.SurfaceHigh,
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
                border = BorderStroke(1.dp, Palette.Hairline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)
                        .animateContentSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (previewExpanded) NextOccurrencesPreview(preview)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { previewExpanded = !previewExpanded }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    when {
                                        !alarmEnabled -> "TURNED OFF · WOULD RING"
                                        nextRingMoved -> "NEXT RING · MOVED"
                                        else -> "NEXT RING"
                                    },
                                    color = if (nextRingMoved) Palette.Mint else Palette.TextMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.2.sp,
                                )
                                Text(
                                    nextRing?.atZone(editorZone)?.format(NEXT_TIME_FORMAT)
                                        ?: "No upcoming rings with these settings",
                                    color = if (nextRing == null) Palette.Coral else Palette.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                nextRing?.let { ring ->
                                    Text(
                                        alarmCountdownLabel(Duration.between(countdownNow, ring)),
                                        color = Palette.TextSecondary,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            Icon(
                                painter = painterResource(R.drawable.ic_expand_more),
                                contentDescription = if (previewExpanded) "Hide upcoming rings" else "Show upcoming rings",
                                tint = Palette.TextMuted,
                                modifier = Modifier
                                    .size(22.dp)
                                    .graphicsLayer { rotationZ = if (previewExpanded) 180f else 0f },
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Button(
                            enabled = canSave,
                            onClick = { onSave(currentDraft()) },
                            contentPadding = PaddingValues(horizontal = 26.dp, vertical = 14.dp),
                        ) {
                            Text("Save", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                    }
                }
            }
        }
    }
}

/** Repeat kinds offered as chips; the rest live behind "More…". */
private val EditorRepeatKinds = listOf(
    ScheduleKind.ONCE,
    ScheduleKind.DAILY,
    ScheduleKind.WEEKLY,
    ScheduleKind.MONTHLY,
    ScheduleKind.YEARLY,
)

@Composable
private fun EditorOptionGroup(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Palette.SurfaceLow)
            .border(1.dp, Palette.Hairline, RoundedCornerShape(22.dp))
            .animateContentSize(),
        content = content,
    )
}

/** One row of an [EditorOptionGroup]: title, current value, and a chevron that opens its settings. */
@Composable
private fun EditorOptionRow(
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    showDivider: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (showDivider) HorizontalDivider(color = Palette.Hairline)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, color = Palette.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(summary, color = Palette.TextSecondary, fontSize = 12.sp, maxLines = 2)
        }
        Icon(
            painter = painterResource(R.drawable.ic_expand_more),
            contentDescription = if (expanded) "Collapse" else "Expand",
            tint = Palette.TextMuted,
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer { rotationZ = if (expanded) 180f else 0f },
        )
    }
    if (expanded) {
        Column(
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
            content = content,
        )
    }
}

@Composable
private fun RotationCountButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = Color.Transparent,
        border = BorderStroke(
            width = 1.dp,
            color = if (enabled) Palette.HairlineStrong else Palette.Hairline,
        ),
        modifier = Modifier.size(44.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                label,
                color = if (enabled) Palette.TextPrimary else Palette.TextMuted,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun RecurrencePickerDialog(
    selected: ScheduleKind,
    onDismiss: () -> Unit,
    onSelect: (ScheduleKind) -> Unit,
    startOnAdvanced: Boolean = false,
) {
    val common = ScheduleKindPickerOrder.take(5)
    val advanced = ScheduleKindPickerOrder.drop(5)
    val openAdvanced = startOnAdvanced || selected in advanced
    var candidateName by rememberSaveable(selected.name) {
        mutableStateOf(if (openAdvanced && selected !in advanced) advanced.first().name else selected.name)
    }
    var showAdvanced by rememberSaveable(selected.name) {
        mutableStateOf(openAdvanced)
    }
    val candidate = ScheduleKind.valueOf(candidateName)
    val candidateAccent = scheduleKindAccent(candidate)
    val visibleOptions = if (showAdvanced) advanced else common
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier
            .widthIn(max = 600.dp)
            .fillMaxWidth(0.96f),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    "Choose recurrence",
                    color = Palette.TextPrimary,
                    fontWeight = FontWeight.Black,
                )
                Text(
                    "Choose a type, preview it, then show only its relevant settings.",
                    color = Palette.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    RecurrencePickerTab(
                        label = "Common",
                        selected = !showAdvanced,
                        onClick = {
                            showAdvanced = false
                            if (candidate !in common) candidateName = common.first().name
                        },
                        modifier = Modifier.weight(1f),
                    )
                    RecurrencePickerTab(
                        label = "Advanced",
                        selected = showAdvanced,
                        onClick = {
                            showAdvanced = true
                            if (candidate !in advanced) candidateName = advanced.first().name
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                Text(
                    if (showAdvanced) "ADVANCED SCHEDULES" else "COMMON SCHEDULES",
                    color = Palette.TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.5.sp,
                    modifier = Modifier.padding(start = 4.dp),
                )

                RecurrencePickerGrid(
                    options = visibleOptions,
                    selected = candidate,
                    onSelect = { candidateName = it.name },
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    color = candidateAccent.copy(alpha = 0.13f),
                    border = BorderStroke(1.dp, candidateAccent.copy(alpha = 0.58f)),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            "SELECTED RECURRENCE",
                            color = candidateAccent,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp,
                        )
                        Text(
                            candidate.title,
                            color = Palette.TextPrimary,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Black,
                        )
                        Text(
                            candidate.description,
                            color = Palette.TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSelect(candidate) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = candidateAccent,
                    contentColor = readableContentColor(candidateAccent),
                ),
            ) {
                Text("Use ${candidate.title}", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        containerColor = Palette.SurfaceHigh,
        titleContentColor = Palette.TextPrimary,
        textContentColor = Palette.TextSecondary,
        shape = RoundedCornerShape(28.dp),
    )
}

@Composable
private fun RecurrencePickerTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) Palette.Sky.copy(alpha = 0.20f) else Palette.SurfaceLow,
        border = BorderStroke(
            1.dp,
            if (selected) Palette.Sky.copy(alpha = 0.72f) else Palette.Hairline,
        ),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                color = if (selected) Palette.SkyBright else Palette.TextSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun RecurrencePickerGrid(
    options: List<ScheduleKind>,
    selected: ScheduleKind,
    onSelect: (ScheduleKind) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(2).forEach { optionRow ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                optionRow.forEach { option ->
                    val optionAccent = scheduleKindAccent(option)
                    val isSelected = option == selected
                    Surface(
                        onClick = { onSelect(option) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 58.dp),
                        shape = RoundedCornerShape(17.dp),
                        color = if (isSelected) {
                            optionAccent.copy(alpha = 0.17f)
                        } else {
                            Palette.SurfaceLow
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) {
                                optionAccent.copy(alpha = 0.78f)
                            } else {
                                Palette.Hairline
                            },
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .background(optionAccent, CircleShape),
                            )
                            Text(
                                option.title,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 9.dp),
                                color = Palette.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                            )
                            if (isSelected) {
                                Text(
                                    "✓",
                                    color = optionAccent,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Black,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun scheduleKindAccent(kind: ScheduleKind): Color = when (kind) {
    ScheduleKind.DAILY -> Palette.Sky
    ScheduleKind.WEEKLY -> Palette.Mint
    ScheduleKind.MONTHLY -> Palette.Coral
    ScheduleKind.YEARLY -> Color(0xFFD6A7FF)
    ScheduleKind.SPECIFIC_DATES -> Color(0xFFFFB86B)
    ScheduleKind.HOURLY -> Color(0xFF67E8F9)
    ScheduleKind.FIXED_INTERVAL -> Color(0xFF5EEAD4)
    ScheduleKind.ON_OFF -> Palette.Amber
    ScheduleKind.COUNTDOWN -> Color(0xFFA7F3D0)
    ScheduleKind.ONCE -> Color(0xFFC4B5FD)
}

@Composable
private fun DateSettingButton(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        color = Palette.SurfaceLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, Palette.HairlineStrong),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = Palette.TextSecondary, fontSize = 12.sp)
            Text(value, color = Palette.TextPrimary, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun OverflowPolicySelector(
    selectedName: String,
    onSelected: (DateOverflowPolicy) -> Unit,
    shortLabel: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DateOverflowPolicy.entries.forEach { policy ->
                RingwiseFilterChip(
                    selected = selectedName == policy.name,
                    onClick = { onSelected(policy) },
                    label = {
                        Text(
                            if (policy == DateOverflowPolicy.CLAMP_TO_LAST_DAY) {
                                "Use last valid day"
                            } else {
                                "Skip missing date"
                            },
                        )
                    },
                )
            }
        }
        Text(
            "Controls what happens in $shortLabel when that calendar date does not exist.",
            color = Palette.TextSecondary,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun NextOccurrencesPreview(preview: NextOccurrencePreview) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Palette.SurfaceLow, RoundedCornerShape(18.dp))
            .padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("NEXT OCCURRENCES", color = Palette.Mint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        if (preview.occurrences.isEmpty()) {
            Text("No future occurrence with these settings", color = Palette.Coral, fontSize = 13.sp)
        } else {
            preview.occurrences.forEachIndexed { index, instant ->
                Text(
                    "${index + 1}. ${instant.atZone(ZoneId.systemDefault()).format(PREVIEW_FORMAT)}",
                    color = Palette.TextSecondary,
                    fontSize = 13.sp,
                )
            }
            if (preview.hasMore) {
                Text(
                    "… and more",
                    color = Palette.Mint,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

internal data class NextOccurrencePreview(
    val occurrences: List<Instant>,
    val hasMore: Boolean,
)

internal fun nextOccurrencePreview(
    schedule: Schedule,
    after: Instant,
    count: Int = 3,
): NextOccurrencePreview {
    val occurrences = buildList {
        var cursor = after
        repeat(count + 1) {
            val next = NextOccurrenceCalculator.nextAfter(schedule, cursor) ?: return@buildList
            add(next)
            cursor = next
        }
    }
    return NextOccurrencePreview(
        occurrences = occurrences.take(count),
        hasMore = occurrences.size > count,
    )
}

@Composable
private fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        colors = ringwiseTextFieldColors(),
        modifier = modifier,
    )
}

private fun String.onlyDigits(): String = filter(Char::isDigit).take(3)

internal fun rotationCyclePreview(
    steps: List<RotationStepDraft>,
    maxEntries: Int = 12,
): String = rotationSequencePreview(
    steps = steps.mapIndexed { index, step ->
        step.title.ifBlank { "Step ${index + 1}" } to step.repeatCount
    },
    maxEntries = maxEntries,
)

private fun rotationPlanCyclePreview(
    plan: RotationPlan,
    maxEntries: Int = 12,
): String = rotationSequencePreview(
    steps = plan.steps.map { step -> step.title to step.repeatCount },
    maxEntries = maxEntries,
)

private fun rotationSequencePreview(
    steps: List<Pair<String, Int>>,
    maxEntries: Int,
): String {
    val entries = buildList {
        steps.forEach { (title, repeatCount) ->
            repeat(repeatCount.coerceAtLeast(1)) {
                if (size >= maxEntries) return@buildList
                add(title)
            }
        }
    }
    val truncated = steps.sumOf { (_, repeatCount) -> repeatCount.coerceAtLeast(1) } > maxEntries
    return buildList {
        addAll(entries)
        if (truncated) add("…")
        add("repeat")
    }.joinToString("  →  ")
}

private fun ruleTime(rule: RecurrenceRule): String = when (rule) {
    is RecurrenceRule.Once -> rule.time
    is RecurrenceRule.Daily -> rule.time
    is RecurrenceRule.Weekly -> rule.time
    is RecurrenceRule.Monthly -> rule.time
    is RecurrenceRule.Yearly -> rule.time
    is RecurrenceRule.SpecificDates -> rule.time
    is RecurrenceRule.HourlyWindow -> rule.startTime
    is RecurrenceRule.FixedInterval -> rule.startTime
    is RecurrenceRule.OnOffCycle -> rule.time
}.format(TIME_FORMAT)

private fun ruleSummary(rule: RecurrenceRule): String = when (rule) {
    is RecurrenceRule.Once -> "Once · ${rule.date}"
    is RecurrenceRule.Daily -> if (rule.everyDays == 1) "Every day" else "Every ${rule.everyDays} days"
    is RecurrenceRule.Weekly -> {
        val days = rule.days.sorted().joinToString(" ") { it.name.take(3).lowercase().replaceFirstChar(Char::uppercase) }
        if (rule.everyWeeks == 1) days else "$days · every ${rule.everyWeeks} weeks"
    }
    is RecurrenceRule.Monthly -> {
        val pattern = when (val value = rule.pattern) {
            is MonthlyPattern.DayOfMonth -> "day ${value.day}"
            is MonthlyPattern.DaysOfMonth -> "days ${value.days.sorted().joinToString(", ")}"
            is MonthlyPattern.NthWeekday -> {
                val ordinal = if (value.ordinal == -1) "last" else ordinalLabel(value.ordinal)
                shiftedWeekdayText(value, "$ordinal ${value.dayOfWeek.name.lowercase()}")
            }
        }
        if (rule.everyMonths == 1) "Monthly · $pattern" else "Every ${rule.everyMonths} months · $pattern"
    }
    is RecurrenceRule.Yearly -> {
        val date = "${rule.month.name.lowercase().replaceFirstChar(Char::uppercase)} " +
            rule.daysOfMonth.sorted().joinToString(", ")
        if (rule.everyYears == 1) "Yearly · $date" else "Every ${rule.everyYears} years · $date"
    }
    is RecurrenceRule.SpecificDates -> "${rule.dates.size} specific dates"
    is RecurrenceRule.HourlyWindow -> "Every ${rule.everyHours} hours until ${rule.endTimeInclusive.format(TIME_FORMAT)}"
    is RecurrenceRule.FixedInterval -> "Every ${rule.everyMinutes} minutes"
    is RecurrenceRule.OnOffCycle -> "${rule.onDays} days on · ${rule.offDays} days off"
}

internal fun scheduleSummary(
    schedule: Schedule,
    today: LocalDate = LocalDate.now(schedule.zoneId),
): String {
    val endDate = schedule.endDateInclusive
    val ending = when {
        schedule.maxOccurrences != null -> "${schedule.maxOccurrences} occurrences"
        endDate != null -> "until ${endDate.format(SHORT_DATE_FORMAT)}"
        schedule.rule is RecurrenceRule.Once ||
            schedule.rule is RecurrenceRule.SpecificDates -> null
        else -> "Forever"
    }
    return buildList {
        add(ruleSummary(schedule.rule))
        if (
            schedule.startDate > today &&
            schedule.rule !is RecurrenceRule.Once &&
            schedule.rule !is RecurrenceRule.SpecificDates
        ) {
            add("starts ${schedule.startDate.format(SHORT_DATE_FORMAT)}")
        }
        if (ending != null) add(ending)
    }.joinToString(" · ")
}

private fun AlarmDefinition.matchesSearch(query: String): Boolean {
    val term = query.trim()
    if (term.isEmpty()) return true
    val searchableText = buildList {
        add(label)
        add(ruleTime(schedule.rule))
        add(scheduleSummary(schedule))
        rotationPlan?.steps?.forEach { step ->
            add(step.title)
            add(step.details)
        }
    }.joinToString(" ")
    return searchableText.contains(term, ignoreCase = true)
}

private fun AlarmDefinition.matchesFilter(filter: AlarmListFilter): Boolean = when (filter) {
    AlarmListFilter.ALL -> true
    AlarmListFilter.ACTIVE -> enabled
    AlarmListFilter.INACTIVE -> !enabled
    AlarmListFilter.DAILY -> schedule.rule is RecurrenceRule.Daily
    AlarmListFilter.WEEKLY -> schedule.rule is RecurrenceRule.Weekly
    AlarmListFilter.MONTHLY -> schedule.rule is RecurrenceRule.Monthly
    AlarmListFilter.YEARLY -> schedule.rule is RecurrenceRule.Yearly
    AlarmListFilter.ONE_TIME ->
        schedule.rule is RecurrenceRule.Once || schedule.rule is RecurrenceRule.SpecificDates
    AlarmListFilter.ADVANCED ->
        schedule.rule is RecurrenceRule.HourlyWindow ||
            schedule.rule is RecurrenceRule.FixedInterval ||
            schedule.rule is RecurrenceRule.OnOffCycle ||
            rotationPlan != null
}

private fun nextOccurrenceForCard(
    alarm: AlarmDefinition,
    activeOccurrences: List<AlarmOccurrence>,
    occurrenceAdjustments: List<OccurrenceAdjustmentEntity>,
    skippedOccurrences: List<AlarmOccurrence>,
    after: Instant,
): AlarmOccurrence? = nextOccurrenceForAlarm(
    alarm = alarm,
    after = after,
    skippedOccurrences = skippedOccurrences,
    activeOccurrences = activeOccurrences,
    adjustments = occurrenceAdjustments,
)

private fun ordinalLabel(value: Int): String = when (value) {
    1 -> "first"
    2 -> "second"
    3 -> "third"
    4 -> "fourth"
    5 -> "fifth"
    else -> value.toString()
}

private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
private val NEXT_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a")
private val HERO_DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, MMM d")
private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")
private val PREVIEW_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a")
private val SHORT_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy")
private val IMPORT_DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d, yyyy · h:mm a")
private const val MAX_ROTATION_STEPS = 12
private const val MAX_ROTATION_REPEATS = 99


/** "sunday after second saturday" for a shifted Nth weekday; [anchorText] unchanged otherwise. */
internal fun shiftedWeekdayText(pattern: MonthlyPattern.NthWeekday, anchorText: String): String {
    val ringing = pattern.ringingDay.name.lowercase()
    return when {
        pattern.dayOffset == 0 -> anchorText
        pattern.dayOffset == 1 -> "$ringing after $anchorText"
        pattern.dayOffset == -1 -> "$ringing before $anchorText"
        pattern.dayOffset > 0 -> "${pattern.dayOffset} days after $anchorText"
        else -> "${-pattern.dayOffset} days before $anchorText"
    }
}

private fun monthlyShiftChipLabel(offset: Int, anchorDay: DayOfWeek): String {
    fun short(day: DayOfWeek) = day.name.take(3).lowercase().replaceFirstChar(Char::uppercase)
    return when (offset) {
        0 -> "That day"
        1 -> "Day after (${short(anchorDay.plus(1))})"
        -1 -> "Day before (${short(anchorDay.minus(1))})"
        else -> if (offset > 0) "$offset days after" else "${-offset} days before"
    }
}
