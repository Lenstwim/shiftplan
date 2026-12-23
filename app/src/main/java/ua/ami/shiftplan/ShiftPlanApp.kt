package ua.ami.shiftplan

import android.app.Application
import ua.ami.shiftplan.data.ShiftRepository
import ua.ami.shiftplan.data.backup.BackupManager
import ua.ami.shiftplan.data.db.AppDatabase
import ua.ami.shiftplan.data.prefs.SettingsStore
import ua.ami.shiftplan.data.update.UpdateManager
import ua.ami.shiftplan.data.update.UpdateStore
import ua.ami.shiftplan.domain.CurrencyRepository
import ua.ami.shiftplan.platform.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(context: Application) {
    val database: AppDatabase = AppDatabase.create(context)
    val repository: ShiftRepository = ShiftRepository(database)
    val settingsStore: SettingsStore = SettingsStore(context)
    val currencyRepository: CurrencyRepository = CurrencyRepository(settingsStore)
    val backupManager: BackupManager = BackupManager(context, repository, settingsStore)
    val updateStore: UpdateStore = UpdateStore(context)
    val updateManager: UpdateManager = UpdateManager(context, updateStore, settingsStore)
}

class ShiftPlanApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ReminderScheduler.ensureChannel(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            AppDatabase.seedDefaultsIfNeeded(container.database)
            container.updateManager.loadCachedContent()
        }
    }
}
