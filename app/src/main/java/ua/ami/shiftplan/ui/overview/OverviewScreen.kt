package ua.ami.shiftplan.ui.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.MonthlyBonusEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.domain.HolidayCalculator
import ua.ami.shiftplan.domain.SalaryCalculator
import ua.ami.shiftplan.ui.components.CurrencyBadgesRow
import ua.ami.shiftplan.ui.components.contrastTextColor
import ua.ami.shiftplan.ui.components.drawMonthSilhouetteOutline
import ua.ami.shiftplan.ui.components.formatHours
import ua.ami.shiftplan.ui.components.formatMoney
import ua.ami.shiftplan.ui.components.localizedName
import ua.ami.shiftplan.ui.theme.BrandPrimary
import ua.ami.shiftplan.ui.theme.HolidayAccent
import ua.ami.shiftplan.ui.theme.MonthOutlineBlack
import ua.ami.shiftplan.ui.theme.TodayRed
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun OverviewScreen(
    shifts: List<ShiftTypeEntity>,
    entries: List<DayEntryEntity>,
    monthlyBonuses: List<MonthlyBonusEntity>,
    settings: AppSettings,
    onMonthClick: (YearMonth) -> Unit,
) {
    var selectedYear by remember { mutableIntStateOf(LocalDate.now().year) }
    val shiftMap = remember(shifts) { shifts.associateBy { it.id } }
    val entryMap = remember(entries) { entries.associateBy { it.dateEpochDay } }
    val locale = remember { Locale.getDefault() }

    val yearSummary = remember(selectedYear, shifts, entries, monthlyBonuses, settings) {
        SalaryCalculator.calculatePeriod(
            start = LocalDate.of(selectedYear, 1, 1),
            end = LocalDate.of(selectedYear, 12, 31),
            entries = entries,
            shifts = shifts,
            monthlyBonuses = monthlyBonuses,
            settings = settings,
            applyMonthlyTaxAdjustments = true,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = 24.dp),
    ) {
        // Year header bar matching Frame 01:55 (faded prev/next years flanking current year)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = (selectedYear - 1).toString(),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF9CA3AF),
                modifier = Modifier
                    .clickable { selectedYear-- }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
            Text(
                text = selectedYear.toString(),
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color(0xFF111827),
            )
            Text(
                text = (selectedYear + 1).toString(),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFF9CA3AF),
                modifier = Modifier
                    .clickable { selectedYear++ }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }

        // 2-column scrollable 12 mini-months grid (Frames 01:55–01:59)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            for (rowIdx in 0 until 6) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    for (colIdx in 0 until 2) {
                        val monthNum = rowIdx * 2 + colIdx + 1
                        val ym = YearMonth.of(selectedYear, monthNum)
                        MiniMonthShifterCard(
                            yearMonth = ym,
                            shiftMap = shiftMap,
                            entryMap = entryMap,
                            settings = settings,
                            locale = locale,
                            onClick = { onMonthClick(ym) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = Color(0xFFE5E7EB))

        // Annual Statistics table (Frame 01:59)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.overview_year_stats).uppercase(locale),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF1F2937),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            if (yearSummary.workedDaysCount > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = Color(0xFFD1FAE5),
                        shape = RoundedCornerShape(6.dp),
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
                        text = yearSummary.workedDaysCount.toString(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(0.75f),
                    )
                    Text(
                        text = "${formatHours(yearSummary.workedDaysHours)}${stringResource(R.string.day_hours_short_unit)}",
                        fontSize = 12.sp,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Rounded.CheckBox,
                        contentDescription = null,
                        tint = BrandPrimary,
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .size(18.dp),
                    )
                }
            }
            yearSummary.shiftRows.forEach { row ->
                val bg = Color(row.shift.colorHex)
                val onBg = contrastTextColor(bg)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = bg,
                        shape = RoundedCornerShape(6.dp),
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
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(0.75f),
                    )
                    Text(
                        text = "${formatHours(row.hours)}${stringResource(R.string.day_hours_short_unit)}",
                        fontSize = 12.sp,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = Icons.Rounded.CheckBox,
                        contentDescription = null,
                        tint = BrandPrimary,
                        modifier = Modifier
                            .padding(start = 6.dp)
                            .size(18.dp),
                    )
                }
            }
            Text(
                text = stringResource(
                    R.string.stats_total_line,
                    formatHours(yearSummary.totalHours),
                    yearSummary.totalShiftsCount,
                ),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // Annual Net Salary Summary Card (CZK + UAH/USD/EUR/PLN)
        Card(
            colors = CardDefaults.cardColors(containerColor = BrandPrimary),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.overview_year_summary, selectedYear),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.9f),
                )
                Text(
                    text = "${formatMoney(yearSummary.netCzk)} CZK",
                    style = MaterialTheme.typography.displaySmall.copy(fontFeatureSettings = "tnum"),
                    color = Color.White,
                )
                CurrencyBadgesRow(amountCzk = yearSummary.netCzk, settings = settings)
            }
        }
    }
}

@Composable
private fun MiniMonthShifterCard(
    yearMonth: YearMonth,
    shiftMap: Map<Long, ShiftTypeEntity>,
    entryMap: Map<Long, DayEntryEntity>,
    settings: AppSettings,
    locale: Locale,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isCurrentMonth = yearMonth == YearMonth.now()
    val monthLabel = yearMonth.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
        .uppercase(locale)
    val firstDay = yearMonth.atDay(1)
    val leadingEmpty = firstDay.dayOfWeek.value - 1
    val daysInMonth = yearMonth.lengthOfMonth()
    val today = remember { LocalDate.now() }
    val rows = 6

    val weekdays = listOf(
        R.string.wd_mon,
        R.string.wd_tue,
        R.string.wd_wed,
        R.string.wd_thu,
        R.string.wd_fri,
        R.string.wd_sat,
        R.string.wd_sun,
    )

    Column(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = monthLabel,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (isCurrentMonth) BrandPrimary else Color(0xFF1F2937),
            maxLines = 1,
            modifier = Modifier.padding(bottom = 3.dp),
        )

        Row(modifier = Modifier.fillMaxWidth()) {
            weekdays.forEach { resId ->
                Text(
                    text = stringResource(resId).take(1).uppercase(locale),
                    fontSize = 8.sp,
                    color = Color(0xFF6B7280),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(2.dp))

        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                for (row in 0 until rows) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        for (col in 0 until 7) {
                            val dayOffset = row * 7 + col - leadingEmpty
                            val inMonth = dayOffset in 0 until daysInMonth
                            if (inMonth) {
                                val date = firstDay.plusDays(dayOffset.toLong())
                                val entry = entryMap[date.toEpochDay()]
                                val shift = entry?.shiftTypeId?.let { shiftMap[it] }
                                val hasHours = (entry?.workedHours ?: 0.0) > 0.0
                                val isHoliday = HolidayCalculator.getEnabledHolidaysForDate(date, settings).isNotEmpty()
                                val isToday = date == today
                                val cellColor = when {
                                    shift != null -> Color(shift.colorHex)
                                    hasHours -> Color(0xFFD1FAE5)
                                    else -> Color.White
                                }
                                val textColor = when {
                                    shift != null -> contrastTextColor(cellColor)
                                    hasHours -> Color(0xFF064E3B)
                                    else -> Color(0xFF374151)
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .background(cellColor)
                                        .border(0.3.dp, Color(0xFFD5D9DF)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = date.dayOfMonth.toString(),
                                        fontSize = 8.sp,
                                        fontWeight = if (isToday) FontWeight.ExtraBold else FontWeight.Medium,
                                        color = if (isToday) TodayRed else textColor,
                                        lineHeight = 8.sp,
                                    )
                                    if (isHoliday) {
                                        Box(
                                            modifier = Modifier
                                                .size(3.dp)
                                                .align(Alignment.TopEnd)
                                                .clip(CircleShape)
                                                .background(HolidayAccent),
                                        )
                                    }
                                }
                            } else {
                                Spacer(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f),
                                )
                            }
                        }
                    }
                }
            }

            // Signature crisp stepped black silhouette around every mini-month
            Canvas(modifier = Modifier.matchParentSize()) {
                drawMonthSilhouetteOutline(
                    yearMonth = yearMonth,
                    rows = rows,
                    strokeColor = if (isCurrentMonth) BrandPrimary else MonthOutlineBlack,
                    strokeWidthPx = 1.4.dp.toPx(),
                    drawShadow = false,
                )
            }
        }
    }
}
