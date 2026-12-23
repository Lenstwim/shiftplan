package ua.ami.shiftplan.ui.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.BeachAccess
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TableView
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.prefs.PayslipRecord
import ua.ami.shiftplan.domain.DeductionsSummary
import ua.ami.shiftplan.domain.ExtrasCalculator
import ua.ami.shiftplan.domain.HoursNormStats
import ua.ami.shiftplan.domain.VacationStats
import ua.ami.shiftplan.ui.components.formatHours
import ua.ami.shiftplan.ui.components.formatMoney
import ua.ami.shiftplan.ui.theme.BrandPrimary
import java.time.YearMonth
import kotlin.math.abs

@Composable
fun HoursNormCard(stats: HoursNormStats) {
    val isOver = stats.deltaHours > 0.01
    val isExact = abs(stats.deltaHours) <= 0.01
    val accentColor = when {
        isExact || isOver -> BrandPrimary
        else -> Color(0xFFD97706)
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("stats_hours_norm_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = BrandPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(R.string.extras_hours_norm_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                val sign = if (stats.deltaHours >= 0) "+" else ""
                Surface(
                    color = accentColor.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = "$sign${formatHours(stats.deltaHours)}${stringResource(R.string.day_hours_short_unit)}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
            LinearProgressIndicator(
                progress = { stats.progress },
                color = accentColor,
                trackColor = Color(0xFFE5E7EB),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
            )
            Text(
                text = stringResource(
                    R.string.extras_hours_norm_value,
                    formatHours(stats.workedHours),
                    formatHours(stats.normHours),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun VacationBalanceCard(year: Int, stats: VacationStats) {
    val remainingColor = if (stats.remainingDays >= 0) BrandPrimary else MaterialTheme.colorScheme.error
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("stats_vacation_card"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    imageVector = Icons.Rounded.BeachAccess,
                    contentDescription = null,
                    tint = BrandPrimary,
                    modifier = Modifier.size(22.dp),
                )
                Column {
                    Text(
                        text = stringResource(R.string.extras_vacation_title, year),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        text = stringResource(
                            R.string.extras_vacation_summary,
                            stats.usedDays,
                            stats.allowanceDays,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Surface(
                color = remainingColor.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.extras_vacation_left, stats.remainingDays),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = remainingColor,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
fun DeductionsSummaryBlock(deductions: DeductionsSummary) {
    if (deductions.lines.isEmpty()) return
    HorizontalDivider()
    deductions.lines.forEach { line ->
        val label = if (line.rule.isPercent) {
            "${line.rule.name} (${formatHours(line.rule.value)}%)"
        } else {
            line.rule.name
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "-${formatMoney(line.amountCzk)} CZK",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
fun PayslipReconciliationCard(
    yearMonth: YearMonth,
    expectedNetCzk: Double,
    existingRecord: PayslipRecord?,
    allPayslips: Map<String, PayslipRecord>,
    onSave: (PayslipRecord) -> Unit,
) {
    var advanceInput by remember { mutableStateOf("") }
    var receivedInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }

    LaunchedEffect(yearMonth, existingRecord) {
        advanceInput = fmtInput(existingRecord?.advanceCzk ?: 0.0)
        receivedInput = fmtInput(existingRecord?.receivedCzk ?: 0.0)
        noteInput = existingRecord?.note.orEmpty()
    }

    val advanceVal = advanceInput.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val receivedVal = receivedInput.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
    val hasEntered = advanceVal > 0.0 || receivedVal > 0.0
    val previewRecord = PayslipRecord(
        yearMonth = yearMonth.toString(),
        advanceCzk = advanceVal,
        receivedCzk = receivedVal,
        expectedNetCzk = expectedNetCzk,
        note = noteInput.trim(),
    )
    val recon = ExtrasCalculator.calculateReconciliation(expectedNetCzk, previewRecord)
    val recentHistory = remember(allPayslips) {
        allPayslips.values.sortedByDescending { it.yearMonth }.take(6)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("stats_payslip_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccountBalanceWallet,
                    contentDescription = null,
                    tint = BrandPrimary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.extras_payslip_title),
                    style = MaterialTheme.typography.titleMedium,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = advanceInput,
                    onValueChange = { advanceInput = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                    label = { Text(stringResource(R.string.extras_payslip_advance)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("payslip_advance_input"),
                )
                OutlinedTextField(
                    value = receivedInput,
                    onValueChange = { receivedInput = it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' } },
                    label = { Text(stringResource(R.string.extras_payslip_received)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("payslip_received_input"),
                )
            }

            OutlinedTextField(
                value = noteInput,
                onValueChange = { noteInput = it },
                label = { Text(stringResource(R.string.extras_payslip_note)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            if (hasEntered) {
                val diffColor = when {
                    abs(recon.diffCzk) < 1.0 -> BrandPrimary
                    recon.diffCzk > 0.0 -> Color(0xFF059669)
                    else -> MaterialTheme.colorScheme.error
                }
                val sign = if (recon.diffCzk > 0.0) "+" else ""
                Surface(
                    color = diffColor.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.extras_payslip_paid_total,
                                formatMoney(recon.totalPaidCzk),
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = stringResource(
                                R.string.extras_payslip_diff,
                                "$sign${formatMoney(recon.diffCzk)}",
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = diffColor,
                        )
                    }
                }
            }

            Button(
                onClick = {
                    onSave(
                        previewRecord.copy(
                            expectedNetCzk = expectedNetCzk,
                            updatedAtMillis = System.currentTimeMillis(),
                        )
                    )
                },
                modifier = Modifier
                    .align(Alignment.End)
                    .height(48.dp)
                    .testTag("save_payslip_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }

            if (recentHistory.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = stringResource(R.string.extras_payslip_history),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                recentHistory.forEach { rec ->
                    val paid = rec.advanceCzk + rec.receivedCzk
                    val diff = paid - rec.expectedNetCzk
                    val diffSign = if (diff > 0.0) "+" else ""
                    val diffColor = when {
                        abs(diff) < 1.0 -> BrandPrimary
                        diff > 0.0 -> Color(0xFF059669)
                        else -> MaterialTheme.colorScheme.error
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = rec.yearMonth,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${formatMoney(paid)} CZK ($diffSign${formatMoney(diff)})",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = diffColor,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ExportCsvButton(onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("stats_export_csv_button"),
    ) {
        Icon(
            imageVector = Icons.Rounded.TableView,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.extras_export_csv),
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun fmtInput(value: Double): String {
    if (value <= 0.0) return ""
    return if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
}
