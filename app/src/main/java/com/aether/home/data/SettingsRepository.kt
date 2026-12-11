package com.aether.home.data

import android.content.Context
import com.aether.home.core.ai.DeviceMode
import com.aether.home.core.ai.MicSource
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
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.aether.home.core.power.PowerChoice
import com.aether.home.core.settings.AutomationLevel
import com.aether.home.core.settings.ConnectorUpdateMode
import com.aether.home.core.settings.DetailLevel
import com.aether.home.core.settings.ExperienceLevel
import com.aether.home.core.settings.Proactivity
import com.aether.home.core.settings.UpdateMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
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

/** Automatisch die beste installierte Systemstimme. Eine bestimmte Systemstimme: "system:<Name>". */
const val SYSTEM_VOICE_ID = "system"
const val SYSTEM_VOICE_PREFIX = "system:"

/** PLATZHALTER: Nachrichtenquelle (RSS) – in den Einstellungen änderbar. */
const val DEFAULT_NEWS_FEED = "https://www.tagesschau.de/infoservices/alle-meldungen-100~rss2.xml"

data class AppSettings(
    val acceptedLegalVersion: Int = 0,
    val betaSetupVersion: Int = 0,
    val recognitionLanguage: String = "de-DE",
    val powerChoice: PowerChoice = PowerChoice.AUTO,
    val wakeWordEnabled: Boolean = false,
    val wakeWordProfile: String = "",
    val voiceId: String = SYSTEM_VOICE_ID,
    val speechRate: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val allowMeteredDownloads: Boolean = false,
    val latitude: Double = 52.52,
    val longitude: Double = 13.405,
    val placeName: String = "Berlin",
    val newsFeedUrl: String = DEFAULT_NEWS_FEED,
    // ── seit 0.2.0: feine Abstufungen ──
    val experienceLevel: ExperienceLevel = ExperienceLevel.STANDARD,
    val detailLevel: DetailLevel = DetailLevel.BALANCED,
    val proactivity: Proactivity = Proactivity.BALANCED,
    val automationLevel: AutomationLevel = AutomationLevel.SAFE_AUTO,
    /** 0 = wie Energieprofil, sonst Minuten bis zum Bildschirmschoner. */
    val screensaverDelayMin: Int = 0,
    val speakReplies: Boolean = true,
    // ── seit 0.2.0: Updates ──
    val appUpdateMode: UpdateMode = UpdateMode.NOTIFY,
    val connectorUpdateMode: ConnectorUpdateMode = ConnectorUpdateMode.WIFI,
    val lastAppUpdateCheckMs: Long = 0L,
    val lastConnectorCheckMs: Long = 0L,
    /** Leer = Standardquellen aus BuildConfig.STORE_INDEX_URLS. */
    val storeUrlOverride: String = "",
    // ── seit 0.3.0: Dauerbetrieb ──
    /** Wake-Word auch hören, wenn andere Apps im Vordergrund sind (Vordergrund-Dienst mit Mikrofon). */
    val wakeWordBackground: Boolean = false,
    /** Empfindlichkeit des Offline-Keyword-Spotters 1 (streng) … 5 (empfindlich). */
    val wakeSensitivity: Int = 3,
    /** Nach dem Einschalten des Geräts automatisch starten. */
    val autostartOnBoot: Boolean = false,
    // ── seit 0.4.0: lokale KI ──
    /** Aktives lokales Sprachmodell (leer = keins). */
    val aiModelId: String = "",
    /** Live-Gespräch: nach einer Antwort weiter zuhören, ohne erneut „Aether“ zu sagen. */
    val conversationMode: Boolean = false,
    /** Anschlussfragen („und morgen?“) mit der vorherigen Frage verbinden. */
    val useContext: Boolean = true,
    /** Experten: Prompt-Format erzwingen (leer = wie im Katalog). */
    val aiTemplateOverride: String = "",
    // ── seit 0.6.0: Geräteanpassung ──
    /** Betriebsmodus; null = noch nicht gewählt (Onboarding fragt). */
    val deviceMode: DeviceMode? = null,
    /** Kontextgröße der KI (0 = automatisch nach Gerät). */
    val aiContextSize: Int = 0,
    /** CPU-Threads der KI (0 = automatisch nach Gerät). */
    val aiThreads: Int = 0,
    /** Mikrofon-Quelle bei verbundenen Bluetooth-Geräten. */
    val micSource: MicSource = MicSource.BUILTIN,
    /** Hardware wurde beim ersten Start ausgewertet (Standardwerte gesetzt). */
    val hardwareConfigured: Boolean = false,
    /** Barge-In: „Aether“ während Aether spricht unterbricht sofort. */
    val bargeInByVoice: Boolean = true,
    // ── seit 0.7.0: Datenschutz, Routinen, Multi-Device ──
    /** Privatsphäre-Modus: Mikrofon-Zuhören und Kamera-Anwesenheit hart aus (Software). */
    val privacyMode: Boolean = false,
    /** Morgen-Briefing bei erster Anwesenheit im Zeitfenster (nur stationär). */
    val briefingEnabled: Boolean = true,
    /** Zeitfenster, z. B. „6-10“. */
    val briefingWindow: String = "6-10",
    /** ISO-Datum des letzten automatischen Briefings. */
    val briefingLastDate: String = "",
    /** Wie Aether dich anspricht (optional). */
    val userName: String = "",
    /** Antwort-Karten auf dem Dashboard. */
    val answerCards: Boolean = true,
    /** Akku-Schutz im Dauerbetrieb. */
    val batteryGuard: Boolean = false,
    val batteryUpper: Int = 80,
    val batteryLower: Int = 30,
    /** Smarte Steckdose per Befehl schalten (statt nur warnen). */
    val batteryUsePlug: Boolean = false,
    /** Befehl bei Obergrenze, z. B. „Steckdose Ladegerät aus“. */
    val batteryPlugOff: String = "",
    /** Befehl bei Untergrenze, z. B. „Steckdose Ladegerät an“. */
    val batteryPlugOn: String = "",
    /** Lokale Kopplung (Intercom & Aether Fast Drop) im Heimnetz. */
    val linkEnabled: Boolean = false,
    val linkManage: Boolean = false,
    val lastSeenDropAt: Long = 0L,
    /** Gemeinsamer Kopplungscode beider Geräte. */
    val linkCode: String = "",
    /** Gerätename im Heimnetz (leer = Modellname). */
    val linkName: String = "",
    /** Geführter System-Assistent (Device Admin, Freigaben) wurde gezeigt. */
    val systemWizardDone: Boolean = false,
    // ── seit 0.8.0: Cloud-First (seit 0.9.18: Groq / xAI Grok / Google Gemini statt Cloud-KI) ──
    /** Cloud-KI hat Vorrang, solange Internet da ist. */
    val cloudAiEnabled: Boolean = true,
    /** Gewählter Cloud-Anbieter. */
    val cloudProvider: com.aether.home.core.cloud.CloudProvider = com.aether.home.core.cloud.CloudProvider.DEFAULT,
    /** API-Key des gewählten Anbieters – nur im App-Speicher (kein Backup, nie im Git). Jeder Anbieter hat seinen eigenen. */
    val cloudApiKey: String = "",
    /** Standard-Key aus dem Build wurde einmalig übernommen. */
    val cloudKeySeeded: Boolean = false,
    val cloudModel: String = cloudProvider.defaultModel,
    val cloudVisionModel: String = cloudProvider.defaultVisionModel,
    /** Lokal-Only: nie Cloud, auch wenn Internet da ist. */
    val aiLocalOnly: Boolean = false,
    // ── seit 0.9.0: Dashboard-Werkzeuge ──
    /** Schnell-Kacheln auf dem Dashboard. */
    val dashboardTiles: Boolean = true,
    /** Gastprofil: persönliche Konnektoren und Mini-Memory gesperrt, Entsperren mit der Gerätesperre. */
    val guestMode: Boolean = false,
    val guestWifiSsid: String = "",
    val guestWifiPassword: String = "",
    val guestWifiHidden: Boolean = false,
    /** Routine, die ein beliebiger NFC-Tag auslöst (leer = aus). */
    val nfcRoutineId: String = "",
    /** Ende des laufenden Fokus-Modus (0 = keiner). */
    val focusEndsAt: Long = 0L,
    /** „Nicht stören“ wurde vom Fokus-Modus eingeschaltet (nur dann am Ende wieder aus). */
    val focusDnd: Boolean = false,
)

/** Alle Einstellungen lokal in DataStore – keine Cloud-Synchronisierung, kein Tracking. */
class SettingsRepository(private val context: Context) {

    /** Schlüssel NIE umbenennen (siehe SettingsMigrations) – nur neue ergänzen. */
    private object Keys {
        val BETA_SETUP = intPreferencesKey("beta_setup_version")
        val RECOGNITION_LANGUAGE = stringPreferencesKey("recognition_language")
        val LEGAL = intPreferencesKey("legal_version")
        val POWER = stringPreferencesKey("power_choice")
        val WAKE_ENABLED = booleanPreferencesKey("wake_enabled")
        val WAKE_PROFILE = stringPreferencesKey("wake_profile")
        val VOICE = stringPreferencesKey("voice_id")
        val RATE = floatPreferencesKey("speech_rate")
        val PITCH = floatPreferencesKey("speech_pitch")
        val METERED = booleanPreferencesKey("allow_metered_downloads")
        val LAT = doublePreferencesKey("lat")
        val LON = doublePreferencesKey("lon")
        val PLACE = stringPreferencesKey("place")
        val NEWS = stringPreferencesKey("news_url")
        val LEVEL = stringPreferencesKey("experience_level")
        val DETAIL = stringPreferencesKey("detail_level")
        val PROACTIVE = stringPreferencesKey("proactivity")
        val AUTOMATION = stringPreferencesKey("automation_level")
        val SAVER_DELAY = intPreferencesKey("screensaver_delay_min")
        val SPEAK = booleanPreferencesKey("speak_replies")
        val APP_UPDATE = stringPreferencesKey("app_update_mode")
        val CONNECTOR_UPDATE = stringPreferencesKey("connector_update_mode")
        val LAST_APP_CHECK = longPreferencesKey("last_app_update_check")
        val LAST_CONNECTOR_CHECK = longPreferencesKey("last_connector_check")
        val STORE_URL = stringPreferencesKey("store_url_override")
        val WAKE_BACKGROUND = booleanPreferencesKey("wake_background")
        val WAKE_SENSITIVITY = intPreferencesKey("wake_sensitivity")
        val AUTOSTART = booleanPreferencesKey("autostart_on_boot")
        val AI_MODEL = stringPreferencesKey("ai_model_id")
        val CONVERSATION = booleanPreferencesKey("conversation_mode")
        val CONTEXT = booleanPreferencesKey("use_context")
        val AI_TEMPLATE = stringPreferencesKey("ai_template_override")
        val DEVICE_MODE = stringPreferencesKey("device_mode")
        val AI_CTX = intPreferencesKey("ai_context_size")
        val AI_THREADS = intPreferencesKey("ai_threads")
        val MIC_SOURCE = stringPreferencesKey("mic_source")
        val HW_CONFIGURED = booleanPreferencesKey("hardware_configured")
        val BARGE_IN = booleanPreferencesKey("barge_in_voice")
        val PRIVACY = booleanPreferencesKey("privacy_mode")
        val CLOUD_ON = booleanPreferencesKey("cloud_ai_enabled")
        val CLOUD_KEY = stringPreferencesKey("cloud_api_key") // alt (Cloud-KI) – wird nicht mehr gelesen
        val CLOUD_PROVIDER = stringPreferencesKey("cloud_provider")
        fun cloudKey(p: com.aether.home.core.cloud.CloudProvider) = stringPreferencesKey("cloud_api_key_${p.id}")
        fun cloudModel(p: com.aether.home.core.cloud.CloudProvider) = stringPreferencesKey("cloud_model_${p.id}")
        fun cloudVision(p: com.aether.home.core.cloud.CloudProvider) = stringPreferencesKey("cloud_vision_model_${p.id}")
        val CLOUD_SEEDED = booleanPreferencesKey("cloud_key_seeded")
        val CLOUD_MODEL = stringPreferencesKey("cloud_model")
        val CLOUD_VISION = stringPreferencesKey("cloud_vision_model")
        val LOCAL_ONLY = booleanPreferencesKey("ai_local_only")
        val TILES = booleanPreferencesKey("dashboard_tiles")
        val GUEST = booleanPreferencesKey("guest_mode")
        val WIFI_SSID = stringPreferencesKey("guest_wifi_ssid")
        val WIFI_PASS = stringPreferencesKey("guest_wifi_password")
        val WIFI_HIDDEN = booleanPreferencesKey("guest_wifi_hidden")
        val NFC_ROUTINE = stringPreferencesKey("nfc_routine")
        val FOCUS_END = longPreferencesKey("focus_ends_at")
        val FOCUS_DND = booleanPreferencesKey("focus_dnd")
        val BRIEFING = booleanPreferencesKey("briefing_enabled")
        val BRIEFING_WINDOW = stringPreferencesKey("briefing_window")
        val BRIEFING_LAST = stringPreferencesKey("briefing_last_date")
        val USER_NAME = stringPreferencesKey("user_name")
        val CARDS = booleanPreferencesKey("answer_cards")
        val BAT_GUARD = booleanPreferencesKey("battery_guard")
        val BAT_UPPER = intPreferencesKey("battery_upper")
        val BAT_LOWER = intPreferencesKey("battery_lower")
        val BAT_PLUG = booleanPreferencesKey("battery_use_plug")
        val BAT_PLUG_OFF = stringPreferencesKey("battery_plug_off")
        val BAT_PLUG_ON = stringPreferencesKey("battery_plug_on")
        val LINK = booleanPreferencesKey("link_enabled")
        val LINK_MANAGE = booleanPreferencesKey("link_manage")
        val LAST_SEEN_DROP = longPreferencesKey("last_seen_drop")
        val LINK_CODE = stringPreferencesKey("link_code")
        val LINK_NAME = stringPreferencesKey("link_name")
        val SYS_WIZARD = booleanPreferencesKey("system_wizard_done")
    }

    private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>, default: E): E =
        this[key]?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: default

    val settings: Flow<AppSettings> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { p ->
            val d = AppSettings()
            AppSettings(
                betaSetupVersion = p[Keys.BETA_SETUP] ?: 0,
                recognitionLanguage = p[Keys.RECOGNITION_LANGUAGE] ?: d.recognitionLanguage,
                acceptedLegalVersion = p[Keys.LEGAL] ?: d.acceptedLegalVersion,
                powerChoice = p.enum(Keys.POWER, d.powerChoice),
                wakeWordEnabled = p[Keys.WAKE_ENABLED] ?: d.wakeWordEnabled,
                wakeWordProfile = p[Keys.WAKE_PROFILE] ?: d.wakeWordProfile,
                voiceId = p[Keys.VOICE] ?: d.voiceId,
                speechRate = p[Keys.RATE] ?: d.speechRate,
                speechPitch = p[Keys.PITCH] ?: d.speechPitch,
                allowMeteredDownloads = p[Keys.METERED] ?: d.allowMeteredDownloads,
                latitude = p[Keys.LAT] ?: d.latitude,
                longitude = p[Keys.LON] ?: d.longitude,
                placeName = p[Keys.PLACE] ?: d.placeName,
                newsFeedUrl = p[Keys.NEWS] ?: d.newsFeedUrl,
                experienceLevel = p.enum(Keys.LEVEL, d.experienceLevel),
                detailLevel = p.enum(Keys.DETAIL, d.detailLevel),
                proactivity = p.enum(Keys.PROACTIVE, d.proactivity),
                automationLevel = p.enum(Keys.AUTOMATION, d.automationLevel),
                screensaverDelayMin = p[Keys.SAVER_DELAY] ?: d.screensaverDelayMin,
                speakReplies = p[Keys.SPEAK] ?: d.speakReplies,
                appUpdateMode = p.enum(Keys.APP_UPDATE, d.appUpdateMode),
                connectorUpdateMode = p.enum(Keys.CONNECTOR_UPDATE, d.connectorUpdateMode),
                lastAppUpdateCheckMs = p[Keys.LAST_APP_CHECK] ?: d.lastAppUpdateCheckMs,
                lastConnectorCheckMs = p[Keys.LAST_CONNECTOR_CHECK] ?: d.lastConnectorCheckMs,
                storeUrlOverride = p[Keys.STORE_URL] ?: d.storeUrlOverride,
                wakeWordBackground = p[Keys.WAKE_BACKGROUND] ?: d.wakeWordBackground,
                wakeSensitivity = (p[Keys.WAKE_SENSITIVITY] ?: d.wakeSensitivity).coerceIn(1, 5),
                autostartOnBoot = p[Keys.AUTOSTART] ?: d.autostartOnBoot,
                aiModelId = p[Keys.AI_MODEL] ?: d.aiModelId,
                conversationMode = p[Keys.CONVERSATION] ?: d.conversationMode,
                useContext = p[Keys.CONTEXT] ?: d.useContext,
                aiTemplateOverride = p[Keys.AI_TEMPLATE] ?: d.aiTemplateOverride,
                deviceMode = p[Keys.DEVICE_MODE]?.let { n -> DeviceMode.entries.firstOrNull { it.name == n } },
                aiContextSize = p[Keys.AI_CTX] ?: d.aiContextSize,
                aiThreads = p[Keys.AI_THREADS] ?: d.aiThreads,
                micSource = p.enum(Keys.MIC_SOURCE, d.micSource),
                hardwareConfigured = p[Keys.HW_CONFIGURED] ?: d.hardwareConfigured,
                bargeInByVoice = p[Keys.BARGE_IN] ?: d.bargeInByVoice,
                privacyMode = p[Keys.PRIVACY] ?: d.privacyMode,
                cloudAiEnabled = p[Keys.CLOUD_ON] ?: d.cloudAiEnabled,
                cloudProvider = com.aether.home.core.cloud.CloudProvider.of(p[Keys.CLOUD_PROVIDER]),
                cloudApiKey = p[Keys.cloudKey(com.aether.home.core.cloud.CloudProvider.of(p[Keys.CLOUD_PROVIDER]))] ?: "",
                cloudKeySeeded = p[Keys.CLOUD_SEEDED] ?: d.cloudKeySeeded,
                cloudModel = com.aether.home.core.cloud.CloudProvider.of(p[Keys.CLOUD_PROVIDER]).let { cp -> p[Keys.cloudModel(cp)]?.takeIf { it.isNotBlank() } ?: cp.defaultModel },
                cloudVisionModel = com.aether.home.core.cloud.CloudProvider.of(p[Keys.CLOUD_PROVIDER]).let { cp -> p[Keys.cloudVision(cp)]?.takeIf { it.isNotBlank() } ?: cp.defaultVisionModel },
                aiLocalOnly = p[Keys.LOCAL_ONLY] ?: d.aiLocalOnly,
                dashboardTiles = p[Keys.TILES] ?: d.dashboardTiles,
                guestMode = p[Keys.GUEST] ?: d.guestMode,
                guestWifiSsid = p[Keys.WIFI_SSID] ?: d.guestWifiSsid,
                guestWifiPassword = p[Keys.WIFI_PASS] ?: d.guestWifiPassword,
                guestWifiHidden = p[Keys.WIFI_HIDDEN] ?: d.guestWifiHidden,
                nfcRoutineId = p[Keys.NFC_ROUTINE] ?: d.nfcRoutineId,
                focusEndsAt = p[Keys.FOCUS_END] ?: d.focusEndsAt,
                focusDnd = p[Keys.FOCUS_DND] ?: d.focusDnd,
                briefingEnabled = p[Keys.BRIEFING] ?: d.briefingEnabled,
                briefingWindow = p[Keys.BRIEFING_WINDOW] ?: d.briefingWindow,
                briefingLastDate = p[Keys.BRIEFING_LAST] ?: d.briefingLastDate,
                userName = p[Keys.USER_NAME] ?: d.userName,
                answerCards = p[Keys.CARDS] ?: d.answerCards,
                batteryGuard = p[Keys.BAT_GUARD] ?: d.batteryGuard,
                batteryUpper = (p[Keys.BAT_UPPER] ?: d.batteryUpper).coerceIn(50, 100),
                batteryLower = (p[Keys.BAT_LOWER] ?: d.batteryLower).coerceIn(5, 95),
                batteryUsePlug = p[Keys.BAT_PLUG] ?: d.batteryUsePlug,
                batteryPlugOff = p[Keys.BAT_PLUG_OFF] ?: d.batteryPlugOff,
                batteryPlugOn = p[Keys.BAT_PLUG_ON] ?: d.batteryPlugOn,
                linkEnabled = p[Keys.LINK] ?: d.linkEnabled,
                linkManage = p[Keys.LINK_MANAGE] ?: d.linkManage,
                lastSeenDropAt = p[Keys.LAST_SEEN_DROP] ?: d.lastSeenDropAt,
                linkCode = p[Keys.LINK_CODE] ?: d.linkCode,
                linkName = p[Keys.LINK_NAME] ?: d.linkName,
                systemWizardDone = p[Keys.SYS_WIZARD] ?: d.systemWizardDone,
            )
        }
        .distinctUntilChanged()

    suspend fun current(): AppSettings = settings.first()

    suspend fun setRecognitionLanguage(tag: String) = edit { it[Keys.RECOGNITION_LANGUAGE] = tag }

    suspend fun finishBetaSetup(version: Int) = edit { it[Keys.BETA_SETUP] = version }

    suspend fun setLegalAccepted(version: Int) = edit { it[Keys.LEGAL] = version }
    suspend fun setPowerChoice(choice: PowerChoice) = edit { it[Keys.POWER] = choice.name }
    suspend fun setWakeWordEnabled(enabled: Boolean) = edit { it[Keys.WAKE_ENABLED] = enabled }
    suspend fun setWakeWordProfile(encoded: String) = edit { it[Keys.WAKE_PROFILE] = encoded }
    suspend fun setVoice(id: String) = edit { it[Keys.VOICE] = id }
    suspend fun setSpeechRate(rate: Float) = edit { it[Keys.RATE] = rate }
    suspend fun setSpeechPitch(pitch: Float) = edit { it[Keys.PITCH] = pitch }
    suspend fun setAllowMeteredDownloads(allow: Boolean) = edit { it[Keys.METERED] = allow }
    suspend fun setNewsFeedUrl(url: String) = edit { it[Keys.NEWS] = url }
    suspend fun setExperienceLevel(level: ExperienceLevel) = edit { it[Keys.LEVEL] = level.name }
    suspend fun setDetailLevel(level: DetailLevel) = edit { it[Keys.DETAIL] = level.name }
    suspend fun setProactivity(level: Proactivity) = edit { it[Keys.PROACTIVE] = level.name }
    suspend fun setAutomationLevel(level: AutomationLevel) = edit { it[Keys.AUTOMATION] = level.name }
    suspend fun setScreensaverDelay(minutes: Int) = edit { it[Keys.SAVER_DELAY] = minutes }
    suspend fun setSpeakReplies(on: Boolean) = edit { it[Keys.SPEAK] = on }
    suspend fun setAppUpdateMode(mode: UpdateMode) = edit { it[Keys.APP_UPDATE] = mode.name }
    suspend fun setConnectorUpdateMode(mode: ConnectorUpdateMode) = edit { it[Keys.CONNECTOR_UPDATE] = mode.name }
    suspend fun markAppUpdateCheck(ms: Long) = edit { it[Keys.LAST_APP_CHECK] = ms }
    suspend fun markConnectorCheck(ms: Long) = edit { it[Keys.LAST_CONNECTOR_CHECK] = ms }
    suspend fun setStoreUrlOverride(url: String) = edit { it[Keys.STORE_URL] = url }
    suspend fun setWakeWordBackground(on: Boolean) = edit { it[Keys.WAKE_BACKGROUND] = on }
    suspend fun setWakeSensitivity(level: Int) = edit { it[Keys.WAKE_SENSITIVITY] = level.coerceIn(1, 5) }
    suspend fun setAutostartOnBoot(on: Boolean) = edit { it[Keys.AUTOSTART] = on }
    suspend fun setAiModel(id: String) = edit { it[Keys.AI_MODEL] = id }
    suspend fun setConversationMode(on: Boolean) = edit { it[Keys.CONVERSATION] = on }
    suspend fun setUseContext(on: Boolean) = edit { it[Keys.CONTEXT] = on }
    suspend fun setAiTemplateOverride(t: String) = edit { it[Keys.AI_TEMPLATE] = t }
    suspend fun setDeviceMode(mode: DeviceMode) = edit { it[Keys.DEVICE_MODE] = mode.name }
    suspend fun setAiContextSize(n: Int) = edit { it[Keys.AI_CTX] = n }
    suspend fun setAiThreads(n: Int) = edit { it[Keys.AI_THREADS] = n }
    suspend fun setMicSource(src: MicSource) = edit { it[Keys.MIC_SOURCE] = src.name }
    suspend fun setHardwareConfigured(on: Boolean) = edit { it[Keys.HW_CONFIGURED] = on }
    suspend fun setBargeInByVoice(on: Boolean) = edit { it[Keys.BARGE_IN] = on }
    suspend fun setPrivacyMode(on: Boolean) = edit { it[Keys.PRIVACY] = on }
    suspend fun setCloudAiEnabled(on: Boolean) = edit { it[Keys.CLOUD_ON] = on }
    suspend fun setCloudProvider(p: com.aether.home.core.cloud.CloudProvider) = edit { it[Keys.CLOUD_PROVIDER] = p.id }
    private fun activeProvider(prefs: MutablePreferences) = com.aether.home.core.cloud.CloudProvider.of(prefs[Keys.CLOUD_PROVIDER])
    suspend fun setCloudApiKey(key: String) = edit { it[Keys.cloudKey(activeProvider(it))] = key.trim().take(200) }
    suspend fun setCloudModel(model: String) = edit { it[Keys.cloudModel(activeProvider(it))] = model.trim().take(80) }
    suspend fun setCloudVisionModel(model: String) = edit { it[Keys.cloudVision(activeProvider(it))] = model.trim().take(80) }
    suspend fun setAiLocalOnly(on: Boolean) = edit { it[Keys.LOCAL_ONLY] = on }
    suspend fun setDashboardTiles(on: Boolean) = edit { it[Keys.TILES] = on }
    suspend fun setGuestMode(on: Boolean) = edit { it[Keys.GUEST] = on }
    suspend fun setGuestWifi(ssid: String, password: String, hidden: Boolean) = edit {
        it[Keys.WIFI_SSID] = ssid.take(32); it[Keys.WIFI_PASS] = password.take(63); it[Keys.WIFI_HIDDEN] = hidden
    }
    suspend fun setNfcRoutine(id: String) = edit { it[Keys.NFC_ROUTINE] = id }
    suspend fun setFocus(endsAt: Long, dnd: Boolean) = edit { it[Keys.FOCUS_END] = endsAt; it[Keys.FOCUS_DND] = dnd }

    /**
     * Übernimmt beim Build hinterlegte Standard-Keys (nur lokale Testbuilds, nie im Quellcode) für Anbieter ohne Key.
     * Ist für den gewählten Anbieter keiner da, aber für einen anderen, wird auf diesen umgestellt.
     */
    suspend fun seedCloudKeys(defaults: Map<com.aether.home.core.cloud.CloudProvider, String>) = edit {
        for ((p, k) in defaults) if (k.isNotBlank() && (it[Keys.cloudKey(p)] ?: "").isBlank()) it[Keys.cloudKey(p)] = k.trim()
        val active = activeProvider(it)
        if ((it[Keys.cloudKey(active)] ?: "").isBlank()) {
            com.aether.home.core.cloud.CloudProvider.entries.firstOrNull { p -> !(it[Keys.cloudKey(p)]).isNullOrBlank() }
                ?.let { p -> it[Keys.CLOUD_PROVIDER] = p.id }
        }
        it[Keys.CLOUD_SEEDED] = true
    }
    suspend fun setBriefingEnabled(on: Boolean) = edit { it[Keys.BRIEFING] = on }
    suspend fun setBriefingWindow(w: String) = edit { it[Keys.BRIEFING_WINDOW] = w.take(20) }
    suspend fun setBriefingLastDate(d: String) = edit { it[Keys.BRIEFING_LAST] = d }
    suspend fun setUserName(n: String) = edit { it[Keys.USER_NAME] = n.trim().take(40) }
    suspend fun setAnswerCards(on: Boolean) = edit { it[Keys.CARDS] = on }
    suspend fun setBatteryGuard(on: Boolean) = edit { it[Keys.BAT_GUARD] = on }
    suspend fun setBatteryLimits(upper: Int, lower: Int) = edit {
        it[Keys.BAT_UPPER] = upper.coerceIn(50, 100)
        it[Keys.BAT_LOWER] = lower.coerceIn(5, upper - 5)
    }
    suspend fun setBatteryUsePlug(on: Boolean) = edit { it[Keys.BAT_PLUG] = on }
    suspend fun setBatteryPlugCommands(off: String, on: String) = edit {
        it[Keys.BAT_PLUG_OFF] = off.trim().take(120)
        it[Keys.BAT_PLUG_ON] = on.trim().take(120)
    }
    suspend fun setLinkEnabled(on: Boolean) = edit {
        it[Keys.LINK] = on
        if (!on) it[Keys.LINK_MANAGE] = false
    }
    suspend fun setLinkManage(on: Boolean) = edit { it[Keys.LINK_MANAGE] = on && it[Keys.LINK] == true }

    suspend fun markDropsSeen(receivedAt: Long) = edit {
        it[Keys.LAST_SEEN_DROP] = maxOf(receivedAt, it[Keys.LAST_SEEN_DROP] ?: 0L)
    }

    suspend fun applyLinkedDeviceSettings(
        requested: com.aether.home.core.sync.LinkedDeviceSettings, expectedCode: String,
    ): Boolean {
        val usbOrBuiltIn = MicSource.entries.firstOrNull { it.name == requested.mic } ?: return false
        if (requested.wakeWord !in com.aether.home.core.wakeword.WakeWordProfile.CHOICES || requested.sensitivity !in 1..5) return false
        var applied = false
        edit { p ->
            if (p[Keys.LINK] != true || p[Keys.LINK_MANAGE] != true ||
                p[Keys.DEVICE_MODE] != DeviceMode.STATIONARY.name || p[Keys.LINK_CODE] != expectedCode) return@edit
            val profile = com.aether.home.core.wakeword.WakeWordProfile.decode(p[Keys.WAKE_PROFILE])
            p[Keys.WAKE_PROFILE] = if (profile.wakeWord == requested.wakeWord) profile.encode()
                else com.aether.home.core.wakeword.WakeWordProfile(wakeWord = requested.wakeWord, sensitivity = profile.sensitivity).encode()
            p[Keys.WAKE_SENSITIVITY] = requested.sensitivity
            p[Keys.MIC_SOURCE] = usbOrBuiltIn.name
            p[Keys.SPEAK] = requested.speakReplies
            applied = true
        }
        return applied
    }
    suspend fun setLinkCode(code: String) = edit { it[Keys.LINK_CODE] = code.trim().take(32) }
    suspend fun setLinkName(name: String) = edit { it[Keys.LINK_NAME] = name.trim().take(40) }
    suspend fun setSystemWizardDone(on: Boolean) = edit { it[Keys.SYS_WIZARD] = on }

    suspend fun setLocation(latitude: Double, longitude: Double, name: String) = edit {
        it[Keys.LAT] = latitude
        it[Keys.LON] = longitude
        it[Keys.PLACE] = name
    }

    internal data class AccountPreferences(val speakReplies: Boolean, val sensitivity: Int, val timestamp: Long)

    private val accountSyncTime = longPreferencesKey("account_preferences_ts")

    internal suspend fun accountPreferences(): AccountPreferences {
        val p = context.dataStore.data.first()
        return AccountPreferences(p[Keys.SPEAK] ?: true, p[Keys.WAKE_SENSITIVITY] ?: AppSettings().wakeSensitivity,
            p[accountSyncTime] ?: 0L)
    }

    internal suspend fun applyAccountPreferences(remote: AccountPreferences) {
        context.dataStore.edit { p ->
            if (remote.timestamp > (p[accountSyncTime] ?: 0L)) {
                p[Keys.SPEAK] = remote.speakReplies
                p[Keys.WAKE_SENSITIVITY] = remote.sensitivity.coerceIn(1, 5)
                p[accountSyncTime] = remote.timestamp
            }
        }
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.dataStore.edit { p ->
            val previousSpeak = p[Keys.SPEAK]
            val previousSensitivity = p[Keys.WAKE_SENSITIVITY]
            block(p)
            if (p[Keys.SPEAK] != previousSpeak || p[Keys.WAKE_SENSITIVITY] != previousSensitivity) {
                p[accountSyncTime] = maxOf(System.currentTimeMillis(), (p[accountSyncTime] ?: 0L) + 1)
            }
        }
    }
}
