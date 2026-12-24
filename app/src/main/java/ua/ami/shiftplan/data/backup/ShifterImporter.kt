package ua.ami.shiftplan.data.backup

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs
import kotlin.math.round

enum class ShifterImportError {
    CANNOT_OPEN_FILE,
    FILE_TOO_LARGE,
    NOT_SQLITE_FILE,
    MISSING_TABLES,
    CORRUPT_DATABASE,
    NO_VALID_ENTRIES,
}

class ShifterParseException(
    val error: ShifterImportError,
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message ?: error.name, cause)

enum class ConflictResolution {
    KEEP_EXISTING,
    USE_IMPORTED,
}

data class ShifterShiftRow(
    val id: Long,
    val start1: String?,
    val end1: String?,
    val start2: String?,
    val end2: String?,
    val isSplit: Boolean,
    val breakMinutes: Int,
    val isManualDuration: Boolean,
    val manualMinutes: Int,
    val label: String = "",
)

data class ShifterParsedDay(
    val date: LocalDate,
    val workedHours: Double?,
    val note: String,
) {
    val dateEpochDay: Long get() = date.toEpochDay()
}

enum class ShifterPreviewStatus {
    NEW,
    CONFLICT,
    NOTE_UPDATE,
    UNCHANGED,
}

data class ShifterPreviewItem(
    val parsed: ShifterParsedDay,
    val status: ShifterPreviewStatus,
    val existingEntry: DayEntryEntity? = null,
    val existingStatusName: String? = null,
) {
    val date: LocalDate get() = parsed.date
    val dateEpochDay: Long get() = parsed.dateEpochDay
}

data class ShifterImportPlan(
    val items: List<ShifterPreviewItem>,
) {
    val totalDays: Int get() = items.size
    val totalHours: Double get() = items.sumOf { it.parsed.workedHours ?: 0.0 }
    val newCount: Int get() = items.count { it.status == ShifterPreviewStatus.NEW }
    val conflictCount: Int get() = items.count { it.status == ShifterPreviewStatus.CONFLICT }
    val noteUpdateCount: Int get() = items.count { it.status == ShifterPreviewStatus.NOTE_UPDATE }
    val unchangedCount: Int get() = items.count { it.status == ShifterPreviewStatus.UNCHANGED }
    val conflicts: List<ShifterPreviewItem> get() = items.filter { it.status == ShifterPreviewStatus.CONFLICT }
}

data class ShifterImportResult(
    val addedCount: Int,
    val updatedCount: Int,
    val keptCount: Int,
    val unchangedCount: Int,
    val backupFileName: String,
)

object ShifterParser {
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private const val MINUTES_PER_DAY = 1440
    private const val MAX_FILE_BYTES = 100L * 1024L * 1024L // 100 MB safety guard
    private const val HOURS_EPSILON = 0.005

    /**
     * Minutes between two "HH:MM" timestamps, wrapping cleanly across midnight.
     */
    fun spanMinutes(start: String?, end: String?): Int {
        val startMin = parseClockMinutes(start) ?: return 0
        val endMin = parseClockMinutes(end) ?: return 0
        return ((endMin - startMin) % MINUTES_PER_DAY + MINUTES_PER_DAY) % MINUTES_PER_DAY
    }

    private fun parseClockMinutes(value: String?): Int? {
        if (value.isNullOrBlank()) return null
        val trimmed = value.trim()
        val parts = trimmed.split(':')
        if (parts.size < 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].take(2).toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    /**
     * Parses manual shift duration stored either as "HH:MM" text (e.g. "11:00") or integer minutes (e.g. "450").
     */
    fun parseDurationMinutes(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val trimmed = raw.trim()
        if (':' in trimmed) {
            val parts = trimmed.split(':')
            if (parts.size >= 2) {
                val h = parts[0].trim().toIntOrNull() ?: 0
                val m = parts[1].trim().take(2).toIntOrNull() ?: 0
                return maxOf(h * 60 + m, 0)
            }
        }
        return maxOf(trimmed.toIntOrNull() ?: 0, 0)
    }

    private val HTML_TAG_REGEX = Regex("<[^>]+>")
    private val HTML_ENTITY_REGEX = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|lt|gt|quot|apos|nbsp);")

    /**
     * Strips HTML tags and unescapes HTML entities (numeric and common named) from Shifter notes.
     */
    fun cleanHtmlNote(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val withoutTags = HTML_TAG_REGEX.replace(raw, "")
        val decoded = HTML_ENTITY_REGEX.replace(withoutTags) { match ->
            val token = match.groupValues[1]
            when {
                token.startsWith("#x", ignoreCase = true) -> {
                    val code = token.substring(2).toIntOrNull(16)
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else match.value
                }
                token.startsWith("#") -> {
                    val code = token.substring(1).toIntOrNull(10)
                    if (code != null && Character.isValidCodePoint(code)) String(Character.toChars(code)) else match.value
                }
                token == "amp" -> "&"
                token == "lt" -> "<"
                token == "gt" -> ">"
                token == "quot" -> "\""
                token == "apos" -> "'"
                token == "nbsp" -> " "
                else -> match.value
            }
        }
        return decoded.trim()
    }

    /**
     * Total minutes for a single shift definition from tablaTurnos.
     */
    fun shiftMinutes(shift: ShifterShiftRow): Int {
        if (shift.isManualDuration) {
            return maxOf(shift.manualMinutes, 0)
        }
        var total = spanMinutes(shift.start1, shift.end1)
        if (shift.isSplit) {
            total += spanMinutes(shift.start2, shift.end2)
        }
        return maxOf(total - maxOf(shift.breakMinutes, 0), 0)
    }

    /**
     * Parses Shifter integer date format YYYYMMDD where month is 0-based (e.g. 20261123 -> 2026-12-23).
     */
    fun parseFecha(fecha: Int): LocalDate? {
        if (fecha <= 10_000_000) return null
        val year = fecha / 10_000
        val rest = fecha % 10_000
        val monthZeroBased = rest / 100
        val day = rest % 100
        if (year !in 1970..2150 || monthZeroBased !in 0..11 || day !in 1..31) return null
        return runCatching { LocalDate.of(year, monthZeroBased + 1, day) }.getOrNull()
    }

    fun roundToTwoDecimals(hours: Double): Double = round(hours * 100.0) / 100.0

    fun isSqliteHeader(header: ByteArray, length: Int): Boolean {
        if (length < SQLITE_MAGIC.size) return false
        return SQLITE_MAGIC.indices.all { idx -> header[idx] == SQLITE_MAGIC[idx] }
    }

    /**
     * Copies the source Uri to a private temporary file (so the original .Shifter file is never touched)
     * and parses worked hours per day in read-only mode.
     */
    suspend fun parseFromUri(context: Context, uri: Uri): Result<List<ShifterParsedDay>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tempFile = File(context.cacheDir, "shifter_import_${UUID.randomUUID()}.db")
                try {
                    copyUriToTempFile(context, uri, tempFile)
                    parseFromFile(tempFile)
                } finally {
                    tempFile.delete()
                }
            }
        }

    private fun copyUriToTempFile(context: Context, uri: Uri, destination: File) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw ShifterParseException(ShifterImportError.CANNOT_OPEN_FILE)
        var totalBytes = 0L
        val header = ByteArray(SQLITE_MAGIC.size)
        var headerLen = 0

        input.use { stream ->
            FileOutputStream(destination).use { out ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read == -1) break
                    if (headerLen < SQLITE_MAGIC.size) {
                        val copyLen = minOf(read, SQLITE_MAGIC.size - headerLen)
                        System.arraycopy(buffer, 0, header, headerLen, copyLen)
                        headerLen += copyLen
                    }
                    totalBytes += read
                    if (totalBytes > MAX_FILE_BYTES) {
                        throw ShifterParseException(ShifterImportError.FILE_TOO_LARGE)
                    }
                    out.write(buffer, 0, read)
                }
            }
        }

        if (!isSqliteHeader(header, headerLen)) {
            throw ShifterParseException(ShifterImportError.NOT_SQLITE_FILE)
        }
    }

    /**
     * Parses a local SQLite .Shifter file strictly in read-only mode.
     */
    fun parseFromFile(file: File): List<ShifterParsedDay> {
        if (!file.exists() || !file.isFile) {
            throw ShifterParseException(ShifterImportError.CANNOT_OPEN_FILE)
        }
        val header = ByteArray(SQLITE_MAGIC.size)
        val headerLen = file.inputStream().use { it.read(header) }
        if (!isSqliteHeader(header, headerLen)) {
            throw ShifterParseException(ShifterImportError.NOT_SQLITE_FILE)
        }

        val db: SQLiteDatabase = try {
            SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
        } catch (e: SQLiteException) {
            throw ShifterParseException(ShifterImportError.CORRUPT_DATABASE, e.message, e)
        }

        return db.use { database ->
            try {
                if (!hasTable(database, "tablaTurnos") || !hasTable(database, "dias")) {
                    throw ShifterParseException(ShifterImportError.MISSING_TABLES)
                }
                val shifts = readShifts(database)
                val days = readDays(database, shifts)
                if (days.isEmpty()) {
                    throw ShifterParseException(ShifterImportError.NO_VALID_ENTRIES)
                }
                days
            } catch (e: ShifterParseException) {
                throw e
            } catch (e: SQLiteException) {
                throw ShifterParseException(ShifterImportError.CORRUPT_DATABASE, e.message, e)
            } catch (e: Exception) {
                throw ShifterParseException(ShifterImportError.CORRUPT_DATABASE, e.message, e)
            }
        }
    }

    private fun hasTable(db: SQLiteDatabase, tableName: String): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1",
            arrayOf(tableName),
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun readShifts(db: SQLiteDatabase): Map<Long, ShifterShiftRow> {
        val result = mutableMapOf<Long, ShifterShiftRow>()
        db.rawQuery("SELECT * FROM tablaTurnos", null).use { cursor ->
            val idIdx = cursor.getColumnIndex("_id")
            val h1StartIdx = cursor.getColumnIndex("horaInicio1")
            val h1EndIdx = cursor.getColumnIndex("horaFinal1")
            if (idIdx < 0 || h1StartIdx < 0 || h1EndIdx < 0) {
                throw ShifterParseException(ShifterImportError.MISSING_TABLES)
            }
            val h2StartIdx = cursor.getColumnIndex("horaInicio2")
            val h2EndIdx = cursor.getColumnIndex("horaFinal2")
            val splitIdx = cursor.getColumnIndex("turnoPartido")
            val breakIdx = cursor.getColumnIndex("tiempoDescanso")
            val manualFlagIdx = cursor.getColumnIndex("calcularTiempoTurnoManual")
            val manualMinutesIdx = cursor.getColumnIndex("tiempoTurno")
            val textoIdx = cursor.getColumnIndex("texto")

            while (cursor.moveToNext()) {
                val id = cursor.getLongOrNull(idIdx) ?: continue
                result[id] = ShifterShiftRow(
                    id = id,
                    start1 = cursor.getStringOrNull(h1StartIdx),
                    end1 = cursor.getStringOrNull(h1EndIdx),
                    start2 = cursor.getStringOrNull(h2StartIdx),
                    end2 = cursor.getStringOrNull(h2EndIdx),
                    isSplit = cursor.getBoolInt(splitIdx),
                    breakMinutes = cursor.getIntOrZero(breakIdx),
                    isManualDuration = cursor.getBoolInt(manualFlagIdx),
                    manualMinutes = parseDurationMinutes(cursor.getStringOrNull(manualMinutesIdx)),
                    label = cursor.getStringOrNull(textoIdx)?.trim().orEmpty(),
                )
            }
        }
        return result
    }

    private fun readDays(
        db: SQLiteDatabase,
        shifts: Map<Long, ShifterShiftRow>,
    ): List<ShifterParsedDay> {
        val byEpochDay = linkedMapOf<Long, ShifterParsedDay>()
        db.rawQuery(
            "SELECT * FROM dias WHERE fecha > 10000000 ORDER BY fecha ASC",
            null,
        ).use { cursor ->
            val fechaIdx = cursor.getColumnIndex("fecha")
            val turno1Idx = cursor.getColumnIndex("turno1")
            if (fechaIdx < 0 || turno1Idx < 0) {
                throw ShifterParseException(ShifterImportError.MISSING_TABLES)
            }
            val turno2Idx = cursor.getColumnIndex("turno2")
            val notasIdx = cursor.getColumnIndex("notas")
            val extra1Idx = cursor.getColumnIndex("horasExtraT1")
            val extra2Idx = cursor.getColumnIndex("horasExtraT2")
            val early1Idx = cursor.getColumnIndex("salidaAnticipadaT1")
            val early2Idx = cursor.getColumnIndex("salidaAnticipadaT2")

            while (cursor.moveToNext()) {
                val fechaRaw = cursor.getIntOrZero(fechaIdx)
                val date = parseFecha(fechaRaw) ?: continue

                var totalMinutes = 0
                val zeroHourLabels = linkedSetOf<String>()
                for ((tIdx, extraIdx, earlyIdx) in listOf(
                    Triple(turno1Idx, extra1Idx, early1Idx),
                    Triple(turno2Idx, extra2Idx, early2Idx),
                )) {
                    val shiftId = cursor.getLongOrNull(tIdx)?.takeIf { it > 0L }
                    val shift = shiftId?.let { shifts[it] }
                    if (shift != null) {
                        val minutes = shiftMinutes(shift)
                        if (minutes > 0) {
                            totalMinutes += minutes
                        } else if (shift.label.isNotBlank()) {
                            zeroHourLabels.add(shift.label)
                        }
                    }
                    totalMinutes += cursor.getIntOrZero(extraIdx) - cursor.getIntOrZero(earlyIdx)
                }

                val htmlNote = cleanHtmlNote(cursor.getStringOrNull(notasIdx))
                var combinedNote = ""
                zeroHourLabels.forEach { lbl ->
                    combinedNote = mergeNotes(combinedNote, lbl)
                }
                combinedNote = mergeNotes(combinedNote, htmlNote)

                if (totalMinutes != 0 || combinedNote.isNotBlank()) {
                    val safeMinutes = maxOf(totalMinutes, 0)
                    val workedHours = if (safeMinutes > 0) roundToTwoDecimals(safeMinutes / 60.0) else null
                    val epoch = date.toEpochDay()
                    val previous = byEpochDay[epoch]
                    if (previous == null) {
                        byEpochDay[epoch] = ShifterParsedDay(
                            date = date,
                            workedHours = workedHours,
                            note = combinedNote,
                        )
                    } else {
                        byEpochDay[epoch] = ShifterParsedDay(
                            date = date,
                            workedHours = workedHours ?: previous.workedHours,
                            note = mergeNotes(previous.note, combinedNote),
                        )
                    }
                }
            }
        }
        return byEpochDay.values.sortedBy { it.dateEpochDay }
    }

    /**
     * Builds a preview plan comparing imported Shifter days against existing Room entries.
     */
    fun buildImportPlan(
        parsedDays: List<ShifterParsedDay>,
        existingEntries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
        shiftNameProvider: (ShiftTypeEntity) -> String,
    ): ShifterImportPlan {
        val existingByEpoch = existingEntries.associateBy { it.dateEpochDay }
        val shiftsById = shifts.associateBy { it.id }

        val items = parsedDays.sortedBy { it.dateEpochDay }.map { parsed ->
            val existing = existingByEpoch[parsed.dateEpochDay]
            if (existing == null) {
                ShifterPreviewItem(parsed = parsed, status = ShifterPreviewStatus.NEW)
            } else {
                val existingHours = existing.workedHours
                val importedHours = parsed.workedHours
                val existingStatus = existing.shiftTypeId?.let { shiftsById[it] }
                val existingStatusName = existingStatus?.let(shiftNameProvider)

                val status = when {
                    importedHours != null && existingHours != null -> {
                        if (abs(existingHours - importedHours) > HOURS_EPSILON) {
                            ShifterPreviewStatus.CONFLICT
                        } else if (hasNewNote(existing.note, parsed.note)) {
                            ShifterPreviewStatus.NOTE_UPDATE
                        } else {
                            ShifterPreviewStatus.UNCHANGED
                        }
                    }
                    importedHours != null && existingStatus != null -> {
                        // Existing day has a status (e.g., Vacation / Sick / Day Off) and no hours.
                        // Ask user rather than silently overwriting the status.
                        ShifterPreviewStatus.CONFLICT
                    }
                    importedHours != null -> {
                        // Existing entry only has note/bonus/reminder/photo — safe to add hours.
                        ShifterPreviewStatus.NEW
                    }
                    hasNewNote(existing.note, parsed.note) -> {
                        ShifterPreviewStatus.NOTE_UPDATE
                    }
                    else -> {
                        ShifterPreviewStatus.UNCHANGED
                    }
                }

                ShifterPreviewItem(
                    parsed = parsed,
                    status = status,
                    existingEntry = existing,
                    existingStatusName = existingStatusName,
                )
            }
        }

        return ShifterImportPlan(items)
    }

    /**
     * Merges an existing note with an imported note without duplicating identical content.
     */
    fun mergeNotes(existingNote: String, importedNote: String): String {
        val existing = existingNote.trim()
        val imported = importedNote.trim()
        return when {
            imported.isBlank() -> existing
            existing.isBlank() -> imported
            existing.contains(imported, ignoreCase = false) -> existing
            else -> "$existing\n$imported"
        }
    }

    private fun hasNewNote(existingNote: String, importedNote: String): Boolean {
        val imported = importedNote.trim()
        if (imported.isBlank()) return false
        return !existingNote.trim().contains(imported, ignoreCase = false)
    }

    fun hoursMatch(a: Double?, b: Double?): Boolean {
        if (a == null && b == null) return true
        if (a == null || b == null) return false
        return abs(a - b) <= HOURS_EPSILON
    }

    private fun Cursor.getLongOrNull(index: Int): Long? {
        if (index < 0 || isNull(index)) return null
        return getLong(index)
    }

    private fun Cursor.getStringOrNull(index: Int): String? {
        if (index < 0 || isNull(index)) return null
        return getString(index)
    }

    private fun Cursor.getIntOrZero(index: Int): Int {
        if (index < 0 || isNull(index)) return 0
        return getInt(index)
    }

    private fun Cursor.getBoolInt(index: Int): Boolean {
        if (index < 0 || isNull(index)) return false
        return when (getType(index)) {
            Cursor.FIELD_TYPE_INTEGER -> getInt(index) != 0
            Cursor.FIELD_TYPE_STRING -> {
                val s = getString(index).trim()
                s == "1" || s.equals("true", ignoreCase = true)
            }
            else -> false
        }
    }
}
