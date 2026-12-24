package ua.ami.shiftplan

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import ua.ami.shiftplan.data.ShiftRepository
import ua.ami.shiftplan.data.backup.BackupManager
import ua.ami.shiftplan.data.backup.CloudBackupManager
import ua.ami.shiftplan.data.db.AppDatabase
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.data.device.DeviceApiClient
import ua.ami.shiftplan.data.prefs.AppSettings
import ua.ami.shiftplan.data.prefs.ExtrasStore
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.data.update.UpdateManager
import ua.ami.shiftplan.data.update.UpdateStore
import ua.ami.shiftplan.domain.ExtrasCalculator
import ua.ami.shiftplan.platform.CalendarNotFoundException
import ua.ami.shiftplan.platform.CalendarPermissionRevokedException
import ua.ami.shiftplan.platform.CalendarSyncManager
import ua.ami.shiftplan.platform.CsvExporter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NewFeaturesAndSecurityTest {

    @Test
    fun `calculateNextPayday handles unset, clamping, today, and rollover`() {
        assertNull(ExtrasCalculator.calculateNextPayday(LocalDate.of(2026, 5, 10), null, false))
        assertNull(ExtrasCalculator.calculateNextPayday(LocalDate.of(2026, 5, 10), 0, false))
        assertNull(ExtrasCalculator.calculateNextPayday(LocalDate.of(2026, 5, 10), 32, false))

        // Feb non-leap year clamps 31 -> 28
        val feb2026 = ExtrasCalculator.calculateNextPayday(LocalDate.of(2026, 2, 10), 31, false)!!
        assertEquals(LocalDate.of(2026, 2, 28), feb2026.nextPayday)
        assertEquals(18L, feb2026.daysRemaining)
        assertFalse(feb2026.isToday)

        // Feb leap year clamps 31 -> 29
        val feb2028 = ExtrasCalculator.calculateNextPayday(LocalDate.of(2028, 2, 10), 31, false)!!
        assertEquals(LocalDate.of(2028, 2, 29), feb2028.nextPayday)

        // Exact payday
        val todayPay = ExtrasCalculator.calculateNextPayday(LocalDate.of(2026, 5, 15), 15, false)!!
        assertTrue(todayPay.isToday)
        assertEquals(0L, todayPay.daysRemaining)

        // Passed payday rolls to next month
        val rolled = ExtrasCalculator.calculateNextPayday(LocalDate.of(2026, 5, 20), 15, false)!!
        assertEquals(LocalDate.of(2026, 6, 15), rolled.nextPayday)
    }

    @Test
    fun `calculateNextPayday shifts weekend and holiday backward to previous workday`() {
        val settings = AppSettings(enableCzechHolidays = true, enableUkrainianHolidays = false, enableChurchHolidays = false)
        // 2026-05-03 is Sunday; 2026-05-02 is Saturday; 2026-05-01 is Labour Day (CZ) -> 2026-04-30 (Thu)
        val res = ExtrasCalculator.calculateNextPayday(
            today = LocalDate.of(2026, 4, 25),
            paydayDay = 3,
            shiftToPreviousWorkday = true,
            settings = settings,
        )!!
        assertEquals(LocalDate.of(2026, 4, 30), res.nextPayday)
        assertEquals(5L, res.daysRemaining)
    }

    @Test
    fun `csv formula injection payloads are neutralized`() {
        assertEquals("'=1+1", CsvExporter.escapeCsvCell("=1+1"))
        assertEquals("'+SUM(A1:A2)", CsvExporter.escapeCsvCell("+SUM(A1:A2)"))
        assertEquals("'-5", CsvExporter.escapeCsvCell("-5"))
        assertEquals("'@cmd|' /C calc", CsvExporter.escapeCsvCell("@cmd|' /C calc"))
        assertEquals("' =HYPERLINK(\"http://evil\")".replace("\"", "\"\"").let { "\"$it\"" },
            CsvExporter.escapeCsvCell(" =HYPERLINK(\"http://evil\")"))
        assertEquals("Regular note", CsvExporter.escapeCsvCell("Regular note"))
    }

    @Test
    fun `update message URL validation and UUID guard reject spoofing`() {
        assertTrue(DeviceApiClient.isAllowedUpdateMessageUrl(""))
        assertTrue(DeviceApiClient.isAllowedUpdateMessageUrl("https://github.com/Lenstwim/shiftplan/releases/latest"))
        assertFalse(DeviceApiClient.isAllowedUpdateMessageUrl("http://github.com/Lenstwim/shiftplan/releases/latest"))
        assertFalse(DeviceApiClient.isAllowedUpdateMessageUrl("https://github.com.evil.com/Lenstwim/shiftplan/releases/latest"))
        assertFalse(DeviceApiClient.isAllowedUpdateMessageUrl("https://evil.example/app.apk"))
        assertFalse(DeviceApiClient.isAllowedUpdateMessageUrl("https://github.com/Lenstwim/shiftplan/releases/../issues"))
        assertFalse(DeviceApiClient.isAllowedUpdateMessageUrl("https://user:pass@github.com/Lenstwim/shiftplan/releases/latest"))

        assertTrue(DeviceApiClient.isValidUuid("123e4567-e89b-42d3-a456-426614174000"))
        assertFalse(DeviceApiClient.isValidUuid("../../admin/api/devices"))
        assertFalse(DeviceApiClient.isValidUuid("not-a-uuid"))
    }

    @Test
    fun `UpdateManager verifyCandidateApk fails closed on missing or invalid apk`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val manager = UpdateManager(context, UpdateStore(context), SettingsStore(context), null)
            val badApk = File(context.cacheDir, "invalid_candidate.apk").apply { writeText("not an apk") }
            val result = manager.verifyCandidateApk(badApk)
            assertNotNull("Invalid APK must be rejected (fail-closed)", result)
            badApk.delete()
        } finally {
            db.close()
        }
    }

    @Test
    fun `CloudBackupManager encryption roundtrip and no plaintext downgrade`() = runBlocking {
        val plain = "secret calendar bytes".toByteArray(Charsets.UTF_8)
        val enc = CloudBackupManager.encryptBytes(plain, "strong-passphrase")
        assertTrue(CloudBackupManager.isEncryptedPayload(enc))
        assertEquals("secret calendar bytes", String(CloudBackupManager.decryptBytes(enc, "strong-passphrase")))

        val wrongPass = runCatching { CloudBackupManager.decryptBytes(enc, "wrong-pass") }
        assertTrue(wrongPass.isFailure)

        val tampered = enc.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertTrue(runCatching { CloudBackupManager.decryptBytes(tampered, "strong-passphrase") }.isFailure)

        // When encryptEnabled=true and passphrase blob is missing/unreadable, backupNow MUST fail (no plaintext fallback)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val extras = ExtrasStore(context)
            extras.update { s ->
                s.copy(
                    cloudBackup = s.cloudBackup.copy(
                        enabled = true,
                        folderUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload",
                        encryptEnabled = true,
                        encryptedPassphraseBlob = "",
                    )
                )
            }
            val backupMgr = BackupManager(context, ShiftRepository(db), SettingsStore(context), extras)
            val cloudMgr = CloudBackupManager(context, backupMgr, extras)
            val res = cloudMgr.backupNow(force = true)
            assertTrue("Expected failure when encryption enabled without key", res.isFailure)
            assertTrue(res.exceptionOrNull()?.message?.contains("ENCRYPTED_BACKUP_KEY_UNAVAILABLE") == true)
        } finally {
            db.close()
        }
    }

    @Test
    fun `BackupManager blocks zip slip path traversal and oversized entry counts`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val manager = BackupManager(context, ShiftRepository(db), SettingsStore(context), null)
            val escapedFile = File(context.filesDir, "pwned.jpg").apply { if (exists()) delete() }

            val zipBytes = ByteArrayOutputStream().use { bos ->
                ZipOutputStream(bos).use { zos ->
                    zos.putNextEntry(ZipEntry("backup.json"))
                    zos.write("""{"version":1,"shifts":[],"dayEntries":[],"monthlyBonuses":[]}""".toByteArray())
                    zos.closeEntry()
                    zos.putNextEntry(ZipEntry("photos/../pwned.jpg"))
                    zos.write("bad".toByteArray())
                    zos.closeEntry()
                }
                bos.toByteArray()
            }
            manager.importFromInputStream(ByteArrayInputStream(zipBytes)).getOrThrow()
            assertFalse("Zip slip must not write outside photos dir", escapedFile.exists())

            // Exceeding MAX_ZIP_ENTRIES (2000) must fail
            val bombBytes = ByteArrayOutputStream().use { bos ->
                ZipOutputStream(bos).use { zos ->
                    repeat(2005) { i ->
                        zos.putNextEntry(ZipEntry("extra_$i.txt"))
                        zos.closeEntry()
                    }
                }
                bos.toByteArray()
            }
            val bombRes = manager.importFromInputStream(ByteArrayInputStream(bombBytes))
            assertTrue("Excessive zip entries must be rejected", bombRes.isFailure)
        } finally {
            db.close()
        }
    }

    @Test
    fun `CalendarSyncManager one-way sync enforces permission, updates, deduplicates, deletes, and preserves other events`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = Shadows.shadowOf(app)
        Robolectric.buildContentProvider(FakeCalendarProvider::class.java).create(CalendarContract.AUTHORITY)
        // Swap static store cleanly
        FakeCalendarProvider.reset()

        val shifts = listOf(
            ShiftTypeEntity(
                id = 1L,
                shortCode = "M",
                customName = "Morning",
                colorHex = 0xFF0C6D5AL,
                startMinutes = 360,
                endMinutes = 840,
                isPaid = true,
            )
        )
        val day1 = LocalDate.of(2026, 5, 10)
        val day2 = LocalDate.of(2026, 5, 11)

        // 1) Missing permissions -> throws CalendarPermissionRevokedException
        shadowApp.denyPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val permErr = runCatching {
            CalendarSyncManager.syncAllShiftsOneWay(app, 99L, emptyList(), shifts)
        }.exceptionOrNull()
        assertTrue(permErr is CalendarPermissionRevokedException)

        // Grant permissions
        shadowApp.grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)

        // 2) Non-existent calendar -> throws CalendarNotFoundException
        val calErr = runCatching {
            CalendarSyncManager.syncAllShiftsOneWay(app, 999L, emptyList(), shifts)
        }.exceptionOrNull()
        assertTrue(calErr is CalendarNotFoundException)

        // Seed writable calendar, an unrelated user event, and 2 duplicate prior [ShiftPlan] events on day2
        FakeCalendarProvider.seedCalendar(id = 42L, accessLevel = CalendarContract.Calendars.CAL_ACCESS_OWNER)
        val userEventId = FakeCalendarProvider.seedEvent(
            calendarId = 42L,
            title = "Dentist",
            description = "Personal appointment",
            date = day1,
        )
        FakeCalendarProvider.seedEvent(
            calendarId = 42L,
            title = "Old Manual 1",
            description = "[ShiftPlan] date=$day2 hours=4",
            date = day2,
        )
        FakeCalendarProvider.seedEvent(
            calendarId = 42L,
            title = "Old Manual 2",
            description = "[ShiftPlan] date=$day2 hours=4",
            date = day2,
        )

        // 3) Sync with day1 (new) + day2 (updated from 4h to 8h, deduplicated)
        val s1 = CalendarSyncManager.syncAllShiftsOneWay(
            context = app,
            calendarId = 42L,
            entries = listOf(
                DayEntryEntity(dateEpochDay = day1.toEpochDay(), shiftTypeId = 1L, workedHours = 8.0),
                DayEntryEntity(dateEpochDay = day2.toEpochDay(), shiftTypeId = 1L, workedHours = 8.0),
            ),
            shifts = shifts,
        )
        assertEquals(1, s1.inserted)
        assertEquals(1, s1.updated)
        assertEquals(1, s1.deleted) // removed duplicate manual event
        assertNotNull("Unrelated user event must survive", FakeCalendarProvider.findEvent(userEventId))
        assertEquals(2, FakeCalendarProvider.countShiftPlanEvents())

        // 4) Re-sync identical data -> zero churn
        val s2 = CalendarSyncManager.syncAllShiftsOneWay(
            context = app,
            calendarId = 42L,
            entries = listOf(
                DayEntryEntity(dateEpochDay = day1.toEpochDay(), shiftTypeId = 1L, workedHours = 8.0),
                DayEntryEntity(dateEpochDay = day2.toEpochDay(), shiftTypeId = 1L, workedHours = 8.0),
            ),
            shifts = shifts,
        )
        assertEquals(0, s2.inserted)
        assertEquals(0, s2.updated)
        assertEquals(0, s2.deleted)

        // 5) Delete day1 shift -> removes only day1 [ShiftPlan] event, preserves day2 and Dentist
        val s3 = CalendarSyncManager.syncAllShiftsOneWay(
            context = app,
            calendarId = 42L,
            entries = listOf(
                DayEntryEntity(dateEpochDay = day2.toEpochDay(), shiftTypeId = 1L, workedHours = 8.0),
            ),
            shifts = shifts,
        )
        assertEquals(0, s3.inserted)
        assertEquals(0, s3.updated)
        assertEquals(1, s3.deleted)
        assertEquals(1, FakeCalendarProvider.countShiftPlanEvents())
        assertNotNull("Unrelated user event must survive", FakeCalendarProvider.findEvent(userEventId))
    }

    class FakeCalendarProvider : ContentProvider() {
        data class Cal(val id: Long, val access: Int, val deleted: Int = 0)
        data class Ev(
            val id: Long,
            val calendarId: Long,
            var title: String,
            var description: String,
            var dtStart: Long,
            var dtEnd: Long,
            var allDay: Int,
            val deleted: Int = 0,
        )

        companion object {
            private val calendars = mutableListOf<Cal>()
            private val events = mutableListOf<Ev>()
            private var nextId = 1L

            fun reset() {
                calendars.clear()
                events.clear()
                nextId = 1L
            }

            fun seedCalendar(id: Long, accessLevel: Int) {
                calendars += Cal(id, accessLevel, 0)
            }

            fun seedEvent(calendarId: Long, title: String, description: String, date: LocalDate): Long {
                val id = nextId++
                val start = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                val end = date.plusDays(1).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
                events += Ev(id, calendarId, title, description, start, end, 1, 0)
                return id
            }

            fun findEvent(id: Long): Ev? = events.find { it.id == id }
            fun countShiftPlanEvents(): Int = events.count { it.description.contains("[ShiftPlan]") }
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            return when {
                uri.toString().startsWith(CalendarContract.Calendars.CONTENT_URI.toString()) -> {
                    val cols = projection ?: arrayOf(
                        CalendarContract.Calendars._ID,
                        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                        CalendarContract.Calendars.DELETED,
                    )
                    val mc = MatrixCursor(cols)
                    val targetId = selectionArgs?.firstOrNull()?.toLongOrNull()
                    calendars.filter { targetId == null || it.id == targetId }.forEach { c ->
                        mc.addRow(arrayOf<Any>(c.id, c.access, c.deleted))
                    }
                    mc
                }
                else -> {
                    val cols = projection ?: arrayOf(
                        CalendarContract.Events._ID,
                        CalendarContract.Events.TITLE,
                        CalendarContract.Events.DESCRIPTION,
                        CalendarContract.Events.DTSTART,
                        CalendarContract.Events.ALL_DAY,
                    )
                    val mc = MatrixCursor(cols)
                    val calId = selectionArgs?.getOrNull(0)?.toLongOrNull()
                    val likeTag = selectionArgs?.getOrNull(1)?.replace("%", "")
                    events.filter {
                        (calId == null || it.calendarId == calId) &&
                            (likeTag == null || it.description.contains(likeTag)) &&
                            it.deleted == 0
                    }.forEach { e ->
                        mc.addRow(arrayOf<Any>(e.id, e.title, e.description, e.dtStart, e.allDay))
                    }
                    mc
                }
            }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val v = values ?: return uri
            val id = nextId++
            events += Ev(
                id = id,
                calendarId = v.getAsLong(CalendarContract.Events.CALENDAR_ID) ?: 0L,
                title = v.getAsString(CalendarContract.Events.TITLE).orEmpty(),
                description = v.getAsString(CalendarContract.Events.DESCRIPTION).orEmpty(),
                dtStart = v.getAsLong(CalendarContract.Events.DTSTART) ?: 0L,
                dtEnd = v.getAsLong(CalendarContract.Events.DTEND) ?: 0L,
                allDay = v.getAsInteger(CalendarContract.Events.ALL_DAY) ?: 1,
            )
            return ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val id = runCatching { ContentUris.parseId(uri) }.getOrNull() ?: return 0
            val ev = events.find { it.id == id } ?: return 0
            values?.getAsString(CalendarContract.Events.TITLE)?.let { ev.title = it }
            values?.getAsString(CalendarContract.Events.DESCRIPTION)?.let { ev.description = it }
            values?.getAsLong(CalendarContract.Events.DTSTART)?.let { ev.dtStart = it }
            values?.getAsLong(CalendarContract.Events.DTEND)?.let { ev.dtEnd = it }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            val id = runCatching { ContentUris.parseId(uri) }.getOrNull()
            if (id != null) {
                val removed = events.removeAll { it.id == id }
                return if (removed) 1 else 0
            }
            return 0
        }

        override fun getType(uri: Uri): String? = null
    }
}
