package ua.ami.shiftplan.ui.stats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ua.ami.shiftplan.data.ShiftRepository
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.MonthlyBonusEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.domain.PeriodSalarySummary
import ua.ami.shiftplan.domain.SalaryCalculator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

enum class StatsPeriodMode {
    DAY,
    WEEK,
    MONTH,
    YEAR,
    RANGE,
}

data class StatsUiState(
    val mode: StatsPeriodMode = StatsPeriodMode.MONTH,
    val startDate: LocalDate = YearMonth.now().atDay(1),
    val endDate: LocalDate = YearMonth.now().atEndOfMonth(),
    val anchorMonth: YearMonth = YearMonth.now(),
    val summary: PeriodSalarySummary? = null,
    val settings: AppSettings = AppSettings(),
    val currentMonthlyBonus: MonthlyBonusEntity? = null,
    val allEntries: List<DayEntryEntity> = emptyList(),
    val shifts: List<ShiftTypeEntity> = emptyList(),
    val monthlyBonuses: List<MonthlyBonusEntity> = emptyList(),
)

private data class PeriodSelection(
    val mode: StatsPeriodMode,
    val anchorDate: LocalDate,
    val customStart: LocalDate,
    val customEnd: LocalDate,
)

class StatsViewModel(
    private val repository: ShiftRepository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    private val _selection = MutableStateFlow(
        PeriodSelection(
            mode = StatsPeriodMode.MONTH,
            anchorDate = LocalDate.now(),
            customStart = YearMonth.now().atDay(1),
            customEnd = YearMonth.now().atEndOfMonth(),
        )
    )

    val uiState: StateFlow<StatsUiState> = combine(
        _selection,
        repository.shiftTypesFlow,
        repository.allEntriesFlow,
        repository.allMonthlyBonusesFlow,
        settingsStore.settingsFlow,
    ) { sel, shifts, entries, bonuses, settings ->
        val (start, end) = resolveRange(sel)
        val applyMonthlyAdjustments = sel.mode == StatsPeriodMode.MONTH ||
            sel.mode == StatsPeriodMode.YEAR ||
            sel.mode == StatsPeriodMode.RANGE

        val summary = SalaryCalculator.calculatePeriod(
            start = start,
            end = end,
            entries = entries,
            shifts = shifts,
            monthlyBonuses = bonuses,
            settings = settings,
            applyMonthlyTaxAdjustments = applyMonthlyAdjustments,
        )
        val anchorYm = YearMonth.from(sel.anchorDate)
        val mb = bonuses.firstOrNull { it.yearMonth == anchorYm.toString() }

        StatsUiState(
            mode = sel.mode,
            startDate = start,
            endDate = end,
            anchorMonth = anchorYm,
            summary = summary,
            settings = settings,
            currentMonthlyBonus = mb,
            allEntries = entries,
            shifts = shifts,
            monthlyBonuses = bonuses,
        )
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = StatsUiState(),
        )

    fun setMode(mode: StatsPeriodMode) {
        _selection.value = _selection.value.copy(mode = mode)
    }

    fun stepPeriod(direction: Int) {
        val cur = _selection.value
        val step = direction.toLong()
        val nextAnchor = when (cur.mode) {
            StatsPeriodMode.DAY -> cur.anchorDate.plusDays(step)
            StatsPeriodMode.WEEK -> cur.anchorDate.plusWeeks(step)
            StatsPeriodMode.MONTH -> cur.anchorDate.plusMonths(step)
            StatsPeriodMode.YEAR -> cur.anchorDate.plusYears(step)
            StatsPeriodMode.RANGE -> cur.anchorDate
        }
        _selection.value = cur.copy(anchorDate = nextAnchor)
    }

    fun setCustomRange(start: LocalDate, end: LocalDate) {
        val safeStart = if (end.isBefore(start)) end else start
        val safeEnd = if (end.isBefore(start)) start else end
        _selection.value = _selection.value.copy(
            mode = StatsPeriodMode.RANGE,
            customStart = safeStart,
            customEnd = safeEnd,
        )
    }

    fun saveMonthlyBonus(yearMonth: YearMonth, amountCzk: Double, note: String) {
        viewModelScope.launch {
            repository.saveMonthlyBonus(yearMonth, amountCzk, note)
        }
    }

    private fun resolveRange(sel: PeriodSelection): Pair<LocalDate, LocalDate> = when (sel.mode) {
        StatsPeriodMode.DAY -> sel.anchorDate to sel.anchorDate
        StatsPeriodMode.WEEK -> {
            val mon = sel.anchorDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            mon to mon.plusDays(6)
        }
        StatsPeriodMode.MONTH -> {
            val ym = YearMonth.from(sel.anchorDate)
            ym.atDay(1) to ym.atEndOfMonth()
        }
        StatsPeriodMode.YEAR -> {
            LocalDate.of(sel.anchorDate.year, 1, 1) to LocalDate.of(sel.anchorDate.year, 12, 31)
        }
        StatsPeriodMode.RANGE -> sel.customStart to sel.customEnd
    }

    companion object {
        fun factory(
            repository: ShiftRepository,
            settingsStore: SettingsStore,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return StatsViewModel(repository, settingsStore) as T
            }
        }
    }
}
