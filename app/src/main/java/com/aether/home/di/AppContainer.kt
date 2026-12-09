package com.aether.home.di

import android.app.Application
import com.aether.home.assistant.AssistantBrain
import com.aether.home.assistant.LocalRulesBrain
import com.aether.home.data.SettingsRepository
import com.aether.home.data.content.NewsRepository
import com.aether.home.data.content.WeatherRepository
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.moderation.ModerationService
import com.aether.home.system.IdleController
import com.aether.home.system.PowerModeController
import com.aether.home.system.SystemStatusMonitor
import com.aether.home.voice.tts.VoiceController
import com.aether.home.voice.tts.VoicePackManager
import com.aether.home.voice.wakeword.WakeWordController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Zentrale Objekt-Erzeugung (manuelle DI). Lebt so lange wie der App-Prozess. */
class AppContainer(app: Application) {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings = SettingsRepository(app)
    val connectivity = ConnectivityMonitor(app, appScope)
    val systemStatus = SystemStatusMonitor(app, appScope)
    val power = PowerModeController(settings, systemStatus, appScope)
    val idle = IdleController()

    val http = HttpClient()
    val weather = WeatherRepository(http, connectivity, settings)
    val news = NewsRepository(http, connectivity, settings)

    val moderation = ModerationService(app)
    val voicePacks = VoicePackManager(app, http, connectivity)
    val voice = VoiceController(app, voicePacks, settings, appScope)
    val wakeWord = WakeWordController(app, settings, power, appScope)

    /**
     * PLATZHALTER: Hier das eigentliche KI-Modell einsetzen
     * (lokales LLM via MediaPipe LLM Inference / llama.cpp / Gemini Nano, oder Online-API).
     */
    val brain: AssistantBrain = LocalRulesBrain(weather)

    /** Läuft nur, solange die Activity sichtbar ist (siehe MainActivity.repeatOnLifecycle). */
    suspend fun runWhileForeground(): Unit = coroutineScope {
        launch { idle.watch(power.profile) }
        launch { contentRefreshLoop() }
        launch { wakeWord.run() }
    }

    /** Aktualisiert Online-Inhalte im Takt des Energieprofils – und sofort, sobald wieder Netz da ist. */
    private suspend fun contentRefreshLoop() {
        combine(power.profile, connectivity.isOnline) { profile, online -> profile.contentRefreshMs to online }
            .distinctUntilChanged()
            .collectLatest { (intervalMs, online) ->
                if (!online) return@collectLatest
                while (true) {
                    weather.refresh(maxAgeMs = intervalMs)
                    news.refresh(maxAgeMs = intervalMs)
                    delay(intervalMs)
                }
            }
    }
}
