package ua.ami.shiftplan.data.backup

import android.content.Context
import android.net.Uri
import ua.ami.shiftplan.data.ShiftRepository
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.MonthlyBonusEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.platform.PhotoStorage
import ua.ami.shiftplan.platform.ReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackupPayload(
    val version: Int = 1,
    val exportedAt: String = LocalDate.now().toString(),
    val settings: AppSettings = AppSettings(),
    val shifts: List<ShiftTypeEntity> = emptyList(),
    val dayEntries: List<DayEntryEntity> = emptyList(),
    val monthlyBonuses: List<MonthlyBonusEntity> = emptyList(),
)

data class BackupRestoreSummary(
    val shiftsCount: Int,
    val daysCount: Int,
)

class BackupManager(
    private val context: Context,
    private val repository: ShiftRepository,
    private val settingsStore: SettingsStore,
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    suspend fun exportToZip(destinationUri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openOutputStream(destinationUri)?.use { os ->
                writeBackupToStream(os)
            } ?: error("Cannot open output stream")
        }
    }

    /**
     * Saves a local safety backup copy inside internal filesDir/backups before destructive
     * or bulk merge operations like Shifter import. Keeps the 5 most recent auto-backups.
     */
    suspend fun saveAutoBackupBeforeImport(prefix: String = "before_shifter_import"): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val backupsDir = File(context.filesDir, "backups").apply { mkdirs() }
                val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                val file = File(backupsDir, "${prefix}_${stamp}.zip")
                FileOutputStream(file).use { fos ->
                    writeBackupToStream(fos)
                }
                // Keep only the 5 newest backups with this prefix
                backupsDir.listFiles { f -> f.isFile && f.name.startsWith(prefix) && f.name.endsWith(".zip") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.drop(5)
                    ?.forEach { it.delete() }
                file
            }
        }

    suspend fun exportToOutputStream(os: OutputStream) = withContext(Dispatchers.IO) {
        writeBackupToStream(os)
    }

    private suspend fun writeBackupToStream(os: OutputStream) {
        val payload = BackupPayload(
            settings = settingsStore.getSettings(),
            shifts = repository.getShiftTypes(),
            dayEntries = repository.getAllEntries(),
            monthlyBonuses = repository.getAllMonthlyBonuses(),
        )
        val jsonBytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
        val photosDir = PhotoStorage.getPhotosDir(context)

        ZipOutputStream(os).use { zip ->
            zip.putNextEntry(ZipEntry("backup.json"))
            zip.write(jsonBytes)
            zip.closeEntry()

            photosDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".jpg", ignoreCase = true)) {
                    zip.putNextEntry(ZipEntry("photos/${file.name}"))
                    FileInputStream(file).use { fis -> fis.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
    }

    suspend fun importFromZip(sourceUri: Uri): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
                importFromInputStream(inputStream).getOrThrow()
            } ?: error("Cannot open input stream")
        }
    }

    suspend fun importFromInputStream(inputStream: java.io.InputStream): Result<BackupRestoreSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                var jsonContent: String? = null
                val photosDir = PhotoStorage.getPhotosDir(context)
                val photosDirCanonical = photosDir.canonicalFile

                ZipInputStream(inputStream).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        when {
                            name == "backup.json" -> {
                                jsonContent = zip.bufferedReader(Charsets.UTF_8).readText()
                            }
                            name.startsWith("photos/") && !entry.isDirectory -> {
                                val fileName = name.removePrefix("photos/").substringAfterLast('/')
                                if (fileName.isNotBlank() && fileName.endsWith(".jpg", ignoreCase = true)) {
                                    val target = File(photosDir, fileName).canonicalFile
                                    // Protect against Zip Slip path traversal
                                    if (target.path.startsWith(photosDirCanonical.path)) {
                                        FileOutputStream(target).use { fos -> zip.copyTo(fos) }
                                    }
                                }
                            }
                        }
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }

                val payload = json.decodeFromString<BackupPayload>(jsonContent ?: error("Missing backup.json"))
                settingsStore.replaceAll(payload.settings)
                repository.restoreBackup(
                    shifts = payload.shifts,
                    entries = payload.dayEntries,
                    bonuses = payload.monthlyBonuses,
                )

            // Reschedule future reminders after restore
            val today = LocalDate.now().toEpochDay()
            payload.dayEntries.forEach { d ->
                val mins = d.reminderTimeMinutes
                if (mins != null && d.dateEpochDay >= today) {
                    ReminderScheduler.scheduleReminder(
                        context = context,
                        dateEpochDay = d.dateEpochDay,
                        timeMinutes = mins,
                        text = d.reminderText.ifBlank { "ShiftPlan" },
                        asAlarm = d.reminderAsAlarm,
                    )
                }
            }

            BackupRestoreSummary(
                shiftsCount = payload.shifts.size,
                daysCount = payload.dayEntries.size,
            )
        }
    }

    suspend fun prepareShifterImport(
        sourceUri: Uri,
        shiftNameProvider: (ShiftTypeEntity) -> String,
    ): Result<ShifterImportPlan> = withContext(Dispatchers.IO) {
        ShifterParser.parseFromUri(context, sourceUri).mapCatching { parsedDays ->
            val existing = repository.getAllEntries()
            val shifts = repository.getShiftTypes()
            ShifterParser.buildImportPlan(
                parsedDays = parsedDays,
                existingEntries = existing,
                shifts = shifts,
                shiftNameProvider = shiftNameProvider,
            )
        }
    }

    suspend fun applyShifterImport(
        plan: ShifterImportPlan,
        resolutions: Map<Long, ConflictResolution>,
    ): Result<ShifterImportResult> = withContext(Dispatchers.IO) {
        runCatching {
            val backupFile = saveAutoBackupBeforeImport("before_shifter_import").getOrThrow()

            val toUpsert = mutableListOf<DayEntryEntity>()
            var addedCount = 0
            var updatedCount = 0
            var keptCount = 0
            var unchangedCount = 0

            plan.items.forEach { item ->
                val existing = item.existingEntry
                when (item.status) {
                    ShifterPreviewStatus.NEW -> {
                        val base = existing ?: DayEntryEntity(dateEpochDay = item.dateEpochDay)
                        val merged = base.copy(
                            shiftTypeId = if (item.parsed.workedHours != null) null else base.shiftTypeId,
                            workedHours = item.parsed.workedHours ?: base.workedHours,
                            note = ShifterParser.mergeNotes(base.note, item.parsed.note),
                        )
                        toUpsert.add(merged)
                        addedCount++
                    }
                    ShifterPreviewStatus.NOTE_UPDATE -> {
                        val base = existing ?: DayEntryEntity(dateEpochDay = item.dateEpochDay)
                        val mergedNote = ShifterParser.mergeNotes(base.note, item.parsed.note)
                        if (mergedNote != base.note) {
                            toUpsert.add(base.copy(note = mergedNote))
                            updatedCount++
                        } else {
                            unchangedCount++
                        }
                    }
                    ShifterPreviewStatus.CONFLICT -> {
                        val choice = resolutions[item.dateEpochDay] ?: ConflictResolution.KEEP_EXISTING
                        if (choice == ConflictResolution.USE_IMPORTED) {
                            val base = existing ?: DayEntryEntity(dateEpochDay = item.dateEpochDay)
                            toUpsert.add(
                                base.copy(
                                    shiftTypeId = null,
                                    workedHours = item.parsed.workedHours,
                                    note = ShifterParser.mergeNotes(base.note, item.parsed.note),
                                )
                            )
                            updatedCount++
                        } else {
                            keptCount++
                        }
                    }
                    ShifterPreviewStatus.UNCHANGED -> {
                        unchangedCount++
                    }
                }
            }

            if (toUpsert.isNotEmpty()) {
                repository.mergeShifterEntries(toUpsert)
            }

            ShifterImportResult(
                addedCount = addedCount,
                updatedCount = updatedCount,
                keptCount = keptCount,
                unchangedCount = unchangedCount,
                backupFileName = backupFile.name,
            )
        }
    }
}
