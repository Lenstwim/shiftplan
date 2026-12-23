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
