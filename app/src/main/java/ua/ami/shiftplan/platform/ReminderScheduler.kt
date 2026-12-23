package ua.ami.shiftplan.platform

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import ua.ami.shiftplan.MainActivity
import ua.ami.shiftplan.R
import ua.ami.shiftplan.ShiftPlanApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

enum class ReminderScheduleResult {
    EXACT,
    INEXACT_FALLBACK,
    PAST_TIME,
}

object ReminderScheduler {
    const val CHANNEL_ID = "shift_reminders"
    const val EXTRA_EPOCH_DAY = "extra_epoch_day"
    const val EXTRA_TEXT = "extra_text"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.notification_channel_desc)
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun scheduleReminder(
        context: Context,
        dateEpochDay: Long,
        timeMinutes: Int,
        text: String,
    ): ReminderScheduleResult {
        ensureChannel(context)
        val date = LocalDate.ofEpochDay(dateEpochDay)
        val time = LocalTime.of((timeMinutes / 60).coerceIn(0, 23), (timeMinutes % 60).coerceIn(0, 59))
        val triggerMillis = LocalDateTime.of(date, time)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        if (triggerMillis <= System.currentTimeMillis()) {
            cancelReminder(context, dateEpochDay)
            return ReminderScheduleResult.PAST_TIME
        }

        val alarmManager = context.getSystemService(AlarmManager::class.java)
            ?: return ReminderScheduleResult.INEXACT_FALLBACK
        val pendingIntent = buildPendingIntent(context, dateEpochDay, text)

        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        return if (canExact) {
            runCatching {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
                ReminderScheduleResult.EXACT
            }.getOrElse {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
                ReminderScheduleResult.INEXACT_FALLBACK
            }
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            ReminderScheduleResult.INEXACT_FALLBACK
        }
    }

    fun cancelReminder(context: Context, dateEpochDay: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = buildPendingIntent(context, dateEpochDay, "")
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun buildPendingIntent(
        context: Context,
        dateEpochDay: Long,
        text: String,
    ): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(EXTRA_EPOCH_DAY, dateEpochDay)
            putExtra(EXTRA_TEXT, text)
        }
        val requestCode = (dateEpochDay % Int.MAX_VALUE).toInt()
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ReminderScheduler.ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val epochDay = intent.getLongExtra(ReminderScheduler.EXTRA_EPOCH_DAY, LocalDate.now().toEpochDay())
        val message = intent.getStringExtra(ReminderScheduler.EXTRA_TEXT).orEmpty()
            .ifBlank { context.getString(R.string.notification_title) }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, ReminderScheduler.CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.notification_title))
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentPending)
            .build()

        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.notify((epochDay % Int.MAX_VALUE).toInt(), notification)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        val app = context.applicationContext as? ShiftPlanApp
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val reminders = app.container.repository.getFutureReminders(LocalDate.now())
                reminders.forEach { entry ->
                    val mins = entry.reminderTimeMinutes ?: return@forEach
                    ReminderScheduler.scheduleReminder(
                        context = context,
                        dateEpochDay = entry.dateEpochDay,
                        timeMinutes = mins,
                        text = entry.reminderText.ifBlank { context.getString(R.string.notification_title) },
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
