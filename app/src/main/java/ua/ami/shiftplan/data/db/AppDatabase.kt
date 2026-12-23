package ua.ami.shiftplan.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Database(
    entities = [
        ShiftTypeEntity::class,
        DayEntryEntity::class,
        MonthlyBonusEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun shiftTypeDao(): ShiftTypeDao
    abstract fun dayEntryDao(): DayEntryDao
    abstract fun monthlyBonusDao(): MonthlyBonusDao

    companion object {
        private const val DB_NAME = "shiftplan.db"
        private val seedMutex = Mutex()

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE day_entries ADD COLUMN overrideHourlyRateCzk REAL")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE day_entries ADD COLUMN workedHours REAL")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE day_entries ADD COLUMN reminderAsAlarm INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun create(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                DB_NAME,
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                .build()
        }

        /**
         * Non-destructive SQLite integrity probe executed after app upgrades.
         * Never deletes or modifies user calendar entries.
         */
        fun verifyIntegrity(db: AppDatabase): Boolean {
            return runCatching {
                db.openHelper.readableDatabase.query("PRAGMA integrity_check").use { cursor ->
                    cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
                }
            }.getOrDefault(false)
        }

        private val LEGACY_KEYS_TO_REMOVE = setOf("morning", "afternoon", "night", "birthday", "holiday")
        private val REQUIRED_DEFAULT_KEYS = setOf("day_off", "sick", "vacation", "other")

        /**
         * Serialized single-entry seed + cleanup of legacy work shifts/abbreviations
         * while preserving any previously logged hours on existing day entries.
         */
        suspend fun seedDefaultsIfNeeded(db: AppDatabase) {
            seedMutex.withLock {
                val quickCheck = db.shiftTypeDao().getAll()
                val alreadyClean = quickCheck.size >= REQUIRED_DEFAULT_KEYS.size &&
                    quickCheck.none { it.customName.isBlank() && it.nameKey in LEGACY_KEYS_TO_REMOVE } &&
                    quickCheck.filter { it.customName.isBlank() && it.nameKey in REQUIRED_DEFAULT_KEYS }
                        .let { defaults ->
                            defaults.mapNotNull { it.nameKey }.toSet() == REQUIRED_DEFAULT_KEYS &&
                                defaults.size == REQUIRED_DEFAULT_KEYS.size &&
                                defaults.none { it.isPaid || it.startMinutes != 0 || it.endMinutes != 0 || it.breakMinutes != 0 }
                        }
                if (alreadyClean) return@withLock

                db.withTransaction {
                    val existing = db.shiftTypeDao().getAll()
                    if (existing.isEmpty()) {
                        db.shiftTypeDao().insertAll(defaultShiftTypes())
                        return@withTransaction
                    }

                    // 1. Remove legacy auto-seeded work shifts/birthday/holiday rows while preserving hours
                    val legacyRows = existing.filter {
                        it.customName.isBlank() && it.nameKey in LEGACY_KEYS_TO_REMOVE
                    }
                    if (legacyRows.isNotEmpty()) {
                        val legacyById = legacyRows.associateBy { it.id }
                        val allEntries = db.dayEntryDao().getAll()
                        val migratedEntries = allEntries.mapNotNull { entry ->
                            val legacy = entry.shiftTypeId?.let { legacyById[it] } ?: return@mapNotNull null
                            val preservedHours = entry.workedHours
                                ?: legacy.paidHours.takeIf { legacy.isPaid && it > 0.0 }
                            entry.copy(shiftTypeId = null, workedHours = preservedHours)
                        }
                        if (migratedEntries.isNotEmpty()) {
                            db.dayEntryDao().upsertAll(migratedEntries)
                        }
                        legacyRows.forEach { db.shiftTypeDao().delete(it) }
                    }

                    // 2. Deduplicate remaining auto-seeded rows sharing the same nameKey
                    val remaining = db.shiftTypeDao().getAll()
                    val seenByKey = mutableMapOf<String, ShiftTypeEntity>()
                    val duplicatesToRemove = mutableListOf<ShiftTypeEntity>()
                    val remapIds = mutableMapOf<Long, Long>()

                    for (shift in remaining.sortedBy { it.id }) {
                        val key = shift.nameKey
                        if (!key.isNullOrBlank() && shift.customName.isBlank()) {
                            val kept = seenByKey[key]
                            if (kept == null) {
                                seenByKey[key] = shift
                            } else {
                                remapIds[shift.id] = kept.id
                                duplicatesToRemove.add(shift)
                            }
                        }
                    }

                    if (duplicatesToRemove.isNotEmpty()) {
                        val allEntries = db.dayEntryDao().getAll()
                        val updatedEntries = allEntries.mapNotNull { entry ->
                            val newShiftId = entry.shiftTypeId?.let { remapIds[it] }
                            if (newShiftId != null) entry.copy(shiftTypeId = newShiftId) else null
                        }
                        if (updatedEntries.isNotEmpty()) {
                            db.dayEntryDao().upsertAll(updatedEntries)
                        }
                        duplicatesToRemove.forEach { dup ->
                            db.shiftTypeDao().delete(dup)
                        }
                    }

                    // 3. Ensure default statuses don't inject phantom 8h automatically
                    val defaults = defaultShiftTypes()
                    val defaultsByKey = defaults.associateBy { it.nameKey }
                    val afterDedup = db.shiftTypeDao().getAll()
                    val presentKeys = mutableSetOf<String>()

                    afterDedup.forEach { shift ->
                        val key = shift.nameKey
                        if (key in REQUIRED_DEFAULT_KEYS && shift.customName.isBlank()) {
                            presentKeys.add(key!!)
                            if (shift.isPaid || shift.startMinutes != 0 || shift.endMinutes != 0 || shift.breakMinutes != 0) {
                                val target = defaultsByKey[key]
                                db.shiftTypeDao().update(
                                    shift.copy(
                                        startMinutes = 0,
                                        endMinutes = 0,
                                        breakMinutes = 0,
                                        isPaid = false,
                                        sortOrder = target?.sortOrder ?: shift.sortOrder,
                                    )
                                )
                            }
                        }
                    }

                    val missingDefaults = defaults.filter { it.nameKey !in presentKeys }
                    if (missingDefaults.isNotEmpty()) {
                        db.shiftTypeDao().insertAll(missingDefaults)
                    }
                }
            }
        }

        fun defaultShiftTypes(): List<ShiftTypeEntity> = listOf(
            ShiftTypeEntity(
                shortCode = "OFF",
                nameKey = "day_off",
                colorHex = 0xFFA5D6A7L, // Pastel sage green
                iconName = "weekend",
                startMinutes = 0,
                endMinutes = 0,
                breakMinutes = 0,
                isPaid = false,
                sortOrder = 0,
            ),
            ShiftTypeEntity(
                shortCode = "SICK",
                nameKey = "sick",
                colorHex = 0xFFEF9A9AL, // Soft coral
                iconName = "medical_services",
                startMinutes = 0,
                endMinutes = 0,
                breakMinutes = 0,
                isPaid = false,
                sortOrder = 1,
            ),
            ShiftTypeEntity(
                shortCode = "VAC",
                nameKey = "vacation",
                colorHex = 0xFFCE93D8L, // Soft lavender
                iconName = "flight",
                startMinutes = 0,
                endMinutes = 0,
                breakMinutes = 0,
                isPaid = false,
                sortOrder = 2,
            ),
            ShiftTypeEntity(
                shortCode = "OTH",
                nameKey = "other",
                colorHex = 0xFF81D4FAL, // Sky blue
                iconName = "event_note",
                startMinutes = 0,
                endMinutes = 0,
                breakMinutes = 0,
                isPaid = false,
                sortOrder = 3,
            ),
        )
    }
}
