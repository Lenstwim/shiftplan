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
import ua.ami.shiftplan.AppContainer
import ua.ami.shiftplan.MainActivity
import ua.ami.shiftplan.R
import ua.ami.shiftplan.ShiftPlanApp
import ua.ami.shiftplan.widget.ShiftPlanWidgetProvider
import java.util.Locale
import kotlin.math.abs

/**
 * Coordinates lightweight hourly background refreshes:
 * - Exchange rates (with optional change alert notification when rate shifts >= threshold%)
 * - Weather forecast (Open-Meteo, if city configured)
 * - Cloud folder auto-backup (if enabled)
 * - Home-screen widget refresh
 */
object HourlySyncScheduler {
    const val CHANNEL_RATES_ID = "shiftplan_rates"
    private const val RATE_NOTIFICATION_ID = 77_105
    private const val ALARM_REQUEST_CODE = 77_100
    const val ACTION_HOURLY_SYNC = "ua.ami.shiftplan.ACTION_HOURLY_SYNC"
    const val HOUR_MILLIS = 60L * 60L * 1000L

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_RATES_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_RATES_ID,
            context.getString(R.string.rates_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.rates_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    fun scheduleHourly(context: Context) {
        ensureChannel(context)
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, HourlySyncReceiver::class.java).apply {
            action = ACTION_HOURLY_SYNC
        }
        val pi = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val firstTrigger = System.currentTimeMillis() + HOUR_MILLIS
        runCatching {
            alarmManager.setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                firstTrigger,
                AlarmManager.INTERVAL_HOUR,
                pi,
            )
        }
    }

    suspend fun runIfDue(context: Context, container: AppContainer, forceRates: Boolean = false) {
        val extras = container.extrasStore.getState()
        val settings = container.settingsStore.getSettings()
        val now = System.currentTimeMillis()
        var changedWidget = false

        // 1. Hourly currency exchange rate sync
        if ((extras.hourlyRatesSyncEnabled && !settings.ratesLockedManually) &&
            (forceRates || now - extras.lastRatesSyncMillis >= HOUR_MILLIS)
        ) {
            container.currencyRepository.refreshRates().onSuccess { fetched ->
                container.extrasStore.update { it.copy(lastRatesSyncMillis = now) }
                changedWidget = true
                maybeNotifyRateChange(
                    context = context,
                    oldUah = fetched.previousUah,
                    newUah = fetched.rateUah,
                    oldEur = fetched.previousEur,
                    newEur = fetched.rateEur,
                    thresholdPercent = extras.rateAlertPercent,
                )
            }
        }

        // 2. Hourly weather forecast refresh
        if (extras.weather.enabled && extras.weather.cityName.isNotBlank() &&
            now - extras.weather.lastUpdatedMillis >= HOUR_MILLIS
        ) {
            container.weatherRepository.refreshForecast(force = false).onSuccess {
                changedWidget = true
            }
        }

        // 3. Throttled cloud folder auto-backup
        if (extras.cloudBackup.enabled && extras.cloudBackup.folderUri.isNotBlank()) {
            container.cloudBackupManager.backupNow(force = false)
        }

        // 4. Device news inbox check (strictly only after explicit user consent)
        val deviceState = container.deviceStore.getState()
        if (deviceState.consentGranted && now - deviceState.lastInboxCheckMillis >= HOUR_MILLIS) {
            container.deviceApiClient.syncInbox()
        }

        if (changedWidget) {
            ShiftPlanWidgetProvider.requestUpdate(context)
        }
    }

    private fun maybeNotifyRateChange(
        context: Context,
        oldUah: Double,
        newUah: Double,
        oldEur: Double,
        newEur: Double,
        thresholdPercent: Double,
    ) {
        if (thresholdPercent <= 0.0) return
        val uahPct = percentDelta(oldUah, newUah)
        val eurPct = percentDelta(oldEur, newEur)
        val (pair, newVal, pct) = when {
            abs(uahPct) >= thresholdPercent -> Triple("CZK → UAH", newUah, uahPct)
            abs(eurPct) >= thresholdPercent -> Triple("CZK → EUR", newEur, eurPct)
            else -> return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)
        val sign = if (pct >= 0) "+" else ""
        val text = String.format(Locale.US, "%s: %.4f (%s%.1f%%)", pair, newVal, sign, pct)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            RATE_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_RATES_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.rates_alert_title))
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(RATE_NOTIFICATION_ID, notif)
    }

    internal fun percentDelta(oldVal: Double, newVal: Double): Double {
        if (oldVal <= 0.0) return 0.0
        return ((newVal - oldVal) / oldVal) * 100.0
    }
}

class HourlySyncReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != HourlySyncScheduler.ACTION_HOURLY_SYNC) return
        val pending = goAsync()
        val app = context.applicationContext as? ShiftPlanApp
        if (app == null) {
            pending.finish()
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                HourlySyncScheduler.runIfDue(context, app.container)
            } finally {
                pending.finish()
            }
        }
    }
}
