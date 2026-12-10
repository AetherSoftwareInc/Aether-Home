package com.aether.home.system

import android.content.ComponentCallbacks2
import android.content.Context
import android.util.Log
import com.aether.home.ai.AiAssistant
import com.aether.home.ai.Hardware
import com.aether.home.ai.LocalLlm
import com.aether.home.connectors.ConnectorRepository
import com.aether.home.core.ai.DeviceMode
import com.aether.home.core.ai.DeviceProfile
import com.aether.home.data.SettingsRepository
import com.aether.home.presence.PresenceController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Betriebsmodi für zwei Rollen desselben Aether:
 *  - STATIONÄR (Echo-Show-Ersatz, z. B. A13 an der Wand): Dauer-Zuhören, Autostart, Kamera-Anwesenheit,
 *    Display wach halten, OLED-Nacht-Bildschirmschoner, Apps mit Bild-im-Bild-Dashboard.
 *    Ist jemand im Raum, bleibt das Sprachmodell vorgewärmt im RAM (keine Ladepause bei der ersten Frage).
 *  - MOBIL (Haupt-Smartphone): keine Kamera-Überwachung, kein Dauer-Zuhören, kein Wachhalten –
 *    Modell wird schnell wieder freigegeben.
 * Die einzelnen Schalter bleiben danach frei änderbar; der Modus setzt nur sinnvolle Startwerte.
 */
class DeviceModeController(
    private val context: Context,
    private val settings: SettingsRepository,
    private val connectors: ConnectorRepository,
    private val presence: PresenceController,
    private val llm: LocalLlm,
    private val ai: AiAssistant,
    private val scope: CoroutineScope,
    /** SambaNova wird gerade bevorzugt → lokales Modell bleibt entladen (RAM/Akku). */
    private val cloudPreferred: kotlinx.coroutines.flow.Flow<Boolean>,
) {
    /** Menü „Betriebsmodus …“ öffnet die Auswahl erneut. */
    val chooserRequested = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Beim allerersten Start: Hardware auswerten (Modell-/Leistungsvorschlag kommt daraus automatisch). */
    suspend fun firstStart() {
        val s = settings.current()
        if (s.hardwareConfigured) return
        val hw = Hardware.info(context)
        Log.i(TAG, "Gerät: %.1f GB RAM, %d Kerne → %s, Modus-Vorschlag %s".format(hw.ramGb, hw.cpuCores, DeviceProfile.recommendedTier(hw), DeviceProfile.suggestedMode(hw)))
        settings.setHardwareConfigured(true)
    }

    fun suggestedMode(): DeviceMode = DeviceProfile.suggestedMode(Hardware.info(context))

    /** Modus übernehmen und die passenden Schalter setzen. */
    suspend fun apply(mode: DeviceMode) {
        settings.setDeviceMode(mode)
        when (mode) {
            DeviceMode.STATIONARY -> {
                settings.setWakeWordEnabled(true)
                settings.setWakeWordBackground(true)
                settings.setAutostartOnBoot(true)
                // App-Starter-Konnektor: Bild-im-Bild-Dashboard + Kamera-Anwesenheit (+ Ruhemodus)
                if (connectors.get(APPS) == null) connectors.install(APPS, silent = true)
                if (connectors.get(APPS) != null) {
                    connectors.setEnabled(APPS, true)
                    connectors.setSetting(APPS, "launch_mode", "pip_dashboard")
                    connectors.setSetting(APPS, "sleep_mode", "true")
                    connectors.setSetting(APPS, "close_temp_views", "true")
                    // Kamera nur, wenn die Freigabe schon da ist – sonst fragt die Oberfläche danach.
                    if (presence.hasCameraPermission()) connectors.setSetting(APPS, "presence_enabled", "true")
                }
            }
            DeviceMode.MOBILE -> {
                settings.setWakeWordBackground(false)
                settings.setAutostartOnBoot(false)
                if (connectors.get(APPS) != null) connectors.setSetting(APPS, "presence_enabled", "false")
                llm.keepWarm = false
            }
        }
    }

    /** Kamera nachträglich einschalten (nachdem die Freigabe erteilt wurde). */
    suspend fun enablePresence() {
        if (connectors.get(APPS) == null) connectors.install(APPS, silent = true)
        connectors.setSetting(APPS, "presence_enabled", "true")
    }

    /**
     * Pre-Warming: Im stationären Modus bleibt das Modell geladen, solange jemand im Raum ist.
     * Ist niemand mehr da, darf es nach der normalen Wartezeit gehen – bei Speichernot sofort.
     */
    fun start() {
        scope.launch {
            combine(
                settings.settings.map { it.deviceMode to it.aiModelId },
                presence.ui.map { it.running && it.present && !it.sleeping },
                cloudPreferred,
            ) { (mode, model), present, cloud ->
                Warmth(mode, model, present, cloud)
            }.distinctUntilChanged().collect { (mode, model, present, cloud) ->
                // Cloud aktiv → lokales Modell gar nicht erst im RAM halten; offline/Lokal-Modus → wie bisher vorwärmen.
                val warm = !cloud && mode == DeviceMode.STATIONARY && present && model.isNotBlank()
                llm.idleUnloadMs = when {
                    cloud -> 60_000L // nach einem Ausweich-Einsatz schnell wieder freigeben
                    mode == DeviceMode.MOBILE -> 3 * 60_000L
                    else -> 10 * 60_000L
                }
                llm.keepWarm = warm
                if (cloud && llm.isLoaded) llm.unloadNow()
                if (warm && !lowMemory()) runCatching { ai.preload() }
                if (mode == DeviceMode.STATIONARY && !present && lowMemory()) llm.unloadNow()
            }
        }
    }

    private fun lowMemory(): Boolean {
        val (availMb, low) = Hardware.availableMb(context)
        return low || availMb < 400
    }

    /** Android meldet Speicherdruck: Modell freigeben, bevor das System Aether beendet. */
    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        val critical = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL && level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (critical || (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN && !llm.keepWarm && lowMemory())) {
            llm.keepWarm = false
            llm.unloadNow()
        }
    }

    companion object {
        private const val TAG = "AetherMode"
        const val APPS = "aether.apps"
    }
}

private data class Warmth(val mode: DeviceMode?, val model: String, val present: Boolean, val cloud: Boolean)
