package dev.openollee.app.integrations

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class DailyForecast(
    val date: String,
    val tempMaxC: Double,
    val tempMinC: Double,
    val precipitationProb: Int,
    val weatherCode: Int,
) {
    val conditionLabel: String
        get() = when (weatherCode) {
            0 -> "Clear"
            1, 2, 3 -> "Partly Cloudy"
            45, 48 -> "Fog"
            51, 53, 55, 56, 57 -> "Drizzle"
            61, 63, 65, 66, 67 -> "Rain"
            71, 73, 75, 77 -> "Snow"
            80, 81, 82 -> "Showers"
            95, 96, 99 -> "Thunderstorm"
            else -> "Code $weatherCode"
        }
}

data class WeatherSnapshot(
    val currentTempC: Double,
    val apparentTempC: Double,
    val humidityPercent: Int,
    val weatherCode: Int,
    val daily: List<DailyForecast>,
    val fetchedAtMs: Long = System.currentTimeMillis(),
) {
    fun formatNameTag(useMetric: Boolean): String {
        return if (useMetric) {
            "%4d C".format(Math.round(currentTempC).toInt())
        } else {
            val f = Math.round(currentTempC * 9.0 / 5.0 + 32.0).toInt()
            "%4d F".format(f)
        }
    }
}

/**
 * Strictly opt-in Open-Meteo client. Makes zero network calls unless [enabled] is true.
 * Connects directly to api.open-meteo.com with no API keys, accounts, or tracking headers.
 */
object OpenMeteoClient {

    suspend fun fetchForecast(
        latitude: Double,
        longitude: Double,
        enabled: Boolean,
    ): Result<WeatherSnapshot> = withContext(Dispatchers.IO) {
        if (!enabled) {
            return@withContext Result.failure(
                IllegalStateException("Open-Meteo is disabled (offline-first mode)"),
            )
        }

        runCatching {
            val urlStr = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=${"%.4f".format(java.util.Locale.US, latitude)}" +
                "&longitude=${"%.4f".format(java.util.Locale.US, longitude)}" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&forecast_days=5&timezone=auto"

            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }

            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    error("Open-Meteo HTTP $code")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseJson(body)
            } finally {
                conn.disconnect()
            }
        }
    }

    internal fun parseJson(body: String): WeatherSnapshot {
        val root = JSONObject(body)
        val current = root.getJSONObject("current")
        val dailyObj = root.getJSONObject("daily")
        val dates = dailyObj.getJSONArray("time")
        val maxArr = dailyObj.getJSONArray("temperature_2m_max")
        val minArr = dailyObj.getJSONArray("temperature_2m_min")
        val codeArr = dailyObj.getJSONArray("weather_code")
        val precipArr = dailyObj.optJSONArray("precipitation_probability_max")

        val days = (0 until dates.length()).map { i ->
            DailyForecast(
                date = dates.getString(i),
                tempMaxC = maxArr.getDouble(i),
                tempMinC = minArr.getDouble(i),
                precipitationProb = precipArr?.optInt(i, 0) ?: 0,
                weatherCode = codeArr.getInt(i),
            )
        }

        return WeatherSnapshot(
            currentTempC = current.getDouble("temperature_2m"),
            apparentTempC = current.optDouble("apparent_temperature", current.getDouble("temperature_2m")),
            humidityPercent = current.optInt("relative_humidity_2m", 0),
            weatherCode = current.optInt("weather_code", 0),
            daily = days,
        )
    }
}
