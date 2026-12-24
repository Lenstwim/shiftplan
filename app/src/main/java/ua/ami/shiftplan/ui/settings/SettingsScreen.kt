package ua.ami.shiftplan.ui.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CurrencyExchange
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TableView
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ua.ami.shiftplan.AppContainer
import ua.ami.shiftplan.BuildConfig
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.backup.ShifterImportPlan
import ua.ami.shiftplan.data.prefs.HolidayRateScope
import ua.ami.shiftplan.data.prefs.RateMode
import ua.ami.shiftplan.data.update.UpdateTrust
import ua.ami.shiftplan.platform.CsvExporter
import ua.ami.shiftplan.platform.PdfExporter
import ua.ami.shiftplan.ui.components.ACycleEasterEggOverlay
import ua.ami.shiftplan.ui.components.CollapsibleSectionCard
import ua.ami.shiftplan.ui.components.shiftDisplayName
import ua.ami.shiftplan.ui.device.DeviceNewsSettingsCard
import ua.ami.shiftplan.widget.ShiftPlanWidgetProvider
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    container: AppContainer,
    displayedMonth: YearMonth,
    onBack: () -> Unit,
    onOpenCalendarSync: () -> Unit,
    onOpenNewsInbox: () -> Unit = {},
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settingsStore.settingsFlow.collectAsStateWithLifecycle(initialValue = null)
    val extrasState by container.extrasStore.stateFlow.collectAsStateWithLifecycle(initialValue = null)
    val updatePrefs by container.updateManager.prefsFlow.collectAsStateWithLifecycle(initialValue = null)
    val deviceState by container.deviceStore.stateFlow.collectAsStateWithLifecycle(
        initialValue = ua.ami.shiftplan.data.device.DeviceState()
    )
    LaunchedEffect(Unit) {
        container.updateManager.getOrCreateLocalDeviceId()
    }
    val currentSettings = settings ?: return

    // All Settings categories collapsed by default; survive rotation via rememberSaveable
    var expLang by rememberSaveable { mutableStateOf(false) }
    var expSalary by rememberSaveable { mutableStateOf(false) }
    var expCurrency by rememberSaveable { mutableStateOf(false) }
    var expHolidays by rememberSaveable { mutableStateOf(false) }
    var expTools by rememberSaveable { mutableStateOf(false) }
    var expAlarm by rememberSaveable { mutableStateOf(false) }
    var expDeductions by rememberSaveable { mutableStateOf(false) }
    var expHourlyRates by rememberSaveable { mutableStateOf(false) }
    var expCloudBackup by rememberSaveable { mutableStateOf(false) }
    var expWeather by rememberSaveable { mutableStateOf(false) }
    var expNews by rememberSaveable { mutableStateOf(false) }
    var expUpdates by rememberSaveable { mutableStateOf(false) }

    // Unsaved inputs live above CollapsibleSectionCard so collapsing never drops them
    var baseRateText by rememberSaveable { mutableStateOf("") }
    var weekendValueText by rememberSaveable { mutableStateOf("") }
    var holidayValueText by rememberSaveable { mutableStateOf("") }
    var taxPercentText by rememberSaveable { mutableStateOf("") }
    var taxFixedText by rememberSaveable { mutableStateOf("") }
    var taxCreditText by rememberSaveable { mutableStateOf("") }
    var paydayDayText by rememberSaveable { mutableStateOf("") }
    var paydayShiftWorkday by rememberSaveable { mutableStateOf(true) }
    var initializedPayday by rememberSaveable { mutableStateOf(false) }

    var rateUahText by rememberSaveable { mutableStateOf("") }
    var rateUsdText by rememberSaveable { mutableStateOf("") }
    var rateEurText by rememberSaveable { mutableStateOf("") }
    var ratePlnText by rememberSaveable { mutableStateOf("") }
    var isRefreshingRates by remember { mutableStateOf(false) }

    var isParsingShifter by remember { mutableStateOf(false) }
    var isApplyingShifter by remember { mutableStateOf(false) }
    var shifterPlan by remember { mutableStateOf<ShifterImportPlan?>(null) }
    var shifterError by remember { mutableStateOf<String?>(null) }

    // 7 consecutive taps (<=600ms apart) on author caption -> Easter egg
    var showEasterEgg by remember { mutableStateOf(false) }
    var authorTapCount by remember { mutableIntStateOf(0) }
    var lastAuthorTapMs by remember { mutableLongStateOf(0L) }

    var initializedSettingsFields by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(
        currentSettings.baseHourlyRateCzk,
        currentSettings.weekendRateValue,
        currentSettings.holidayRateValue,
        currentSettings.taxPercent,
        currentSettings.taxFixedMonthlyCzk,
        currentSettings.taxCreditMonthlyCzk,
    ) {
        if (!initializedSettingsFields) {
            baseRateText = fmtDouble(currentSettings.baseHourlyRateCzk)
            weekendValueText = fmtDouble(currentSettings.weekendRateValue)
            holidayValueText = fmtDouble(currentSettings.holidayRateValue)
            taxPercentText = fmtDouble(currentSettings.taxPercent)
            taxFixedText = fmtDouble(currentSettings.taxFixedMonthlyCzk)
            taxCreditText = fmtDouble(currentSettings.taxCreditMonthlyCzk)
            initializedSettingsFields = true
        }
    }
    LaunchedEffect(
        currentSettings.rateUah,
        currentSettings.rateUsd,
        currentSettings.rateEur,
        currentSettings.ratePln,
    ) {
        rateUahText = fmtRate(currentSettings.rateUah)
        rateUsdText = fmtRate(currentSettings.rateUsd)
        rateEurText = fmtRate(currentSettings.rateEur)
        ratePlnText = fmtRate(currentSettings.ratePln)
    }
    LaunchedEffect(extrasState?.payday) {
        val pd = extrasState?.payday ?: return@LaunchedEffect
        if (!initializedPayday) {
            paydayDayText = pd.dayOfMonth?.toString().orEmpty()
            paydayShiftWorkday = pd.shiftToPrevWorkday
            initializedPayday = true
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                container.backupManager.exportToZip(uri)
                    .onSuccess {
                        Toast.makeText(context, R.string.backup_export_success, Toast.LENGTH_SHORT).show()
                    }
                    .onFailure { err ->
                        Toast.makeText(
                            context,
                            context.getString(R.string.backup_error, err.message ?: ""),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                container.backupManager.importFromZip(uri)
                    .onSuccess { res ->
                        Toast.makeText(
                            context,
                            context.getString(R.string.backup_import_success, res.shiftsCount, res.daysCount),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                    .onFailure { err ->
                        Toast.makeText(
                            context,
                            context.getString(R.string.backup_error, err.message ?: ""),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
            }
        }
    }

    val importShifterLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                isParsingShifter = true
                container.backupManager.prepareShifterImport(
                    sourceUri = uri,
                    shiftNameProvider = { shift -> shift.shiftDisplayName(context) },
                )
                    .onSuccess { plan ->
                        shifterPlan = plan
                    }
                    .onFailure { err ->
                        shifterError = shifterErrorMessage(context, err)
                    }
                isParsingShifter = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), color = androidx.compose.ui.graphics.Color.White) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                            tint = androidx.compose.ui.graphics.Color.White,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = ua.ami.shiftplan.ui.theme.HeaderSlate,
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Language section
            CollapsibleSectionCard(
                icon = Icons.Rounded.Language,
                title = stringResource(R.string.settings_language),
                expanded = expLang,
                onToggle = { expLang = !expLang },
                headerTestTag = "settings_section_language",
            ) {
                val langs = listOf(
                    "auto" to R.string.lang_auto,
                    "uk" to R.string.lang_uk,
                    "ru" to R.string.lang_ru,
                    "en" to R.string.lang_en,
                    "cs" to R.string.lang_cs,
                    "pl" to R.string.lang_pl,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    langs.forEach { (tag, labelRes) ->
                        FilterChip(
                            selected = currentSettings.languageTag == tag,
                            onClick = {
                                scope.launch {
                                    container.settingsStore.update { it.copy(languageTag = tag) }
                                    val localeTag = resolveEffectiveLocaleTag(tag)
                                    AppCompatDelegate.setApplicationLocales(
                                        LocaleListCompat.forLanguageTags(localeTag)
                                    )
                                }
                            },
                            label = { Text(stringResource(labelRes)) },
                            modifier = Modifier.height(48.dp),
                        )
                    }
                }
            }

            // 2. Salary & taxes
            CollapsibleSectionCard(
                icon = Icons.Rounded.Payments,
                title = stringResource(R.string.settings_salary_section),
                expanded = expSalary,
                onToggle = { expSalary = !expSalary },
                headerTestTag = "settings_section_salary",
            ) {
                OutlinedTextField(
                    value = baseRateText,
                    onValueChange = { baseRateText = filterDecimal(it) },
                    label = { Text(stringResource(R.string.settings_base_rate)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Weekend rate
                Text(stringResource(R.string.settings_weekend_rate), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = currentSettings.weekendRateMode == RateMode.MULTIPLIER,
                        onClick = {
                            scope.launch {
                                container.settingsStore.update { it.copy(weekendRateMode = RateMode.MULTIPLIER) }
                            }
                        },
                        label = { Text(stringResource(R.string.settings_mode_multiplier)) },
                        modifier = Modifier.height(48.dp),
                    )
                    FilterChip(
                        selected = currentSettings.weekendRateMode == RateMode.FIXED,
                        onClick = {
                            scope.launch {
                                container.settingsStore.update { it.copy(weekendRateMode = RateMode.FIXED) }
                            }
                        },
                        label = { Text(stringResource(R.string.settings_mode_fixed)) },
                        modifier = Modifier.height(48.dp),
                    )
                }
                OutlinedTextField(
                    value = weekendValueText,
                    onValueChange = { weekendValueText = filterDecimal(it) },
                    label = {
                        Text(
                            stringResource(
                                if (currentSettings.weekendRateMode == RateMode.MULTIPLIER) R.string.settings_multiplier_value
                                else R.string.settings_fixed_value
                            )
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Holiday rate
                Text(stringResource(R.string.settings_holiday_rate), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = currentSettings.holidayRateMode == RateMode.MULTIPLIER,
                        onClick = {
                            scope.launch {
                                container.settingsStore.update { it.copy(holidayRateMode = RateMode.MULTIPLIER) }
                            }
                        },
                        label = { Text(stringResource(R.string.settings_mode_multiplier)) },
                        modifier = Modifier.height(48.dp),
                    )
                    FilterChip(
                        selected = currentSettings.holidayRateMode == RateMode.FIXED,
                        onClick = {
                            scope.launch {
                                container.settingsStore.update { it.copy(holidayRateMode = RateMode.FIXED) }
                            }
                        },
                        label = { Text(stringResource(R.string.settings_mode_fixed)) },
                        modifier = Modifier.height(48.dp),
                    )
                }
                OutlinedTextField(
                    value = holidayValueText,
                    onValueChange = { holidayValueText = filterDecimal(it) },
                    label = {
                        Text(
                            stringResource(
                                if (currentSettings.holidayRateMode == RateMode.MULTIPLIER) R.string.settings_multiplier_value
                                else R.string.settings_fixed_value
                            )
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(stringResource(R.string.settings_holiday_scope), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = currentSettings.holidayRateScope == HolidayRateScope.CZECH_ONLY,
                        onClick = {
                            scope.launch {
                                container.settingsStore.update { it.copy(holidayRateScope = HolidayRateScope.CZECH_ONLY) }
                            }
                        },
                        label = { Text(stringResource(R.string.settings_scope_czech)) },
                        modifier = Modifier.height(48.dp),
                    )
                    FilterChip(
                        selected = currentSettings.holidayRateScope == HolidayRateScope.ALL_ENABLED,
                        onClick = {
                            scope.launch {
                                container.settingsStore.update { it.copy(holidayRateScope = HolidayRateScope.ALL_ENABLED) }
                            }
                        },
                        label = { Text(stringResource(R.string.settings_scope_all)) },
                        modifier = Modifier.height(48.dp),
                    )
                }

                HorizontalDivider()

                OutlinedTextField(
                    value = taxPercentText,
                    onValueChange = { taxPercentText = filterDecimal(it) },
                    label = { Text(stringResource(R.string.settings_tax_percent)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = taxCreditText,
                    onValueChange = { taxCreditText = filterDecimal(it) },
                    label = { Text(stringResource(R.string.settings_tax_credit)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = taxFixedText,
                    onValueChange = { taxFixedText = filterDecimal(it) },
                    label = { Text(stringResource(R.string.settings_tax_fixed)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider()

                Text(stringResource(R.string.payday_section_title), style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = paydayDayText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }.take(2)
                        paydayDayText = digits
                    },
                    label = { Text(stringResource(R.string.payday_day_label)) },
                    placeholder = { Text(stringResource(R.string.payday_day_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("payday_day_input"),
                )
                SwitchRow(
                    label = stringResource(R.string.payday_shift_workday_label),
                    checked = paydayShiftWorkday,
                    onCheckedChange = { paydayShiftWorkday = it },
                )

                Button(
                    onClick = {
                        scope.launch {
                            container.settingsStore.update { cur ->
                                cur.copy(
                                    baseHourlyRateCzk = parseDouble(baseRateText, cur.baseHourlyRateCzk),
                                    weekendRateValue = parseDouble(weekendValueText, cur.weekendRateValue),
                                    holidayRateValue = parseDouble(holidayValueText, cur.holidayRateValue),
                                    taxPercent = parseDouble(taxPercentText, cur.taxPercent).coerceIn(0.0, 100.0),
                                    taxCreditMonthlyCzk = parseDouble(taxCreditText, cur.taxCreditMonthlyCzk),
                                    taxFixedMonthlyCzk = parseDouble(taxFixedText, cur.taxFixedMonthlyCzk),
                                )
                            }
                            val parsedDay = paydayDayText.toIntOrNull()?.takeIf { it in 1..31 }
                            container.extrasStore.updatePayday(parsedDay, paydayShiftWorkday)
                            if (parsedDay == null && paydayDayText.isNotBlank()) {
                                paydayDayText = ""
                            }
                            Toast.makeText(context, R.string.action_save, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.End)
                        .testTag("settings_save_salary_button"),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }

            // 3. Currencies & rates
            CollapsibleSectionCard(
                icon = Icons.Rounded.CurrencyExchange,
                title = stringResource(R.string.settings_currency_section),
                expanded = expCurrency,
                onToggle = { expCurrency = !expCurrency },
                headerTestTag = "settings_section_currency",
            ) {
                Text(stringResource(R.string.settings_show_currencies), style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CurrencyCheckItem("UAH", currentSettings.showUah) { v ->
                        scope.launch { container.settingsStore.update { it.copy(showUah = v) } }
                    }
                    CurrencyCheckItem("USD", currentSettings.showUsd) { v ->
                        scope.launch { container.settingsStore.update { it.copy(showUsd = v) } }
                    }
                    CurrencyCheckItem("EUR", currentSettings.showEur) { v ->
                        scope.launch { container.settingsStore.update { it.copy(showEur = v) } }
                    }
                    CurrencyCheckItem("PLN", currentSettings.showPln) { v ->
                        scope.launch { container.settingsStore.update { it.copy(showPln = v) } }
                    }
                }

                val statusText = when {
                    currentSettings.ratesLockedManually -> stringResource(R.string.settings_rates_manual)
                    currentSettings.ratesUpdatedAt.isNotBlank() ->
                        stringResource(R.string.settings_rates_updated, currentSettings.ratesUpdatedAt)
                    else -> stringResource(R.string.settings_rates_default)
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Button(
                    onClick = {
                        scope.launch {
                            isRefreshingRates = true
                            container.currencyRepository.refreshRates()
                                .onSuccess { res ->
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.settings_rates_success, res.source),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                                .onFailure {
                                    Toast.makeText(context, R.string.settings_rates_error, Toast.LENGTH_SHORT).show()
                                }
                            isRefreshingRates = false
                        }
                    },
                    enabled = !isRefreshingRates,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isRefreshingRates) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_rates_refreshing))
                    } else {
                        Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_rates_refresh))
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = rateUahText,
                        onValueChange = { rateUahText = filterDecimal(it) },
                        label = { Text(stringResource(R.string.settings_rate_label, "UAH")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = rateUsdText,
                        onValueChange = { rateUsdText = filterDecimal(it) },
                        label = { Text(stringResource(R.string.settings_rate_label, "USD")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = rateEurText,
                        onValueChange = { rateEurText = filterDecimal(it) },
                        label = { Text(stringResource(R.string.settings_rate_label, "EUR")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = ratePlnText,
                        onValueChange = { ratePlnText = filterDecimal(it) },
                        label = { Text(stringResource(R.string.settings_rate_label, "PLN")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.settings_rates_lock), style = MaterialTheme.typography.bodyLarge)
                    Switch(
                        checked = currentSettings.ratesLockedManually,
                        onCheckedChange = { locked ->
                            scope.launch {
                                container.settingsStore.update { it.copy(ratesLockedManually = locked) }
                            }
                        },
                    )
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            container.settingsStore.update { cur ->
                                cur.copy(
                                    rateUah = parseDouble(rateUahText, cur.rateUah),
                                    rateUsd = parseDouble(rateUsdText, cur.rateUsd),
                                    rateEur = parseDouble(rateEurText, cur.rateEur),
                                    ratePln = parseDouble(ratePlnText, cur.ratePln),
                                    ratesLockedManually = true,
                                    ratesUpdatedAt = LocalDate.now().toString(),
                                )
                            }
                            Toast.makeText(context, R.string.action_save, Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.settings_rates_save_manual))
                }
            }

            // 4. Holidays toggles
            CollapsibleSectionCard(
                icon = Icons.Rounded.Star,
                title = stringResource(R.string.settings_holidays_section),
                expanded = expHolidays,
                onToggle = { expHolidays = !expHolidays },
                headerTestTag = "settings_section_holidays",
            ) {
                SwitchRow(
                    label = stringResource(R.string.settings_holiday_cz),
                    checked = currentSettings.enableCzechHolidays,
                    onCheckedChange = { v ->
                        scope.launch { container.settingsStore.update { it.copy(enableCzechHolidays = v) } }
                    },
                )
                SwitchRow(
                    label = stringResource(R.string.settings_holiday_ua),
                    checked = currentSettings.enableUkrainianHolidays,
                    onCheckedChange = { v ->
                        scope.launch { container.settingsStore.update { it.copy(enableUkrainianHolidays = v) } }
                    },
                )
                SwitchRow(
                    label = stringResource(R.string.settings_holiday_church),
                    checked = currentSettings.enableChurchHolidays,
                    onCheckedChange = { v ->
                        scope.launch { container.settingsStore.update { it.copy(enableChurchHolidays = v) } }
                    },
                )
            }

            // 5. Export, Sync, Backup tools
            CollapsibleSectionCard(
                icon = Icons.Rounded.Archive,
                title = stringResource(R.string.settings_tools_section),
                expanded = expTools,
                onToggle = { expTools = !expTools },
                headerTestTag = "settings_section_tools",
            ) {
                ToolRow(
                    icon = Icons.Rounded.PictureAsPdf,
                    label = stringResource(R.string.settings_export_pdf),
                    onClick = {
                        scope.launch {
                            runCatching {
                                val entries = container.repository.getEntriesInRange(
                                    displayedMonth.atDay(1),
                                    displayedMonth.atEndOfMonth(),
                                )
                                val shifts = container.repository.getShiftTypes()
                                val bonus = container.repository.getAllMonthlyBonuses()
                                    .firstOrNull { it.yearMonth == displayedMonth.toString() }
                                val file = PdfExporter.exportMonthPdf(
                                    context = context,
                                    yearMonth = displayedMonth,
                                    entries = entries,
                                    shifts = shifts,
                                    monthlyBonus = bonus,
                                    settings = currentSettings,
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
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ToolRow(
                    icon = Icons.Rounded.TableView,
                    label = stringResource(R.string.extras_export_csv),
                    onClick = {
                        scope.launch {
                            runCatching {
                                val start = displayedMonth.atDay(1)
                                val end = displayedMonth.atEndOfMonth()
                                val entries = container.repository.getEntriesInRange(start, end)
                                val shifts = container.repository.getShiftTypes()
                                val bonuses = container.repository.getAllMonthlyBonuses()
                                val extras = container.extrasStore.getState()
                                val file = CsvExporter.exportPeriodCsv(
                                    context = context,
                                    start = start,
                                    end = end,
                                    entries = entries,
                                    shifts = shifts,
                                    monthlyBonuses = bonuses,
                                    settings = currentSettings,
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
                    },
                    modifier = Modifier.testTag("settings_export_csv"),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ToolRow(
                    icon = Icons.Rounded.CalendarMonth,
                    label = stringResource(R.string.settings_google_calendar),
                    onClick = onOpenCalendarSync,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ToolRow(
                    icon = Icons.Rounded.Archive,
                    label = stringResource(R.string.settings_backup_export),
                    onClick = {
                        exportBackupLauncher.launch("ShiftPlan_backup_${LocalDate.now()}.zip")
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ToolRow(
                    icon = Icons.Rounded.Restore,
                    label = stringResource(R.string.settings_backup_import),
                    onClick = {
                        importBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ToolRow(
                    icon = Icons.Rounded.FileDownload,
                    label = stringResource(R.string.settings_shifter_import),
                    onClick = {
                        importShifterLauncher.launch(
                            arrayOf(
                                "application/octet-stream",
                                "application/x-sqlite3",
                                "application/vnd.sqlite3",
                                "*/*",
                            )
                        )
                    },
                    modifier = Modifier.testTag("settings_import_shifter"),
                )
            }

            // 5b. Smart auto-alarms by shift type
            AutoAlarmSettingsCard(
                container = container,
                expanded = expAlarm,
                onToggle = { expAlarm = !expAlarm },
            )

            // 5c. Extra deductions, monthly hours norm & vacation allowance
            DeductionsAndNormsCard(
                container = container,
                expanded = expDeductions,
                onToggle = { expDeductions = !expDeductions },
            )

            // 5d. Hourly exchange rates auto-sync
            HourlyRatesSyncCard(
                container = container,
                expanded = expHourlyRates,
                onToggle = { expHourlyRates = !expHourlyRates },
            )

            // 5e. Cloud / encrypted folder auto-backup
            CloudBackupCard(
                container = container,
                expanded = expCloudBackup,
                onToggle = { expCloudBackup = !expCloudBackup },
            )

            // 5f. Weather forecast on shifts & widget
            WeatherSettingsCard(
                container = container,
                expanded = expWeather,
                onToggle = { expWeather = !expWeather },
            )

            // 5g. News & device registration (consent + UUID copy + delete my data)
            DeviceNewsSettingsCard(
                container = container,
                expanded = expNews,
                onToggle = { expNews = !expNews },
                onOpenInbox = onOpenNewsInbox,
            )

            // 6. Remote delta updates (GitHub Releases)
            CollapsibleSectionCard(
                icon = Icons.Rounded.SystemUpdate,
                title = stringResource(R.string.settings_updates_section),
                expanded = expUpdates,
                onToggle = { expUpdates = !expUpdates },
                headerTestTag = "settings_section_updates",
            ) {
                Text(
                    text = stringResource(
                        R.string.settings_current_version,
                        BuildConfig.VERSION_NAME,
                        BuildConfig.VERSION_CODE,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                ToolRow(
                    icon = Icons.Rounded.SystemUpdate,
                    label = stringResource(R.string.settings_check_updates),
                    onClick = {
                        container.updateManager.checkForUpdates(isManual = true)
                    },
                    modifier = Modifier.testTag("settings_check_updates"),
                )
                val snoozedUntil = updatePrefs?.snoozedUntilMillis ?: 0L
                val isSnoozed = snoozedUntil > System.currentTimeMillis()
                if (isSnoozed) {
                    val formattedUntil = remember(snoozedUntil) {
                        java.time.Instant.ofEpochMilli(snoozedUntil)
                            .atZone(java.time.ZoneId.systemDefault())
                            .format(java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm"))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.settings_update_snoozed_until, formattedUntil),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { container.updateManager.clearSnooze() },
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("settings_clear_update_snooze"),
                        ) {
                            Text(stringResource(R.string.settings_update_snooze_reset))
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 10.dp)
                        .testTag("settings_update_source_locked"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_update_source_locked_title),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = stringResource(
                                if (UpdateTrust.isPublicKeyConfigured()) R.string.settings_update_security_active
                                else R.string.settings_update_security_pending_key,
                                UpdateTrust.OFFICIAL_REPO,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val updateDeviceId = deviceState.deviceUuid.ifBlank { updatePrefs?.localDeviceId.orEmpty() }
                if (updateDeviceId.isNotBlank()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_update_device_id_title),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = updateDeviceId,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(R.string.settings_update_device_id_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                )
                            }
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                                        as android.content.ClipboardManager
                                    cm.setPrimaryClip(
                                        android.content.ClipData.newPlainText("ShiftPlan Device ID", updateDeviceId)
                                    )
                                    Toast.makeText(context, R.string.device_uuid_copied, Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.testTag("copy_update_device_id_btn"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = stringResource(R.string.device_uuid_copy),
                                )
                            }
                        }
                    }
                }
            }

            // Subtle Authors footer block outside collapsible categories (7 taps -> Easter egg)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.about_section_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.about_authors_caption),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clickable {
                            if (showEasterEgg) return@clickable
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastAuthorTapMs <= 600L) {
                                authorTapCount += 1
                            } else {
                                authorTapCount = 1
                            }
                            lastAuthorTapMs = now
                            if (authorTapCount >= 7) {
                                authorTapCount = 0
                                showEasterEgg = true
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("settings_authors_caption"),
                )
            }
        }
    }

    if (showEasterEgg) {
        ACycleEasterEggOverlay(onDismiss = { showEasterEgg = false })
    }

    if (isParsingShifter) {
        ShifterProgressDialog(message = stringResource(R.string.shifter_import_parsing))
    }

    shifterPlan?.let { plan ->
        ShifterImportDialog(
            plan = plan,
            isApplying = isApplyingShifter,
            onDismiss = {
                if (!isApplyingShifter) shifterPlan = null
            },
            onConfirm = { resolutions ->
                scope.launch {
                    isApplyingShifter = true
                    container.backupManager.applyShifterImport(plan, resolutions)
                        .onSuccess { result ->
                            shifterPlan = null
                            Toast.makeText(
                                context,
                                context.getString(
                                    R.string.shifter_import_done,
                                    result.addedCount,
                                    result.updatedCount,
                                    result.keptCount,
                                ),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                        .onFailure { err ->
                            shifterPlan = null
                            shifterError = shifterErrorMessage(context, err)
                        }
                    isApplyingShifter = false
                }
            },
        )
    }

    shifterError?.let { msg ->
        ShifterErrorDialog(
            message = msg,
            onDismiss = { shifterError = null },
        )
    }
}

@Composable
private fun CurrencyCheckItem(
    code: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .height(48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(end = 6.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(code, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ToolRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
    }
}

fun resolveEffectiveLocaleTag(languageTag: String): String {
    if (languageTag != "auto") return languageTag
    val sys = Locale.getDefault().language.lowercase(Locale.ROOT)
    return if (sys in setOf("uk", "ru", "en", "cs", "pl")) sys else "uk"
}

private fun filterDecimal(raw: String): String = raw.filter { it.isDigit() || it == '.' || it == ',' }

private fun parseDouble(text: String, fallback: Double): Double =
    text.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: fallback

private fun fmtDouble(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else String.format(Locale.US, "%.2f", value)

private fun fmtRate(value: Double): String = String.format(Locale.US, "%.4f", value)
