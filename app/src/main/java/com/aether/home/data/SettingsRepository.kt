package com.aether.home.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aether.home.core.power.PowerChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Einstellungs-Speicher. Bleibt bei App-Updates erhalten (siehe [SettingsMigrations]).
 * Ist die Datei beschädigt (z. B. Stromausfall beim Schreiben), wird sie zurückgesetzt statt die App abstürzen zu lassen.
 * Dateiname NIE ändern – sonst wären nach einem Update alle Einstellungen weg.
 */
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "aether_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
    produceMigrations = { SettingsMigrations.all },
)

const val SYSTEM_VOICE_ID = "system"

/** PLATZHALTER: Nachrichtenquelle (RSS) – in den Einstellungen änderbar. */
const val DEFAULT_NEWS_FEED = "https://www.tagesschau.de/infoservices/alle-meldungen-100~rss2.xml"

data class AppSettings(
    val acceptedLegalVersion: Int = 0,
    val powerChoice: PowerChoice = PowerChoice.AUTO,
    val wakeWordEnabled: Boolean = false,
    val wakeWordProfile: String = "",
    val voiceId: String = SYSTEM_VOICE_ID,
    val speechRate: Float = 1.0f,
    val allowMeteredDownloads: Boolean = false,
    val latitude: Double = 52.52,
    val longitude: Double = 13.405,
    val placeName: String = "Berlin",
    val newsFeedUrl: String = DEFAULT_NEWS_FEED,
)

/** Alle Einstellungen lokal in DataStore – keine Cloud-Synchronisierung, kein Tracking. */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val LEGAL = intPreferencesKey("legal_version")
        val POWER = stringPreferencesKey("power_choice")
        val WAKE_ENABLED = booleanPreferencesKey("wake_enabled")
        val WAKE_PROFILE = stringPreferencesKey("wake_profile")
        val VOICE = stringPreferencesKey("voice_id")
        val RATE = floatPreferencesKey("speech_rate")
        val METERED = booleanPreferencesKey("allow_metered_downloads")
        val LAT = doublePreferencesKey("lat")
        val LON = doublePreferencesKey("lon")
        val PLACE = stringPreferencesKey("place")
        val NEWS = stringPreferencesKey("news_url")
    }

    val settings: Flow<AppSettings> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p ->
            val d = AppSettings()
            AppSettings(
                acceptedLegalVersion = p[Keys.LEGAL] ?: d.acceptedLegalVersion,
                powerChoice = p[Keys.POWER]?.let { runCatching { PowerChoice.valueOf(it) }.getOrNull() } ?: d.powerChoice,
                wakeWordEnabled = p[Keys.WAKE_ENABLED] ?: d.wakeWordEnabled,
                wakeWordProfile = p[Keys.WAKE_PROFILE] ?: d.wakeWordProfile,
                voiceId = p[Keys.VOICE] ?: d.voiceId,
                speechRate = p[Keys.RATE] ?: d.speechRate,
                allowMeteredDownloads = p[Keys.METERED] ?: d.allowMeteredDownloads,
                latitude = p[Keys.LAT] ?: d.latitude,
                longitude = p[Keys.LON] ?: d.longitude,
                placeName = p[Keys.PLACE] ?: d.placeName,
                newsFeedUrl = p[Keys.NEWS] ?: d.newsFeedUrl,
            )
        }
        .distinctUntilChanged()

    suspend fun setLegalAccepted(version: Int) = edit { it[Keys.LEGAL] = version }
    suspend fun setPowerChoice(choice: PowerChoice) = edit { it[Keys.POWER] = choice.name }
    suspend fun setWakeWordEnabled(enabled: Boolean) = edit { it[Keys.WAKE_ENABLED] = enabled }
    suspend fun setWakeWordProfile(encoded: String) = edit { it[Keys.WAKE_PROFILE] = encoded }
    suspend fun setVoice(id: String) = edit { it[Keys.VOICE] = id }
    suspend fun setSpeechRate(rate: Float) = edit { it[Keys.RATE] = rate }
    suspend fun setAllowMeteredDownloads(allow: Boolean) = edit { it[Keys.METERED] = allow }
    suspend fun setNewsFeedUrl(url: String) = edit { it[Keys.NEWS] = url }

    suspend fun setLocation(latitude: Double, longitude: Double, name: String) = edit {
        it[Keys.LAT] = latitude
        it[Keys.LON] = longitude
        it[Keys.PLACE] = name
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }
}
