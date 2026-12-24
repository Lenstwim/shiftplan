package ua.ami.shiftplan

import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ua.ami.shiftplan.data.backup.ShifterImportError
import ua.ami.shiftplan.data.backup.ShifterParseException
import ua.ami.shiftplan.data.backup.ShifterParsedDay
import ua.ami.shiftplan.data.backup.ShifterParser
import ua.ami.shiftplan.data.backup.ShifterPreviewStatus
import ua.ami.shiftplan.data.backup.ShifterShiftRow
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShifterImporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `parseFecha handles 0-based months and rejects invalid values`() {
        assertEquals(LocalDate.of(2026, 12, 23), ShifterParser.parseFecha(20261123))
        assertEquals(LocalDate.of(2026, 1, 1), ShifterParser.parseFecha(20260001))
        assertNull(ShifterParser.parseFecha(20261201)) // month 12 is invalid (0-based 0..11)
        assertNull(ShifterParser.parseFecha(20260130)) // Feb 30 invalid
        assertNull(ShifterParser.parseFecha(10000000))
    }

    @Test
    fun `spanMinutes and shiftMinutes handle overnight split and manual durations`() {
        assertEquals(480, ShifterParser.spanMinutes("08:00", "16:00"))
        assertEquals(480, ShifterParser.spanMinutes("22:00", "06:00"))
        assertEquals(0, ShifterParser.spanMinutes(null, "16:00"))

        val splitShift = ShifterShiftRow(
            id = 1L,
            start1 = "08:00",
            end1 = "12:00",
            start2 = "14:00",
            end2 = "19:30",
            isSplit = true,
            breakMinutes = 30,
            isManualDuration = false,
            manualMinutes = 0,
        )
        assertEquals(540, ShifterParser.shiftMinutes(splitShift))

        val manualShift = splitShift.copy(
            isManualDuration = true,
            manualMinutes = 450,
        )
        assertEquals(450, ShifterParser.shiftMinutes(manualShift))
    }

    @Test
    fun `parseFromFile parses full Shifter SQLite schema without modifying source`() {
        val dbFile = tempFolder.newFile("Calendar.Shifter")
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE tablaTurnos (
                    _id INTEGER PRIMARY KEY,
                    horaInicio1 TEXT,
                    horaFinal1 TEXT,
                    horaInicio2 TEXT,
                    horaFinal2 TEXT,
                    turnoPartido INTEGER,
                    tiempoDescanso INTEGER,
                    calcularTiempoTurnoManual INTEGER,
                    tiempoTurno INTEGER
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE dias (
                    fecha INTEGER,
                    turno1 INTEGER,
                    turno2 INTEGER,
                    notas TEXT,
                    horasExtraT1 INTEGER,
                    horasExtraT2 INTEGER,
                    salidaAnticipadaT1 INTEGER,
                    salidaAnticipadaT2 INTEGER
                )
                """.trimIndent()
            )

            // Shift 1: overnight 22:00 -> 06:00 minus 30 min break = 450 min (7.5 h)
            db.execSQL(
                "INSERT INTO tablaTurnos VALUES (1, '22:00', '06:00', NULL, NULL, 0, 30, 0, 0)"
            )
            // Shift 2: split 08:00-12:00 + 13:00-17:00 minus 0 break = 480 min (8.0 h)
            db.execSQL(
                "INSERT INTO tablaTurnos VALUES (2, '08:00', '12:00', '13:00', '17:00', 1, 0, 0, 0)"
            )
            // Shift 3: manual 270 min (4.5 h)
            db.execSQL(
                "INSERT INTO tablaTurnos VALUES (3, '00:00', '00:00', NULL, NULL, 0, 0, 1, 270)"
            )

            // 2026-12-23: shift 1 (450) + extra 60 - early 30 = 480 min = 8.0 h
            db.execSQL(
                "INSERT INTO dias VALUES (20261123, 1, NULL, 'Night shift', 60, 0, 30, 0)"
            )
            // 2026-12-24: shift 2 (480) + shift 3 (270) = 750 min = 12.5 h
            db.execSQL(
                "INSERT INTO dias VALUES (20261124, 2, 3, '', 0, 0, 0, 0)"
            )
            // 2026-12-25: note only
            db.execSQL(
                "INSERT INTO dias VALUES (20261125, NULL, NULL, 'Holiday bonus', 0, 0, 0, 0)"
            )
            // Empty day should be ignored
            db.execSQL(
                "INSERT INTO dias VALUES (20261126, NULL, NULL, '', 0, 0, 0, 0)"
            )
        }

        val originalBytes = dbFile.readBytes()
        val parsed = ShifterParser.parseFromFile(dbFile)

        assertEquals(3, parsed.size)
        assertEquals(LocalDate.of(2026, 12, 23), parsed[0].date)
        assertEquals(8.0, parsed[0].workedHours!!, 0.001)
        assertEquals("Night shift", parsed[0].note)

        assertEquals(LocalDate.of(2026, 12, 24), parsed[1].date)
        assertEquals(12.5, parsed[1].workedHours!!, 0.001)

        assertEquals(LocalDate.of(2026, 12, 25), parsed[2].date)
        assertNull(parsed[2].workedHours)
        assertEquals("Holiday bonus", parsed[2].note)

        assertTrue("Original .Shifter file must not be modified", originalBytes.contentEquals(dbFile.readBytes()))
    }

    @Test
    fun `parseFromFile reports clear errors for invalid wrong or empty files`() {
        val textFile = tempFolder.newFile("not_db.Shifter")
        textFile.writeText("hello world")
        assertError(ShifterImportError.NOT_SQLITE_FILE) {
            ShifterParser.parseFromFile(textFile)
        }

        val wrongSchema = tempFolder.newFile("wrong.Shifter")
        SQLiteDatabase.openOrCreateDatabase(wrongSchema, null).use { db ->
            db.execSQL("CREATE TABLE other_table (_id INTEGER)")
        }
        assertError(ShifterImportError.MISSING_TABLES) {
            ShifterParser.parseFromFile(wrongSchema)
        }

        val emptyShifter = tempFolder.newFile("empty.Shifter")
        SQLiteDatabase.openOrCreateDatabase(emptyShifter, null).use { db ->
            db.execSQL("CREATE TABLE tablaTurnos (_id INTEGER, horaInicio1 TEXT, horaFinal1 TEXT)")
            db.execSQL("CREATE TABLE dias (fecha INTEGER, turno1 INTEGER)")
        }
        assertError(ShifterImportError.NO_VALID_ENTRIES) {
            ShifterParser.parseFromFile(emptyShifter)
        }

        val corrupt = tempFolder.newFile("corrupt.Shifter")
        corrupt.writeBytes("SQLite format 3\u0000garbage_corrupt_bytes".toByteArray(Charsets.US_ASCII))
        assertError(ShifterImportError.CORRUPT_DATABASE) {
            ShifterParser.parseFromFile(corrupt)
        }
    }

    @Test
    fun `buildImportPlan classifies new unchanged conflict noteUpdate and avoids duplicate notes`() {
        val vacation = ShiftTypeEntity(id = 3L, shortCode = "VAC", nameKey = "vacation", colorHex = 0xFFCE93D8L)
        val dNew = LocalDate.of(2026, 12, 1)
        val dSame = LocalDate.of(2026, 12, 2)
        val dConflictHours = LocalDate.of(2026, 12, 3)
        val dConflictStatus = LocalDate.of(2026, 12, 4)
        val dNoteUpdate = LocalDate.of(2026, 12, 5)
        val dBonusOnly = LocalDate.of(2026, 12, 6)

        val existing = listOf(
            DayEntryEntity(dateEpochDay = dSame.toEpochDay(), workedHours = 8.0, note = "ok"),
            DayEntryEntity(dateEpochDay = dConflictHours.toEpochDay(), workedHours = 6.0),
            DayEntryEntity(dateEpochDay = dConflictStatus.toEpochDay(), shiftTypeId = vacation.id),
            DayEntryEntity(dateEpochDay = dNoteUpdate.toEpochDay(), workedHours = 8.0, note = "base"),
            DayEntryEntity(dateEpochDay = dBonusOnly.toEpochDay(), bonusCzk = 500.0),
        )

        val parsed = listOf(
            ShifterParsedDay(dNew, 8.0, "new"),
            ShifterParsedDay(dSame, 8.0, "ok"),
            ShifterParsedDay(dConflictHours, 10.0, ""),
            ShifterParsedDay(dConflictStatus, 8.0, ""),
            ShifterParsedDay(dNoteUpdate, 8.0, "extra"),
            ShifterParsedDay(dBonusOnly, 7.5, ""),
        )

        val plan = ShifterParser.buildImportPlan(parsed, existing, listOf(vacation)) { "Отпуск" }

        assertEquals(6, plan.totalDays)
        assertEquals(2, plan.newCount)
        assertEquals(2, plan.conflictCount)
        assertEquals(1, plan.noteUpdateCount)
        assertEquals(1, plan.unchangedCount)

        val byDate = plan.items.associateBy { it.date }
        assertEquals(ShifterPreviewStatus.NEW, byDate[dNew]?.status)
        assertEquals(ShifterPreviewStatus.UNCHANGED, byDate[dSame]?.status)
        assertEquals(ShifterPreviewStatus.CONFLICT, byDate[dConflictHours]?.status)
        assertEquals(ShifterPreviewStatus.CONFLICT, byDate[dConflictStatus]?.status)
        assertEquals("Отпуск", byDate[dConflictStatus]?.existingStatusName)
        assertEquals(ShifterPreviewStatus.NOTE_UPDATE, byDate[dNoteUpdate]?.status)
        assertEquals(ShifterPreviewStatus.NEW, byDate[dBonusOnly]?.status)

        assertEquals("base", ShifterParser.mergeNotes("base", "base"))
        assertEquals("base\nextra", ShifterParser.mergeNotes("base", "extra"))
        assertEquals("base\nextra", ShifterParser.mergeNotes("base\nextra", "extra"))
    }

    @Test
    fun `globus_backup imports exact 2026 monthly hours 1763 total preserves zero-hour labels and rejects txt`() =
        kotlinx.coroutines.runBlocking {
            val dumpCandidates = listOf(
                File("../public/assets/aistudio/globus_backup_8f3e9a13.txt"),
                File("public/assets/aistudio/globus_backup_8f3e9a13.txt"),
            )
            val dumpFile = dumpCandidates.firstOrNull { it.exists() }
                ?: error("Could not locate globus_backup_8f3e9a13.txt")

            // Raw SQL text dump MUST be rejected — importer accepts only real SQLite .Shifter files
            assertError(ShifterImportError.NOT_SQLITE_FILE) {
                ShifterParser.parseFromFile(dumpFile)
            }

            // Build real SQLite .Shifter database by executing the full SQL dump script
            val shifterDbFile = tempFolder.newFile("globus_calendar.Shifter")
            val statements = dumpFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { s ->
                    s.isNotEmpty() &&
                        !s.equals("BEGIN TRANSACTION;", ignoreCase = true) &&
                        !s.equals("COMMIT;", ignoreCase = true) &&
                        !s.startsWith("PRAGMA ", ignoreCase = true)
                }

            SQLiteDatabase.openDatabase(
                shifterDbFile.absolutePath,
                null,
                SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ).use { db ->
                db.beginTransaction()
                try {
                    statements.forEach { sql -> db.execSQL(sql) }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }

            val parsed = ShifterParser.parseFromFile(shifterDbFile)
            assertEquals("Expected all 328 non-empty days (work + zero-hour labels + notes)", 328, parsed.size)

            val hours2026ByMonth = parsed
                .filter { it.date.year == 2026 }
                .groupBy { it.date.monthValue }
                .mapValues { (_, list) -> list.sumOf { it.workedHours ?: 0.0 } }

            val expected2026 = mapOf(
                1 to 72.0,
                2 to 164.0,
                3 to 144.0,
                4 to 192.0,
                5 to 144.0,
                6 to 156.0,
                7 to 78.0,
                8 to 89.0,
                9 to 168.0,
                10 to 229.0,
                11 to 173.0,
                12 to 154.0,
            )
            assertEquals("All 12 months of 2026 must be present", expected2026.keys, hours2026ByMonth.keys)
            expected2026.forEach { (month, expectedHours) ->
                assertEquals(
                    "Hours mismatch for 2026-${"%02d".format(month)}",
                    expectedHours,
                    hours2026ByMonth[month] ?: -1.0,
                    0.001,
                )
            }
            val total2026Hours = hours2026ByMonth.values.sum()
            assertEquals("Total 2026 hours must be 1763", 1763.0, total2026Hours, 0.001)

            val byDate = parsed.associateBy { it.date }

            // Zero-hour days must be preserved with shift texto label as note
            assertEquals("Вихідний", byDate[LocalDate.of(2026, 1, 23)]?.note)
            assertNull(byDate[LocalDate.of(2026, 1, 23)]?.workedHours)
            assertEquals("лікарняний", byDate[LocalDate.of(2026, 3, 13)]?.note)
            assertEquals("доволена", byDate[LocalDate.of(2026, 6, 26)]?.note)
            assertEquals("свято", byDate[LocalDate.of(2027, 1, 1)]?.note)

            // Mixed days must preserve BOTH hours AND zero-hour shift label
            assertEquals(12.0, byDate[LocalDate.of(2026, 4, 6)]?.workedHours ?: -1.0, 0.001)
            assertEquals("свято", byDate[LocalDate.of(2026, 4, 6)]?.note)
            assertEquals(8.0, byDate[LocalDate.of(2026, 10, 10)]?.workedHours ?: -1.0, 0.001)
            assertEquals("Вихідний", byDate[LocalDate.of(2026, 10, 10)]?.note)
            assertEquals(8.0, byDate[LocalDate.of(2026, 12, 8)]?.workedHours ?: -1.0, 0.001)
            assertEquals("прибирання", byDate[LocalDate.of(2026, 12, 8)]?.note)

            // Double work shift day (fecha=20260902 -> 2026-10-02, turno1=10h + turno2=1h = 11h)
            assertEquals(11.0, byDate[LocalDate.of(2026, 10, 2)]?.workedHours ?: -1.0, 0.001)
            // Reversed mixed day (fecha=20260828 -> 2026-09-28, turno1=свято + turno2=10h)
            assertEquals(10.0, byDate[LocalDate.of(2026, 9, 28)]?.workedHours ?: -1.0, 0.001)
            assertEquals("свято", byDate[LocalDate.of(2026, 9, 28)]?.note)

            // HTML-encoded note preserved cleanly
            assertEquals("7:00 до лікаря на колоноскопію", byDate[LocalDate.of(2027, 1, 7)]?.note)
            assertNull(byDate[LocalDate.of(2027, 1, 7)]?.workedHours)

            // Manual HH:MM duration & HTML cleaner checks
            assertEquals(660, ShifterParser.parseDurationMinutes("11:00"))
            assertEquals(450, ShifterParser.parseDurationMinutes("450"))
            assertEquals("Тест & <ok>", ShifterParser.cleanHtmlNote("<p dir=\"ltr\">&#1058;&#1077;&#1089;&#1090; &amp; &lt;ok&gt;</p>"))

            // Full Room round-trip via BackupManager: safety backup created & manual entry preserved
            val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            val db = androidx.room.Room.inMemoryDatabaseBuilder(
                context,
                ua.ami.shiftplan.data.db.AppDatabase::class.java,
            ).allowMainThreadQueries().build()
            try {
                val repo = ua.ami.shiftplan.data.ShiftRepository(db)
                val manualDate = LocalDate.of(2025, 12, 10)
                repo.upsertEntry(
                    DayEntryEntity(
                        dateEpochDay = manualDate.toEpochDay(),
                        workedHours = 8.0,
                        note = "Manual entry",
                    )
                )
                val backupManager = ua.ami.shiftplan.data.backup.BackupManager(
                    context = context,
                    repository = repo,
                    settingsStore = ua.ami.shiftplan.data.prefs.SettingsStore(context),
                )
                val plan = ShifterParser.buildImportPlan(parsed, repo.getAllEntries(), emptyList()) { it.shortCode }
                val result = backupManager.applyShifterImport(plan, emptyMap()).getOrThrow()

                assertEquals(328, result.addedCount)
                val backupFile = File(File(context.filesDir, "backups"), result.backupFileName)
                assertTrue("Pre-import safety backup ZIP must exist", backupFile.exists() && backupFile.length() > 0L)

                // Manual entry untouched
                val manualAfter = repo.getEntry(manualDate)
                assertNotNull(manualAfter)
                assertEquals(8.0, manualAfter!!.workedHours!!, 0.001)
                assertEquals("Manual entry", manualAfter.note)

                // Verify Room monthly sums for 2026
                expected2026.forEach { (month, expectedHours) ->
                    val ym = java.time.YearMonth.of(2026, month)
                    val sum = repo.getEntriesInRange(ym.atDay(1), ym.atEndOfMonth())
                        .sumOf { it.workedHours ?: 0.0 }
                    assertEquals("Room hours mismatch for $ym", expectedHours, sum, 0.001)
                }
            } finally {
                db.close()
            }
        }

    private fun assertError(expected: ShifterImportError, block: () -> Unit) {
        try {
            block()
            fail("Expected ShifterParseException($expected)")
        } catch (e: ShifterParseException) {
            assertEquals(expected, e.error)
            assertNotNull(e.message)
        }
    }
}
