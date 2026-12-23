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
import java.time.LocalDate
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
            val payload = BackupPayload(
                settings = settingsStore.getSettings(),
                shifts = repository.getShiftTypes(),
                dayEntries = repository.getAllEntries(),
                monthlyBonuses = repository.getAllMonthlyBonuses(),
            )
            val jsonBytes = json.encodeToString(payload).toByteArray(Charsets.UTF_8)
            val photosDir = PhotoStorage.getPhotosDir(context)

            context.contentResolver.openOutputStream(destinationUri)?.use { os ->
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
            } ?: error("Cannot open output stream")
        }
    }

    suspend fun importFromZip(sourceUri: Uri): Result<BackupRestoreSummary> = withContext(Dispatchers.IO) {
        runCatching {
            var jsonContent: String? = null
            val photosDir = PhotoStorage.getPhotosDir(context)
            val photosDirCanonical = photosDir.canonicalFile

            context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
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
            } ?: error("Cannot open input stream")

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
                    )
                }
            }

            BackupRestoreSummary(
                shiftsCount = payload.shifts.size,
                daysCount = payload.dayEntries.size,
            )
        }
    }
}
