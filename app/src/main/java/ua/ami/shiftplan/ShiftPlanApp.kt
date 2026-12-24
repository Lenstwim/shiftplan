package ua.ami.shiftplan

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import ua.ami.shiftplan.data.ShiftRepository
import ua.ami.shiftplan.data.backup.BackupManager
import ua.ami.shiftplan.data.backup.CloudBackupManager
import ua.ami.shiftplan.data.db.AppDatabase
import ua.ami.shiftplan.data.device.DeviceApiClient
import ua.ami.shiftplan.data.device.DeviceStore
import ua.ami.shiftplan.data.prefs.ExtrasStore
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.data.update.UpdateManager
import ua.ami.shiftplan.data.update.UpdateStore
import ua.ami.shiftplan.domain.CurrencyRepository
import ua.ami.shiftplan.domain.WeatherRepository
import ua.ami.shiftplan.platform.AutoAlarmScheduler
import ua.ami.shiftplan.platform.HourlySyncScheduler
import ua.ami.shiftplan.platform.ReminderScheduler
import ua.ami.shiftplan.platform.UpdateNotifier
import ua.ami.shiftplan.widget.ShiftPlanWidgetProvider

class AppContainer(context: Application) {
    val database: AppDatabase = AppDatabase.create(context)
    val repository: ShiftRepository = ShiftRepository(database)
    val settingsStore: SettingsStore = SettingsStore(context)
    val extrasStore: ExtrasStore = ExtrasStore(context)
    val currencyRepository: CurrencyRepository = CurrencyRepository(settingsStore)
    val weatherRepository: WeatherRepository = WeatherRepository(extrasStore)
    val backupManager: BackupManager = BackupManager(context, repository, settingsStore, extrasStore)
    val cloudBackupManager: CloudBackupManager = CloudBackupManager(context, backupManager, extrasStore)
    val deviceStore: DeviceStore = DeviceStore(context)
    val deviceApiClient: DeviceApiClient = DeviceApiClient(context, deviceStore)
    val updateStore: UpdateStore = UpdateStore(context)
    val updateManager: UpdateManager = UpdateManager(context, updateStore, settingsStore, backupManager, deviceStore)
    val pendingShortcutAction = MutableStateFlow<String?>(null)
}

class ShiftPlanApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ReminderScheduler.ensureChannel(this)
        UpdateNotifier.ensureChannel(this)
        UpdateNotifier.scheduleDailyCheck(this)
        HourlySyncScheduler.scheduleHourly(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            AppDatabase.seedDefaultsIfNeeded(container.database)
            container.updateManager.runPostUpdateSafetyCheck(container.database)
            container.updateManager.loadCachedContent()
            AutoAlarmScheduler.rescheduleAll(this@ShiftPlanApp, container)
            HourlySyncScheduler.runIfDue(this@ShiftPlanApp, container)
            ShiftPlanWidgetProvider.requestUpdate(this@ShiftPlanApp)
        }
    }
}
