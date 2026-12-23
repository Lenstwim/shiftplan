package ua.ami.shiftplan.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import ua.ami.shiftplan.AppContainer
import ua.ami.shiftplan.MainActivity
import ua.ami.shiftplan.R
import ua.ami.shiftplan.ui.components.formatTimeMinutes
import ua.ami.shiftplan.ui.components.shiftDisplayName
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Automatically schedules/updates pre-shift alarms for upcoming days based on the
 * shift type assigned in the calendar (e.g., 60 min before Day shift, 90 min before Night shift).
 *
 * Uses a dedicated PendingIntent request-code range so it never collides with manual
 * per-day reminders/alarms set inside DayDetailsSheet.
 */
object AutoAlarmScheduler {
    private const val AUTO_REQUEST_OFFSET = 800_000
    private const val LOOKAHEAD_DAYS = 14L

    fun requestCodeFor(epochDay: Long): Int =
        AUTO_REQUEST_OFFSET + (((epochDay and 0x7FFF_FFFFL) % 100_000L).toInt())

    /**
     * Pure calculation returning trigger epoch millis for a shift starting on [date],
     * or null if the trigger is already in the past.
     */
    fun computeTriggerMillis(
        date: LocalDate,
        shiftStartMinutes: Int,
        leadMinutes: Int,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val safeStart = shiftStartMinutes.coerceIn(0, 1439)
        val safeLead = leadMinutes.coerceIn(5, 720)
        val startTime = LocalTime.of(safeStart / 60, safeStart % 60)
        val triggerDateTime = LocalDateTime.of(date, startTime).minusMinutes(safeLead.toLong())
        val triggerMillis = triggerDateTime.atZone(zoneId).toInstant().toEpochMilli()
        return triggerMillis.takeIf { it > nowMillis }
    }

    suspend fun rescheduleAll(context: Context, container: AppContainer): Int {
        ReminderScheduler.ensureChannel(context)
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return 0
        val extras = container.extrasStore.getState()
        val today = LocalDate.now()

        // Cancel existing lookahead window first so deleted/changed shifts never leave orphan alarms
        for (offset in 0L..LOOKAHEAD_DAYS) {
            cancelForDay(context, alarmManager, today.plusDays(offset).toEpochDay())
        }

        if (!extras.autoAlarmEnabled) return 0

        val shiftsById = container.repository.getShiftTypes().associateBy { it.id }
        val entries = container.repository.getEntriesInRange(today, today.plusDays(LOOKAHEAD_DAYS))
        val nowMillis = System.currentTimeMillis()
        var scheduledCount = 0

        for (entry in entries) {
            val shiftId = entry.shiftTypeId ?: continue
            val rule = extras.autoAlarmRules[shiftId] ?: continue
            if (!rule.enabled) continue
            val shift = shiftsById[shiftId] ?: continue
            if (!shift.isPaid) continue

            val date = LocalDate.ofEpochDay(entry.dateEpochDay)
            val triggerMillis = computeTriggerMillis(
                date = date,
                shiftStartMinutes = shift.startMinutes,
                leadMinutes = rule.leadMinutes,
                nowMillis = nowMillis,
            ) ?: continue

            val shiftName = shift.shiftDisplayName(context)
            val message = rule.customMessage.takeIf { it.isNotBlank() }
                ?: context.getString(
                    R.string.auto_alarm_message_template,
                    shiftName,
                    formatTimeMinutes(shift.startMinutes),
                )

            scheduleExactAlarm(
                context = context,
                alarmManager = alarmManager,
                epochDay = entry.dateEpochDay,
                triggerMillis = triggerMillis,
                message = message,
            )
            scheduledCount++
        }
        return scheduledCount
    }

    private fun scheduleExactAlarm(
        context: Context,
        alarmManager: AlarmManager,
        epochDay: Long,
        triggerMillis: Long,
        message: String,
    ) {
        val code = requestCodeFor(epochDay)
        val pendingIntent = buildPendingIntent(context, code, epochDay, message)
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
        if (canExact) {
            runCatching {
                val showIntent = PendingIntent.getActivity(
                    context,
                    code,
                    Intent(context, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerMillis, showIntent), pendingIntent)
            }.onFailure {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            }
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
        }
    }

    private fun cancelForDay(context: Context, alarmManager: AlarmManager, epochDay: Long) {
        val code = requestCodeFor(epochDay)
        val pendingIntent = buildPendingIntent(context, code, epochDay, "")
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun buildPendingIntent(
        context: Context,
        requestCode: Int,
        epochDay: Long,
        message: String,
    ): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(ReminderScheduler.EXTRA_EPOCH_DAY, epochDay)
            putExtra(ReminderScheduler.EXTRA_TEXT, message)
            putExtra(ReminderScheduler.EXTRA_AS_ALARM, true)
            putExtra(ReminderScheduler.EXTRA_NOTIFICATION_ID, requestCode)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
