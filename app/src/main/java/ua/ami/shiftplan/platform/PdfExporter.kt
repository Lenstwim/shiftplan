package ua.ami.shiftplan.platform

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.MonthlyBonusEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.domain.HolidayCalculator
import ua.ami.shiftplan.domain.SalaryCalculator
import ua.ami.shiftplan.ui.components.formatHoursCompact
import ua.ami.shiftplan.ui.components.shiftDisplayName
import ua.ami.shiftplan.ui.components.shortDisplayLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

object PdfExporter {
    private const val PAGE_WIDTH = 595 // A4 width in pt
    private const val PAGE_HEIGHT = 842 // A4 height in pt
    private const val MARGIN = 32f

    suspend fun exportMonthPdf(
        context: Context,
        yearMonth: YearMonth,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
        monthlyBonus: MonthlyBonusEntity?,
        settings: AppSettings,
        locale: Locale,
    ): File = withContext(Dispatchers.IO) {
        val doc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create()
        val page = doc.startPage(pageInfo)
        val canvas = page.canvas

        drawMonthReport(
            context = context,
            canvas = canvas,
            yearMonth = yearMonth,
            entries = entries,
            shifts = shifts,
            monthlyBonus = monthlyBonus,
            settings = settings,
            locale = locale,
        )

        doc.finishPage(page)

        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(exportDir, "ShiftPlan_${yearMonth}.pdf")
        FileOutputStream(file).use { out -> doc.writeTo(out) }
        doc.close()
        file
    }

    fun sharePdf(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, context.getString(R.string.action_share)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun drawMonthReport(
        context: Context,
        canvas: Canvas,
        yearMonth: YearMonth,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
        monthlyBonus: MonthlyBonusEntity?,
        settings: AppSettings,
        locale: Locale,
    ) {
        canvas.drawColor(Color.WHITE)
        val shiftMap = shifts.associateBy { it.id }
        val entryMap = entries.associateBy { it.dateEpochDay }

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E6F5C")
            textSize = 20f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4B5563")
            textSize = 11f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 10f
        }
        val boldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#111827")
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#D1D5DB")
            style = Paint.Style.STROKE
            strokeWidth = 0.8f
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }

        val monthName = yearMonth.month.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            .replaceFirstChar { it.titlecase(locale) }
        var y = MARGIN + 20f
        canvas.drawText("ShiftPlan — $monthName ${yearMonth.year}", MARGIN, y, titlePaint)
        y += 18f
        canvas.drawText(
            "${context.getString(R.string.settings_base_rate)}: ${formatNum(settings.baseHourlyRateCzk)} CZK/h",
            MARGIN,
            y,
            subtitlePaint,
        )
        y += 20f

        // Weekday headers
        val gridWidth = PAGE_WIDTH - MARGIN * 2
        val cellW = gridWidth / 7f
        val cellH = 48f
        val weekdays = listOf(
            R.string.wd_mon,
            R.string.wd_tue,
            R.string.wd_wed,
            R.string.wd_thu,
            R.string.wd_fri,
            R.string.wd_sat,
            R.string.wd_sun,
        )
        weekdays.forEachIndexed { idx, resId ->
            val x = MARGIN + idx * cellW
            fillPaint.color = Color.parseColor("#EEF1F4")
            canvas.drawRect(x, y, x + cellW, y + 20f, fillPaint)
            canvas.drawRect(x, y, x + cellW, y + 20f, borderPaint)
            boldPaint.color = if (idx >= 5) Color.parseColor("#C2410C") else Color.parseColor("#374151")
            boldPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(context.getString(resId), x + cellW / 2f, y + 14f, boldPaint)
        }
        boldPaint.textAlign = Paint.Align.LEFT
        y += 20f

        val firstDay = yearMonth.atDay(1)
        val leadingEmpty = firstDay.dayOfWeek.value - 1
        val daysInMonth = yearMonth.lengthOfMonth()
        val rows = ((leadingEmpty + daysInMonth + 6) / 7)

        for (row in 0 until rows) {
            for (col in 0 until 7) {
                val dayNum = row * 7 + col - leadingEmpty + 1
                val left = MARGIN + col * cellW
                val top = y + row * cellH
                val rect = RectF(left + 1f, top + 1f, left + cellW - 1f, top + cellH - 1f)

                if (dayNum in 1..daysInMonth) {
                    val date = LocalDate.of(yearMonth.year, yearMonth.month, dayNum)
                    val entry = entryMap[date.toEpochDay()]
                    val shift = entry?.shiftTypeId?.let { shiftMap[it] }
                    val workedHours = entry?.workedHours?.takeIf { it > 0.0 }
                    val isHoliday = HolidayCalculator.getEnabledHolidaysForDate(date, settings).isNotEmpty()

                    val bgColor = when {
                        shift != null -> shift.colorHex.toInt()
                        workedHours != null -> Color.parseColor("#D1FAE5")
                        else -> Color.WHITE
                    }
                    fillPaint.color = bgColor
                    canvas.drawRoundRect(rect, 4f, 4f, fillPaint)
                    canvas.drawRoundRect(rect, 4f, 4f, borderPaint)

                    val onColor = when {
                        shift != null && isDarkColor(bgColor) -> Color.WHITE
                        workedHours != null && shift == null -> Color.parseColor("#064E3B")
                        else -> Color.parseColor("#111827")
                    }
                    textPaint.color = onColor
                    textPaint.textAlign = Paint.Align.LEFT
                    textPaint.textSize = 9f
                    canvas.drawText(dayNum.toString(), left + 5f, top + 12f, textPaint)

                    if (isHoliday) {
                        fillPaint.color = Color.parseColor("#D97706")
                        canvas.drawCircle(left + cellW - 8f, top + 8f, 3f, fillPaint)
                    }

                    val unit = context.getString(R.string.day_hours_short_unit)
                    if (workedHours != null && shift == null) {
                        boldPaint.color = onColor
                        boldPaint.textAlign = Paint.Align.CENTER
                        boldPaint.textSize = 12f
                        canvas.drawText("${formatHoursCompact(workedHours)}$unit", left + cellW / 2f, top + 30f, boldPaint)
                    } else if (shift != null) {
                        boldPaint.color = onColor
                        boldPaint.textAlign = Paint.Align.CENTER
                        boldPaint.textSize = 9.5f
                        val label = if (workedHours != null) {
                            "${formatHoursCompact(workedHours)}$unit"
                        } else {
                            shift.shortDisplayLabel(context)
                        }
                        canvas.drawText(label, left + cellW / 2f, top + 30f, boldPaint)
                    }

                    if ((entry?.bonusCzk ?: 0.0) > 0.0) {
                        textPaint.color = onColor
                        textPaint.textAlign = Paint.Align.RIGHT
                        textPaint.textSize = 8f
                        canvas.drawText("+${entry!!.bonusCzk.toInt()}", left + cellW - 4f, top + cellH - 5f, textPaint)
                    }
                } else {
                    fillPaint.color = Color.parseColor("#F9FAFB")
                    canvas.drawRoundRect(rect, 4f, 4f, fillPaint)
                }
            }
        }
        y += rows * cellH + 24f

        // Summary calculations
        val summary = SalaryCalculator.calculatePeriod(
            start = yearMonth.atDay(1),
            end = yearMonth.atEndOfMonth(),
            entries = entries,
            shifts = shifts,
            monthlyBonuses = listOfNotNull(monthlyBonus),
            settings = settings,
            applyMonthlyTaxAdjustments = true,
        )

        boldPaint.textAlign = Paint.Align.LEFT
        boldPaint.color = Color.parseColor("#1E6F5C")
        boldPaint.textSize = 13f
        canvas.drawText(context.getString(R.string.stats_summary_title), MARGIN, y, boldPaint)
        y += 16f

        // Breakdown table (worked hours + statuses)
        val unit = context.getString(R.string.day_hours_short_unit)
        if (summary.workedDaysCount > 0 && y <= PAGE_HEIGHT - 140f) {
            fillPaint.color = Color.parseColor("#D1FAE5")
            canvas.drawCircle(MARGIN + 6f, y - 3f, 4f, fillPaint)
            textPaint.color = Color.parseColor("#111827")
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = 10f
            canvas.drawText(context.getString(R.string.stats_worked_label), MARGIN + 16f, y, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("${summary.workedDaysCount}x", MARGIN + 260f, y, textPaint)
            canvas.drawText(String.format(Locale.US, "%.1f %s", summary.workedDaysHours, unit), MARGIN + 350f, y, textPaint)
            canvas.drawText("${formatNum(summary.workedDaysEarningsCzk)} CZK", PAGE_WIDTH - MARGIN, y, textPaint)
            y += 16f
        }
        summary.shiftRows.forEach { row ->
            if (y > PAGE_HEIGHT - 140f) return@forEach
            fillPaint.color = row.shift.colorHex.toInt()
            canvas.drawCircle(MARGIN + 6f, y - 3f, 4f, fillPaint)
            textPaint.color = Color.parseColor("#111827")
            textPaint.textAlign = Paint.Align.LEFT
            textPaint.textSize = 10f
            canvas.drawText(row.shift.shiftDisplayName(context), MARGIN + 16f, y, textPaint)
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("${row.count}x", MARGIN + 260f, y, textPaint)
            canvas.drawText(String.format(Locale.US, "%.1f %s", row.hours, unit), MARGIN + 350f, y, textPaint)
            canvas.drawText("${formatNum(row.earningsCzk)} CZK", PAGE_WIDTH - MARGIN, y, textPaint)
            y += 16f
        }

        y += 8f
        canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, borderPaint)
        y += 18f

        fun drawSummaryRow(label: String, value: String, highlight: Boolean = false) {
            val p = if (highlight) boldPaint else textPaint
            p.color = if (highlight) Color.parseColor("#1E6F5C") else Color.parseColor("#111827")
            p.textSize = if (highlight) 13f else 10.5f
            p.textAlign = Paint.Align.LEFT
            canvas.drawText(label, MARGIN, y, p)
            p.textAlign = Paint.Align.RIGHT
            canvas.drawText(value, PAGE_WIDTH - MARGIN, y, p)
            y += if (highlight) 20f else 16f
        }

        drawSummaryRow(context.getString(R.string.stats_total_hours), String.format(Locale.US, "%.1f h", summary.totalHours))
        drawSummaryRow(context.getString(R.string.stats_gross_shifts), "${formatNum(summary.grossShiftsCzk)} CZK")
        drawSummaryRow(context.getString(R.string.stats_bonuses), "${formatNum(summary.totalBonusesCzk)} CZK")
        drawSummaryRow(context.getString(R.string.stats_tax), "-${formatNum(summary.taxCzk)} CZK")
        drawSummaryRow(context.getString(R.string.stats_net_title), "${formatNum(summary.netCzk)} CZK", highlight = true)

        // Secondary currencies
        settings.visibleSecondaryCurrencies().forEach { code ->
            val converted = summary.netCzk * settings.rateFor(code)
            drawSummaryRow("  ≈ $code", "${formatNum(converted)} $code")
        }
    }

    private fun isDarkColor(colorInt: Int): Boolean {
        val r = Color.red(colorInt) / 255.0
        val g = Color.green(colorInt) / 255.0
        val b = Color.blue(colorInt) / 255.0
        val luminance = 0.299 * r + 0.587 * g + 0.114 * b
        return luminance < 0.55
    }

    private fun formatNum(value: Double): String = String.format(Locale.US, "%,.0f", value).replace(',', ' ')
}
