package com.example.platform

import android.content.ContentValues
import android.content.Context
import android.provider.CalendarContract
import com.example.R
import com.example.data.db.DayEntryEntity
import com.example.data.db.ShiftTypeEntity
import com.example.ui.components.formatHoursCompact
import com.example.ui.components.shiftDisplayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.TimeZone

data class DeviceCalendarInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val color: Int,
)

object CalendarSyncManager {
    private const val EVENT_TAG = "[ShiftPlan]"

    suspend fun getWritableCalendars(context: Context): List<DeviceCalendarInfo> =
        withContext(Dispatchers.IO) {
            val result = mutableListOf<DeviceCalendarInfo>()
            val projection = arrayOf(
                CalendarContract.Calendars._ID,
                CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                CalendarContract.Calendars.ACCOUNT_NAME,
                CalendarContract.Calendars.CALENDAR_COLOR,
                CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            )
            val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
            val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())

            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC",
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    result += DeviceCalendarInfo(
                        id = cursor.getLong(0),
                        displayName = cursor.getString(1) ?: "Calendar",
                        accountName = cursor.getString(2) ?: "",
                        color = cursor.getInt(3),
                    )
                }
            }
            result
        }

    suspend fun exportMonthToCalendar(
        context: Context,
        calendarId: Long,
        yearMonth: YearMonth,
        entries: List<DayEntryEntity>,
        shifts: List<ShiftTypeEntity>,
    ): Int = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val monthStartMillis = yearMonth.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val monthEndMillis = yearMonth.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

        // Remove previous ShiftPlan events in this month to avoid duplicates
        context.contentResolver.delete(
            CalendarContract.Events.CONTENT_URI,
            "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DESCRIPTION} LIKE ? AND ${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} < ?",
            arrayOf(calendarId.toString(), "%$EVENT_TAG%", monthStartMillis.toString(), monthEndMillis.toString()),
        )

        val shiftMap = shifts.associateBy { it.id }
        val unit = context.getString(R.string.day_hours_short_unit)
        var inserted = 0
        entries.forEach { entry ->
            val shift = entry.shiftTypeId?.let { shiftMap[it] }
            val workedHours = entry.workedHours?.takeIf { it > 0.0 }
            if (shift == null && workedHours == null) return@forEach

            val date = LocalDate.ofEpochDay(entry.dateEpochDay)
            val dtStart = date.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
            val dtEnd = date.plusDays(1).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()

            val title = when {
                shift != null && workedHours != null -> "${shift.shiftDisplayName(context)} · ${formatHoursCompact(workedHours)} $unit"
                shift != null -> shift.shiftDisplayName(context)
                else -> "${context.getString(R.string.stats_worked_label)} · ${formatHoursCompact(workedHours!!)} $unit"
            }
            val desc = buildString {
                append(EVENT_TAG)
                if (workedHours != null) {
                    append(" hours=${formatHoursCompact(workedHours)}")
                }
                if (shift != null) {
                    append(" status=${shift.nameKey ?: shift.shortCode}")
                }
                if (entry.note.isNotBlank()) {
                    append("\n")
                    append(entry.note)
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
            }
            if (context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values) != null) {
                inserted++
            }
        }
        inserted
    }

    suspend fun importMonthFromCalendar(
        context: Context,
        calendarId: Long,
        yearMonth: YearMonth,
        shifts: List<ShiftTypeEntity>,
    ): Map<Long, Long> = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val monthStartMillis = yearMonth.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val monthEndMillis = yearMonth.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

        val projection = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.ALL_DAY,
        )
        val selection = "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} < ?"
        val selectionArgs = arrayOf(calendarId.toString(), monthStartMillis.toString(), monthEndMillis.toString())

        val matched = mutableMapOf<Long, Long>()
        context.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            "${CalendarContract.Events.DTSTART} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val title = cursor.getString(0).orEmpty()
                val desc = cursor.getString(1).orEmpty()
                val dtStart = cursor.getLong(2)
                val allDay = cursor.getInt(3) == 1

                val date = Instant.ofEpochMilli(dtStart)
                    .atZone(if (allDay) ZoneId.of("UTC") else zone)
                    .toLocalDate()

                val codeFromDesc = Regex("code=([^\\s]+)").find(desc)?.groupValues?.get(1)
                val matchedShift = shifts.firstOrNull { s ->
                    (codeFromDesc != null && s.shortCode.equals(codeFromDesc, ignoreCase = true)) ||
                        title.contains("(${s.shortCode})", ignoreCase = true) ||
                        title.contains(s.shiftDisplayName(context), ignoreCase = true) ||
                        title.equals(s.shortCode, ignoreCase = true)
                }
                if (matchedShift != null) {
                    matched[date.toEpochDay()] = matchedShift.id
                }
            }
        }
        matched
    }
}
