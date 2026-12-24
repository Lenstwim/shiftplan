package ua.ami.shiftplan.ui.month

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.text.KeyboardOptions
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.DayDraft
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.PaydayConfig
import ua.ami.shiftplan.domain.ExtrasCalculator
import ua.ami.shiftplan.domain.HolidayCalculator
import ua.ami.shiftplan.ui.components.MotionTokens
import ua.ami.shiftplan.ui.components.compactLabel
import ua.ami.shiftplan.ui.components.contrastTextColor
import ua.ami.shiftplan.ui.components.drawMonthSilhouetteOutline
import ua.ami.shiftplan.ui.components.formatHoursCompact
import ua.ami.shiftplan.ui.components.localizedName
import ua.ami.shiftplan.ui.components.motionTween
import ua.ami.shiftplan.ui.components.rememberAnimationsEnabled
import ua.ami.shiftplan.ui.components.shiftIconVector
import ua.ami.shiftplan.ui.theme.BrandPrimary
import ua.ami.shiftplan.ui.theme.BrandTertiary
import ua.ami.shiftplan.ui.theme.EditRangeScrim
import ua.ami.shiftplan.ui.theme.HeaderSlate
import ua.ami.shiftplan.ui.theme.HolidayAccent
import ua.ami.shiftplan.ui.theme.MonthOutlineBlack
import ua.ami.shiftplan.ui.theme.TodayRed
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

private const val PAGER_CENTER_PAGE = 600
private const val PAGER_TOTAL_PAGES = 1200

@Composable
fun MonthTab(
    viewModel: MonthViewModel,
    displayedMonth: YearMonth,
    onDisplayedMonthChange: (YearMonth) -> Unit,
    onDayClick: (LocalDate) -> Unit,
    onOpenCalendarSync: () -> Unit,
    paydayConfig: PaydayConfig = PaydayConfig(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val animationsEnabled = rememberAnimationsEnabled()
    val dataState by viewModel.dataState.collectAsStateWithLifecycle()
    val bottomMode by viewModel.bottomMode.collectAsStateWithLifecycle()
    val fillSelection by viewModel.fillSelection.collectAsStateWithLifecycle()
    val rangeStart by viewModel.rangeStart.collectAsStateWithLifecycle()
    val rangeEnd by viewModel.rangeEnd.collectAsStateWithLifecycle()
    val draftChanges by viewModel.draftChanges.collectAsStateWithLifecycle()
    val canUndo by viewModel.canUndo.collectAsStateWithLifecycle()
    val clipboardPattern by viewModel.clipboardPattern.collectAsStateWithLifecycle()

    var showShiftsSheet by remember { mutableStateOf(false) }
    var showEditRangeDialog by remember { mutableStateOf(false) }

    // Auto-open the red-header range dialog as soon as both start & end are tapped
    LaunchedEffect(bottomMode, rangeStart, rangeEnd) {
        if (bottomMode == MonthBottomMode.EDIT && rangeStart != null && rangeEnd != null) {
            showEditRangeDialog = true
        }
    }

    val baseMonth = remember { YearMonth.now() }
    val initialPage = remember {
        (PAGER_CENTER_PAGE + ChronoUnit.MONTHS.between(baseMonth, displayedMonth).toInt())
            .coerceIn(0, PAGER_TOTAL_PAGES - 1)
    }
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { PAGER_TOTAL_PAGES })

    // Single source of truth for the month currently displayed inside the pager
    val visibleMonth = remember(pagerState.currentPage, baseMonth) {
        baseMonth.plusMonths((pagerState.currentPage - PAGER_CENTER_PAGE).toLong())
    }

    val latestDisplayedMonth by rememberUpdatedState(displayedMonth)
    val latestOnDisplayedMonthChange by rememberUpdatedState(onDisplayedMonthChange)
    var lastSettledMonth by remember { mutableStateOf(displayedMonth) }

    // Sync pager -> parent state ONLY after settling so user swipes/flings are never interrupted
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val ym = baseMonth.plusMonths((page - PAGER_CENTER_PAGE).toLong())
                lastSettledMonth = ym
                if (ym != latestDisplayedMonth) {
                    latestOnDisplayedMonthChange(ym)
                }
            }
    }

    // Sync parent state -> pager ONLY on external changes (never echo back a pager swipe)
    LaunchedEffect(displayedMonth) {
        if (displayedMonth == lastSettledMonth) return@LaunchedEffect
        val targetPage = (PAGER_CENTER_PAGE + ChronoUnit.MONTHS.between(baseMonth, displayedMonth).toInt())
            .coerceIn(0, PAGER_TOTAL_PAGES - 1)
        lastSettledMonth = displayedMonth
        if (pagerState.settledPage != targetPage) {
            pagerState.animateScrollToPage(targetPage)
        }
    }

    val locale = remember { Locale.getDefault() }
    val monthTitle = remember(visibleMonth, locale) {
        val name = visibleMonth.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            .uppercase(locale)
        "$name ${visibleMonth.year}"
    }
    val isCurrentMonth = visibleMonth == baseMonth

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White),
    ) {
        // Clean centered month navigation bar (< DECEMBER 2026 >)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(
                onClick = {
                    val prev = (pagerState.targetPage - 1).coerceAtLeast(0)
                    scope.launch {
                        if (animationsEnabled) pagerState.animateScrollToPage(prev, animationSpec = motionTween(true, MotionTokens.STANDARD_MS))
                        else pagerState.scrollToPage(prev)
                    }
                },
                modifier = Modifier.testTag("month_prev_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.action_prev),
                    tint = Color(0xFF1A1D21),
                    modifier = Modifier.size(30.dp),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clickable(enabled = !isCurrentMonth) {
                        scope.launch {
                            if (animationsEnabled) pagerState.animateScrollToPage(PAGER_CENTER_PAGE, animationSpec = motionTween(true, MotionTokens.STANDARD_MS))
                            else pagerState.scrollToPage(PAGER_CENTER_PAGE)
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                AnimatedContent(
                    targetState = visibleMonth,
                    transitionSpec = {
                        val dir = if (targetState.isAfter(initialState)) 1 else -1
                        (slideInHorizontally(motionTween(animationsEnabled, MotionTokens.FAST_MS)) { it / 3 * dir } +
                            fadeIn(motionTween(animationsEnabled, MotionTokens.FAST_MS))) togetherWith
                            (slideOutHorizontally(motionTween(animationsEnabled, MotionTokens.FAST_MS)) { -it / 3 * dir } +
                                fadeOut(motionTween(animationsEnabled, MotionTokens.FAST_MS)))
                    },
                    label = "month_title_transition",
                ) { ym ->
                    val lbl = remember(ym, locale) {
                        "${ym.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).uppercase(locale)} ${ym.year}"
                    }
                    Text(
                        text = lbl,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp,
                        color = Color(0xFF111827),
                    )
                }
                if (!isCurrentMonth) {
                    Surface(
                        color = BrandPrimary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("month_today_button"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Undo,
                                contentDescription = stringResource(R.string.action_today),
                                tint = BrandPrimary,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = stringResource(R.string.action_today).uppercase(locale),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = BrandPrimary,
                            )
                        }
                    }
                }
            }

            IconButton(
                onClick = {
                    val next = (pagerState.targetPage + 1).coerceAtMost(PAGER_TOTAL_PAGES - 1)
                    scope.launch {
                        if (animationsEnabled) pagerState.animateScrollToPage(next, animationSpec = motionTween(true, MotionTokens.STANDARD_MS))
                        else pagerState.scrollToPage(next)
                    }
                },
                modifier = Modifier.testTag("month_next_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.action_next),
                    tint = Color(0xFF1A1D21),
                    modifier = Modifier.size(30.dp),
                )
            }
        }

        // Payday countdown pill (hidden when payday day-of-month is unset)
        val todayDate = remember { LocalDate.now() }
        val paydayCountdown = remember(todayDate, paydayConfig, dataState.settings) {
            ExtrasCalculator.calculateNextPayday(
                today = todayDate,
                paydayDay = paydayConfig.dayOfMonth,
                shiftToPreviousWorkday = paydayConfig.shiftToPrevWorkday,
                settings = dataState.settings,
            )
        }
        if (paydayCountdown != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Surface(
                    color = if (paydayCountdown.isToday) BrandPrimary else BrandPrimary.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("payday_countdown_chip"),
                ) {
                    Text(
                        text = if (paydayCountdown.isToday) {
                            stringResource(R.string.payday_today)
                        } else {
                            stringResource(R.string.payday_in_days, paydayCountdown.daysRemaining.toInt())
                        },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (paydayCountdown.isToday) Color.White else BrandPrimary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
        }

        // Crisp weekday strip (ПН ВТ СР ЧТ ПТ СБ ВС)
        val weekdayLabels = remember {
            listOf(
                R.string.wd_mon,
                R.string.wd_tue,
                R.string.wd_wed,
                R.string.wd_thu,
                R.string.wd_fri,
                R.string.wd_sat,
                R.string.wd_sun,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.White)
                .padding(horizontal = 6.dp, vertical = 3.dp),
        ) {
            weekdayLabels.forEach { resId ->
                Text(
                    text = stringResource(resId).uppercase(locale),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF4B5563),
                )
            }
        }

        // Full-bleed swipeable month grid with floating Undo + Check buttons in Edit mode
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 6.dp),
        ) {
            HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 1,
                pageSpacing = 12.dp,
                key = { it },
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds(),
            ) { page ->
                val ym = remember(page, baseMonth) {
                    baseMonth.plusMonths((page - PAGER_CENTER_PAGE).toLong())
                }
                MonthGridPage(
                    yearMonth = ym,
                    shifts = dataState.shifts,
                    entriesByDate = dataState.entriesByDate,
                    draftChanges = if (bottomMode == MonthBottomMode.EDIT) draftChanges else emptyMap(),
                    settings = dataState.settings,
                    paydayDate = paydayCountdown?.nextPayday,
                    rangeStart = if (bottomMode == MonthBottomMode.EDIT) rangeStart else null,
                    rangeEnd = if (bottomMode == MonthBottomMode.EDIT) rangeEnd else null,
                    onDateClick = { date ->
                        when (bottomMode) {
                            MonthBottomMode.FILL -> viewModel.fillDay(date)
                            MonthBottomMode.EDIT -> viewModel.onEditModeDayTap(date)
                            MonthBottomMode.NONE -> onDayClick(date)
                        }
                    },
                )
            }

            // Floating Undo & Apply circular buttons (Frame 01:10–01:20)
            if (bottomMode == MonthBottomMode.EDIT && (draftChanges.isNotEmpty() || rangeStart != null)) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 10.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (canUndo) {
                        FloatingActionButton(
                            onClick = { viewModel.undo() },
                            shape = CircleShape,
                            containerColor = HeaderSlate,
                            contentColor = BrandPrimary,
                            elevation = FloatingActionButtonDefaults.elevation(4.dp),
                            modifier = Modifier
                                .size(50.dp)
                                .testTag("edit_undo_fab"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Undo,
                                contentDescription = stringResource(R.string.action_undo),
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    if (rangeStart != null && !showEditRangeDialog) {
                        FloatingActionButton(
                            onClick = { showEditRangeDialog = true },
                            shape = CircleShape,
                            containerColor = BrandTertiary,
                            contentColor = Color.White,
                            elevation = FloatingActionButtonDefaults.elevation(4.dp),
                            modifier = Modifier.size(50.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = stringResource(R.string.edit_open_dialog),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    FloatingActionButton(
                        onClick = {
                            viewModel.applyDraftChanges { hadChanges ->
                                Toast.makeText(
                                    context,
                                    if (hadChanges) R.string.edit_saved else R.string.edit_no_changes,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        shape = CircleShape,
                        containerColor = HeaderSlate,
                        contentColor = Color.White,
                        elevation = FloatingActionButtonDefaults.elevation(4.dp),
                        modifier = Modifier
                            .size(50.dp)
                            .testTag("apply_batch_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = stringResource(R.string.action_apply),
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
        }

        // Bottom bar switches cleanly between Default / Fill Strip / Exit Editor Red Bar
        when (bottomMode) {
            MonthBottomMode.NONE -> {
                Surface(
                    color = Color(0xFFF9FAFB),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        HorizontalDivider(color = Color(0xFFE5E7EB), thickness = 1.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(WindowInsets.navigationBars)
                                .height(54.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BottomTextTab(
                                label = stringResource(R.string.mode_fill).uppercase(locale),
                                onClick = { viewModel.setBottomMode(MonthBottomMode.FILL) },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("mode_fill_button"),
                            )
                            BottomTextTab(
                                label = stringResource(R.string.mode_edit).uppercase(locale),
                                onClick = { viewModel.setBottomMode(MonthBottomMode.EDIT) },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("mode_edit_button"),
                            )
                            BottomTextTab(
                                label = stringResource(R.string.mode_shifts).uppercase(locale),
                                onClick = { showShiftsSheet = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .testTag("mode_shifts_button"),
                            )
                        }
                    }
                }
            }

            MonthBottomMode.FILL -> {
                ShifterFillPaletteBar(
                    shifts = dataState.shifts,
                    selected = fillSelection,
                    onSelect = { viewModel.selectFill(it) },
                    onCollapse = { viewModel.setBottomMode(MonthBottomMode.NONE) },
                )
            }

            MonthBottomMode.EDIT -> {
                // Full-width crisp crimson-red "EXIT EDITOR" bar (Frame 01:03–01:30)
                Surface(
                    color = BrandTertiary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showEditRangeDialog = false
                            viewModel.setBottomMode(MonthBottomMode.NONE)
                        }
                        .testTag("exit_editor_button"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .height(52.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.edit_exit_editor).uppercase(locale),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            letterSpacing = 0.8.sp,
                        )
                    }
                }
            }
        }
    }

    if (showEditRangeDialog && rangeStart != null) {
        EditRangeModalDialog(
            startDate = rangeStart!!,
            endDate = rangeEnd ?: rangeStart!!,
            shifts = dataState.shifts,
            copiedCount = clipboardPattern.size,
            onDismiss = { showEditRangeDialog = false },
            onSelectFullMonth = {
                viewModel.selectWholeMonth(visibleMonth)
            },
            onAssignShift = { shiftId ->
                viewModel.assignDraftToRange(DayDraft(shiftTypeId = shiftId, workedHours = null))
                showEditRangeDialog = false
            },
            onAssignHours = { hours ->
                viewModel.assignDraftToRange(DayDraft(shiftTypeId = null, workedHours = hours))
                showEditRangeDialog = false
            },
            onMonFriMorning = {
                viewModel.applyMonFriHours(visibleMonth, workHours = 8.0)
                showEditRangeDialog = false
            },
            onTwoTwo = {
                viewModel.applyTwoOnTwoOff(visibleMonth, workHours = 12.0)
                showEditRangeDialog = false
            },
            onCopy = {
                viewModel.copyRange()
                showEditRangeDialog = false
            },
            onCut = {
                viewModel.cutRange()
                showEditRangeDialog = false
            },
            onPaste = {
                val ok = viewModel.pastePattern(repeat = false)
                if (!ok) Toast.makeText(context, R.string.edit_pattern_empty, Toast.LENGTH_SHORT).show()
                showEditRangeDialog = false
            },
            onRepeat = {
                val ok = viewModel.pastePattern(repeat = true)
                if (!ok) Toast.makeText(context, R.string.edit_pattern_empty, Toast.LENGTH_SHORT).show()
                showEditRangeDialog = false
            },
            onErase = {
                viewModel.assignDraftToRange(DayDraft(shiftTypeId = null, workedHours = null))
                showEditRangeDialog = false
            },
            onOpenGoogleCalendar = {
                showEditRangeDialog = false
                onOpenCalendarSync()
            },
        )
    }

    if (showShiftsSheet) {
        ShiftTypesSheet(
            shifts = dataState.shifts,
            onDismiss = { showShiftsSheet = false },
            onSave = { viewModel.saveShiftType(it) },
            onDelete = { viewModel.deleteShiftType(it) },
        )
    }
}

private val WorkedDayPastel = Color(0xFFD1FAE5)
private val WorkedDayInk = Color(0xFF064E3B)

@Composable
private fun MonthGridPage(
    yearMonth: YearMonth,
    shifts: List<ShiftTypeEntity>,
    entriesByDate: Map<Long, DayEntryEntity>,
    draftChanges: Map<Long, DayDraft>,
    settings: AppSettings,
    paydayDate: LocalDate?,
    rangeStart: LocalDate?,
    rangeEnd: LocalDate?,
    onDateClick: (LocalDate) -> Unit,
) {
    val shiftMap = remember(shifts) { shifts.associateBy { it.id } }
    val firstDay = yearMonth.atDay(1)
    val leadingEmpty = firstDay.dayOfWeek.value - 1
    val daysInMonth = yearMonth.lengthOfMonth()
    val today = remember { LocalDate.now() }
    val rows = 6

    val rStart = rangeStart?.let { if (rangeEnd != null && rangeEnd.isBefore(it)) rangeEnd else it }
    val rEnd = rangeStart?.let { if (rangeEnd != null && rangeEnd.isBefore(it)) it else (rangeEnd ?: it) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            for (row in 0 until rows) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) {
                    for (col in 0 until 7) {
                        val dayOffset = row * 7 + col - leadingEmpty
                        val date = firstDay.plusDays(dayOffset.toLong())
                        val isCurrentMonth = dayOffset in 0 until daysInMonth
                        val epoch = date.toEpochDay()
                        val entry = entriesByDate[epoch]
                        val draft = draftChanges[epoch]
                        val shiftId = if (draft != null) draft.shiftTypeId else entry?.shiftTypeId
                        val workedHours = if (draft != null) draft.workedHours else entry?.workedHours
                        val shift = shiftId?.let { shiftMap[it] }
                        val isHoliday = isCurrentMonth && HolidayCalculator.getEnabledHolidaysForDate(date, settings).isNotEmpty()
                        val isToday = date == today
                        val isPayday = isCurrentMonth && paydayDate != null && date == paydayDate
                        val inRange = rStart != null && rEnd != null && !date.isBefore(rStart) && !date.isAfter(rEnd)

                        ShifterDayCell(
                            dayNumber = date.dayOfMonth,
                            isCurrentMonth = isCurrentMonth,
                            shift = if (isCurrentMonth) shift else null,
                            workedHours = if (isCurrentMonth) workedHours?.takeIf { it > 0.0 } else null,
                            isToday = isToday,
                            isPayday = isPayday,
                            isHoliday = isHoliday,
                            hasReminder = isCurrentMonth && entry?.reminderTimeMinutes != null,
                            hasPhoto = isCurrentMonth && !entry?.photoFileName.isNullOrBlank(),
                            hasBonus = isCurrentMonth && (entry?.bonusCzk ?: 0.0) > 0.0,
                            isSelectedInRange = isCurrentMonth && inRange,
                            onClick = { if (isCurrentMonth) onDateClick(date) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }
                }
            }
        }

        // Signature thick black stepped polygon silhouette around the current month's cells!
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawMonthSilhouetteOutline(
                yearMonth = yearMonth,
                rows = rows,
                strokeColor = MonthOutlineBlack,
                strokeWidthPx = 2.6.dp.toPx(),
                drawShadow = true,
            )
        }
    }
}

@Composable
private fun ShifterDayCell(
    dayNumber: Int,
    isCurrentMonth: Boolean,
    shift: ShiftTypeEntity?,
    workedHours: Double?,
    isToday: Boolean,
    isPayday: Boolean,
    isHoliday: Boolean,
    hasReminder: Boolean,
    hasPhoto: Boolean,
    hasBonus: Boolean,
    isSelectedInRange: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val animationsEnabled = rememberAnimationsEnabled()
    val targetBgColor = when {
        !isCurrentMonth -> Color.White
        shift != null -> Color(shift.colorHex)
        workedHours != null -> WorkedDayPastel
        else -> Color.White
    }
    val bgColor by animateColorAsState(
        targetValue = targetBgColor,
        animationSpec = motionTween(animationsEnabled, MotionTokens.FAST_MS),
        label = "day_cell_bg",
    )
    val contentColor = when {
        !isCurrentMonth -> Color(0xFF9CA3AF).copy(alpha = 0.4f)
        shift != null -> contrastTextColor(targetBgColor)
        workedHours != null -> WorkedDayInk
        else -> Color(0xFF374151)
    }
    val hoursUnit = stringResource(R.string.day_hours_short_unit)

    Box(
        modifier = modifier
            .background(bgColor)
            .border(
                width = when {
                    isToday && isCurrentMonth -> 1.8.dp
                    isPayday && isCurrentMonth -> 1.6.dp
                    else -> 0.4.dp
                },
                color = when {
                    isToday && isCurrentMonth -> TodayRed
                    isPayday && isCurrentMonth -> BrandPrimary
                    else -> Color(0xFFDDE0E4)
                },
            )
            .clickable(enabled = isCurrentMonth, onClick = onClick),
    ) {
        // Day number top-right (distinct pill on Today, subtle emerald pill on Payday)
        if (isToday && isCurrentMonth) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 2.dp, end = 2.dp)
                    .background(TodayRed, CircleShape)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = dayNumber.toString(),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                )
            }
        } else {
            Text(
                text = dayNumber.toString(),
                fontSize = 11.sp,
                fontWeight = if (isPayday && isCurrentMonth) FontWeight.ExtraBold else FontWeight.Medium,
                color = if (isPayday && isCurrentMonth) BrandPrimary else contentColor,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 4.dp),
            )
        }

        // Payday indicator bar at bottom center so Today + Payday both stand out clearly
        if (isPayday && isCurrentMonth) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp)
                    .background(BrandPrimary, RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 0.5.dp),
            ) {
                Text(
                    text = stringResource(R.string.payday_cell_badge),
                    fontSize = 7.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    lineHeight = 8.sp,
                )
            }
        }

        // Subtle corner badges top-left (holiday star, bell, photo, bonus +)
        if (isCurrentMonth && (isHoliday || hasReminder || hasPhoto || hasBonus)) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 4.dp, start = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(1.5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isHoliday) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = stringResource(R.string.cd_holiday_indicator),
                        tint = HolidayAccent,
                        modifier = Modifier.size(9.dp),
                    )
                }
                if (hasReminder) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = stringResource(R.string.cd_reminder_indicator),
                        tint = contentColor.copy(alpha = 0.8f),
                        modifier = Modifier.size(9.dp),
                    )
                }
                if (hasPhoto) {
                    Icon(
                        imageVector = Icons.Rounded.PhotoCamera,
                        contentDescription = stringResource(R.string.cd_photo_indicator),
                        tint = contentColor.copy(alpha = 0.8f),
                        modifier = Modifier.size(9.dp),
                    )
                }
                if (hasBonus) {
                    Text(
                        text = "+",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (shift != null || workedHours != null) contentColor else BrandPrimary,
                        lineHeight = 9.sp,
                    )
                }
            }
        }

        // Centered content: readable icon + localized word OR actual worked hours
        when {
            shift != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 6.dp, start = 2.dp, end = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Icon(
                        imageVector = shiftIconVector(shift.iconName),
                        contentDescription = shift.localizedName(),
                        tint = contentColor.copy(alpha = 0.9f),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (workedHours != null) {
                            "${formatHoursCompact(workedHours)}$hoursUnit"
                        } else {
                            shift.compactLabel()
                        },
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            workedHours != null -> {
                Text(
                    text = "${formatHoursCompact(workedHours)}$hoursUnit",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 6.dp, start = 2.dp, end = 2.dp),
                )
            }
        }

        // Animated charcoal selection scrim for Edit Mode range
        val scrimColor by animateColorAsState(
            targetValue = if (isSelectedInRange) EditRangeScrim else Color.Transparent,
            animationSpec = motionTween(animationsEnabled, MotionTokens.FAST_MS),
            label = "day_range_scrim",
        )
        if (scrimColor.alpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor),
            )
        }
    }
}

@Composable
private fun ShifterFillPaletteBar(
    shifts: List<ShiftTypeEntity>,
    selected: FillSelection,
    onSelect: (FillSelection) -> Unit,
    onCollapse: () -> Unit,
) {
    val hoursUnit = stringResource(R.string.day_hours_short_unit)
    Surface(
        color = Color.White,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Red downward collapse arrow on far left
                Box(
                    modifier = Modifier
                        .width(48.dp)
                        .fillMaxHeight()
                        .background(Color(0xFFF3F4F6))
                        .clickable(onClick = onCollapse)
                        .testTag("fill_collapse_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.action_close),
                        tint = BrandTertiary,
                        modifier = Modifier.size(28.dp),
                    )
                }

                // Horizontally scrollable Erase + quick hours + status tiles (no letter codes)
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    // Erase tile
                    val eraseSelected = selected is FillSelection.Erase
                    FillStripTile(
                        label = stringResource(R.string.edit_erase_short),
                        icon = null,
                        bgColor = Color.White,
                        textColor = if (eraseSelected) BrandTertiary else Color(0xFF374151),
                        selected = eraseSelected,
                        widthDp = 56,
                        onClick = { onSelect(FillSelection.Erase) },
                    )

                    // Quick worked-hour tiles
                    listOf(8.0, 10.0, 12.0).forEach { hrs ->
                        val isHrsSelected = selected is FillSelection.Hours && selected.hours == hrs
                        FillStripTile(
                            label = "${formatHoursCompact(hrs)} $hoursUnit",
                            icon = null,
                            bgColor = WorkedDayPastel,
                            textColor = WorkedDayInk,
                            selected = isHrsSelected,
                            widthDp = 56,
                            onClick = { onSelect(FillSelection.Hours(hrs)) },
                        )
                    }

                    // Status tiles with icon + readable localized word
                    shifts.forEach { shift ->
                        val bg = Color(shift.colorHex)
                        val isStatusSelected = selected is FillSelection.Status && selected.shiftTypeId == shift.id
                        FillStripTile(
                            label = shift.compactLabel(),
                            icon = shiftIconVector(shift.iconName),
                            bgColor = bg,
                            textColor = contrastTextColor(bg),
                            selected = isStatusSelected,
                            widthDp = 68,
                            onClick = { onSelect(FillSelection.Status(shift.id)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FillStripTile(
    label: String,
    icon: ImageVector?,
    bgColor: Color,
    textColor: Color,
    selected: Boolean,
    widthDp: Int,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .width(widthDp.dp)
            .fillMaxHeight()
            .background(bgColor)
            .then(
                if (selected) Modifier.border(2.2.dp, BrandTertiary)
                else Modifier.border(0.4.dp, Color(0xFFE5E7EB))
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Canvas(
                modifier = Modifier
                    .width(14.dp)
                    .height(7.dp)
                    .align(Alignment.TopCenter),
            ) {
                val path = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(size.width, 0f)
                    lineTo(size.width / 2f, size.height)
                    close()
                }
                drawPath(path, color = BrandTertiary)
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(horizontal = 3.dp),
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = textColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun EditRangeModalDialog(
    startDate: LocalDate,
    endDate: LocalDate,
    shifts: List<ShiftTypeEntity>,
    copiedCount: Int,
    onDismiss: () -> Unit,
    onSelectFullMonth: () -> Unit,
    onAssignShift: (Long?) -> Unit,
    onAssignHours: (Double) -> Unit,
    onMonFriMorning: () -> Unit,
    onTwoTwo: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onPaste: () -> Unit,
    onRepeat: () -> Unit,
    onErase: () -> Unit,
    onOpenGoogleCalendar: () -> Unit,
) {
    var customHoursText by remember { mutableStateOf("") }
    val hoursUnit = stringResource(R.string.day_hours_short_unit)
    val fmt = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy") }
    val locale = remember { Locale.getDefault() }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color.White,
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Bold crimson-red header with FROM / TO dates (Frames 01:07–01:09)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BrandTertiary)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.edit_from),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                        Spacer(Modifier.height(4.dp))
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = startDate.format(fmt),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.edit_to),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White.copy(alpha = 0.85f),
                        )
                        Spacer(Modifier.height(4.dp))
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = endDate.format(fmt),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF111827),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Section 1: Assign worked hours or status
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.edit_assign_hours).uppercase(locale),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF374151),
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(4.0, 8.0, 10.0, 12.0).forEach { hrs ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(WorkedDayPastel)
                                        .border(0.6.dp, Color(0x22000000), RoundedCornerShape(8.dp))
                                        .clickable { onAssignHours(hrs) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "${formatHoursCompact(hrs)} $hoursUnit",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = WorkedDayInk,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = customHoursText,
                                onValueChange = { customHoursText = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                                placeholder = { Text(stringResource(R.string.day_worked_hours_hint), fontSize = 12.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = {
                                    val hrs = customHoursText.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 }
                                    if (hrs != null) onAssignHours(hrs)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.height(48.dp),
                            ) {
                                Text(stringResource(R.string.action_ok), fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = stringResource(R.string.day_status_label).uppercase(locale),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF374151),
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            shifts.forEach { shift ->
                                val bg = Color(shift.colorHex)
                                val onBg = contrastTextColor(bg)
                                Column(
                                    modifier = Modifier
                                        .width(70.dp)
                                        .height(52.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(bg)
                                        .border(0.6.dp, Color(0x22000000), RoundedCornerShape(8.dp))
                                        .clickable { onAssignShift(shift.id) }
                                        .padding(horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Icon(
                                        imageVector = shiftIconVector(shift.iconName),
                                        contentDescription = shift.localizedName(),
                                        tint = onBg,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = shift.compactLabel(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = onBg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    // Section 2: Quick templates / repeat
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.edit_repeat_section).uppercase(locale),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF374151),
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = onMonFriMorning,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(stringResource(R.string.edit_template_mon_fri), fontSize = 11.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onTwoTwo,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(stringResource(R.string.edit_template_2_2), fontSize = 11.sp, maxLines = 1)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = onRepeat,
                                enabled = copiedCount > 0,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(stringResource(R.string.edit_repeat_pattern), fontSize = 11.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onSelectFullMonth,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(stringResource(R.string.tab_month), fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }

                    // Section 3: Cut / Copy / Paste / Erase
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.edit_actions_section).uppercase(locale),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF374151),
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(
                                onClick = onCut,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Text(stringResource(R.string.action_cut).uppercase(locale), fontSize = 10.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onCopy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Text(stringResource(R.string.action_copy).uppercase(locale), fontSize = 10.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onPaste,
                                enabled = copiedCount > 0,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(20.dp),
                            ) {
                                Text(stringResource(R.string.action_paste).uppercase(locale), fontSize = 10.sp, maxLines = 1)
                            }
                        }
                        OutlinedButton(
                            onClick = onErase,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                        ) {
                            Text(stringResource(R.string.action_clear).uppercase(locale), fontSize = 11.sp)
                        }
                    }

                    // Teal Google Calendar Sync Button (Frame 01:07)
                    Button(
                        onClick = onOpenGoogleCalendar,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.menu_google_calendar).uppercase(locale),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomTextTab(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        shape = RoundedCornerShape(0.dp),
        modifier = modifier,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            color = Color(0xFF1F2937),
            maxLines = 1,
        )
    }
}
