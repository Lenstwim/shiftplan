package ua.ami.shiftplan.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "shiftplan_settings")

@Serializable
enum class RateMode {
    MULTIPLIER,
    FIXED,
}

@Serializable
enum class HolidayRateScope {
    CZECH_ONLY,
    ALL_ENABLED,
}

@Serializable
data class AppSettings(
    val languageTag: String = "auto",
    val baseHourlyRateCzk: Double = 180.0,
    val weekendRateMode: RateMode = RateMode.MULTIPLIER,
    val weekendRateValue: Double = 1.25,
    val holidayRateMode: RateMode = RateMode.MULTIPLIER,
    val holidayRateValue: Double = 2.0,
    val holidayRateScope: HolidayRateScope = HolidayRateScope.CZECH_ONLY,
    val taxPercent: Double = 15.0,
    val taxFixedMonthlyCzk: Double = 0.0,
    val taxCreditMonthlyCzk: Double = 2570.0,
    val showUah: Boolean = true,
    val showUsd: Boolean = true,
    val showEur: Boolean = true,
    val showPln: Boolean = false,
    val rateUah: Double = DEFAULT_RATE_UAH,
    val rateUsd: Double = DEFAULT_RATE_USD,
    val rateEur: Double = DEFAULT_RATE_EUR,
    val ratePln: Double = DEFAULT_RATE_PLN,
    val ratesUpdatedAt: String = "",
    val ratesLockedManually: Boolean = false,
    val enableCzechHolidays: Boolean = true,
    val enableUkrainianHolidays: Boolean = true,
    val enableChurchHolidays: Boolean = false,
) {
    fun rateFor(currency: String): Double = when (currency) {
        "UAH" -> rateUah
        "USD" -> rateUsd
        "EUR" -> rateEur
        "PLN" -> ratePln
        else -> 1.0
    }

    fun visibleSecondaryCurrencies(): List<String> = buildList {
        if (showUah) add("UAH")
        if (showUsd) add("USD")
        if (showEur) add("EUR")
        if (showPln) add("PLN")
    }

    companion object {
        const val DEFAULT_RATE_UAH = 1.98
        const val DEFAULT_RATE_USD = 0.0437
        const val DEFAULT_RATE_EUR = 0.0408
        const val DEFAULT_RATE_PLN = 0.181
    }
}

class SettingsStore(private val context: Context) {
    private object Keys {
        val LANGUAGE = stringPreferencesKey("language_tag")
        val BASE_RATE = doublePreferencesKey("base_hourly_rate_czk")
        val WEEKEND_MODE = stringPreferencesKey("weekend_rate_mode")
        val WEEKEND_VALUE = doublePreferencesKey("weekend_rate_value")
        val HOLIDAY_MODE = stringPreferencesKey("holiday_rate_mode")
        val HOLIDAY_VALUE = doublePreferencesKey("holiday_rate_value")
        val HOLIDAY_SCOPE = stringPreferencesKey("holiday_rate_scope")
        val TAX_PERCENT = doublePreferencesKey("tax_percent")
        val TAX_FIXED = doublePreferencesKey("tax_fixed_monthly_czk")
        val TAX_CREDIT = doublePreferencesKey("tax_credit_monthly_czk")
        val SHOW_UAH = booleanPreferencesKey("show_uah")
        val SHOW_USD = booleanPreferencesKey("show_usd")
        val SHOW_EUR = booleanPreferencesKey("show_eur")
        val SHOW_PLN = booleanPreferencesKey("show_pln")
        val RATE_UAH = doublePreferencesKey("rate_uah")
        val RATE_USD = doublePreferencesKey("rate_usd")
        val RATE_EUR = doublePreferencesKey("rate_eur")
        val RATE_PLN = doublePreferencesKey("rate_pln")
        val RATES_UPDATED = stringPreferencesKey("rates_updated_at")
        val RATES_LOCKED = booleanPreferencesKey("rates_locked_manually")
        val HOL_CZ = booleanPreferencesKey("enable_czech_holidays")
        val HOL_UA = booleanPreferencesKey("enable_ukrainian_holidays")
        val HOL_CHURCH = booleanPreferencesKey("enable_church_holidays")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { p ->
        AppSettings(
            languageTag = p[Keys.LANGUAGE] ?: "auto",
            baseHourlyRateCzk = p[Keys.BASE_RATE] ?: 180.0,
            weekendRateMode = p[Keys.WEEKEND_MODE]?.let { runCatching { RateMode.valueOf(it) }.getOrNull() }
                ?: RateMode.MULTIPLIER,
            weekendRateValue = p[Keys.WEEKEND_VALUE] ?: 1.25,
            holidayRateMode = p[Keys.HOLIDAY_MODE]?.let { runCatching { RateMode.valueOf(it) }.getOrNull() }
                ?: RateMode.MULTIPLIER,
            holidayRateValue = p[Keys.HOLIDAY_VALUE] ?: 2.0,
            holidayRateScope = p[Keys.HOLIDAY_SCOPE]?.let {
                runCatching { HolidayRateScope.valueOf(it) }.getOrNull()
            } ?: HolidayRateScope.CZECH_ONLY,
            taxPercent = p[Keys.TAX_PERCENT] ?: 15.0,
            taxFixedMonthlyCzk = p[Keys.TAX_FIXED] ?: 0.0,
            taxCreditMonthlyCzk = p[Keys.TAX_CREDIT] ?: 2570.0,
            showUah = p[Keys.SHOW_UAH] ?: true,
            showUsd = p[Keys.SHOW_USD] ?: true,
            showEur = p[Keys.SHOW_EUR] ?: true,
            showPln = p[Keys.SHOW_PLN] ?: false,
            rateUah = p[Keys.RATE_UAH] ?: AppSettings.DEFAULT_RATE_UAH,
            rateUsd = p[Keys.RATE_USD] ?: AppSettings.DEFAULT_RATE_USD,
            rateEur = p[Keys.RATE_EUR] ?: AppSettings.DEFAULT_RATE_EUR,
            ratePln = p[Keys.RATE_PLN] ?: AppSettings.DEFAULT_RATE_PLN,
            ratesUpdatedAt = p[Keys.RATES_UPDATED] ?: "",
            ratesLockedManually = p[Keys.RATES_LOCKED] ?: false,
            enableCzechHolidays = p[Keys.HOL_CZ] ?: true,
            enableUkrainianHolidays = p[Keys.HOL_UA] ?: true,
            enableChurchHolidays = p[Keys.HOL_CHURCH] ?: false,
        )
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { p ->
            val cur = AppSettings(
                languageTag = p[Keys.LANGUAGE] ?: "auto",
                baseHourlyRateCzk = p[Keys.BASE_RATE] ?: 180.0,
                weekendRateMode = p[Keys.WEEKEND_MODE]?.let { runCatching { RateMode.valueOf(it) }.getOrNull() }
                    ?: RateMode.MULTIPLIER,
                weekendRateValue = p[Keys.WEEKEND_VALUE] ?: 1.25,
                holidayRateMode = p[Keys.HOLIDAY_MODE]?.let { runCatching { RateMode.valueOf(it) }.getOrNull() }
                    ?: RateMode.MULTIPLIER,
                holidayRateValue = p[Keys.HOLIDAY_VALUE] ?: 2.0,
                holidayRateScope = p[Keys.HOLIDAY_SCOPE]?.let {
                    runCatching { HolidayRateScope.valueOf(it) }.getOrNull()
                } ?: HolidayRateScope.CZECH_ONLY,
                taxPercent = p[Keys.TAX_PERCENT] ?: 15.0,
                taxFixedMonthlyCzk = p[Keys.TAX_FIXED] ?: 0.0,
                taxCreditMonthlyCzk = p[Keys.TAX_CREDIT] ?: 2570.0,
                showUah = p[Keys.SHOW_UAH] ?: true,
                showUsd = p[Keys.SHOW_USD] ?: true,
                showEur = p[Keys.SHOW_EUR] ?: true,
                showPln = p[Keys.SHOW_PLN] ?: false,
                rateUah = p[Keys.RATE_UAH] ?: AppSettings.DEFAULT_RATE_UAH,
                rateUsd = p[Keys.RATE_USD] ?: AppSettings.DEFAULT_RATE_USD,
                rateEur = p[Keys.RATE_EUR] ?: AppSettings.DEFAULT_RATE_EUR,
                ratePln = p[Keys.RATE_PLN] ?: AppSettings.DEFAULT_RATE_PLN,
                ratesUpdatedAt = p[Keys.RATES_UPDATED] ?: "",
                ratesLockedManually = p[Keys.RATES_LOCKED] ?: false,
                enableCzechHolidays = p[Keys.HOL_CZ] ?: true,
                enableUkrainianHolidays = p[Keys.HOL_UA] ?: true,
                enableChurchHolidays = p[Keys.HOL_CHURCH] ?: false,
            )
            val next = transform(cur)
            p[Keys.LANGUAGE] = next.languageTag
            p[Keys.BASE_RATE] = next.baseHourlyRateCzk
            p[Keys.WEEKEND_MODE] = next.weekendRateMode.name
            p[Keys.WEEKEND_VALUE] = next.weekendRateValue
            p[Keys.HOLIDAY_MODE] = next.holidayRateMode.name
            p[Keys.HOLIDAY_VALUE] = next.holidayRateValue
            p[Keys.HOLIDAY_SCOPE] = next.holidayRateScope.name
            p[Keys.TAX_PERCENT] = next.taxPercent
            p[Keys.TAX_FIXED] = next.taxFixedMonthlyCzk
            p[Keys.TAX_CREDIT] = next.taxCreditMonthlyCzk
            p[Keys.SHOW_UAH] = next.showUah
            p[Keys.SHOW_USD] = next.showUsd
            p[Keys.SHOW_EUR] = next.showEur
            p[Keys.SHOW_PLN] = next.showPln
            p[Keys.RATE_UAH] = next.rateUah
            p[Keys.RATE_USD] = next.rateUsd
            p[Keys.RATE_EUR] = next.rateEur
            p[Keys.RATE_PLN] = next.ratePln
            p[Keys.RATES_UPDATED] = next.ratesUpdatedAt
            p[Keys.RATES_LOCKED] = next.ratesLockedManually
            p[Keys.HOL_CZ] = next.enableCzechHolidays
            p[Keys.HOL_UA] = next.enableUkrainianHolidays
            p[Keys.HOL_CHURCH] = next.enableChurchHolidays
        }
    }

    suspend fun replaceAll(settings: AppSettings) {
        update { settings }
    }
}
