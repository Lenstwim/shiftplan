package ua.ami.shiftplan.domain

import ua.ami.shiftplan.data.DayDraft
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import java.time.DayOfWeek
import java.time.LocalDate

object PatternGenerator {
    fun monFriHours(
        start: LocalDate,
        end: LocalDate,
        workHours: Double,
        shifts: List<ShiftTypeEntity>,
    ): Map<Long, DayDraft> {
        val dayOffId = shifts.firstOrNull { it.nameKey == "day_off" }?.id
        val result = mutableMapOf<Long, DayDraft>()
        var d = start
        while (!d.isAfter(end)) {
            val isWeekend = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
            result[d.toEpochDay()] = if (isWeekend) {
                DayDraft(shiftTypeId = dayOffId, workedHours = null)
            } else {
                DayDraft(shiftTypeId = null, workedHours = workHours)
            }
            d = d.plusDays(1)
        }
        return result
    }

    fun twoOnTwoOff(
        start: LocalDate,
        end: LocalDate,
        workHours: Double,
        offShiftId: Long?,
    ): Map<Long, DayDraft> {
        val result = mutableMapOf<Long, DayDraft>()
        var d = start
        var idx = 0
        while (!d.isAfter(end)) {
            result[d.toEpochDay()] = if (idx % 4 < 2) {
                DayDraft(shiftTypeId = null, workedHours = workHours)
            } else {
                DayDraft(shiftTypeId = offShiftId, workedHours = null)
            }
            d = d.plusDays(1)
            idx++
        }
        return result
    }

    fun repeatPattern(
        start: LocalDate,
        end: LocalDate,
        pattern: List<DayDraft>,
    ): Map<Long, DayDraft> {
        if (pattern.isEmpty()) return emptyMap()
        val result = mutableMapOf<Long, DayDraft>()
        var d = start
        var idx = 0
        while (!d.isAfter(end)) {
            result[d.toEpochDay()] = pattern[idx % pattern.size]
            d = d.plusDays(1)
            idx++
        }
        return result
    }
}
