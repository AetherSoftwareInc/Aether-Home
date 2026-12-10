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

/** Wetterlage als Symbol-Schlüssel – die UI bildet ihn auf echte Vektor-Icons ab (keine Emojis). */
enum class WeatherKind { CLEAR, MOSTLY_CLEAR, PARTLY_CLOUDY, CLOUDY, FOG, DRIZZLE, RAIN, SNOW, SHOWERS, SNOW_SHOWERS, THUNDER, UNKNOWN }

object WeatherCodes {
    data class Look(val kind: WeatherKind, val text: String)

    /** WMO-Wettercodes (Open-Meteo) -> Symbol + Text. */
    fun describe(code: Int): Look = when (code) {
        0 -> Look(WeatherKind.CLEAR, "Klar")
        1 -> Look(WeatherKind.MOSTLY_CLEAR, "Überwiegend klar")
        2 -> Look(WeatherKind.PARTLY_CLOUDY, "Teilweise bewölkt")
        3 -> Look(WeatherKind.CLOUDY, "Bedeckt")
        45, 48 -> Look(WeatherKind.FOG, "Nebel")
        in 51..57 -> Look(WeatherKind.DRIZZLE, "Nieselregen")
        in 61..67 -> Look(WeatherKind.RAIN, "Regen")
        in 71..77 -> Look(WeatherKind.SNOW, "Schnee")
        in 80..82 -> Look(WeatherKind.SHOWERS, "Regenschauer")
        85, 86 -> Look(WeatherKind.SNOW_SHOWERS, "Schneeschauer")
        in 95..99 -> Look(WeatherKind.THUNDER, "Gewitter")
        else -> Look(WeatherKind.UNKNOWN, "Wetter")
    }
}

data class GeoPlace(val name: String, val latitude: Double, val longitude: Double, val region: String)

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
                "&timezone=auto&forecast_days=7",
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

    /** Wetter für einen beliebigen Ort, ohne den Standard-Ort zu ändern (z. B. „Wetter in München“). */
    suspend fun fetchFor(place: GeoPlace): NetResult<Weather> {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f" +
                "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,sunrise,sunset" +
                "&timezone=auto&forecast_days=7",
            place.latitude, place.longitude,
        )
        return when (val r = http.getText(url)) {
            is NetResult.Ok -> runCatching { parse(r.value, place.name) }.fold(
                onSuccess = { NetResult.Ok(it) },
                onFailure = { NetResult.Err(NetworkError.PARSE) },
            )
            is NetResult.Err -> r
        }
    }

    /** Ortssuche über die Open-Meteo-Geocoding-API (nur der Ortsname wird gesendet). */
    suspend fun geocode(name: String): NetResult<GeoPlace?> {
        val q = java.net.URLEncoder.encode(name.trim(), Charsets.UTF_8)
        return when (val r = http.getText("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=1&language=de&format=json")) {
            is NetResult.Ok -> runCatching {
                val results = JSONObject(r.value).optJSONArray("results")
                if (results == null || results.length() == 0) {
                    null
                } else {
                    val o = results.getJSONObject(0)
                    GeoPlace(o.getString("name"), o.getDouble("latitude"), o.getDouble("longitude"), o.optString("admin1", o.optString("country", "")))
                }
            }.fold(onSuccess = { NetResult.Ok(it) }, onFailure = { NetResult.Err(NetworkError.PARSE) })
            is NetResult.Err -> r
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
