package ua.ami.shiftplan.data

import androidx.room.withTransaction
import ua.ami.shiftplan.data.db.AppDatabase
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.MonthlyBonusEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.YearMonth

data class DayDraft(
    val shiftTypeId: Long?,
    val workedHours: Double?,
)

data class ImportedDayEntry(
    val shiftTypeId: Long?,
    val workedHours: Double?,
    val note: String? = null,
)

class ShiftRepository(private val db: AppDatabase) {
    private val shiftDao = db.shiftTypeDao()
    private val dayDao = db.dayEntryDao()
    private val bonusDao = db.monthlyBonusDao()

    val shiftTypesFlow: Flow<List<ShiftTypeEntity>> = shiftDao.observeAll()
    val allEntriesFlow: Flow<List<DayEntryEntity>> = dayDao.observeAll()
    val allMonthlyBonusesFlow: Flow<List<MonthlyBonusEntity>> = bonusDao.observeAll()

    fun observeMonth(yearMonth: YearMonth): Flow<List<DayEntryEntity>> =
        dayDao.observeRange(yearMonth.atDay(1).toEpochDay(), yearMonth.atEndOfMonth().toEpochDay())

    fun observeRange(start: LocalDate, end: LocalDate): Flow<List<DayEntryEntity>> =
        dayDao.observeRange(start.toEpochDay(), end.toEpochDay())

    fun observeMonthlyBonus(yearMonth: YearMonth): Flow<MonthlyBonusEntity?> =
        bonusDao.observeForMonth(yearMonth.toString())

    suspend fun getShiftTypes(): List<ShiftTypeEntity> = shiftDao.getAll()

    suspend fun saveShiftType(shift: ShiftTypeEntity): Long = shiftDao.insert(shift)

    suspend fun deleteShiftType(shift: ShiftTypeEntity) = shiftDao.delete(shift)

    suspend fun getEntry(date: LocalDate): DayEntryEntity? = dayDao.getByDate(date.toEpochDay())

    suspend fun getEntriesInRange(start: LocalDate, end: LocalDate): List<DayEntryEntity> =
        dayDao.getRange(start.toEpochDay(), end.toEpochDay())

    suspend fun getAllEntries(): List<DayEntryEntity> = dayDao.getAll()

    suspend fun getAllMonthlyBonuses(): List<MonthlyBonusEntity> = bonusDao.getAll()

    suspend fun getFutureReminders(fromDate: LocalDate = LocalDate.now()): List<DayEntryEntity> =
        dayDao.getFutureReminders(fromDate.toEpochDay())

    suspend fun upsertEntry(entry: DayEntryEntity) {
        if (entry.isEmpty) {
            dayDao.deleteByDate(entry.dateEpochDay)
        } else {
            dayDao.upsert(entry)
        }
    }

    suspend fun setShiftForDay(date: LocalDate, shiftTypeId: Long?) {
        setDayDraft(date, shiftTypeId = shiftTypeId, workedHours = null)
    }

    suspend fun setDayDraft(date: LocalDate, shiftTypeId: Long?, workedHours: Double?) {
        val epoch = date.toEpochDay()
        val existing = dayDao.getByDate(epoch)
        val updated = (existing ?: DayEntryEntity(dateEpochDay = epoch)).copy(
            shiftTypeId = shiftTypeId,
            workedHours = workedHours,
        )
        upsertEntry(updated)
    }

    suspend fun applyBatchChanges(updates: Map<Long, Long?>) {
        db.withTransaction {
            updates.forEach { (epoch, shiftId) ->
                val existing = dayDao.getByDate(epoch)
                val updated = (existing ?: DayEntryEntity(dateEpochDay = epoch)).copy(shiftTypeId = shiftId)
                if (updated.isEmpty) {
                    dayDao.deleteByDate(epoch)
                } else {
                    dayDao.upsert(updated)
                }
            }
        }
    }

    suspend fun applyBatchDrafts(updates: Map<Long, DayDraft>) {
        db.withTransaction {
            updates.forEach { (epoch, draft) ->
                val existing = dayDao.getByDate(epoch)
                val updated = (existing ?: DayEntryEntity(dateEpochDay = epoch)).copy(
                    shiftTypeId = draft.shiftTypeId,
                    workedHours = draft.workedHours,
                )
                if (updated.isEmpty) {
                    dayDao.deleteByDate(epoch)
                } else {
                    dayDao.upsert(updated)
                }
            }
        }
    }

    suspend fun applyImportedEntries(updates: Map<Long, ImportedDayEntry>) {
        if (updates.isEmpty()) return
        db.withTransaction {
            updates.forEach { (epoch, imported) ->
                val existing = dayDao.getByDate(epoch)
                val mergedNote = when {
                    !imported.note.isNullOrBlank() -> imported.note
                    else -> existing?.note.orEmpty()
                }
                val updated = (existing ?: DayEntryEntity(dateEpochDay = epoch)).copy(
                    shiftTypeId = imported.shiftTypeId,
                    workedHours = imported.workedHours,
                    note = mergedNote,
                )
                if (updated.isEmpty) {
                    dayDao.deleteByDate(epoch)
                } else {
                    dayDao.upsert(updated)
                }
            }
        }
    }

    /**
     * Merges resolved Shifter import items inside a single transaction while preserving
     * existing bonuses, reminders, photos, and hourly rate overrides.
     */
    suspend fun mergeShifterEntries(entriesToUpsert: List<DayEntryEntity>) {
        if (entriesToUpsert.isEmpty()) return
        db.withTransaction {
            val nonEmpty = entriesToUpsert.filterNot { it.isEmpty }
            if (nonEmpty.isNotEmpty()) {
                dayDao.upsertAll(nonEmpty)
            }
        }
    }

    suspend fun saveMonthlyBonus(yearMonth: YearMonth, amountCzk: Double, note: String) {
        val key = yearMonth.toString()
        if (amountCzk == 0.0 && note.isBlank()) {
            bonusDao.deleteForMonth(key)
        } else {
            bonusDao.upsert(MonthlyBonusEntity(yearMonth = key, amountCzk = amountCzk, note = note))
        }
    }

    suspend fun restoreBackup(
        shifts: List<ShiftTypeEntity>,
        entries: List<DayEntryEntity>,
        bonuses: List<MonthlyBonusEntity>,
    ) {
        db.withTransaction {
            dayDao.deleteAll()
            bonusDao.deleteAll()
            shiftDao.deleteAll()
            if (shifts.isNotEmpty()) {
                shiftDao.insertAll(shifts)
            } else {
                shiftDao.insertAll(AppDatabase.defaultShiftTypes())
            }
            if (entries.isNotEmpty()) {
                dayDao.upsertAll(entries)
            }
            if (bonuses.isNotEmpty()) {
                bonusDao.upsertAll(bonuses)
            }
        }
    }
}
