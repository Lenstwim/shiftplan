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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ua.ami.shiftplan.BuildConfig
import ua.ami.shiftplan.MainActivity
import ua.ami.shiftplan.R
import ua.ami.shiftplan.ShiftPlanApp
import ua.ami.shiftplan.data.update.UpdatePlanner

object UpdateNotifier {
    const val CHANNEL_ID = "shiftplan_updates"
    const val NOTIFICATION_ID = 77_001
    private const val ALARM_REQUEST_CODE = 77_002
    private const val SNOOZE_ALARM_REQUEST_CODE = 77_003

    const val ACTION_DAILY_UPDATE_CHECK = "ua.ami.shiftplan.ACTION_DAILY_UPDATE_CHECK"
    const val ACTION_PREVIEW_UPDATE_NOTIFICATION = "ua.ami.shiftplan.ACTION_PREVIEW_UPDATE_NOTIFICATION"
    const val ACTION_PREVIEW_UPDATE_POPUP = "ua.ami.shiftplan.ACTION_PREVIEW_UPDATE_POPUP"

    const val EXTRA_OPEN_UPDATE_DIALOG = "extra_open_update_dialog"
    const val EXTRA_PREVIEW_UPDATE = "extra_preview_update"
    const val EXTRA_PREVIEW_VERSION_CODE = "extra_preview_version_code"
    const val EXTRA_PREVIEW_VERSION_NAME = "extra_preview_version_name"
    const val EXTRA_PREVIEW_PATCH_BYTES = "extra_preview_patch_bytes"
    const val EXTRA_PREVIEW_FULL_BYTES = "extra_preview_full_bytes"
    const val EXTRA_PREVIEW_NOTES = "extra_preview_notes"

    const val DEFAULT_PREVIEW_PATCH_BYTES = 420L * 1024L
    const val DEFAULT_PREVIEW_FULL_BYTES = 9_800L * 1024L

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.update_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.update_channel_desc)
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    fun scheduleDailyCheck(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, UpdateCheckReceiver::class.java).apply {
            action = ACTION_DAILY_UPDATE_CHECK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val firstTrigger = System.currentTimeMillis() + 60L * 60L * 1000L // first check in ~1h
        runCatching {
            alarmManager.setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                firstTrigger,
                AlarmManager.INTERVAL_DAY,
                pi,
            )
        }
    }

    fun scheduleSnoozeRecheck(context: Context, delayMillis: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, UpdateCheckReceiver::class.java).apply {
            action = ACTION_DAILY_UPDATE_CHECK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            SNOOZE_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val triggerAt = System.currentTimeMillis() + delayMillis.coerceAtLeast(60_000L)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pi,
            )
        }
    }

    fun cancelSnoozeRecheck(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, UpdateCheckReceiver::class.java).apply {
            action = ACTION_DAILY_UPDATE_CHECK
        }
        val pi = PendingIntent.getBroadcast(
            context,
            SNOOZE_ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        runCatching {
            alarmManager.cancel(pi)
            pi.cancel()
        }
    }

    fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showUpdateAvailableNotification(
        context: Context,
        versionCode: Int,
        versionName: String,
        patchSizeBytes: Long?,
        fullSizeBytes: Long,
        isPreview: Boolean = false,
        previewNotes: String = "",
    ): Boolean {
        ensureChannel(context)
        if (!canPostNotifications(context)) return false

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_UPDATE_DIALOG, true)
            if (isPreview) {
                putExtra(EXTRA_PREVIEW_UPDATE, true)
                putExtra(EXTRA_PREVIEW_VERSION_CODE, versionCode)
                putExtra(EXTRA_PREVIEW_VERSION_NAME, versionName)
                putExtra(EXTRA_PREVIEW_PATCH_BYTES, patchSizeBytes ?: DEFAULT_PREVIEW_PATCH_BYTES)
                putExtra(EXTRA_PREVIEW_FULL_BYTES, fullSizeBytes)
                putExtra(EXTRA_PREVIEW_NOTES, previewNotes)
            }
        }

        val contentPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = context.getString(R.string.update_notification_title, versionName)
        val body = if (patchSizeBytes != null && patchSizeBytes > 0L && fullSizeBytes > 0L) {
            context.getString(
                R.string.update_notification_body_patch,
                UpdatePlanner.formatSizeMb(patchSizeBytes),
                UpdatePlanner.formatSizeMb(fullSizeBytes),
            )
        } else {
            context.getString(
                R.string.update_notification_body_full,
                UpdatePlanner.formatSizeMb(fullSizeBytes),
            )
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)

        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        manager.notify(NOTIFICATION_ID, builder.build())
        return true
    }

    fun defaultPreviewVersionName(): String {
        val parts = BuildConfig.VERSION_NAME.split('.')
        return if (parts.size >= 3 && parts.last().toIntOrNull() != null) {
            (parts.dropLast(1) + (parts.last().toInt() + 1).toString()).joinToString(".")
        } else {
            "${BuildConfig.VERSION_NAME}.1"
        }
    }
}

class UpdateCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateNotifier.ACTION_DAILY_UPDATE_CHECK) return
        val pendingResult = goAsync()
        val app = context.applicationContext as? ShiftPlanApp
        if (app == null) {
            pendingResult.finish()
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.container.updateManager.checkForUpdatesInBackground()
            } finally {
                pendingResult.finish()
            }
        }
    }
}

/**
 * Safe preview-only receiver protected by android.permission.DUMP (only adb shell / system).
 * Never downloads files or modifies user data — lets the developer visually verify the
 * update notification and popup dialog across all connected test devices.
 */
class UpdatePreviewReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val versionCode = intent.getIntExtra(
            UpdateNotifier.EXTRA_PREVIEW_VERSION_CODE,
            BuildConfig.VERSION_CODE + 1,
        )
        val versionName = intent.getStringExtra(UpdateNotifier.EXTRA_PREVIEW_VERSION_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: UpdateNotifier.defaultPreviewVersionName()
        val patchBytes = intent.getLongExtra(
            UpdateNotifier.EXTRA_PREVIEW_PATCH_BYTES,
            UpdateNotifier.DEFAULT_PREVIEW_PATCH_BYTES,
        )
        val fullBytes = intent.getLongExtra(
            UpdateNotifier.EXTRA_PREVIEW_FULL_BYTES,
            UpdateNotifier.DEFAULT_PREVIEW_FULL_BYTES,
        )
        val notes = intent.getStringExtra(UpdateNotifier.EXTRA_PREVIEW_NOTES).orEmpty()

        when (intent.action) {
            UpdateNotifier.ACTION_PREVIEW_UPDATE_NOTIFICATION -> {
                UpdateNotifier.showUpdateAvailableNotification(
                    context = context,
                    versionCode = versionCode,
                    versionName = versionName,
                    patchSizeBytes = patchBytes,
                    fullSizeBytes = fullBytes,
                    isPreview = true,
                    previewNotes = notes,
                )
            }
            UpdateNotifier.ACTION_PREVIEW_UPDATE_POPUP -> {
                val launch = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(UpdateNotifier.EXTRA_OPEN_UPDATE_DIALOG, true)
                    putExtra(UpdateNotifier.EXTRA_PREVIEW_UPDATE, true)
                    putExtra(UpdateNotifier.EXTRA_PREVIEW_VERSION_CODE, versionCode)
                    putExtra(UpdateNotifier.EXTRA_PREVIEW_VERSION_NAME, versionName)
                    putExtra(UpdateNotifier.EXTRA_PREVIEW_PATCH_BYTES, patchBytes)
                    putExtra(UpdateNotifier.EXTRA_PREVIEW_FULL_BYTES, fullBytes)
                    putExtra(UpdateNotifier.EXTRA_PREVIEW_NOTES, notes)
                }
                context.startActivity(launch)
            }
        }
    }
}
