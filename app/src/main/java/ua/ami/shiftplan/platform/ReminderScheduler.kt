package ua.ami.shiftplan.platform

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.provider.AlarmClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ua.ami.shiftplan.MainActivity
import ua.ami.shiftplan.R
import ua.ami.shiftplan.ShiftPlanApp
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
    const val ALARM_CHANNEL_ID = "shift_alarms"

    const val EXTRA_EPOCH_DAY = "extra_epoch_day"
    const val EXTRA_TEXT = "extra_text"
    const val EXTRA_AS_ALARM = "extra_as_alarm"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

    const val ACTION_DISMISS_ALARM = "ua.ami.shiftplan.ACTION_DISMISS_ALARM"
    const val ACTION_SNOOZE_ALARM = "ua.ami.shiftplan.ACTION_SNOOZE_ALARM"

    private const val SNOOZE_REQUEST_OFFSET = 500_000

    fun notificationIdFor(dateEpochDay: Long): Int =
        ((dateEpochDay and 0x7FFF_FFFFL) % (Int.MAX_VALUE - SNOOZE_REQUEST_OFFSET)).toInt()

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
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

        if (manager.getNotificationChannel(ALARM_CHANNEL_ID) == null) {
            val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val alarmChannel = NotificationChannel(
                ALARM_CHANNEL_ID,
                context.getString(R.string.alarm_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.alarm_channel_desc)
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 600L, 400L, 600L)
                setSound(alarmSound, audioAttrs)
                setBypassDnd(true)
            }
            manager.createNotificationChannel(alarmChannel)
        }
    }

    fun scheduleReminder(
        context: Context,
        dateEpochDay: Long,
        timeMinutes: Int,
        text: String,
        asAlarm: Boolean = false,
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

        return scheduleAtMillis(
            context = context,
            requestCode = notificationIdFor(dateEpochDay),
            dateEpochDay = dateEpochDay,
            triggerMillis = triggerMillis,
            text = text,
            asAlarm = asAlarm,
        )
    }

    fun scheduleSnooze(
        context: Context,
        dateEpochDay: Long,
        text: String,
        delayMinutes: Int = AlarmAlertActivity.SNOOZE_MINUTES,
    ): ReminderScheduleResult {
        ensureChannel(context)
        val triggerMillis = System.currentTimeMillis() + delayMinutes * 60_000L
        return scheduleAtMillis(
            context = context,
            requestCode = notificationIdFor(dateEpochDay) + SNOOZE_REQUEST_OFFSET,
            dateEpochDay = dateEpochDay,
            triggerMillis = triggerMillis,
            text = text,
            asAlarm = true,
        )
    }

    private fun scheduleAtMillis(
        context: Context,
        requestCode: Int,
        dateEpochDay: Long,
        triggerMillis: Long,
        text: String,
        asAlarm: Boolean,
    ): ReminderScheduleResult {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
            ?: return ReminderScheduleResult.INEXACT_FALLBACK
        val pendingIntent = buildPendingIntent(context, requestCode, dateEpochDay, text, asAlarm)

        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }

        return if (canExact) {
            runCatching {
                if (asAlarm) {
                    val showIntent = PendingIntent.getActivity(
                        context,
                        requestCode,
                        Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        },
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    val info = AlarmManager.AlarmClockInfo(triggerMillis, showIntent)
                    alarmManager.setAlarmClock(info, pendingIntent)
                } else {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
                }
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
        val baseCode = notificationIdFor(dateEpochDay)
        listOf(baseCode, baseCode + SNOOZE_REQUEST_OFFSET).forEach { code ->
            val pendingIntent = buildPendingIntent(context, code, dateEpochDay, "", false)
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
        context.getSystemService(NotificationManager::class.java)?.cancel(baseCode)
    }

    /**
     * Builds the standard Android AlarmClock intent with the exact reminder text as the alarm label.
     * Omits EXTRA_DAYS intentionally so single-day reminders don't accidentally repeat every week.
     */
    fun buildSystemAlarmIntent(timeMinutes: Int, message: String, skipUi: Boolean = false): Intent {
        val hour = (timeMinutes / 60).coerceIn(0, 23)
        val minute = (timeMinutes % 60).coerceIn(0, 59)
        return Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, skipUi)
        }
    }

    /**
     * Opens the phone's Clock app pre-filled with the reminder time and exact reminder text.
     * Returns true if a Clock app handled the intent, false otherwise.
     */
    fun openSystemAlarmClock(context: Context, timeMinutes: Int, message: String): Boolean {
        val intent = buildSystemAlarmIntent(
            timeMinutes = timeMinutes,
            message = message.ifBlank { context.getString(R.string.notification_title) },
            skipUi = false,
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun buildPendingIntent(
        context: Context,
        requestCode: Int,
        dateEpochDay: Long,
        text: String,
        asAlarm: Boolean,
    ): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra(EXTRA_EPOCH_DAY, dateEpochDay)
            putExtra(EXTRA_TEXT, text)
            putExtra(EXTRA_AS_ALARM, asAlarm)
            putExtra(EXTRA_NOTIFICATION_ID, notificationIdFor(dateEpochDay))
        }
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

        val epochDay = intent.getLongExtra(ReminderScheduler.EXTRA_EPOCH_DAY, LocalDate.now().toEpochDay())
        val notificationId = intent.getIntExtra(
            ReminderScheduler.EXTRA_NOTIFICATION_ID,
            ReminderScheduler.notificationIdFor(epochDay),
        )
        val asAlarm = intent.getBooleanExtra(ReminderScheduler.EXTRA_AS_ALARM, false)
        val fallbackTitle = if (asAlarm) {
            context.getString(R.string.notification_alarm_title)
        } else {
            context.getString(R.string.notification_title)
        }
        val message = intent.getStringExtra(ReminderScheduler.EXTRA_TEXT).orEmpty().ifBlank { fallbackTitle }

        val alarmIntent = Intent(context, AlarmAlertActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReminderScheduler.EXTRA_EPOCH_DAY, epochDay)
            putExtra(ReminderScheduler.EXTRA_TEXT, message)
            putExtra(ReminderScheduler.EXTRA_NOTIFICATION_ID, notificationId)
        }

        val canNotify = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

        if (canNotify) {
            val openIntent = if (asAlarm) alarmIntent else Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentPending = PendingIntent.getActivity(
                context,
                notificationId,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val channelId = if (asAlarm) ReminderScheduler.ALARM_CHANNEL_ID else ReminderScheduler.CHANNEL_ID
            val builder = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(fallbackTitle)
                .setContentText(message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message))
                .setPriority(if (asAlarm) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
                .setCategory(if (asAlarm) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setAutoCancel(!asAlarm)
                .setOngoing(asAlarm)
                .setContentIntent(contentPending)

            if (asAlarm) {
                val fullScreenPending = PendingIntent.getActivity(
                    context,
                    notificationId + 100_000,
                    alarmIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val dismissPending = PendingIntent.getBroadcast(
                    context,
                    notificationId + 200_000,
                    Intent(context, AlarmActionReceiver::class.java).apply {
                        action = ReminderScheduler.ACTION_DISMISS_ALARM
                        putExtra(ReminderScheduler.EXTRA_EPOCH_DAY, epochDay)
                        putExtra(ReminderScheduler.EXTRA_NOTIFICATION_ID, notificationId)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val snoozePending = PendingIntent.getBroadcast(
                    context,
                    notificationId + 300_000,
                    Intent(context, AlarmActionReceiver::class.java).apply {
                        action = ReminderScheduler.ACTION_SNOOZE_ALARM
                        putExtra(ReminderScheduler.EXTRA_EPOCH_DAY, epochDay)
                        putExtra(ReminderScheduler.EXTRA_TEXT, message)
                        putExtra(ReminderScheduler.EXTRA_NOTIFICATION_ID, notificationId)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val nm = context.getSystemService(NotificationManager::class.java)
                val canFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    nm?.canUseFullScreenIntent() ?: true
                } else {
                    true
                }
                val isScreenOn = context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true
                val playChannelSound = !canFullScreen || isScreenOn

                builder
                    .setFullScreenIntent(fullScreenPending, true)
                    .setSilent(!playChannelSound)
                    .addAction(0, context.getString(R.string.alarm_snooze_5m), snoozePending)
                    .addAction(0, context.getString(R.string.alarm_dismiss), dismissPending)
            }

            context.getSystemService(NotificationManager::class.java)
                ?.notify(notificationId, builder.build())
        }

        if (asAlarm) {
            runCatching { context.startActivity(alarmIntent) }
        }
    }
}

class AlarmActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val epochDay = intent.getLongExtra(ReminderScheduler.EXTRA_EPOCH_DAY, LocalDate.now().toEpochDay())
        val notificationId = intent.getIntExtra(
            ReminderScheduler.EXTRA_NOTIFICATION_ID,
            ReminderScheduler.notificationIdFor(epochDay),
        )
        val nm = context.getSystemService(NotificationManager::class.java)
        when (intent.action) {
            ReminderScheduler.ACTION_DISMISS_ALARM -> {
                nm?.cancel(notificationId)
            }
            ReminderScheduler.ACTION_SNOOZE_ALARM -> {
                val message = intent.getStringExtra(ReminderScheduler.EXTRA_TEXT).orEmpty()
                    .ifBlank { context.getString(R.string.notification_alarm_title) }
                nm?.cancel(notificationId)
                ReminderScheduler.scheduleSnooze(
                    context = context,
                    dateEpochDay = epochDay,
                    text = message,
                    delayMinutes = AlarmAlertActivity.SNOOZE_MINUTES,
                )
            }
        }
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
                UpdateNotifier.scheduleDailyCheck(context)
                HourlySyncScheduler.scheduleHourly(context)
                AutoAlarmScheduler.rescheduleAll(context, app.container)
                ua.ami.shiftplan.widget.ShiftPlanWidgetProvider.requestUpdate(context)
                val reminders = app.container.repository.getFutureReminders(LocalDate.now())
                reminders.forEach { entry ->
                    val mins = entry.reminderTimeMinutes ?: return@forEach
                    ReminderScheduler.scheduleReminder(
                        context = context,
                        dateEpochDay = entry.dateEpochDay,
                        timeMinutes = mins,
                        text = entry.reminderText.ifBlank { context.getString(R.string.notification_title) },
                        asAlarm = entry.reminderAsAlarm,
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
