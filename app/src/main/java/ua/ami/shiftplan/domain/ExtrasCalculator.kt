package ua.ami.shiftplan.domain

import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.DeductionRule
import ua.ami.shiftplan.data.prefs.PayslipRecord
import ua.ami.shiftplan.data.prefs.VacationConfig
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Locale

data class DeductionLine(
    val rule: DeductionRule,
    val amountCzk: Double,
)

data class DeductionsSummary(
    val lines: List<DeductionLine>,
    val totalCzk: Double,
    val finalNetCzk: Double,
)

data class VacationStats(
    val allowanceDays: Int,
    val usedDays: Int,
    val remainingDays: Int,
)

data class HoursNormStats(
    val workedHours: Double,
    val normHours: Double,
    val deltaHours: Double,
    val progress: Float,
)

data class ReconciliationResult(
    val expectedNetCzk: Double,
    val advanceCzk: Double,
    val receivedCzk: Double,
    val totalPaidCzk: Double,
    val diffCzk: Double,
)

data class PaydayCountdown(
    val nextPayday: LocalDate,
    val daysRemaining: Long,
    val isToday: Boolean,
)

object ExtrasCalculator {
    private val vacationKeywords = listOf(
        "vacat", "dovol", "urlop", "відпуст", "отпуск", "dovolena",
    )

    fun calculateDeductions(
        grossTotalCzk: Double,
        netAfterTaxCzk: Double,
        rules: List<DeductionRule>,
        monthMultiplier: Int = 1,
    ): DeductionsSummary {
        val active = rules.filter { it.enabled && it.value > 0.0 }
        if (active.isEmpty()) {
            return DeductionsSummary(
                lines = emptyList(),
                totalCzk = 0.0,
                finalNetCzk = netAfterTaxCzk,
            )
        }
        val mult = maxOf(1, monthMultiplier)
        val lines = active.map { rule ->
            val amt = if (rule.isPercent) {
                maxOf(0.0, grossTotalCzk) * (rule.value / 100.0)
            } else {
                rule.value * mult
            }
            DeductionLine(rule = rule, amountCzk = maxOf(0.0, amt))
        }
        val total = lines.sumOf { it.amountCzk }
        return DeductionsSummary(
            lines = lines,
            totalCzk = total,
            finalNetCzk = netAfterTaxCzk - total,
        )
    }

    fun isVacationShift(shift: ShiftTypeEntity, config: VacationConfig): Boolean {
        if (config.vacationShiftIds.isNotEmpty()) {
            return shift.id in config.vacationShiftIds
        }
        val haystack = buildString {
            append(shift.nameKey.orEmpty())
            append(' ')
            append(shift.customName)
            append(' ')
            append(shift.shortCode)
        }.lowercase(Locale.ROOT)
        return vacationKeywords.any { haystack.contains(it) }
    }

    fun calculateVacationStats(
        year: Int,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
        config: VacationConfig,
    ): VacationStats {
        val vacationIds = shifts.filter { isVacationShift(it, config) }.map { it.id }.toSet()
        val startEpoch = LocalDate.of(year, 1, 1).toEpochDay()
        val endEpoch = LocalDate.of(year, 12, 31).toEpochDay()
        val used = entries.count { entry ->
            entry.dateEpochDay in startEpoch..endEpoch &&
                entry.shiftTypeId != null &&
                entry.shiftTypeId in vacationIds
        }
        return VacationStats(
            allowanceDays = maxOf(0, config.annualAllowanceDays),
            usedDays = used,
            remainingDays = config.annualAllowanceDays - used,
        )
    }

    fun calculateHoursNorm(workedHours: Double, normHours: Double): HoursNormStats {
        val safeNorm = if (normHours > 0.0) normHours else 0.0
        val delta = workedHours - safeNorm
        val progress = if (safeNorm > 0.0) {
            (workedHours / safeNorm).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        return HoursNormStats(
            workedHours = workedHours,
            normHours = safeNorm,
            deltaHours = delta,
            progress = progress,
        )
    }

    fun calculateReconciliation(
        expectedNetCzk: Double,
        record: PayslipRecord?,
    ): ReconciliationResult {
        val advance = record?.advanceCzk ?: 0.0
        val received = record?.receivedCzk ?: 0.0
        val totalPaid = advance + received
        return ReconciliationResult(
            expectedNetCzk = expectedNetCzk,
            advanceCzk = advance,
            receivedCzk = received,
            totalPaidCzk = totalPaid,
            diffCzk = totalPaid - expectedNetCzk,
        )
    }

    /**
     * Computes the next payday from [today] given a configured day-of-month (1..31).
     * Clamps to the month's last day when shorter (e.g. 31 in February -> 28/29).
     * When [shiftToPreviousWorkday] is true, weekend days and enabled holidays move backward.
     */
    fun calculateNextPayday(
        today: LocalDate,
        paydayDay: Int?,
        shiftToPreviousWorkday: Boolean,
        settings: AppSettings = AppSettings(),
    ): PaydayCountdown? {
        val day = paydayDay?.takeIf { it in 1..31 } ?: return null

        fun resolveForMonth(ym: YearMonth): LocalDate {
            var candidate = ym.atDay(minOf(day, ym.lengthOfMonth()))
            if (shiftToPreviousWorkday) {
                var guard = 0
                while (guard < 14) {
                    val isWeekend = candidate.dayOfWeek == DayOfWeek.SATURDAY ||
                        candidate.dayOfWeek == DayOfWeek.SUNDAY
                    val isHoliday = HolidayCalculator.getEnabledHolidaysForDate(candidate, settings).isNotEmpty()
                    if (!isWeekend && !isHoliday) break
                    candidate = candidate.minusDays(1)
                    guard++
                }
            }
            return candidate
        }

        val currentYm = YearMonth.from(today)
        var target = resolveForMonth(currentYm)
        if (target.isBefore(today)) {
            target = resolveForMonth(currentYm.plusMonths(1))
        }
        val days = ChronoUnit.DAYS.between(today, target).coerceAtLeast(0L)
        return PaydayCountdown(
            nextPayday = target,
            daysRemaining = days,
            isToday = days == 0L,
        )
    }
}
