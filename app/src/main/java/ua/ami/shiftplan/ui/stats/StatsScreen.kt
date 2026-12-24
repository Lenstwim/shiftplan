package ua.ami.shiftplan.ui.stats

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.prefs.ExtrasState
import ua.ami.shiftplan.data.prefs.ExtrasStore
import ua.ami.shiftplan.domain.ExtrasCalculator
import ua.ami.shiftplan.ui.components.CurrencyBadgesRow
import ua.ami.shiftplan.ui.components.MotionTokens
import ua.ami.shiftplan.ui.components.contrastTextColor
import ua.ami.shiftplan.ui.components.formatHours
import ua.ami.shiftplan.ui.components.formatMoney
import ua.ami.shiftplan.ui.components.formatTimeMinutes
import ua.ami.shiftplan.ui.components.localizedName
import ua.ami.shiftplan.ui.components.motionTween
import ua.ami.shiftplan.ui.components.rememberAnimationsEnabled
import ua.ami.shiftplan.ui.theme.BrandPrimary
import ua.ami.shiftplan.ui.theme.HeaderSlate
import ua.ami.shiftplan.widget.ShiftPlanWidgetProvider
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(
    viewModel: StatsViewModel,
    extrasStore: ExtrasStore? = null,
    onExportCsv: ((LocalDate, LocalDate) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val extrasState by (extrasStore?.stateFlow)?.collectAsStateWithLifecycle(initialValue = ExtrasState())
        ?: remember { mutableStateOf(ExtrasState()) }
    var showDateRangeDialog by remember { mutableStateOf(false) }

    var bonusInput by remember { mutableStateOf("") }
    var bonusNoteInput by remember { mutableStateOf("") }

    LaunchedEffect(state.anchorMonth, state.currentMonthlyBonus) {
        val amt = state.currentMonthlyBonus?.amountCzk ?: 0.0
        bonusInput = if (amt > 0.0) {
            if (amt % 1.0 == 0.0) amt.toInt().toString() else amt.toString()
        } else ""
        bonusNoteInput = state.currentMonthlyBonus?.note.orEmpty()
    }

    val locale = remember { Locale.getDefault() }
    val shortFmt = remember { DateTimeFormatter.ofPattern("dd.MM.yyyy") }
    val periodTitle = remember(state.mode, state.startDate, state.endDate, state.anchorMonth, locale) {
        when (state.mode) {
            StatsPeriodMode.DAY -> state.startDate.format(shortFmt)
            StatsPeriodMode.WEEK -> "${state.startDate.format(shortFmt)} — ${state.endDate.format(shortFmt)}"
            StatsPeriodMode.MONTH -> {
                val nm = state.anchorMonth.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
                    .uppercase(locale)
                "$nm ${state.anchorMonth.year}"
            }
            StatsPeriodMode.YEAR -> state.startDate.year.toString()
            StatsPeriodMode.RANGE -> "${state.startDate.format(shortFmt)} — ${state.endDate.format(shortFmt)}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 20.dp),
    ) {
        // Section title bar matching reference (Frame 01:44)
        Text(
            text = stringResource(R.string.tab_stats).uppercase(locale),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            color = Color(0xFF1F2937),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 8.dp),
        )

        // Dark slate segmented control (Day / Week / Month / Year / Range)
        val modes = listOf(
            StatsPeriodMode.DAY to R.string.stats_day,
            StatsPeriodMode.WEEK to R.string.stats_week,
            StatsPeriodMode.MONTH to R.string.stats_month,
            StatsPeriodMode.YEAR to R.string.stats_year,
            StatsPeriodMode.RANGE to R.string.stats_range,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFFF3F4F6))
                .border(0.8.dp, Color(0xFFD1D5DB), RoundedCornerShape(8.dp)),
        ) {
            modes.forEach { (mode, resId) ->
                val selected = state.mode == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(if (selected) HeaderSlate else Color.Transparent)
                        .clickable {
                            viewModel.setMode(mode)
                            if (mode == StatsPeriodMode.RANGE) showDateRangeDialog = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(resId),
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) Color.White else Color(0xFF374151),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Period navigation bar (< DECEMBER 2026 >)
        if (state.mode != StatsPeriodMode.RANGE) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = { viewModel.stepPeriod(-1) }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.action_prev),
                        tint = Color(0xFF1F2937),
                        modifier = Modifier.size(28.dp),
                    )
                }
                Text(
                    text = periodTitle,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF111827),
                )
                IconButton(onClick = { viewModel.stepPeriod(1) }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = stringResource(R.string.action_next),
                        tint = Color(0xFF1F2937),
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                OutlinedButton(
                    onClick = { showDateRangeDialog = true },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(Icons.Rounded.DateRange, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(periodTitle, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        HorizontalDivider(color = Color(0xFFE5E7EB))

        val summary = state.summary
        if (summary != null) {
            // Breakdown Table (Worked hours + Statuses)
            if (summary.workedDaysCount == 0 && summary.shiftRows.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = Color(0xFF9CA3AF),
                        modifier = Modifier.size(36.dp),
                    )
                    Text(
                        text = stringResource(R.string.stats_empty),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFF4B5563),
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.stats_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF6B7280),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            } else {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.stats_table_shift),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4B5563),
                            modifier = Modifier.weight(2.2f),
                        )
                        Text(
                            text = stringResource(R.string.stats_table_count),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4B5563),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(0.75f),
                        )
                        Text(
                            text = stringResource(R.string.stats_table_hours),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4B5563),
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(0.9f),
                        )
                        Text(
                            text = stringResource(R.string.stats_table_amount),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4B5563),
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1.1f),
                        )
                        Spacer(Modifier.size(26.dp))
                    }

                    if (summary.workedDaysCount > 0) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                color = Color(0xFFD1FAE5),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(2.2f),
                            ) {
                                Text(
                                    text = stringResource(R.string.stats_worked_label),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFF064E3B),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                )
                            }
                            Text(
                                text = summary.workedDaysCount.toString(),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(0.75f),
                            )
                            Text(
                                text = "${formatHours(summary.workedDaysHours)}${stringResource(R.string.day_hours_short_unit)}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    fontFeatureSettings = "tnum",
                                ),
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(0.9f),
                            )
                            Text(
                                text = formatMoney(summary.workedDaysEarningsCzk),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum",
                                ),
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(1.1f),
                            )
                            Box(
                                modifier = Modifier.size(26.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckBox,
                                    contentDescription = null,
                                    tint = BrandPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    summary.shiftRows.forEach { row ->
                        val bg = Color(row.shift.colorHex)
                        val onBg = contrastTextColor(bg)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                color = bg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(2.2f),
                            ) {
                                Text(
                                    text = row.shift.localizedName(),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = onBg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                )
                            }
                            Text(
                                text = row.count.toString(),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.weight(0.75f),
                            )
                            Text(
                                text = "${formatHours(row.hours)}${stringResource(R.string.day_hours_short_unit)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(0.9f),
                            )
                            Text(
                                text = formatMoney(row.earningsCzk),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(1.1f),
                            )
                            Box(
                                modifier = Modifier.size(26.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckBox,
                                    contentDescription = null,
                                    tint = BrandPrimary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            R.string.stats_total_line,
                            formatHours(summary.totalHours),
                            summary.totalShiftsCount,
                        ),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF1F2937),
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF2F3F5))
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val deductions = remember(summary, extrasState.deductions) {
                    ExtrasCalculator.calculateDeductions(
                        grossTotalCzk = summary.grossTotalCzk,
                        netAfterTaxCzk = summary.netCzk,
                        rules = extrasState.deductions,
                        monthMultiplier = maxOf(1, summary.workedMonthsCount),
                    )
                }
                val finalNetCzk = deductions.finalNetCzk

                // Hero Net Take-Home Card in ShiftPlan Teal
                Card(
                    colors = CardDefaults.cardColors(containerColor = BrandPrimary),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.stats_net_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White.copy(alpha = 0.88f),
                        )
                        val animEnabled = rememberAnimationsEnabled()
                        AnimatedContent(
                            targetState = "${formatMoney(finalNetCzk)} CZK",
                            transitionSpec = {
                                fadeIn(motionTween(animEnabled, MotionTokens.FAST_MS)) togetherWith
                                    fadeOut(motionTween(animEnabled, MotionTokens.FAST_MS))
                            },
                            label = "hero_net_amount",
                        ) { amountLabel ->
                            Text(
                                text = amountLabel,
                                style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                                color = Color.White,
                            )
                        }
                        CurrencyBadgesRow(amountCzk = finalNetCzk, settings = state.settings)
                    }
                }

                // Hours Norm card (MONTH mode) & Vacation balance card
                if (state.mode == StatsPeriodMode.MONTH && extrasState.vacationConfig.monthlyNormHours > 0.0) {
                    val normStats = remember(summary.totalHours, extrasState.vacationConfig.monthlyNormHours) {
                        ExtrasCalculator.calculateHoursNorm(
                            workedHours = summary.totalHours,
                            normHours = extrasState.vacationConfig.monthlyNormHours,
                        )
                    }
                    HoursNormCard(stats = normStats)
                }

                if (state.mode == StatsPeriodMode.MONTH || state.mode == StatsPeriodMode.YEAR) {
                    val vacYear = if (state.mode == StatsPeriodMode.YEAR) state.startDate.year else state.anchorMonth.year
                    val vacStats = remember(vacYear, state.allEntries, state.shifts, extrasState.vacationConfig) {
                        ExtrasCalculator.calculateVacationStats(
                            year = vacYear,
                            entries = state.allEntries,
                            shifts = state.shifts,
                            config = extrasState.vacationConfig,
                        )
                    }
                    VacationBalanceCard(year = vacYear, stats = vacStats)
                }

                // Detailed salary breakdown card
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.stats_summary_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            text = stringResource(
                                R.string.stats_hours_breakdown,
                                summary.normalHours,
                                summary.weekendHours,
                                summary.holidayHours,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        HorizontalDivider()
                        SummaryLine(
                            label = stringResource(R.string.stats_gross_shifts),
                            value = "${formatMoney(summary.grossShiftsCzk)} CZK",
                        )
                        SummaryLine(
                            label = stringResource(R.string.stats_bonuses),
                            value = "${formatMoney(summary.totalBonusesCzk)} CZK",
                        )
                        SummaryLine(
                            label = stringResource(R.string.stats_gross_total),
                            value = "${formatMoney(summary.grossTotalCzk)} CZK",
                            bold = true,
                        )
                        SummaryLine(
                            label = stringResource(R.string.stats_tax),
                            value = "-${formatMoney(summary.taxCzk)} CZK",
                            valueColor = MaterialTheme.colorScheme.error,
                        )
                        DeductionsSummaryBlock(deductions = deductions)
                    }
                }

                // Monthly Bonus Editor Card (only in MONTH mode)
                if (state.mode == StatsPeriodMode.MONTH) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.stats_monthly_bonus),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            OutlinedTextField(
                                value = bonusInput,
                                onValueChange = { bonusInput = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                                label = { Text(stringResource(R.string.stats_monthly_bonus)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("monthly_bonus_input"),
                            )
                            OutlinedTextField(
                                value = bonusNoteInput,
                                onValueChange = { bonusNoteInput = it },
                                label = { Text(stringResource(R.string.stats_monthly_bonus_note)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = {
                                    val amt = bonusInput.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                                    viewModel.saveMonthlyBonus(state.anchorMonth, amt, bonusNoteInput.trim())
                                    ShiftPlanWidgetProvider.requestUpdate(context)
                                },
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .testTag("save_monthly_bonus_button"),
                            ) {
                                Text(stringResource(R.string.action_save))
                            }
                        }
                    }

                    if (extrasStore != null) {
                        PayslipReconciliationCard(
                            yearMonth = state.anchorMonth,
                            expectedNetCzk = finalNetCzk,
                            existingRecord = extrasState.payslips[state.anchorMonth.toString()],
                            allPayslips = extrasState.payslips,
                            onSave = { rec ->
                                scope.launch {
                                    extrasStore.savePayslip(rec)
                                }
                            },
                        )
                    }
                }

                if (onExportCsv != null) {
                    ExportCsvButton(
                        onClick = { onExportCsv(state.startDate, state.endDate) },
                    )
                }
            }
        }
    }

    if (showDateRangeDialog) {
        val rangePickerState = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { showDateRangeDialog = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val sMillis = rangePickerState.selectedStartDateMillis
                        val eMillis = rangePickerState.selectedEndDateMillis
                        if (sMillis != null && eMillis != null) {
                            val s = Instant.ofEpochMilli(sMillis).atZone(ZoneOffset.UTC).toLocalDate()
                            val e = Instant.ofEpochMilli(eMillis).atZone(ZoneOffset.UTC).toLocalDate()
                            viewModel.setCustomRange(s, e)
                        }
                        showDateRangeDialog = false
                    },
                ) {
                    Text(stringResource(R.string.action_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDateRangeDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        ) {
            DateRangePicker(state = rangePickerState, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun SummaryLine(
    label: String,
    value: String,
    bold: Boolean = false,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = (if (bold) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
                .copy(fontFeatureSettings = "tnum"),
            fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
            color = valueColor,
        )
    }
}
