package com.aether.home.data.content

import com.aether.home.data.SettingsRepository
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.NetworkError
import com.aether.home.data.network.RemoteData
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale

data class DailyForecast(val date: LocalDate, val code: Int, val minC: Double, val maxC: Double, val sunrise: String, val sunset: String)

data class Weather(
    val place: String,
    val temperatureC: Double,
    val apparentC: Double,
    val humidity: Int,
    val windKmh: Double,
    val code: Int,
    val daily: List<DailyForecast>,
)

object WeatherCodes {
    data class Look(val emoji: String, val text: String)

    /** WMO-Wettercodes (Open-Meteo) -> Symbol + Text. */
    fun describe(code: Int): Look = when (code) {
        0 -> Look("☀️", "Klar")
        1 -> Look("🌤️", "Überwiegend klar")
        2 -> Look("⛅", "Teilweise bewölkt")
        3 -> Look("☁️", "Bedeckt")
        45, 48 -> Look("🌫️", "Nebel")
        in 51..57 -> Look("🌦️", "Nieselregen")
        in 61..67 -> Look("🌧️", "Regen")
        in 71..77 -> Look("🌨️", "Schnee")
        in 80..82 -> Look("🌧️", "Regenschauer")
        85, 86 -> Look("🌨️", "Schneeschauer")
        in 95..99 -> Look("⛈️", "Gewitter")
        else -> Look("🌡️", "Wetter")
    }
}

/**
 * Wetter über Open-Meteo: kein API-Key, keine Registrierung, kein Tracking.
 * Gesendet werden nur die (gerundeten) Koordinaten. Bei Fehlern bleiben die letzten Daten erhalten.
 */
class WeatherRepository(
    private val http: HttpClient,
    private val connectivity: ConnectivityMonitor,
    private val settings: SettingsRepository,
) {
    private val _state = MutableStateFlow(RemoteData<Weather>())
    val state: StateFlow<RemoteData<Weather>> = _state.asStateFlow()
    private val mutex = Mutex()

    suspend fun refresh(maxAgeMs: Long = 0, force: Boolean = false) = mutex.withLock {
        val current = _state.value
        val age = System.currentTimeMillis() - current.fetchedAtMs
        if (!force && current.data != null && age < maxAgeMs) return@withLock
        if (!connectivity.currentlyOnline()) {
            _state.value = current.copy(loading = false, error = NetworkError.OFFLINE)
            return@withLock
        }
        _state.value = current.copy(loading = true)

        val s = settings.settings.first()
        val url = String.format(
            Locale.US, // Wichtig: Dezimalpunkt statt deutschem Komma in der URL
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset" +
                "&timezone=auto&forecast_days=4",
            s.latitude, s.longitude,
        )
        _state.value = when (val r = http.getText(url)) {
            is NetResult.Ok -> runCatching { parse(r.value, s.placeName) }.fold(
                onSuccess = { RemoteData(it, System.currentTimeMillis()) },
                onFailure = { current.copy(loading = false, error = NetworkError.PARSE) },
            )
            is NetResult.Err -> current.copy(loading = false, error = r.error)
        }
    }

    private fun parse(json: String, place: String): Weather {
        val root = JSONObject(json)
        val cur = root.getJSONObject("current")
        val daily = root.getJSONObject("daily")
        val dates = daily.getJSONArray("time")
        val codes = daily.getJSONArray("weather_code")
        val max = daily.getJSONArray("temperature_2m_max")
        val min = daily.getJSONArray("temperature_2m_min")
        val sunrise = daily.getJSONArray("sunrise")
        val sunset = daily.getJSONArray("sunset")
        val days = (0 until dates.length()).map { i ->
            DailyForecast(
                date = LocalDate.parse(dates.getString(i)),
                code = codes.getInt(i),
                minC = min.getDouble(i),
                maxC = max.getDouble(i),
                sunrise = sunrise.getString(i).substringAfter('T'),
                sunset = sunset.getString(i).substringAfter('T'),
            )
        }
        return Weather(
            place = place,
            temperatureC = cur.getDouble("temperature_2m"),
            apparentC = cur.optDouble("apparent_temperature", cur.getDouble("temperature_2m")),
            humidity = cur.optInt("relative_humidity_2m", -1),
            windKmh = cur.optDouble("wind_speed_10m", 0.0),
            code = cur.getInt("weather_code"),
            daily = days,
        )
    }
}
