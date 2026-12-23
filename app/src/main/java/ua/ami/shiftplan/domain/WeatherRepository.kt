package ua.ami.shiftplan.domain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import ua.ami.shiftplan.R
import ua.ami.shiftplan.data.prefs.DailyWeather
import ua.ami.shiftplan.data.prefs.ExtrasStore
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

data class WeatherCity(
    val name: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
) {
    val displayLabel: String
        get() = if (country.isNotBlank()) "$name, $country" else name
}

@Serializable
private data class OpenMeteoGeoResponse(
    val results: List<OpenMeteoGeoItem> = emptyList(),
)

@Serializable
private data class OpenMeteoGeoItem(
    val name: String = "",
    val country: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
)

@Serializable
private data class OpenMeteoForecastResponse(
    val daily: OpenMeteoDailyBlock? = null,
)

@Serializable
private data class OpenMeteoDailyBlock(
    val time: List<String> = emptyList(),
    @SerialName("weather_code") val weatherCode: List<Int> = emptyList(),
    @SerialName("temperature_2m_max") val tempMax: List<Double> = emptyList(),
    @SerialName("temperature_2m_min") val tempMin: List<Double> = emptyList(),
    @SerialName("precipitation_probability_max") val precipProb: List<Int> = emptyList(),
)

/**
 * Fetches free, zero-API-key daily weather forecasts from Open-Meteo.
 * Stores cached results inside ExtrasStore so shift days and widget work offline.
 */
class WeatherRepository(private val extrasStore: ExtrasStore) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun searchCities(query: String, language: String = Locale.getDefault().language): Result<List<WeatherCity>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val trimmed = query.trim()
                if (trimmed.length < 2) return@runCatching emptyList()
                val encoded = URLEncoder.encode(trimmed, "UTF-8")
                val lang = language.take(2).ifBlank { "en" }
                val body = httpGet(
                    "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=6&language=$lang&format=json"
                )
                val decoded = json.decodeFromString<OpenMeteoGeoResponse>(body)
                decoded.results.map { item ->
                    WeatherCity(
                        name = item.name,
                        country = item.country,
                        latitude = item.latitude,
                        longitude = item.longitude,
                    )
                }
            }
        }

    suspend fun selectCityAndRefresh(city: WeatherCity): Result<Map<String, DailyWeather>> {
        extrasStore.update { s ->
            s.copy(
                weather = s.weather.copy(
                    enabled = true,
                    cityName = city.displayLabel,
                    latitude = city.latitude,
                    longitude = city.longitude,
                )
            )
        }
        return refreshForecast(force = true)
    }

    suspend fun refreshForecast(force: Boolean = false): Result<Map<String, DailyWeather>> =
        withContext(Dispatchers.IO) {
            val state = extrasStore.getState().weather
            if (!state.enabled || state.cityName.isBlank()) {
                return@withContext Result.success(emptyMap())
            }
            val now = System.currentTimeMillis()
            if (!force && now - state.lastUpdatedMillis < HOURLY_REFRESH_MILLIS && state.dailyForecasts.isNotEmpty()) {
                return@withContext Result.success(state.dailyForecasts)
            }
            runCatching {
                val lat = String.format(Locale.US, "%.4f", state.latitude)
                val lon = String.format(Locale.US, "%.4f", state.longitude)
                val url = "https://api.open-meteo.com/v1/forecast" +
                    "?latitude=$lat&longitude=$lon" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                    "&timezone=auto&forecast_days=14"
                val body = httpGet(url)
                val parsed = parseForecastJson(body)
                extrasStore.update { s ->
                    s.copy(
                        weather = s.weather.copy(
                            lastUpdatedMillis = now,
                            dailyForecasts = parsed,
                        )
                    )
                }
                parsed
            }
        }

    internal fun parseForecastJson(body: String): Map<String, DailyWeather> {
        val resp = json.decodeFromString<OpenMeteoForecastResponse>(body)
        val block = resp.daily ?: return emptyMap()
        val result = linkedMapOf<String, DailyWeather>()
        for (i in block.time.indices) {
            val dateStr = block.time[i]
            if (dateStr.isBlank()) continue
            result[dateStr] = DailyWeather(
                date = dateStr,
                weatherCode = block.weatherCode.getOrElse(i) { 0 },
                tempMaxC = block.tempMax.getOrElse(i) { 0.0 },
                tempMinC = block.tempMin.getOrElse(i) { 0.0 },
                precipProbPercent = block.precipProb.getOrElse(i) { 0 },
            )
        }
        return result
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "ShiftPlan/Weather")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        const val HOURLY_REFRESH_MILLIS = 60L * 60L * 1000L

        val PRESET_CITIES = listOf(
            WeatherCity("Praha", "CZ", 50.0755, 14.4378),
            WeatherCity("Brno", "CZ", 49.1951, 16.6068),
            WeatherCity("Ostrava", "CZ", 49.8209, 18.2625),
            WeatherCity("Kyiv", "UA", 50.4501, 30.5234),
            WeatherCity("Lviv", "UA", 49.8397, 24.0297),
            WeatherCity("Warsaw", "PL", 52.2297, 21.0122),
        )

        fun iconForCode(code: Int): String = when (code) {
            0 -> "☀️"
            1, 2 -> "⛅"
            3 -> "☁️"
            45, 48 -> "🌫️"
            51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> "🌧️"
            71, 73, 75, 77, 85, 86 -> "❄️"
            95, 96, 99 -> "⛈️"
            else -> "🌤️"
        }

        fun labelResForCode(code: Int): Int = when (code) {
            0 -> R.string.weather_clear
            1, 2 -> R.string.weather_partly_cloudy
            3 -> R.string.weather_cloudy
            45, 48 -> R.string.weather_fog
            51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> R.string.weather_rain
            71, 73, 75, 77, 85, 86 -> R.string.weather_snow
            95, 96, 99 -> R.string.weather_storm
            else -> R.string.weather_partly_cloudy
        }

        fun formatShortBadge(day: DailyWeather): String =
            "${iconForCode(day.weatherCode)} ${day.tempMaxC.roundToInt()}°"
    }
}
