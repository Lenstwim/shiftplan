package ua.ami.shiftplan.ui.month

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ua.ami.shiftplan.data.DayDraft
import ua.ami.shiftplan.data.ShiftRepository
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.domain.PatternGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

enum class MonthBottomMode {
    NONE,
    FILL,
    EDIT,
}

sealed interface FillSelection {
    data object Erase : FillSelection
    data class Hours(val hours: Double) : FillSelection
    data class Status(val shiftTypeId: Long) : FillSelection
}

data class MonthUiState(
    val shifts: List<ShiftTypeEntity> = emptyList(),
    val entriesByDate: Map<Long, DayEntryEntity> = emptyMap(),
    val settings: AppSettings = AppSettings(),
)

class MonthViewModel(
    private val repository: ShiftRepository,
    private val settingsStore: SettingsStore,
    private val onShiftsMutated: (() -> Unit)? = null,
) : ViewModel() {

    val dataState: StateFlow<MonthUiState> = combine(
        repository.shiftTypesFlow,
        repository.allEntriesFlow,
        settingsStore.settingsFlow,
    ) { shifts, entries, settings ->
        MonthUiState(
            shifts = shifts,
            entriesByDate = entries.associateBy { it.dateEpochDay },
            settings = settings,
        )
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = MonthUiState(),
        )

    private val _bottomMode = MutableStateFlow(MonthBottomMode.NONE)
    val bottomMode: StateFlow<MonthBottomMode> = _bottomMode.asStateFlow()

    private val _fillSelection = MutableStateFlow<FillSelection>(FillSelection.Hours(8.0))
    val fillSelection: StateFlow<FillSelection> = _fillSelection.asStateFlow()

    private val _rangeStart = MutableStateFlow<LocalDate?>(null)
    val rangeStart: StateFlow<LocalDate?> = _rangeStart.asStateFlow()

    private val _rangeEnd = MutableStateFlow<LocalDate?>(null)
    val rangeEnd: StateFlow<LocalDate?> = _rangeEnd.asStateFlow()

    // Draft edits in EDIT mode: epochDay -> DayDraft (status + workedHours)
    private val _draftChanges = MutableStateFlow<Map<Long, DayDraft>>(emptyMap())
    val draftChanges: StateFlow<Map<Long, DayDraft>> = _draftChanges.asStateFlow()

    // Undo stack stores previous snapshots of _draftChanges
    private val undoStack = ArrayDeque<Map<Long, DayDraft>>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _clipboardPattern = MutableStateFlow<List<DayDraft>>(emptyList())
    val clipboardPattern: StateFlow<List<DayDraft>> = _clipboardPattern.asStateFlow()

    fun setBottomMode(mode: MonthBottomMode) {
        if (_bottomMode.value == mode) {
            _bottomMode.value = MonthBottomMode.NONE
            clearEditState()
            return
        }
        _bottomMode.value = mode
        clearEditState()
    }

    fun selectFill(selection: FillSelection) {
        _fillSelection.value = selection
    }

    fun fillDay(date: LocalDate) {
        val sel = _fillSelection.value
        viewModelScope.launch {
            when (sel) {
                FillSelection.Erase -> repository.setDayDraft(date, shiftTypeId = null, workedHours = null)
                is FillSelection.Hours -> repository.setDayDraft(date, shiftTypeId = null, workedHours = sel.hours)
                is FillSelection.Status -> repository.setDayDraft(date, shiftTypeId = sel.shiftTypeId, workedHours = null)
            }
            onShiftsMutated?.invoke()
        }
    }

    fun onEditModeDayTap(date: LocalDate) {
        val start = _rangeStart.value
        val end = _rangeEnd.value
        when {
            start == null -> {
                _rangeStart.value = date
                _rangeEnd.value = null
            }
            end == null -> {
                if (date.isBefore(start)) {
                    _rangeStart.value = date
                    _rangeEnd.value = start
                } else {
                    _rangeEnd.value = date
                }
            }
            else -> {
                _rangeStart.value = date
                _rangeEnd.value = null
            }
        }
    }

    fun setRangeBounds(start: LocalDate, end: LocalDate) {
        if (end.isBefore(start)) {
            _rangeStart.value = end
            _rangeEnd.value = start
        } else {
            _rangeStart.value = start
            _rangeEnd.value = end
        }
    }

    fun selectWholeMonth(yearMonth: YearMonth) {
        _rangeStart.value = yearMonth.atDay(1)
        _rangeEnd.value = yearMonth.atEndOfMonth()
    }

    fun effectiveDraft(date: LocalDate): DayDraft {
        val epoch = date.toEpochDay()
        val drafts = _draftChanges.value
        return drafts[epoch] ?: dataState.value.entriesByDate[epoch].let {
            DayDraft(shiftTypeId = it?.shiftTypeId, workedHours = it?.workedHours)
        }
    }

    private fun pushUndoSnapshot() {
        undoStack.addLast(_draftChanges.value)
        _canUndo.value = undoStack.isNotEmpty()
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        _draftChanges.value = undoStack.removeLast()
        _canUndo.value = undoStack.isNotEmpty()
    }

    fun assignDraftToRange(draft: DayDraft) {
        val (s, e) = currentRange() ?: return
        pushUndoSnapshot()
        val next = _draftChanges.value.toMutableMap()
        var d = s
        while (!d.isAfter(e)) {
            next[d.toEpochDay()] = draft
            d = d.plusDays(1)
        }
        _draftChanges.value = next
    }

    fun applyMonFriHours(fallbackMonth: YearMonth, workHours: Double = 8.0) {
        val (s, e) = currentRange() ?: (fallbackMonth.atDay(1) to fallbackMonth.atEndOfMonth())
        pushUndoSnapshot()
        val generated = PatternGenerator.monFriHours(s, e, workHours, dataState.value.shifts)
        _draftChanges.value = _draftChanges.value + generated
    }

    fun applyTwoOnTwoOff(fallbackMonth: YearMonth, workHours: Double = 12.0) {
        val (s, e) = currentRange() ?: (fallbackMonth.atDay(1) to fallbackMonth.atEndOfMonth())
        val offId = dataState.value.shifts.firstOrNull { it.nameKey == "day_off" }?.id
        pushUndoSnapshot()
        val generated = PatternGenerator.twoOnTwoOff(s, e, workHours, offId)
        _draftChanges.value = _draftChanges.value + generated
    }

    fun copyRange() {
        val (s, e) = currentRange() ?: return
        val pattern = mutableListOf<DayDraft>()
        var d = s
        while (!d.isAfter(e)) {
            pattern.add(effectiveDraft(d))
            d = d.plusDays(1)
        }
        _clipboardPattern.value = pattern
    }

    fun cutRange() {
        copyRange()
        assignDraftToRange(DayDraft(shiftTypeId = null, workedHours = null))
    }

    fun pastePattern(repeat: Boolean): Boolean {
        val pattern = _clipboardPattern.value
        if (pattern.isEmpty()) return false
        val (s, e) = currentRange() ?: return false
        pushUndoSnapshot()
        val next = _draftChanges.value.toMutableMap()
        if (repeat) {
            next.putAll(PatternGenerator.repeatPattern(s, e, pattern))
        } else {
            pattern.forEachIndexed { idx, draft ->
                next[s.plusDays(idx.toLong()).toEpochDay()] = draft
            }
        }
        _draftChanges.value = next
        return true
    }

    fun applyDraftChanges(onDone: (Boolean) -> Unit) {
        val changes = _draftChanges.value
        if (changes.isEmpty()) {
            onDone(false)
            return
        }
        viewModelScope.launch {
            repository.applyBatchDrafts(changes)
            clearEditState()
            _bottomMode.value = MonthBottomMode.NONE
            onShiftsMutated?.invoke()
            onDone(true)
        }
    }

    fun saveShiftType(shift: ShiftTypeEntity) {
        viewModelScope.launch {
            repository.saveShiftType(shift)
        }
    }

    fun deleteShiftType(shift: ShiftTypeEntity) {
        viewModelScope.launch {
            repository.deleteShiftType(shift)
        }
    }

    private fun currentRange(): Pair<LocalDate, LocalDate>? {
        val s = _rangeStart.value ?: return null
        val e = _rangeEnd.value ?: s
        return if (e.isBefore(s)) e to s else s to e
    }

    private fun clearEditState() {
        _rangeStart.value = null
        _rangeEnd.value = null
        _draftChanges.value = emptyMap()
        undoStack.clear()
        _canUndo.value = false
    }

    companion object {
        fun factory(
            repository: ShiftRepository,
            settingsStore: SettingsStore,
            onShiftsMutated: (() -> Unit)? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MonthViewModel(repository, settingsStore, onShiftsMutated) as T
            }
        }
    }
}
