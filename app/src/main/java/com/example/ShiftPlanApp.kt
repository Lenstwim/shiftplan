package com.example

import android.app.Application
import com.example.data.ShiftRepository
import com.example.data.backup.BackupManager
import com.example.data.db.AppDatabase
import com.example.data.prefs.SettingsStore
import com.example.domain.CurrencyRepository
import com.example.platform.ReminderScheduler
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
        }
    }
}
