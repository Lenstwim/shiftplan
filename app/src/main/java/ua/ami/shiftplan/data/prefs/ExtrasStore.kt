package ua.ami.shiftplan.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.extrasDataStore: DataStore<Preferences> by preferencesDataStore(name = "shiftplan_extras")

@Serializable
data class DeductionRule(
    val id: String,
    val name: String,
    val isPercent: Boolean = false,
    val value: Double = 0.0,
    val enabled: Boolean = true,
)

@Serializable
data class PayslipRecord(
    val yearMonth: String, // YYYY-MM
    val advanceCzk: Double = 0.0,
    val receivedCzk: Double = 0.0,
    val expectedNetCzk: Double = 0.0,
    val note: String = "",
    val updatedAtMillis: Long = 0L,
)

@Serializable
data class VacationConfig(
    val annualAllowanceDays: Int = 20,
    val monthlyNormHours: Double = 168.0,
    val vacationShiftIds: Set<Long> = emptySet(),
)

@Serializable
data class AutoAlarmRule(
    val shiftTypeId: Long,
    val enabled: Boolean = false,
    val leadMinutes: Int = 60,
    val customMessage: String = "",
)

@Serializable
data class CloudBackupConfig(
    val enabled: Boolean = false,
    val folderUri: String = "",
    val folderLabel: String = "",
    val encryptEnabled: Boolean = false,
    val encryptedPassphraseBlob: String = "",
    val lastBackupMillis: Long = 0L,
    val lastBackupFileName: String = "",
)

@Serializable
data class DailyWeather(
    val date: String, // YYYY-MM-DD
    val weatherCode: Int = 0,
    val tempMaxC: Double = 0.0,
    val tempMinC: Double = 0.0,
    val precipProbPercent: Int = 0,
)

@Serializable
data class WeatherConfig(
    val enabled: Boolean = true,
    val cityName: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val lastUpdatedMillis: Long = 0L,
    val dailyForecasts: Map<String, DailyWeather> = emptyMap(),
)

@Serializable
data class PaydayConfig(
    val dayOfMonth: Int? = null, // 1..31, null = unset (hidden on main screen)
    val shiftToPrevWorkday: Boolean = true,
)

@Serializable
data class CalendarAutoSyncConfig(
    val enabled: Boolean = false,
    val calendarId: Long? = null,
    val calendarName: String = "",
    val lastSyncMillis: Long = 0L,
    val lastError: String = "",
)

@Serializable
data class ExtrasState(
    val deductions: List<DeductionRule> = emptyList(),
    val payslips: Map<String, PayslipRecord> = emptyMap(),
    val vacationConfig: VacationConfig = VacationConfig(),
    val autoAlarmEnabled: Boolean = false,
    val autoAlarmRules: Map<Long, AutoAlarmRule> = emptyMap(),
    val dismissedAnnouncement: String = "",
    val hourlyRatesSyncEnabled: Boolean = true,
    val lastRatesSyncMillis: Long = 0L,
    val rateAlertPercent: Double = 2.0,
    val cloudBackup: CloudBackupConfig = CloudBackupConfig(),
    val weather: WeatherConfig = WeatherConfig(),
    val payday: PaydayConfig = PaydayConfig(),
    val calendarAutoSync: CalendarAutoSyncConfig = CalendarAutoSyncConfig(),
)

/**
 * Stores new feature data (deductions, payslip reconciliation, vacation/norm config,
 * and smart auto-alarm rules) in a dedicated DataStore so upgrading from older versions
 * never requires modifying the user's SQLite calendar database schema.
 */
class ExtrasStore(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val STATE_JSON = stringPreferencesKey("extras_state_json")
    }

    val stateFlow: Flow<ExtrasState> = context.extrasDataStore.data.map { prefs ->
        val raw = prefs[Keys.STATE_JSON]
        if (raw.isNullOrBlank()) {
            ExtrasState()
        } else {
            runCatching { json.decodeFromString<ExtrasState>(raw) }.getOrDefault(ExtrasState())
        }
    }

    suspend fun getState(): ExtrasState = stateFlow.first()

    suspend fun update(transform: (ExtrasState) -> ExtrasState) {
        context.extrasDataStore.edit { prefs ->
            val raw = prefs[Keys.STATE_JSON]
            val current = if (raw.isNullOrBlank()) {
                ExtrasState()
            } else {
                runCatching { json.decodeFromString<ExtrasState>(raw) }.getOrDefault(ExtrasState())
            }
            prefs[Keys.STATE_JSON] = json.encodeToString(transform(current))
        }
    }

    suspend fun saveDeduction(rule: DeductionRule) {
        update { s ->
            val idx = s.deductions.indexOfFirst { it.id == rule.id }
            val next = if (idx >= 0) {
                s.deductions.toMutableList().apply { set(idx, rule) }
            } else {
                s.deductions + rule
            }
            s.copy(deductions = next)
        }
    }

    suspend fun toggleDeduction(id: String, enabled: Boolean) {
        update { s ->
            s.copy(
                deductions = s.deductions.map { rule ->
                    if (rule.id == id) rule.copy(enabled = enabled) else rule
                }
            )
        }
    }

    suspend fun deleteDeduction(id: String) {
        update { s -> s.copy(deductions = s.deductions.filterNot { it.id == id }) }
    }

    suspend fun savePayslip(record: PayslipRecord) {
        update { s ->
            val next = s.payslips.toMutableMap()
            if (record.advanceCzk == 0.0 && record.receivedCzk == 0.0 && record.note.isBlank()) {
                next.remove(record.yearMonth)
            } else {
                next[record.yearMonth] = record
            }
            s.copy(payslips = next)
        }
    }

    suspend fun updateVacationConfig(transform: (VacationConfig) -> VacationConfig) {
        update { s -> s.copy(vacationConfig = transform(s.vacationConfig)) }
    }

    suspend fun setAutoAlarmEnabled(enabled: Boolean) {
        update { s -> s.copy(autoAlarmEnabled = enabled) }
    }

    suspend fun saveAutoAlarmRule(rule: AutoAlarmRule) {
        update { s ->
            val next = s.autoAlarmRules.toMutableMap()
            next[rule.shiftTypeId] = rule
            s.copy(autoAlarmRules = next)
        }
    }

    suspend fun dismissAnnouncement(text: String) {
        update { s -> s.copy(dismissedAnnouncement = text) }
    }

    suspend fun updatePayday(dayOfMonth: Int?, shiftToPrevWorkday: Boolean) {
        update { s ->
            s.copy(
                payday = PaydayConfig(
                    dayOfMonth = dayOfMonth?.coerceIn(1, 31),
                    shiftToPrevWorkday = shiftToPrevWorkday,
                )
            )
        }
    }

    suspend fun updateCalendarAutoSync(transform: (CalendarAutoSyncConfig) -> CalendarAutoSyncConfig) {
        update { s -> s.copy(calendarAutoSync = transform(s.calendarAutoSync)) }
    }
}
