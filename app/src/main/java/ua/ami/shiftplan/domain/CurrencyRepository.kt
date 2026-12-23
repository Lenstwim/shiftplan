package ua.ami.shiftplan.domain

import ua.ami.shiftplan.data.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

@Serializable
private data class FrankfurterRateItem(
    val date: String = "",
    val base: String = "CZK",
    val quote: String = "",
    val rate: Double = 0.0,
)

@Serializable
private data class NbuRateItem(
    val r030: Int = 0,
    val cc: String = "",
    val rate: Double = 0.0,
    val exchangedate: String = "",
)

data class CurrencyRatesResult(
    val rateUah: Double,
    val rateUsd: Double,
    val rateEur: Double,
    val ratePln: Double,
    val dateLabel: String,
    val source: String,
    val previousUah: Double = rateUah,
    val previousEur: Double = rateEur,
)

class CurrencyRepository(private val settingsStore: SettingsStore) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun refreshRates(): Result<CurrencyRatesResult> = withContext(Dispatchers.IO) {
        val before = settingsStore.getSettings()
        val primary = runCatching { fetchFromFrankfurter() }
        val result = if (primary.isSuccess) {
            primary
        } else {
            runCatching { fetchFromNbu() }
        }.map { fetched ->
            fetched.copy(
                previousUah = before.rateUah,
                previousEur = before.rateEur,
            )
        }

        result.onSuccess { fetched ->
            val timeStr = java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
            settingsStore.update { cur ->
                if (cur.ratesLockedManually) cur else cur.copy(
                    rateUah = fetched.rateUah,
                    rateUsd = fetched.rateUsd,
                    rateEur = fetched.rateEur,
                    ratePln = fetched.ratePln,
                    ratesUpdatedAt = "${fetched.dateLabel} $timeStr (${fetched.source})",
                )
            }
        }
        result
    }

    private fun fetchFromFrankfurter(): CurrencyRatesResult {
        val body = httpGet("https://api.frankfurter.dev/v2/rates?base=CZK&quotes=UAH,USD,EUR,PLN")
        val items = json.decodeFromString<List<FrankfurterRateItem>>(body)
        val map = items.associate { it.quote.uppercase() to it.rate }
        val uah = map["UAH"] ?: error("Missing UAH")
        val usd = map["USD"] ?: error("Missing USD")
        val eur = map["EUR"] ?: error("Missing EUR")
        val pln = map["PLN"] ?: error("Missing PLN")
        val dateStr = items.firstOrNull()?.date?.takeIf { it.isNotBlank() } ?: LocalDate.now().toString()
        return CurrencyRatesResult(
            rateUah = uah,
            rateUsd = usd,
            rateEur = eur,
            ratePln = pln,
            dateLabel = dateStr,
            source = "Frankfurter",
        )
    }

    private fun fetchFromNbu(): CurrencyRatesResult {
        val body = httpGet("https://bank.gov.ua/NBUStatService/v1/statdirectory/exchange?json")
        val items = json.decodeFromString<List<NbuRateItem>>(body)
        val map = items.associate { it.cc.uppercase() to it.rate }
        val czkInUah = map["CZK"] ?: error("Missing CZK")
        val usdInUah = map["USD"] ?: error("Missing USD")
        val eurInUah = map["EUR"] ?: error("Missing EUR")
        val plnInUah = map["PLN"] ?: error("Missing PLN")
        val dateStr = items.firstOrNull()?.exchangedate?.takeIf { it.isNotBlank() } ?: LocalDate.now().toString()
        return CurrencyRatesResult(
            rateUah = czkInUah,
            rateUsd = czkInUah / usdInUah,
            rateEur = czkInUah / eurInUah,
            ratePln = czkInUah / plnInUah,
            dateLabel = dateStr,
            source = "NBU",
        )
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
