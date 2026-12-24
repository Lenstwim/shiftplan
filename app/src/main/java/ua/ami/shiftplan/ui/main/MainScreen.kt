package ua.ami.shiftplan.ui.main

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ua.ami.shiftplan.AppContainer
import ua.ami.shiftplan.MainActivity
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.device.DeviceState
import ua.ami.shiftplan.data.prefs.ExtrasState
import ua.ami.shiftplan.data.update.UpdateUiState
import ua.ami.shiftplan.platform.AutoAlarmScheduler
import ua.ami.shiftplan.platform.CalendarAutoSyncWorker
import ua.ami.shiftplan.platform.CsvExporter
import ua.ami.shiftplan.platform.PdfExporter
import ua.ami.shiftplan.ui.components.MotionTokens
import ua.ami.shiftplan.ui.components.motionTween
import ua.ami.shiftplan.ui.components.rememberAnimationsEnabled
import ua.ami.shiftplan.ui.day.DayDetailsSheet
import ua.ami.shiftplan.ui.device.DeviceConsentDialog
import ua.ami.shiftplan.ui.device.NewsInboxDialog
import ua.ami.shiftplan.widget.ShiftPlanWidgetProvider
import ua.ami.shiftplan.ui.month.MonthTab
import ua.ami.shiftplan.ui.month.MonthViewModel
import ua.ami.shiftplan.ui.overview.OverviewScreen
import ua.ami.shiftplan.ui.settings.SettingsScreen
import ua.ami.shiftplan.ui.stats.StatsScreen
import ua.ami.shiftplan.ui.stats.StatsViewModel
import ua.ami.shiftplan.ui.sync.CalendarSyncSheet
import ua.ami.shiftplan.ui.theme.BrandPrimary
import ua.ami.shiftplan.ui.theme.BrandTertiary
import ua.ami.shiftplan.ui.theme.HeaderSlate
import ua.ami.shiftplan.ui.update.UpdateHostDialog
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

private enum class MainTab {
    MONTH,
    STATS,
    OVERVIEW,
}

@Composable
fun MainScreen(container: AppContainer) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val animationsEnabled = rememberAnimationsEnabled()
    val extrasState by container.extrasStore.stateFlow.collectAsStateWithLifecycle(initialValue = ExtrasState())
    val deviceState by container.deviceStore.stateFlow.collectAsStateWithLifecycle(initialValue = DeviceState())
    val monthViewModel: MonthViewModel = viewModel(
        factory = MonthViewModel.factory(
            repository = container.repository,
            settingsStore = container.settingsStore,
            onShiftsMutated = {
                if (extrasState.calendarAutoSync.enabled) {
                    CalendarAutoSyncWorker.enqueueDebounced(context)
                }
            },
        )
    )
    val statsViewModel: StatsViewModel = viewModel(
        factory = StatsViewModel.factory(container.repository, container.settingsStore)
    )

    val monthState by monthViewModel.dataState.collectAsStateWithLifecycle()
    val statsState by statsViewModel.uiState.collectAsStateWithLifecycle()
    val updateUiState by container.updateManager.uiState.collectAsStateWithLifecycle()
    val contentNotice by container.updateManager.contentNotice.collectAsStateWithLifecycle()
    val announcementBanner by container.updateManager.announcementBanner.collectAsStateWithLifecycle()
    val pendingShortcut by container.pendingShortcutAction.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    var currentTab by remember { mutableStateOf(MainTab.MONTH) }
    var displayedMonth by remember { mutableStateOf(YearMonth.now()) }
    var selectedDayForDetails by remember { mutableStateOf<LocalDate?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showCalendarSync by remember { mutableStateOf(false) }
    var showMenuDialog by remember { mutableStateOf(false) }
    var showNewsInbox by remember { mutableStateOf(false) }
    var consentCheckReady by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        container.updateManager.cleanupOldUpdates()
        container.updateManager.checkForUpdates(isManual = false)
        ua.ami.shiftplan.platform.HourlySyncScheduler.runIfDue(context, container)
        val ds = container.deviceStore.getState()
        if (ds.consentGranted) {
            container.deviceApiClient.syncInbox()
        }
        consentCheckReady = true
    }

    LaunchedEffect(statsState.allEntries, extrasState.autoAlarmEnabled, extrasState.autoAlarmRules) {
        if (statsState.allEntries.isNotEmpty()) {
            ShiftPlanWidgetProvider.requestUpdate(context)
            AutoAlarmScheduler.rescheduleAll(context, container)
        }
    }

    LaunchedEffect(pendingShortcut) {
        val action = pendingShortcut ?: return@LaunchedEffect
        when (action) {
            MainActivity.ACTION_SHORTCUT_TODAY -> {
                showSettings = false
                currentTab = MainTab.MONTH
                displayedMonth = YearMonth.now()
                selectedDayForDetails = LocalDate.now()
            }
            MainActivity.ACTION_SHORTCUT_ADD_SHIFT -> {
                showSettings = false
                currentTab = MainTab.MONTH
                displayedMonth = YearMonth.now()
                selectedDayForDetails = LocalDate.now()
            }
            MainActivity.ACTION_SHORTCUT_STATS -> {
                showSettings = false
                currentTab = MainTab.STATS
            }
        }
        container.pendingShortcutAction.value = null
    }

    LaunchedEffect(contentNotice) {
        val msg = contentNotice ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        container.updateManager.consumeContentNotice()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                container.updateManager.refreshInstallPermissionState()
                if (container.updateManager.uiState.value is UpdateUiState.Idle) {
                    container.updateManager.checkForUpdates(isManual = false)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val locale = remember { Locale.getDefault() }
    val monthTabLabel = remember(displayedMonth, locale) {
        displayedMonth.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).uppercase(locale)
    }

    fun exportCurrentMonthPdf() {
        scope.launch {
            runCatching {
                val entries = container.repository.getEntriesInRange(
                    displayedMonth.atDay(1),
                    displayedMonth.atEndOfMonth(),
                )
                val shifts = container.repository.getShiftTypes()
                val bonus = container.repository.getAllMonthlyBonuses()
                    .firstOrNull { it.yearMonth == displayedMonth.toString() }
                val settings = container.settingsStore.getSettings()
                val file = PdfExporter.exportMonthPdf(
                    context = context,
                    yearMonth = displayedMonth,
                    entries = entries,
                    shifts = shifts,
                    monthlyBonus = bonus,
                    settings = settings,
                    locale = Locale.getDefault(),
                )
                PdfExporter.sharePdf(context, file)
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    context.getString(R.string.pdf_export_error, err.message ?: ""),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    fun exportPeriodCsv(start: LocalDate, end: LocalDate) {
        scope.launch {
            runCatching {
                val entries = container.repository.getEntriesInRange(start, end)
                val shifts = container.repository.getShiftTypes()
                val bonuses = container.repository.getAllMonthlyBonuses()
                val settings = container.settingsStore.getSettings()
                val extras = container.extrasStore.getState()
                val file = CsvExporter.exportPeriodCsv(
                    context = context,
                    start = start,
                    end = end,
                    entries = entries,
                    shifts = shifts,
                    monthlyBonuses = bonuses,
                    settings = settings,
                    deductionRules = extras.deductions,
                    locale = Locale.getDefault(),
                )
                CsvExporter.shareCsv(context, file)
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    context.getString(R.string.csv_export_error, err.message ?: ""),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    if (showSettings) {
        SettingsScreen(
            container = container,
            displayedMonth = displayedMonth,
            onBack = { showSettings = false },
            onOpenCalendarSync = {
                showSettings = false
                showCalendarSync = true
            },
            onOpenNewsInbox = {
                showNewsInbox = true
            },
        )
    } else {
        Scaffold(
            topBar = {
                // Dark slate integrated TopBar + 3-Tab underline strip (Frame 00:00)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HeaderSlate)
                        .windowInsetsPadding(WindowInsets.statusBars),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_shiftplan_mark),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(6.dp)),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.app_name),
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )

                        // Share PDF icon
                        IconButton(
                            onClick = { exportCurrentMonthPdf() },
                            modifier = Modifier.testTag("top_share_pdf_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = stringResource(R.string.menu_pdf_export),
                                tint = Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        // Signature teal circular chevron menu button (Frame 00:00 top right)
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clickable { showMenuDialog = true }
                                .testTag("top_settings_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(BrandPrimary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.menu_title),
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    // 3 integrated uppercase tabs with thin emerald-teal underline
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                    ) {
                        val tabs = listOf(
                            MainTab.MONTH to monthTabLabel,
                            MainTab.STATS to stringResource(R.string.tab_stats).uppercase(locale),
                            MainTab.OVERVIEW to stringResource(R.string.tab_overview).uppercase(locale),
                        )
                        tabs.forEach { (tab, label) ->
                            val selected = currentTab == tab
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxSize()
                                    .clickable { currentTab = tab }
                                    .testTag("tab_${tab.name.lowercase()}"),
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.5.sp,
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.65f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.align(Alignment.Center),
                                )
                                if (selected) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(3.dp)
                                            .background(BrandPrimary)
                                            .align(Alignment.BottomCenter),
                                    )
                                }
                            }
                        }
                    }
                }
            },
            containerColor = Color.White,
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                val banner = announcementBanner?.takeIf {
                    it.isNotBlank() && it != extrasState.dismissedAnnouncement
                }
                if (banner != null) {
                    Surface(
                        color = BrandPrimary.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("remote_announcement_banner"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Campaign,
                                contentDescription = null,
                                tint = BrandPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = banner,
                                fontSize = 12.5.sp,
                                color = Color(0xFF1F2937),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = {
                                    scope.launch { container.extrasStore.dismissAnnouncement(banner) }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    tint = Color(0xFF4B5563),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        fadeIn(motionTween(animationsEnabled, MotionTokens.FAST_MS)) togetherWith
                            fadeOut(motionTween(animationsEnabled, MotionTokens.FAST_MS))
                    },
                    label = "main_tab_transition",
                ) { tab ->
                    when (tab) {
                        MainTab.MONTH -> MonthTab(
                            viewModel = monthViewModel,
                            displayedMonth = displayedMonth,
                            onDisplayedMonthChange = { displayedMonth = it },
                            onDayClick = { selectedDayForDetails = it },
                            onOpenCalendarSync = { showCalendarSync = true },
                            paydayConfig = extrasState.payday,
                        )
                        MainTab.STATS -> StatsScreen(
                            viewModel = statsViewModel,
                            extrasStore = container.extrasStore,
                            onExportCsv = { start, end -> exportPeriodCsv(start, end) },
                        )
                        MainTab.OVERVIEW -> OverviewScreen(
                            shifts = monthState.shifts,
                            entries = statsState.allEntries,
                            monthlyBonuses = statsState.monthlyBonuses,
                            settings = monthState.settings,
                            onMonthClick = { ym ->
                                displayedMonth = ym
                                currentTab = MainTab.MONTH
                            },
                        )
                    }
                }
            }
        }
    }

    // Sleek Shifter-style Menu dialog (Frame 02:23 — strictly no ads or PRO screens!)
    if (showMenuDialog) {
        ShifterMenuDialog(
            onDismiss = { showMenuDialog = false },
            onOpenSettings = {
                showMenuDialog = false
                showSettings = true
            },
            onExportPdf = {
                showMenuDialog = false
                exportCurrentMonthPdf()
            },
            onExportCsv = {
                showMenuDialog = false
                exportPeriodCsv(displayedMonth.atDay(1), displayedMonth.atEndOfMonth())
            },
            onOpenBackup = {
                showMenuDialog = false
                showSettings = true
            },
            onOpenCalendarSync = {
                showMenuDialog = false
                showCalendarSync = true
            },
        )
    }

    selectedDayForDetails?.let { date ->
        val existing = monthState.entriesByDate[date.toEpochDay()]
        val dayWeather = if (extrasState.weather.enabled) extrasState.weather.dailyForecasts[date.toString()] else null
        DayDetailsSheet(
            date = date,
            initialEntry = existing,
            shifts = monthState.shifts,
            settings = monthState.settings,
            weatherForecast = dayWeather,
            onDismiss = { selectedDayForDetails = null },
            onSave = { updated, carriedOverBaseRate ->
                scope.launch {
                    if (carriedOverBaseRate != null) {
                        container.settingsStore.update { it.copy(baseHourlyRateCzk = carriedOverBaseRate) }
                    }
                    container.repository.upsertEntry(updated)
                    AutoAlarmScheduler.rescheduleAll(context, container)
                    ShiftPlanWidgetProvider.requestUpdate(context)
                    if (extrasState.calendarAutoSync.enabled) {
                        CalendarAutoSyncWorker.enqueueDebounced(context)
                    }
                    if (extrasState.cloudBackup.enabled) {
                        container.cloudBackupManager.backupNow(force = false)
                    }
                    selectedDayForDetails = null
                }
            },
        )
    }

    if (showCalendarSync) {
        CalendarSyncSheet(
            yearMonth = displayedMonth,
            repository = container.repository,
            extrasStore = container.extrasStore,
            onDismiss = {
                showCalendarSync = false
                ShiftPlanWidgetProvider.requestUpdate(context)
            },
        )
    }

    if (consentCheckReady && !deviceState.consentDecided) {
        DeviceConsentDialog(
            onAccept = {
                scope.launch {
                    container.deviceApiClient.registerIfConsented()
                        .onSuccess {
                            container.deviceApiClient.syncInbox()
                        }
                        .onFailure {
                            container.deviceStore.update { it.copy(consentDecided = true, consentGranted = false) }
                        }
                }
            },
            onDecline = {
                scope.launch {
                    container.deviceStore.update { it.copy(consentDecided = true, consentGranted = false) }
                }
            },
        )
    }

    if (showNewsInbox) {
        NewsInboxDialog(
            messages = deviceState.messages,
            onDismiss = { showNewsInbox = false },
            onMarkRead = { msgId ->
                scope.launch { container.deviceApiClient.markRead(msgId) }
            },
            onCheckUpdate = {
                container.updateManager.checkForUpdates(isManual = true)
            },
        )
    }

    UpdateHostDialog(
        state = updateUiState,
        onStartUpdate = { forceFull ->
            val current = updateUiState
            if (current is UpdateUiState.Available && current.isPreview) {
                container.updateManager.dismissDialog()
                Toast.makeText(context, R.string.update_preview_clicked, Toast.LENGTH_LONG).show()
                return@UpdateHostDialog
            }
            val manifest = when (current) {
                is UpdateUiState.Available -> current.manifest
                is UpdateUiState.FallbackOffer -> current.manifest
                else -> null
            }
            if (manifest != null) {
                container.updateManager.startUpdate(manifest, forceFullApk = forceFull)
            }
        },
        onInstall = {
            val ready = updateUiState as? UpdateUiState.ReadyToInstall
            if (ready != null) {
                container.updateManager.launchInstaller(context, ready.apkFile)
            }
        },
        onOpenInstallPermission = {
            container.updateManager.openInstallPermissionSettings(context)
        },
        onSnooze = { versionCode, durationMillis ->
            val applied = container.updateManager.snooze(versionCode, durationMillis)
            val label = ua.ami.shiftplan.ui.update.formatSnoozeDuration(context, applied)
            Toast.makeText(
                context,
                context.getString(R.string.update_snooze_confirmed, label),
                Toast.LENGTH_SHORT,
            ).show()
        },
        onSkip = { versionCode ->
            container.updateManager.skipVersion(versionCode)
        },
        onDismiss = {
            container.updateManager.dismissDialog()
        },
        onOpenSourceConfig = null,
    )
}

@Composable
private fun ShifterMenuDialog(
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    onExportPdf: () -> Unit,
    onExportCsv: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenCalendarSync: () -> Unit,
) {
    val locale = remember { Locale.getDefault() }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = Color.White,
            shadowElevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Bold crimson-red MENU header matching Frame 02:23
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(BrandTertiary)
                        .padding(vertical = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.menu_title).uppercase(locale),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        letterSpacing = 0.8.sp,
                        textAlign = TextAlign.Center,
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MenuPillButton(
                        label = stringResource(R.string.menu_config).uppercase(locale),
                        onClick = onOpenSettings,
                        testTag = "menu_config_button",
                    )
                    MenuPillButton(
                        label = stringResource(R.string.menu_pdf_export).uppercase(locale),
                        onClick = onExportPdf,
                        testTag = "menu_pdf_button",
                    )
                    MenuPillButton(
                        label = stringResource(R.string.extras_export_csv).uppercase(locale),
                        onClick = onExportCsv,
                        testTag = "menu_csv_button",
                    )
                    MenuPillButton(
                        label = stringResource(R.string.menu_backup_zip).uppercase(locale),
                        onClick = onOpenBackup,
                        testTag = "menu_backup_button",
                    )
                    MenuPillButton(
                        label = stringResource(R.string.menu_google_calendar).uppercase(locale),
                        onClick = onOpenCalendarSync,
                        testTag = "menu_calendar_button",
                    )
                    Spacer(Modifier.height(2.dp))
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandPrimary),
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_close).uppercase(locale),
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
private fun MenuPillButton(
    label: String,
    onClick: () -> Unit,
    testTag: String,
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag(testTag),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF1F2937),
            maxLines = 1,
        )
    }
}
