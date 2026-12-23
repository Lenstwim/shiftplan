package ua.ami.shiftplan.domain

import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.MonthlyBonusEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.RateMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

enum class DayRateKind {
    REGULAR,
    WEEKEND,
    HOLIDAY,
}

data class DayCalculation(
    val date: LocalDate,
    val shift: ShiftTypeEntity?,
    val hours: Double,
    val rateKind: DayRateKind,
    val hourlyRateCzk: Double,
    val shiftEarningsCzk: Double,
    val bonusCzk: Double,
    val grossCzk: Double,
)

data class ShiftStatRow(
    val shift: ShiftTypeEntity,
    val count: Int,
    val hours: Double,
    val earningsCzk: Double,
)

data class PeriodSalarySummary(
    val normalHours: Double,
    val weekendHours: Double,
    val holidayHours: Double,
    val totalHours: Double,
    val totalShiftsCount: Int,
    val workedDaysCount: Int,
    val workedDaysHours: Double,
    val workedDaysEarningsCzk: Double,
    val grossShiftsCzk: Double,
    val dailyBonusesCzk: Double,
    val monthlyBonusesCzk: Double,
    val totalBonusesCzk: Double,
    val grossTotalCzk: Double,
    val taxCzk: Double,
    val netCzk: Double,
    val shiftRows: List<ShiftStatRow>,
    val workedMonthsCount: Int,
)

object SalaryCalculator {
    fun resolveDayRate(date: LocalDate, settings: AppSettings): Pair<DayRateKind, Double> {
        // Holiday always overrides weekend (no double-stacking)
        if (HolidayCalculator.isPaidHoliday(date, settings)) {
            val rate = when (settings.holidayRateMode) {
                RateMode.MULTIPLIER -> settings.baseHourlyRateCzk * settings.holidayRateValue
                RateMode.FIXED -> settings.holidayRateValue
            }
            return DayRateKind.HOLIDAY to maxOf(0.0, rate)
        }
        if (date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY) {
            val rate = when (settings.weekendRateMode) {
                RateMode.MULTIPLIER -> settings.baseHourlyRateCzk * settings.weekendRateValue
                RateMode.FIXED -> settings.weekendRateValue
            }
            return DayRateKind.WEEKEND to maxOf(0.0, rate)
        }
        return DayRateKind.REGULAR to maxOf(0.0, settings.baseHourlyRateCzk)
    }

    fun calculateDay(
        date: LocalDate,
        entry: DayEntryEntity?,
        shift: ShiftTypeEntity?,
        settings: AppSettings,
    ): DayCalculation {
        val (kind, autoRate) = resolveDayRate(date, settings)
        val rate = entry?.overrideHourlyRateCzk?.takeIf { it >= 0.0 } ?: autoRate
        val hours = entry?.workedHours?.takeIf { it >= 0.0 } ?: shift?.paidHours ?: 0.0
        val shiftEarn = hours * rate
        val bonus = entry?.bonusCzk ?: 0.0
        return DayCalculation(
            date = date,
            shift = shift,
            hours = hours,
            rateKind = kind,
            hourlyRateCzk = rate,
            shiftEarningsCzk = shiftEarn,
            bonusCzk = bonus,
            grossCzk = shiftEarn + bonus,
        )
    }

    fun calculatePeriod(
        start: LocalDate,
        end: LocalDate,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
        monthlyBonuses: List<MonthlyBonusEntity>,
        settings: AppSettings,
        applyMonthlyTaxAdjustments: Boolean,
    ): PeriodSalarySummary {
        val shiftMap = shifts.associateBy { it.id }
        val entryMap = entries.associateBy { it.dateEpochDay }

        var normalHours = 0.0
        var weekendHours = 0.0
        var holidayHours = 0.0
        var grossShifts = 0.0
        var dailyBonuses = 0.0
        var totalShiftsCount = 0
        var workedDaysCount = 0
        var workedDaysHours = 0.0
        var workedDaysEarnings = 0.0

        val countsByShift = mutableMapOf<Long, Int>()
        val hoursByShift = mutableMapOf<Long, Double>()
        val earnByShift = mutableMapOf<Long, Double>()
        val workedMonths = mutableSetOf<YearMonth>()

        var d = start
        while (!d.isAfter(end)) {
            val entry = entryMap[d.toEpochDay()]
            val shift = entry?.shiftTypeId?.let { shiftMap[it] }
            val calc = calculateDay(d, entry, shift, settings)

            if (shift != null) {
                countsByShift[shift.id] = (countsByShift[shift.id] ?: 0) + 1
                hoursByShift[shift.id] = (hoursByShift[shift.id] ?: 0.0) + calc.hours
                earnByShift[shift.id] = (earnByShift[shift.id] ?: 0.0) + calc.shiftEarningsCzk
            } else if (calc.hours > 0.0) {
                workedDaysCount++
                workedDaysHours += calc.hours
                workedDaysEarnings += calc.shiftEarningsCzk
            }

            if (calc.hours > 0.0) {
                totalShiftsCount++
                workedMonths.add(YearMonth.from(d))
            }

            when (calc.rateKind) {
                DayRateKind.REGULAR -> normalHours += calc.hours
                DayRateKind.WEEKEND -> weekendHours += calc.hours
                DayRateKind.HOLIDAY -> holidayHours += calc.hours
            }

            grossShifts += calc.shiftEarningsCzk
            dailyBonuses += calc.bonusCzk
            d = d.plusDays(1)
        }

        val startMonth = YearMonth.from(start)
        val endMonth = YearMonth.from(end)
        val periodMonthlyBonuses = if (applyMonthlyTaxAdjustments) {
            monthlyBonuses.filter { mb ->
                val ym = runCatching { YearMonth.parse(mb.yearMonth) }.getOrNull() ?: return@filter false
                !ym.isBefore(startMonth) && !ym.isAfter(endMonth)
            }.sumOf { it.amountCzk }
        } else {
            0.0
        }

        val totalBonuses = dailyBonuses + periodMonthlyBonuses
        val grossTotal = grossShifts + totalBonuses
        val workedMonthMultiplier = if (applyMonthlyTaxAdjustments) workedMonths.size else 0
        val periodTaxCredit = settings.taxCreditMonthlyCzk * workedMonthMultiplier
        val periodTaxFixed = settings.taxFixedMonthlyCzk * workedMonthMultiplier

        val percentTax = grossTotal * (settings.taxPercent / 100.0)
        val tax = if (grossTotal <= 0.0 && workedMonthMultiplier == 0) {
            0.0
        } else {
            maxOf(0.0, percentTax - periodTaxCredit) + periodTaxFixed
        }
        val net = grossTotal - tax

        val rows = shifts.mapNotNull { s ->
            val cnt = countsByShift[s.id] ?: 0
            if (cnt == 0) null else ShiftStatRow(
                shift = s,
                count = cnt,
                hours = hoursByShift[s.id] ?: 0.0,
                earningsCzk = earnByShift[s.id] ?: 0.0,
            )
        }

        return PeriodSalarySummary(
            normalHours = normalHours,
            weekendHours = weekendHours,
            holidayHours = holidayHours,
            totalHours = normalHours + weekendHours + holidayHours,
            totalShiftsCount = totalShiftsCount,
            workedDaysCount = workedDaysCount,
            workedDaysHours = workedDaysHours,
            workedDaysEarningsCzk = workedDaysEarnings,
            grossShiftsCzk = grossShifts,
            dailyBonusesCzk = dailyBonuses,
            monthlyBonusesCzk = periodMonthlyBonuses,
            totalBonusesCzk = totalBonuses,
            grossTotalCzk = grossTotal,
            taxCzk = tax,
            netCzk = net,
            shiftRows = rows,
            workedMonthsCount = workedMonths.size,
        )
    }
}
