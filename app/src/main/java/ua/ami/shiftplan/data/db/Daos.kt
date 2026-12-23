package ua.ami.shiftplan.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ShiftTypeDao {
    @Query("SELECT * FROM shift_types ORDER BY sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<ShiftTypeEntity>>

    @Query("SELECT * FROM shift_types ORDER BY sortOrder ASC, id ASC")
    suspend fun getAll(): List<ShiftTypeEntity>

    @Query("SELECT * FROM shift_types WHERE id = :id")
    suspend fun getById(id: Long): ShiftTypeEntity?

    @Query("SELECT COUNT(*) FROM shift_types")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(shift: ShiftTypeEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(shifts: List<ShiftTypeEntity>)

    @Update
    suspend fun update(shift: ShiftTypeEntity)

    @Delete
    suspend fun delete(shift: ShiftTypeEntity)

    @Query("DELETE FROM shift_types")
    suspend fun deleteAll()
}

@Dao
interface DayEntryDao {
    @Query("SELECT * FROM day_entries WHERE dateEpochDay BETWEEN :startEpoch AND :endEpoch ORDER BY dateEpochDay ASC")
    fun observeRange(startEpoch: Long, endEpoch: Long): Flow<List<DayEntryEntity>>

    @Query("SELECT * FROM day_entries ORDER BY dateEpochDay ASC")
    fun observeAll(): Flow<List<DayEntryEntity>>

    @Query("SELECT * FROM day_entries WHERE dateEpochDay BETWEEN :startEpoch AND :endEpoch ORDER BY dateEpochDay ASC")
    suspend fun getRange(startEpoch: Long, endEpoch: Long): List<DayEntryEntity>

    @Query("SELECT * FROM day_entries ORDER BY dateEpochDay ASC")
    suspend fun getAll(): List<DayEntryEntity>

    @Query("SELECT * FROM day_entries WHERE dateEpochDay = :epochDay")
    suspend fun getByDate(epochDay: Long): DayEntryEntity?

    @Query("SELECT * FROM day_entries WHERE reminderTimeMinutes IS NOT NULL AND dateEpochDay >= :fromEpochDay")
    suspend fun getFutureReminders(fromEpochDay: Long): List<DayEntryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: DayEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<DayEntryEntity>)

    @Query("DELETE FROM day_entries WHERE dateEpochDay = :epochDay")
    suspend fun deleteByDate(epochDay: Long)

    @Query("DELETE FROM day_entries")
    suspend fun deleteAll()
}

@Dao
interface MonthlyBonusDao {
    @Query("SELECT * FROM monthly_bonuses WHERE yearMonth = :yearMonth")
    fun observeForMonth(yearMonth: String): Flow<MonthlyBonusEntity?>

    @Query("SELECT * FROM monthly_bonuses")
    fun observeAll(): Flow<List<MonthlyBonusEntity>>

    @Query("SELECT * FROM monthly_bonuses")
    suspend fun getAll(): List<MonthlyBonusEntity>

    @Query("SELECT * FROM monthly_bonuses WHERE yearMonth = :yearMonth")
    suspend fun getForMonth(yearMonth: String): MonthlyBonusEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bonus: MonthlyBonusEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(bonuses: List<MonthlyBonusEntity>)

    @Query("DELETE FROM monthly_bonuses WHERE yearMonth = :yearMonth")
    suspend fun deleteForMonth(yearMonth: String)

    @Query("DELETE FROM monthly_bonuses")
    suspend fun deleteAll()
}
