package ua.ami.shiftplan.platform

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.MonthlyBonusEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.DeductionRule
import ua.ami.shiftplan.domain.DayRateKind
import ua.ami.shiftplan.domain.ExtrasCalculator
import ua.ami.shiftplan.domain.SalaryCalculator
import ua.ami.shiftplan.ui.components.formatTimeMinutes
import ua.ami.shiftplan.ui.components.shiftDisplayName
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Generates Excel-compatible UTF-8 (with BOM) semicolon-delimited CSV files
 * with formula-injection neutralization and shares them securely via FileProvider.
 */
object CsvExporter {
    private const val DELIMITER = ";"

    /**
     * Neutralizes spreadsheet formula injection (CSV cells starting with =, +, -, @, TAB, CR)
     * and properly escapes quotes/delimiters.
     */
    fun escapeCsvCell(raw: String): String {
        val trimmedForCheck = raw.trimStart(' ')
        val needsFormulaGuard = trimmedForCheck.isNotEmpty() &&
            trimmedForCheck[0] in charArrayOf('=', '+', '-', '@', '\t', '\r')
        val safe = if (needsFormulaGuard) "'$raw" else raw
        val needsQuotes = safe.contains(DELIMITER) || safe.contains('"') || safe.contains('\n') || safe.contains('\r')
        return if (needsQuotes) {
            "\"${safe.replace("\"", "\"\"")}\""
        } else {
            safe
        }
    }

    fun buildCsvContent(
        start: LocalDate,
        end: LocalDate,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
        monthlyBonuses: List<MonthlyBonusEntity>,
        settings: AppSettings,
        deductionRules: List<DeductionRule>,
        locale: Locale = Locale.getDefault(),
        headerLabels: List<String>,
        shiftNameResolver: (ShiftTypeEntity) -> String,
        rateKindResolver: (DayRateKind) -> String,
        summaryLabels: CsvSummaryLabels,
    ): String {
        val shiftMap = shifts.associateBy { it.id }
        val entryMap = entries.associateBy { it.dateEpochDay }
        val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val sb = StringBuilder()

        // UTF-8 BOM so Microsoft Excel detects Unicode (Cyrillic/Czech/Polish) automatically
        sb.append('\uFEFF')
        sb.append(headerLabels.joinToString(DELIMITER) { escapeCsvCell(it) }).append("\r\n")

        var d = start
        while (!d.isAfter(end)) {
            val entry = entryMap[d.toEpochDay()]
            val shift = entry?.shiftTypeId?.let { shiftMap[it] }
            val calc = SalaryCalculator.calculateDay(d, entry, shift, settings)
            val dayOfWeek = d.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
            val shiftLabel = shift?.let { shiftNameResolver(it) } ?: ""
            val timeRange = shift?.let { "${formatTimeMinutes(it.startMinutes)}-${formatTimeMinutes(it.endMinutes)}" } ?: ""
            val note = entry?.note.orEmpty().replace('\n', ' ').replace('\r', ' ')

            val row = listOf(
                d.format(dateFmt),
                dayOfWeek,
                shiftLabel,
                timeRange,
                formatNum(calc.hours),
                rateKindResolver(calc.rateKind),
                formatNum(calc.hourlyRateCzk),
                formatNum(calc.shiftEarningsCzk),
                formatNum(calc.bonusCzk),
                note,
            )
            sb.append(row.joinToString(DELIMITER) { escapeCsvCell(it) }).append("\r\n")
            d = d.plusDays(1)
        }

        val summary = SalaryCalculator.calculatePeriod(
            start = start,
            end = end,
            entries = entries,
            shifts = shifts,
            monthlyBonuses = monthlyBonuses,
            settings = settings,
            applyMonthlyTaxAdjustments = true,
        )
        val deductions = ExtrasCalculator.calculateDeductions(
            grossTotalCzk = summary.grossTotalCzk,
            netAfterTaxCzk = summary.netCzk,
            rules = deductionRules,
            monthMultiplier = maxOf(1, summary.workedMonthsCount),
        )

        sb.append("\r\n")
        sb.append(escapeCsvCell(summaryLabels.totalHours)).append(DELIMITER).append(escapeCsvCell(formatNum(summary.totalHours))).append("\r\n")
        sb.append(escapeCsvCell(summaryLabels.grossShifts)).append(DELIMITER).append(escapeCsvCell(formatNum(summary.grossShiftsCzk))).append("\r\n")
        sb.append(escapeCsvCell(summaryLabels.bonuses)).append(DELIMITER).append(escapeCsvCell(formatNum(summary.totalBonusesCzk))).append("\r\n")
        sb.append(escapeCsvCell(summaryLabels.grossTotal)).append(DELIMITER).append(escapeCsvCell(formatNum(summary.grossTotalCzk))).append("\r\n")
        sb.append(escapeCsvCell(summaryLabels.tax)).append(DELIMITER).append(escapeCsvCell(formatNum(summary.taxCzk))).append("\r\n")
        if (deductions.totalCzk > 0.0) {
            sb.append(escapeCsvCell(summaryLabels.deductions)).append(DELIMITER).append(escapeCsvCell(formatNum(deductions.totalCzk))).append("\r\n")
        }
        sb.append(escapeCsvCell(summaryLabels.finalNet)).append(DELIMITER).append(escapeCsvCell(formatNum(deductions.finalNetCzk))).append("\r\n")

        return sb.toString()
    }

    fun exportPeriodCsv(
        context: Context,
        start: LocalDate,
        end: LocalDate,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
        monthlyBonuses: List<MonthlyBonusEntity>,
        settings: AppSettings,
        deductionRules: List<DeductionRule>,
        locale: Locale = Locale.getDefault(),
    ): File {
        val headers = listOf(
            context.getString(R.string.csv_col_date),
            context.getString(R.string.csv_col_weekday),
            context.getString(R.string.csv_col_shift),
            context.getString(R.string.csv_col_time),
            context.getString(R.string.csv_col_hours),
            context.getString(R.string.csv_col_rate_type),
            context.getString(R.string.csv_col_rate),
            context.getString(R.string.csv_col_earnings),
            context.getString(R.string.csv_col_bonus),
            context.getString(R.string.csv_col_note),
        )
        val summaryLabels = CsvSummaryLabels(
            totalHours = context.getString(R.string.csv_sum_hours),
            grossShifts = context.getString(R.string.stats_gross_shifts),
            bonuses = context.getString(R.string.stats_bonuses),
            grossTotal = context.getString(R.string.stats_gross_total),
            tax = context.getString(R.string.stats_tax),
            deductions = context.getString(R.string.extras_deductions_total),
            finalNet = context.getString(R.string.stats_net_title),
        )
        val content = buildCsvContent(
            start = start,
            end = end,
            entries = entries,
            shifts = shifts,
            monthlyBonuses = monthlyBonuses,
            settings = settings,
            deductionRules = deductionRules,
            locale = locale,
            headerLabels = headers,
            shiftNameResolver = { it.shiftDisplayName(context) },
            rateKindResolver = { kind ->
                when (kind) {
                    DayRateKind.REGULAR -> context.getString(R.string.rate_kind_regular)
                    DayRateKind.WEEKEND -> context.getString(R.string.rate_kind_weekend)
                    DayRateKind.HOLIDAY -> context.getString(R.string.rate_kind_holiday)
                }
            },
            summaryLabels = summaryLabels,
        )

        val exportsDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val fileName = "ShiftPlan_${start}_${end}.csv"
        val outFile = File(exportsDir, fileName)
        outFile.writeText(content, Charsets.UTF_8)
        return outFile
    }

    fun shareCsv(context: Context, csvFile: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            csvFile,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, csvFile.nameWithoutExtension)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, context.getString(R.string.csv_share_title))
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    private fun formatNum(value: Double): String {
        val rounded = Math.round(value * 100.0) / 100.0
        return if (rounded % 1.0 == 0.0) {
            rounded.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", rounded)
        }
    }
}

data class CsvSummaryLabels(
    val totalHours: String,
    val grossShifts: String,
    val bonuses: String,
    val grossTotal: String,
    val tax: String,
    val deductions: String,
    val finalNet: String,
)
