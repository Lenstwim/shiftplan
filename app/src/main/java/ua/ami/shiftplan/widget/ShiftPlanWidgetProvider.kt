package ua.ami.shiftplan.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ua.ami.shiftplan.MainActivity
import ua.ami.shiftplan.R
import ua.ami.shiftplan.ShiftPlanApp
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.domain.ExtrasCalculator
import ua.ami.shiftplan.domain.SalaryCalculator
import ua.ami.shiftplan.ui.components.formatHours
import ua.ami.shiftplan.ui.components.formatMoney
import ua.ami.shiftplan.ui.components.formatTimeMinutes
import ua.ami.shiftplan.ui.components.shiftDisplayName
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

class ShiftPlanWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val views = buildViews(context)
                for (id in appWidgetIds) {
                    appWidgetManager.updateAppWidget(id, views)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun buildViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_shiftplan)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            40_100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_root, pending)

        val app = context.applicationContext as? ShiftPlanApp ?: return views
        val container = app.container
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val ym = YearMonth.from(today)
        val locale = Locale.getDefault()

        val shifts = container.repository.getShiftTypes()
        val shiftsById = shifts.associateBy { it.id }
        val entries = container.repository.getEntriesInRange(ym.atDay(1), maxOf(ym.atEndOfMonth(), tomorrow))
        val entriesByDay = entries.associateBy { it.dateEpochDay }
        val bonuses = container.repository.getAllMonthlyBonuses()
        val settings = container.settingsStore.getSettings()
        val extras = container.extrasStore.getState()

        val monthName = ym.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).uppercase(locale)
        views.setTextViewText(R.id.widget_month_label, "$monthName ${ym.year}")

        val (todayTitle, todaySub) = formatDaySummary(context, entriesByDay[today.toEpochDay()], shiftsById)
        val (tomorrowTitle, tomorrowSub) = formatDaySummary(context, entriesByDay[tomorrow.toEpochDay()], shiftsById)
        views.setTextViewText(R.id.widget_today_shift, todayTitle)
        views.setTextViewText(R.id.widget_today_hours, todaySub)
        views.setTextViewText(R.id.widget_tomorrow_shift, tomorrowTitle)
        views.setTextViewText(R.id.widget_tomorrow_hours, tomorrowSub)

        val summary = SalaryCalculator.calculatePeriod(
            start = ym.atDay(1),
            end = ym.atEndOfMonth(),
            entries = entries,
            shifts = shifts,
            monthlyBonuses = bonuses,
            settings = settings,
            applyMonthlyTaxAdjustments = true,
        )
        val deductions = ExtrasCalculator.calculateDeductions(
            grossTotalCzk = summary.grossTotalCzk,
            netAfterTaxCzk = summary.netCzk,
            rules = extras.deductions,
            monthMultiplier = maxOf(1, summary.workedMonthsCount),
        )
        val norm = extras.vacationConfig.monthlyNormHours
        val hoursText = if (norm > 0.0) {
            context.getString(
                R.string.widget_hours_with_norm,
                formatHours(summary.totalHours),
                formatHours(norm),
            )
        } else {
            context.getString(R.string.widget_hours_only, formatHours(summary.totalHours))
        }
        views.setTextViewText(R.id.widget_month_hours, hoursText)
        views.setTextViewText(
            R.id.widget_month_salary,
            "${formatMoney(deductions.finalNetCzk)} CZK",
        )
        return views
    }

    private fun formatDaySummary(
        context: Context,
        entry: DayEntryEntity?,
        shiftsById: Map<Long, ShiftTypeEntity>,
    ): Pair<String, String> {
        val shift = entry?.shiftTypeId?.let { shiftsById[it] }
        val customHours = entry?.workedHours?.takeIf { it > 0.0 }
        return when {
            shift != null -> {
                val hours = customHours ?: shift.paidHours
                val sub = if (shift.isPaid && hours > 0.0) {
                    "${formatTimeMinutes(shift.startMinutes)}–${formatTimeMinutes(shift.endMinutes)} · ${formatHours(hours)}${context.getString(R.string.day_hours_short_unit)}"
                } else {
                    context.getString(R.string.widget_non_paid)
                }
                shift.shiftDisplayName(context) to sub
            }
            customHours != null -> {
                context.getString(R.string.stats_worked_label) to
                    "${formatHours(customHours)}${context.getString(R.string.day_hours_short_unit)}"
            }
            else -> context.getString(R.string.widget_day_off) to "—"
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            val mgr = AppWidgetManager.getInstance(context) ?: return
            val ids = mgr.getAppWidgetIds(ComponentName(context, ShiftPlanWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val intent = Intent(context, ShiftPlanWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            }
            context.sendBroadcast(intent)
        }
    }
}
