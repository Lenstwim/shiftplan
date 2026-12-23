package ua.ami.shiftplan

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.AutoAlarmRule
import ua.ami.shiftplan.data.prefs.DeductionRule
import ua.ami.shiftplan.data.prefs.ExtrasStore
import ua.ami.shiftplan.data.prefs.PayslipRecord
import ua.ami.shiftplan.data.prefs.VacationConfig
import ua.ami.shiftplan.domain.DayRateKind
import ua.ami.shiftplan.domain.ExtrasCalculator
import ua.ami.shiftplan.platform.AutoAlarmScheduler
import ua.ami.shiftplan.platform.CsvExporter
import ua.ami.shiftplan.platform.CsvSummaryLabels
import ua.ami.shiftplan.platform.ReminderScheduler
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewFeaturesTest {

    @Test
    fun deductions_appliesActiveFixedAndPercentRules() {
        val rules = listOf(
            DeductionRule(id = "1", name = "Housing", isPercent = false, value = 4000.0, enabled = true),
            DeductionRule(id = "2", name = "Union", isPercent = true, value = 2.0, enabled = true),
            DeductionRule(id = "3", name = "Ignored", isPercent = false, value = 9999.0, enabled = false),
        )
        val res = ExtrasCalculator.calculateDeductions(
            grossTotalCzk = 30_000.0,
            netAfterTaxCzk = 25_000.0,
            rules = rules,
            monthMultiplier = 1,
        )
        assertEquals(2, res.lines.size)
        assertEquals(4_600.0, res.totalCzk, 0.01)
        assertEquals(20_400.0, res.finalNetCzk, 0.01)
    }

    @Test
    fun vacationAndNorm_calculatesRemainingDaysAndOvertime() {
        val vacShift = ShiftTypeEntity(
            id = 10,
            shortCode = "V",
            nameKey = "shift_vacation",
            customName = "Vacation",
            colorHex = 0xFF22C55E,
            isPaid = false,
        )
        val dayShift = ShiftTypeEntity(
            id = 11,
            shortCode = "D",
            nameKey = "shift_day",
            customName = "Day",
            colorHex = 0xFF3B82F6,
            isPaid = true,
        )
        val entries = listOf(
            DayEntryEntity(dateEpochDay = LocalDate.of(2026, 5, 4).toEpochDay(), shiftTypeId = 10),
            DayEntryEntity(dateEpochDay = LocalDate.of(2026, 5, 5).toEpochDay(), shiftTypeId = 10),
            DayEntryEntity(dateEpochDay = LocalDate.of(2026, 5, 6).toEpochDay(), shiftTypeId = 11),
            // Previous year entry must not be counted in 2026
            DayEntryEntity(dateEpochDay = LocalDate.of(2025, 12, 20).toEpochDay(), shiftTypeId = 10),
        )
        val stats = ExtrasCalculator.calculateVacationStats(
            year = 2026,
            entries = entries,
            shifts = listOf(vacShift, dayShift),
            config = VacationConfig(annualAllowanceDays = 20),
        )
        assertEquals(2, stats.usedDays)
        assertEquals(18, stats.remainingDays)

        val norm = ExtrasCalculator.calculateHoursNorm(workedHours = 180.0, normHours = 168.0)
        assertEquals(12.0, norm.deltaHours, 0.01)
        assertEquals(1f, norm.progress, 0.001f)
    }

    @Test
    fun reconciliation_computesPaidTotalAndDifference() {
        val rec = PayslipRecord(
            yearMonth = "2026-12",
            advanceCzk = 10_000.0,
            receivedCzk = 19_500.0,
            expectedNetCzk = 30_000.0,
        )
        val res = ExtrasCalculator.calculateReconciliation(30_000.0, rec)
        assertEquals(29_500.0, res.totalPaidCzk, 0.01)
        assertEquals(-500.0, res.diffCzk, 0.01)
    }

    @Test
    fun autoAlarm_computesLeadTimeAndAvoidsManualRequestCodeCollision() {
        val zone = ZoneId.of("UTC")
        val targetDate = LocalDate.of(2026, 12, 30)
        val nowMillis = LocalDateTime.of(2026, 12, 29, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val trigger = AutoAlarmScheduler.computeTriggerMillis(
            date = targetDate,
            shiftStartMinutes = 360, // 06:00
            leadMinutes = 60,
            nowMillis = nowMillis,
            zoneId = zone,
        )
        val expected = LocalDateTime.of(targetDate, LocalTime.of(5, 0)).atZone(zone).toInstant().toEpochMilli()
        assertNotNull(trigger)
        assertEquals(expected, trigger)

        val past = AutoAlarmScheduler.computeTriggerMillis(
            date = LocalDate.of(2026, 12, 28),
            shiftStartMinutes = 360,
            leadMinutes = 60,
            nowMillis = nowMillis,
            zoneId = zone,
        )
        assertNull(past)

        val epoch = targetDate.toEpochDay()
        assertTrue(AutoAlarmScheduler.requestCodeFor(epoch) != ReminderScheduler.notificationIdFor(epoch))
    }

    @Test
    fun csvExporter_addsUtf8BomAndNeutralizesFormulaInjection() {
        assertEquals("'=SUM(A1:A2)", CsvExporter.escapeCsvCell("=SUM(A1:A2)"))
        assertEquals("'+cmd", CsvExporter.escapeCsvCell("+cmd"))
        assertEquals("'@evil", CsvExporter.escapeCsvCell("@evil"))
        assertEquals("\"a;\"\"b\"\"\"", CsvExporter.escapeCsvCell("a;\"b\""))

        val shift = ShiftTypeEntity(id = 1, shortCode = "D", customName = "Day", colorHex = 0xFF0D9488, startMinutes = 360, endMinutes = 840)
        val date = LocalDate.of(2026, 12, 1)
        val entry = DayEntryEntity(dateEpochDay = date.toEpochDay(), shiftTypeId = 1, note = "=1+1")
        val csv = CsvExporter.buildCsvContent(
            start = date,
            end = date,
            entries = listOf(entry),
            shifts = listOf(shift),
            monthlyBonuses = emptyList(),
            settings = AppSettings(),
            deductionRules = emptyList(),
            locale = Locale.ENGLISH,
            headerLabels = listOf("Date", "Day", "Shift", "Time", "Hours", "Type", "Rate", "Earn", "Bonus", "Note"),
            shiftNameResolver = { it.customName },
            rateKindResolver = {
                when (it) {
                    DayRateKind.REGULAR -> "Regular"
                    DayRateKind.WEEKEND -> "Weekend"
                    DayRateKind.HOLIDAY -> "Holiday"
                }
            },
            summaryLabels = CsvSummaryLabels("Hours", "Shifts", "Bonuses", "Gross", "Tax", "Deductions", "Net"),
        )
        assertTrue(csv.startsWith("\uFEFFDate;Day;Shift"))
        assertTrue(csv.contains("'=1+1"))
    }

    @Test
    fun extrasStore_persistsAllNewState() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        val store = ExtrasStore(context)

        store.saveDeduction(DeductionRule(id = "d1", name = "Meals", isPercent = false, value = 1200.0))
        store.savePayslip(PayslipRecord(yearMonth = "2026-12", advanceCzk = 5000.0, receivedCzk = 15000.0, expectedNetCzk = 20000.0))
        store.updateVacationConfig { it.copy(annualAllowanceDays = 25, monthlyNormHours = 160.0) }
        store.setAutoAlarmEnabled(true)
        store.saveAutoAlarmRule(AutoAlarmRule(shiftTypeId = 1L, enabled = true, leadMinutes = 75))

        val loaded = store.getState()
        assertEquals(1, loaded.deductions.size)
        assertEquals(25, loaded.vacationConfig.annualAllowanceDays)
        assertEquals(160.0, loaded.vacationConfig.monthlyNormHours, 0.01)
        assertTrue(loaded.autoAlarmEnabled)
        assertEquals(75, loaded.autoAlarmRules[1L]?.leadMinutes)
        assertEquals(15000.0, loaded.payslips["2026-12"]?.receivedCzk ?: 0.0, 0.01)
    }
}
