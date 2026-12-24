package ua.ami.shiftplan.platform

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.ImportedDayEntry
import ua.ami.shiftplan.data.db.DayEntryEntity
import ua.ami.shiftplan.data.db.ShiftTypeEntity
import ua.ami.shiftplan.ui.components.formatHoursCompact
import ua.ami.shiftplan.ui.components.shiftDisplayName
import ua.ami.shiftplan.ui.components.shortDisplayLabel
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

data class DeviceCalendarInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val color: Int,
    val canWrite: Boolean = true,
    val isGoogle: Boolean = false,
    val isVisible: Boolean = true,
    val syncEnabled: Boolean = true,
    val isPrimary: Boolean = false,
)

data class CalendarAutoSyncSummary(
    val inserted: Int,
    val updated: Int,
    val deleted: Int,
)

class CalendarPermissionRevokedException : IllegalStateException("Calendar permission revoked")
class CalendarNotFoundException : IllegalStateException("Selected calendar was deleted or is read-only")

object CalendarSyncManager {
    private const val EVENT_TAG = "[ShiftPlan]"
    private const val GOOGLE_ACCOUNT_TYPE = "com.google"

    private val DATE_TAG_REGEX = Regex("""date=(\d{4}-\d{2}-\d{2})""", RegexOption.IGNORE_CASE)
    private val HOURS_TAG_REGEX = Regex("""hours=([0-9]+(?:[.,][0-9]+)?)""", RegexOption.IGNORE_CASE)
    private val STATUS_TAG_REGEX = Regex("""status=([^\s]+)""", RegexOption.IGNORE_CASE)
    private val CODE_TAG_REGEX = Regex("""code=([^\s]+)""", RegexOption.IGNORE_CASE)
    private val EXPORTED_HOURS_TITLE_REGEX = Regex(
        """[·•-]\s*([0-9]+(?:[.,][0-9]+)?)\s*(?:г|год|ч|час|h|hr|hrs)\.?""",
        RegexOption.IGNORE_CASE,
    )
    private val STANDALONE_HOURS_TITLE_REGEX = Regex(
        """^\s*([0-9]+(?:[.,][0-9]+)?)\s*(?:г|год|ч|час|h|hr|hrs)\.?\s*$""",
        RegexOption.IGNORE_CASE,
    )

    suspend fun getAvailableCalendars(context: Context): List<DeviceCalendarInfo> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<DeviceCalendarInfo>()
            val projection = arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
                CalendarContract.Calendars.ACCOUNT_TYPE,
                CalendarContract.Calendars.CALENDAR_COLOR,
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                CalendarContract.Calendars.VISIBLE,
                CalendarContract.Calendars.SYNC_EVENTS,
                CalendarContract.Calendars.IS_PRIMARY,
            )
            val selection = "(${CalendarContract.Calendars.DELETED} = 0 OR ${CalendarContract.Calendars.DELETED} IS NULL) AND ${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
            val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_READ.toString())

            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(CalendarContract.Calendars._ID)
                val nameIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val accountIdx = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
                val typeIdx = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)
                val colorIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)
                val accessIdx = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
                val visibleIdx = cursor.getColumnIndex(CalendarContract.Calendars.VISIBLE)
                val syncIdx = cursor.getColumnIndex(CalendarContract.Calendars.SYNC_EVENTS)
                val primaryIdx = cursor.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY)

                while (cursor.moveToNext()) {
                    val accessLevel = if (accessIdx >= 0) cursor.getInt(accessIdx) else 0
                    val accountType = if (typeIdx >= 0) cursor.getString(typeIdx).orEmpty() else ""
                    val visible = if (visibleIdx >= 0) cursor.getInt(visibleIdx) == 1 else true
                    val syncEnabled = if (syncIdx >= 0) cursor.getInt(syncIdx) == 1 else true
                    val isPrimary = if (primaryIdx >= 0) cursor.getInt(primaryIdx) == 1 else false

                    result += DeviceCalendarInfo(
                        id = cursor.getLong(idIdx),
                        displayName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null) ?: "Calendar",
                        accountName = if (accountIdx >= 0) cursor.getString(accountIdx).orEmpty() else "",
                        color = if (colorIdx >= 0) cursor.getInt(colorIdx) else 0xFF009688.toInt(),
                        canWrite = accessLevel >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR,
                        isGoogle = accountType == GOOGLE_ACCOUNT_TYPE,
                        isVisible = visible,
                        syncEnabled = syncEnabled,
                        isPrimary = isPrimary,
                    )
                }
            }

            result.sortedWith(
                compareByDescending<DeviceCalendarInfo> { it.canWrite }
                    .thenByDescending { it.isGoogle }
                    .thenByDescending { it.isVisible && it.syncEnabled }
                    .thenByDescending { it.isPrimary }
                    .thenBy { it.displayName.lowercase() }
            )
        }

    suspend fun getWritableCalendars(context: Context): List<DeviceCalendarInfo> =
        getAvailableCalendars(context).filter { it.canWrite }

    suspend fun exportMonthToCalendar(
        context: Context,
        calendarId: Long,
        yearMonth: YearMonth,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
    ): Int = withContext(Dispatchers.IO) {
        val monthStartUtc = yearMonth.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val monthEndUtc = yearMonth.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        // Remove previous ShiftPlan all-day events in this month using matching UTC bounds
        context.contentResolver.delete(
            CalendarContract.Events.CONTENT_URI,
            "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DESCRIPTION} LIKE ? AND ${CalendarContract.Events.ALL_DAY} = 1 AND ${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} < ?",
            arrayOf(calendarId.toString(), "%$EVENT_TAG%", monthStartUtc.toString(), monthEndUtc.toString()),
        )

        val shiftMap = shifts.associateBy { it.id }
        val unit = context.getString(R.string.day_hours_short_unit)
        val workedLabel = context.getString(R.string.stats_worked_label)
        var inserted = 0

        entries.forEach { entry ->
            val shift = entry.shiftTypeId?.let { shiftMap[it] }
            val workedHours = entry.workedHours?.takeIf { it > 0.0 }
            if (shift == null && workedHours == null) return@forEach

            val date = LocalDate.ofEpochDay(entry.dateEpochDay)
            if (date.year != yearMonth.year || date.month != yearMonth.month) return@forEach

            val dtStart = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val dtEnd = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

            val title = when {
                shift != null && workedHours != null ->
                    "${shift.shiftDisplayName(context)} · ${formatHoursCompact(workedHours)} $unit"
                shift != null ->
                    shift.shiftDisplayName(context)
                else ->
                    "$workedLabel · ${formatHoursCompact(workedHours!!)} $unit"
            }
            val desc = buildString {
                append(EVENT_TAG)
                append(" date=$date")
                if (workedHours != null) {
                    append(" hours=${formatHoursCompact(workedHours)}")
                }
                if (shift != null) {
                    append(" status=${shift.nameKey ?: shift.shortCode}")
                    append(" code=${shift.shortCode}")
                }
                if (entry.note.isNotBlank()) {
                    append("\n")
                    append(entry.note.trim())
                }
            }

            val values = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calendarId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DESCRIPTION, desc)
                put(CalendarContract.Events.DTSTART, dtStart)
                put(CalendarContract.Events.DTEND, dtEnd)
                put(CalendarContract.Events.ALL_DAY, 1)
                put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
            }
            if (context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values) != null) {
                inserted++
            }
        }
        inserted
    }

    /**
     * One-way deterministic sync (App -> Calendar ONLY).
     * - Updates existing [ShiftPlan] events in place
     * - Deletes removed/cleared [ShiftPlan] events and deduplicates prior manual exports
     * - Never modifies or deletes events without the [ShiftPlan] tag
     * - Throws [CalendarPermissionRevokedException] or [CalendarNotFoundException] on failure
     */
    suspend fun syncAllShiftsOneWay(
        context: Context,
        calendarId: Long,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
    ): CalendarAutoSyncSummary = withContext(Dispatchers.IO) {
        val hasRead = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.READ_CALENDAR,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasWrite = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.WRITE_CALENDAR,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasRead || !hasWrite) {
            throw CalendarPermissionRevokedException()
        }

        // Verify target calendar still exists and is writable
        val calExists = context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
                CalendarContract.Calendars.DELETED,
            ),
            "${CalendarContract.Calendars._ID} = ?",
            arrayOf(calendarId.toString()),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return@use false
            val access = cursor.getInt(1)
            val deleted = cursor.getInt(2)
            deleted == 0 && access >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
        } ?: false

        if (!calExists) {
            throw CalendarNotFoundException()
        }

        // Index ALL existing [ShiftPlan]-owned events in this calendar
        data class ExistingEvent(val id: Long, val title: String, val description: String, val dtStart: Long)
        val existingByDate = mutableMapOf<LocalDate, ExistingEvent>()
        var deletedCount = 0

        context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(
                CalendarContract.Events._ID,
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DESCRIPTION,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.ALL_DAY,
            ),
            "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DESCRIPTION} LIKE ? AND (${CalendarContract.Events.DELETED} = 0 OR ${CalendarContract.Events.DELETED} IS NULL)",
            arrayOf(calendarId.toString(), "%$EVENT_TAG%"),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val title = cursor.getString(1).orEmpty()
                val desc = cursor.getString(2).orEmpty()
                val dtStart = cursor.getLong(3)
                if (!desc.contains(EVENT_TAG, ignoreCase = false)) continue

                val taggedDate = DATE_TAG_REGEX.find(desc)?.groupValues?.get(1)?.let {
                    runCatching { LocalDate.parse(it) }.getOrNull()
                }
                val dateKey = taggedDate ?: Instant.ofEpochMilli(dtStart).atZone(ZoneOffset.UTC).toLocalDate()

                if (dateKey in existingByDate) {
                    // Remove duplicate [ShiftPlan] event for the same date
                    val eventUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id)
                    deletedCount += context.contentResolver.delete(eventUri, null, null)
                } else {
                    existingByDate[dateKey] = ExistingEvent(id, title, desc, dtStart)
                }
            }
        }

        val shiftMap = shifts.associateBy { it.id }
        val unit = context.getString(R.string.day_hours_short_unit)
        val workedLabel = context.getString(R.string.stats_worked_label)
        val activeDates = mutableSetOf<LocalDate>()
        var insertedCount = 0
        var updatedCount = 0

        entries.forEach { entry ->
            val shift = entry.shiftTypeId?.let { shiftMap[it] }
            val workedHours = entry.workedHours?.takeIf { it > 0.0 }
            if (shift == null && workedHours == null) return@forEach

            val date = LocalDate.ofEpochDay(entry.dateEpochDay)
            activeDates += date

            val dtStart = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val dtEnd = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val title = when {
                shift != null && workedHours != null ->
                    "${shift.shiftDisplayName(context)} · ${formatHoursCompact(workedHours)} $unit"
                shift != null ->
                    shift.shiftDisplayName(context)
                else ->
                    "$workedLabel · ${formatHoursCompact(workedHours!!)} $unit"
            }
            val desc = buildString {
                append(EVENT_TAG)
                append(" date=$date")
                if (workedHours != null) {
                    append(" hours=${formatHoursCompact(workedHours)}")
                }
                if (shift != null) {
                    append(" status=${shift.nameKey ?: shift.shortCode}")
                    append(" code=${shift.shortCode}")
                }
                if (entry.note.isNotBlank()) {
                    append("\n")
                    append(entry.note.trim())
                }
            }

            val existing = existingByDate[date]
            if (existing != null) {
                if (existing.title != title || existing.description != desc || existing.dtStart != dtStart) {
                    val values = ContentValues().apply {
                        put(CalendarContract.Events.TITLE, title)
                        put(CalendarContract.Events.DESCRIPTION, desc)
                        put(CalendarContract.Events.DTSTART, dtStart)
                        put(CalendarContract.Events.DTEND, dtEnd)
                        put(CalendarContract.Events.ALL_DAY, 1)
                        put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                    }
                    val eventUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existing.id)
                    if (context.contentResolver.update(eventUri, values, null, null) > 0) {
                        updatedCount++
                    }
                }
            } else {
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calendarId)
                    put(CalendarContract.Events.TITLE, title)
                    put(CalendarContract.Events.DESCRIPTION, desc)
                    put(CalendarContract.Events.DTSTART, dtStart)
                    put(CalendarContract.Events.DTEND, dtEnd)
                    put(CalendarContract.Events.ALL_DAY, 1)
                    put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                    put(CalendarContract.Events.AVAILABILITY, CalendarContract.Events.AVAILABILITY_BUSY)
                }
                if (context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values) != null) {
                    insertedCount++
                }
            }
        }

        // Delete [ShiftPlan] events whose shifts were cleared or deleted
        existingByDate.forEach { (date, existing) ->
            if (date !in activeDates) {
                val eventUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, existing.id)
                deletedCount += context.contentResolver.delete(eventUri, null, null)
            }
        }

        CalendarAutoSyncSummary(
            inserted = insertedCount,
            updated = updatedCount,
            deleted = deletedCount,
        )
    }

    suspend fun importMonthFromCalendar(
        context: Context,
        calendarId: Long,
        yearMonth: YearMonth,
        shifts: List<ShiftTypeEntity>,
    ): Map<Long, ImportedDayEntry> = withContext(Dispatchers.IO) {
        val localZone = ZoneId.systemDefault()
        // Query a 1-day padded UTC window via Instances so recurring events are expanded,
        // soft-deleted events are excluded, and all timezones match cleanly.
        val queryStartMillis = yearMonth.atDay(1).minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val queryEndMillis = yearMonth.plusMonths(1).atDay(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, queryStartMillis)
        ContentUris.appendId(builder, queryEndMillis)

        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.ALL_DAY,
        )
        val selection = "${CalendarContract.Instances.CALENDAR_ID} = ?"
        val selectionArgs = arrayOf(calendarId.toString())

        val workedLabel = context.getString(R.string.stats_worked_label)
        val matched = mutableMapOf<Long, ImportedDayEntry>()
        val matchedFromTag = mutableSetOf<Long>()

        context.contentResolver.query(
            builder.build(),
            projection,
            selection,
            selectionArgs,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val title = cursor.getString(0).orEmpty()
                val desc = cursor.getString(1).orEmpty()
                val begin = cursor.getLong(2)
                val allDay = cursor.getInt(3) == 1

                val date = Instant.ofEpochMilli(begin)
                    .atZone(if (allDay) ZoneOffset.UTC else localZone)
                    .toLocalDate()

                if (date.year != yearMonth.year || date.month != yearMonth.month) continue

                val epochDay = date.toEpochDay()
                val isTagged = desc.contains(EVENT_TAG, ignoreCase = true)

                // Never overwrite a ShiftPlan-tagged event on the same day with an untagged event
                if (!isTagged && epochDay in matchedFromTag) continue

                var hours: Double? = null
                var shift: ShiftTypeEntity? = null
                var note: String? = null

                if (isTagged) {
                    hours = HOURS_TAG_REGEX.find(desc)?.groupValues?.get(1)
                        ?.replace(',', '.')
                        ?.toDoubleOrNull()
                        ?.takeIf { it > 0.0 }

                    val statusTag = STATUS_TAG_REGEX.find(desc)?.groupValues?.get(1)
                    val codeTag = CODE_TAG_REGEX.find(desc)?.groupValues?.get(1)
                    shift = shifts.firstOrNull { s ->
                        (statusTag != null && (
                            s.nameKey.equals(statusTag, ignoreCase = true) ||
                                s.shortCode.equals(statusTag, ignoreCase = true) ||
                                s.customName.equals(statusTag, ignoreCase = true)
                            )) ||
                            (codeTag != null && s.shortCode.equals(codeTag, ignoreCase = true))
                    }

                    val noteLines = desc.lines()
                        .dropWhile { !it.contains(EVENT_TAG, ignoreCase = true) }
                        .drop(1)
                        .joinToString("\n")
                        .trim()
                    if (noteLines.isNotBlank()) {
                        note = noteLines
                    }
                }

                if (shift == null) {
                    shift = shifts.firstOrNull { s ->
                        val displayName = s.shiftDisplayName(context)
                        val shortLabel = s.shortDisplayLabel(context)
                        title.contains("(${s.shortCode})", ignoreCase = true) ||
                            (displayName.isNotBlank() && title.contains(displayName, ignoreCase = true)) ||
                            (shortLabel.length >= 2 && title.equals(shortLabel, ignoreCase = true)) ||
                            title.equals(s.shortCode, ignoreCase = true)
                    }
                }

                if (hours == null) {
                    val extracted = when {
                        isTagged || title.contains(workedLabel, ignoreCase = true) ->
                            EXPORTED_HOURS_TITLE_REGEX.find(title)?.groupValues?.get(1)
                        else ->
                            STANDALONE_HOURS_TITLE_REGEX.find(title)?.groupValues?.get(1)
                    }
                    hours = extracted?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it > 0.0 }
                }

                if (shift != null || hours != null) {
                    matched[epochDay] = ImportedDayEntry(
                        shiftTypeId = shift?.id,
                        workedHours = hours,
                        note = note,
                    )
                    if (isTagged) {
                        matchedFromTag += epochDay
                    }
                }
            }
        }
        matched
    }

    /**
     * Reads distinct non-ShiftPlan event titles from visible phone calendars for [date].
     * Returns an empty list safely if READ_CALENDAR permission is not granted.
     */
    fun getDayEventTitles(context: Context, date: LocalDate): List<String> {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.READ_CALENDAR,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) return emptyList()

        return runCatching {
            val localZone = ZoneId.systemDefault()
            val queryStartMillis = date.minusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val queryEndMillis = date.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

            val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
            ContentUris.appendId(builder, queryStartMillis)
            ContentUris.appendId(builder, queryEndMillis)

            val projection = arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.DESCRIPTION,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.VISIBLE,
            )

            val titles = linkedSetOf<String>()
            context.contentResolver.query(
                builder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val visible = cursor.getInt(4) == 1
                    if (!visible) continue
                    val title = cursor.getString(0).orEmpty().trim()
                    if (title.isEmpty()) continue
                    val desc = cursor.getString(1).orEmpty()
                    if (desc.contains(EVENT_TAG, ignoreCase = true)) continue
                    val begin = cursor.getLong(2)
                    val allDay = cursor.getInt(3) == 1
                    val eventDate = Instant.ofEpochMilli(begin)
                        .atZone(if (allDay) ZoneOffset.UTC else localZone)
                        .toLocalDate()
                    if (eventDate == date) {
                        titles += title
                    }
                }
            }
            titles.toList()
        }.getOrDefault(emptyList())
    }
}
