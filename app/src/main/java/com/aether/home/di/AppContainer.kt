package com.aether.home.di

import android.app.Application
import com.aether.home.assistant.LocalRulesBrain
import com.aether.home.connectors.ActionExecutor
import com.aether.home.connectors.Builtins
import com.aether.home.connectors.CalendarAccess
import com.aether.home.connectors.ConnectorRepository
import com.aether.home.connectors.ContactResolver
import com.aether.home.connectors.EmailComposer
import com.aether.home.connectors.MediaControl
import com.aether.home.core.power.PowerMode
import com.aether.home.data.SettingsRepository
import com.aether.home.data.content.NewsRepository
import com.aether.home.data.content.WeatherRepository
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.household.HouseholdNotifications
import com.aether.home.household.HouseholdRepository
import com.aether.home.media.ImageIndex
import com.aether.home.moderation.ModerationService
import com.aether.home.presence.PresenceConfig
import com.aether.home.presence.PresenceController
import com.aether.home.system.ActivityBridge
import com.aether.home.system.AppLauncher
import com.aether.home.system.IdleController
import com.aether.home.system.KioskController
import com.aether.home.system.PowerModeController
import com.aether.home.system.SystemStatusMonitor
import com.aether.home.update.AppUpdater
import com.aether.home.voice.tts.VoiceController
import com.aether.home.voice.tts.VoicePackManager
import com.aether.home.voice.wakeword.WakeWordController
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.aether.home.update.blocksInteraction
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Zentrale Objekt-Erzeugung (manuelle DI). Lebt so lange wie der App-Prozess. */
class AppContainer(app: Application) {

    val appContext: android.content.Context = app

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val settings = SettingsRepository(app)
    internal val account = com.aether.home.data.AetherAccount(app, settings)
    val connectivity = ConnectivityMonitor(app, appScope)
    val systemStatus = SystemStatusMonitor(app, appScope)
    val power = PowerModeController(settings, systemStatus, appScope)
    val idle = IdleController()

    val http = HttpClient()
    val weather = WeatherRepository(http, connectivity, settings)
    val news = NewsRepository(http, connectivity, settings)

    val moderation = ModerationService(app)
    val voicePacks = VoicePackManager(app, http, connectivity)
    /** Neuronale Stimmen: im Sparmodus 1 Thread (weniger Wärme/Akku), sonst 2. */
    val voice = VoiceController(app, voicePacks, settings, appScope) { if (power.profile.value.mode == PowerMode.ECO) 1 else 2 }
    val wakeWord = WakeWordController(app, settings, power, appScope)
    /** Mikrofon-Quelle bei Bluetooth (Box-Modus: internes Mikrofon, A2DP bleibt). */
    val audioRouter = com.aether.home.voice.AudioRouter(app, settings, appScope).also { wakeWord.audioRouter = it }

    // ── Dashboard-Betrieb, Konnektoren & Updates ──
    val bridge = ActivityBridge(app)
    val launcher = AppLauncher(app, bridge, appScope)
    val presence = PresenceController(app, idle, launcher, com.aether.home.presence.PersonDetector(app, http), appScope)
    val images = ImageIndex(app, http, appScope)
    val contacts = ContactResolver(app)
    val connectors = ConnectorRepository(app, http, connectivity, settings, appScope)
    val media = MediaControl(app)
    val builtins = Builtins(
        weather, CalendarAccess(app), media, EmailComposer(app), images, launcher,
        presence = { presence }, connectors = { connectors }, systemStatus = systemStatus,
        camera = com.aether.home.media.CameraSnapshot(app), deviceMode = { currentDeviceMode },
    )
    val executor = ActionExecutor(app, connectors, http, contacts, builtins)
    val updater = AppUpdater(app, http, connectivity, settings, appScope) {
        if (settings.current().speakReplies) {
            voice.say("Ich installiere jetzt das Update. Das kann drei bis fünf Minuten dauern. Schalte das Gerät in dieser Zeit bitte nicht aus.")
            kotlinx.coroutines.withTimeoutOrNull(12_000) { voice.speaking.first { !it } }
        }
    }

    // ── Phase 1: Haushalt & Dauerbetrieb ──
    val household = HouseholdRepository(app, appScope)
    val householdAssistant = com.aether.home.household.HouseholdAssistant(household)
    val kiosk = KioskController(app)

    /**
     * PLATZHALTER: Hier das eigentliche KI-Modell einsetzen
     * (lokales LLM via MediaPipe LLM Inference / llama.cpp / Gemini Nano, oder Online-API).
     */
    val brain: LocalRulesBrain = LocalRulesBrain(weather) { detailLevel }

    // ── Phase 2: lokale KI ──
    val models = com.aether.home.ai.ModelManager(app, http, connectivity, appScope)
    val llm = com.aether.home.ai.LocalLlm(app, appScope)
    /** Cloud-First: Cloud-KI hat Vorrang; llama.cpp nur als Ausweichlösung. */
    val cloud = com.aether.home.ai.CloudLlm(settings, connectivity, appScope)
    val ai = com.aether.home.ai.AiAssistant(app, models, llm, settings, connectors, cloud)

    // ── Geräteanpassung: stationär (Echo-Show) / mobil (Haupt-Smartphone) ──
    val deviceMode = com.aether.home.system.DeviceModeController(app, settings, connectors, presence, llm, ai, appScope, cloud.preferred)

    // ── Phase 3: Medien ──
    val radio = com.aether.home.media.RadioRepository(app, http, connectivity, appScope)
    val nowPlaying = com.aether.home.media.NowPlayingRepository(app)

    // ── 0.7: Systemverwaltung, Dateiversand, Routinen, Multi-Device ──
    val systemAccess = com.aether.home.system.SystemAccess(app)
    val nightDisplay = com.aether.home.system.NightDisplayController(app, systemAccess)
    val fileShare = com.aether.home.media.FileShare(app)
    val link = com.aether.home.sync.LocalLink(app, settings, appScope)
    val intercom = com.aether.home.sync.IntercomAudio(app)
    val routines = com.aether.home.assistant.RoutineRepository(app, appScope)
    val proactive = com.aether.home.system.ProactiveController(
        app, settings, presence, systemStatus, weather, household, connectors, { executor }, appScope,
    )

    // ── 0.8: Cloud-Vision / ML Kit, Bildgenerator ──
    val vision = com.aether.home.media.VisionService(app, cloud, fileShare)
    val imageGen = com.aether.home.connectors.ImageGenBuiltins(app, cloud, fileShare, connectivity)
    val privateSpotify = com.aether.home.connectors.PrivateSpotify(app, settings) {
        connectors.get("aether.spotify")?.takeIf { it.state.enabled }?.setting("client_id").orEmpty()
    }
    val alarmSettings = com.aether.home.household.AlarmSettingsStore(app)
    val gentleAlarm = com.aether.home.household.GentleAlarm(app, alarmSettings, appScope) { playlist ->
        privateSpotify.play(playlist, playlist = true) is com.aether.home.connectors.ActionResult.Done
    }.also { household.gentleAlarm = it }
    val sleepTimer = com.aether.home.household.SleepTimer(app, appScope) { radio.stop() }
    val remoteControl = com.aether.home.sync.RemoteControl(
        app, household, nowPlaying, alarmSettings, sleepTimer, { link.ui.value.name },
        kotlinx.coroutines.flow.MutableSharedFlow(extraBufferCapacity = 4),
    ).also { rc -> link.remoteHandler = { r, from -> rc.handle(r, from) } }

    /** Fast Drop v2: Handy immer; stationäres Dashboard nur mit installiertem Skill „Fast Drop v2“. */
    fun dropV2Active(): Boolean =
        currentDeviceMode != com.aether.home.core.ai.DeviceMode.STATIONARY || connectors.get(FASTDROP2_ID)?.state?.enabled == true
    val skillSetup = com.aether.home.connectors.SkillSetupServer(connectors, appScope)
    val skills = com.aether.home.connectors.SkillBuiltins(
        http, { connectors }, { seconds -> wakeWord.recordWav(seconds) },
    ) { guestMode || settings.current().privacyMode }
    val tools = com.aether.home.connectors.ToolsBuiltins(app, http, cloud, radio, connectivity, privateSpotify) { guestMode }

    val studio = com.aether.home.studio.StudioRepository(app)

    // ── 0.9: Mini-Memory, Fokus-Modus, NFC, Gastprofil ──
    val memory = com.aether.home.assistant.MemoryRepository(app, appScope)
    val focus = com.aether.home.system.FocusController(settings, household, systemAccess, appScope)
    /** NFC-Tag erkannt – Wert: Routinen-Id. */
    val nfcRoutines = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 2)
    /** Gastprofil aktiv (synchron lesbar; private Daten und Konnektoren gesperrt). */
    @Volatile var guestMode = false
        private set

    /** Bild per Teilen-Menü angekommen (liegt als „aktuelles Bild“ bereit) – Wert: optionale Frage dazu. */
    val sharedImages = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 2)

    /** Zuletzt bekannter Betriebsmodus (für synchrone Abfragen). */
    @Volatile var currentDeviceMode: com.aether.home.core.ai.DeviceMode? = null
        private set

    /** Zuletzt bekannter Detailgrad (für synchrone Abfragen). */
    @Volatile var detailLevel = com.aether.home.core.settings.DetailLevel.BALANCED
        private set

    init {
        builtins.extra = com.aether.home.connectors.ExtraBuiltins(
            app, http, household, fileShare, systemAccess,
            link = { link }, connectors = { connectors },
            camera = { builtins.snapshotForSharing(front = true) },
        )
        builtins.vision = vision
        builtins.imageGen = imageGen
        builtins.tools = tools
        builtins.skills = skills
        link.dropV2Active = { dropV2Active() }
        builtins.home = com.aether.home.connectors.HomeBuiltins(bridge, sleepTimer, link) {
            val (text, card) = proactive.composeBriefing(); proactive.showCard(card); text
        }
        builtins.latestImage = {
            fileShare.recentImage()?.let { vision.load(it) }
                ?: link.latestFile { it.startsWith("image/") }?.let { (_, f) -> vision.load(f) }
                ?: (if (fileShare.hasImagePermission()) fileShare.latestImage()?.let { vision.load(it.uri) } else null)
        }
        link.studioHandler = { path, body, query ->
            com.aether.home.studio.StudioApi.handle(this, path, body, query)
        }
        link.start()
        appScope.launch {
            var lastMinute: java.time.LocalDateTime? = null
            while (true) {
                val now = java.time.LocalDateTime.now().withSecond(0).withNano(0)
                if (now != lastMinute) {
                    studio.workspace.read().schedules.lastOrNull { it.hour == now.hour && it.minute == now.minute && now.dayOfWeek.value in it.days }?.let {
                        withContext(Dispatchers.IO) { studio.apply(it.theme, temporary = false) }
                    }
                    lastMinute = now
                }
                kotlinx.coroutines.delay(10_000)
            }
        }
        nightDisplay.reschedule()
        cloud.start()
        focus.start()
        ai.memoryContext = { request -> if (guestMode) "" else memory.context(request) }
        appScope.launch { settings.settings.map { it.guestMode }.distinctUntilChanged().collect { guestMode = it } }
        proactive.start()
        fileShare.cleanup()
        // Privatsphäre-Modus: Mikrofon und Kamera hart aus (sofort, ohne Neustart).
        appScope.launch {
            settings.settings.map { it.privacyMode }.distinctUntilChanged().collect { on ->
                wakeWord.privacy = on
                presence.setPrivacy(on)
            }
        }
        HouseholdNotifications.ensureChannel(app)
        household.rescheduleAll()
        wakeWord.isAppVisible = { bridge.visible }
        wakeWord.onWakeInBackground = { bridge.bringDashboardToFront() }
        appScope.launch {
            connectors.init()
            connectors.startAutoUpdates()
        }
        appScope.launch {
            combine(updater.state, updater.updatedLaunch) { update, intro ->
                update.blocksInteraction || intro
            }.distinctUntilChanged().collect(wakeWord::setUpdatingApp)
        }
        updater.startAutoCheck { presence.ui.value.let { it.present to it.sleeping } }
        // Anwesenheitserkennung folgt den Einstellungen des App-Starter-Konnektors.
        appScope.launch {
            connectors.installed
                .map { list ->
                    val c = list.firstOrNull { it.id == "aether.apps" && it.state.enabled }
                    if (c == null) PresenceConfig() else PresenceConfig(
                        enabled = c.setting("presence_enabled") == "true",
                        absenceMinutes = c.setting("absence_minutes").toIntOrNull()?.coerceIn(1, 120) ?: 5,
                        closeTemporaryViews = c.setting("close_temp_views") != "false",
                        sleepMode = c.setting("sleep_mode") != "false",
                        frontCamera = c.setting("camera") != "back",
                        personDetection = c.setting("presence_person") == "true",
                    )
                }
                .distinctUntilChanged()
                .collect { presence.applyConfig(it) }
        }
        appScope.launch { settings.settings.collect { detailLevel = it.detailLevel; currentDeviceMode = it.deviceMode } }
        appScope.launch {
            settings.settings.map { it.screensaverDelayMin }.distinctUntilChanged().collect { min ->
                idle.overrideTimeoutMs = if (min > 0) min * 60_000L else null
            }
        }
        appScope.launch { models.refreshCatalog() }
        appScope.launch { deviceMode.firstStart() }
        // Pre-Warming bei Anwesenheit, Freigabe bei Speichernot, Entlade-Zeit je Modus.
        deviceMode.start()
        // Akku sparen: im Sparmodus Modell schneller freigeben.
        appScope.launch {
            power.profile.collect { p -> if (p.mode == PowerMode.ECO) llm.idleUnloadMs = 2 * 60_000L }
        }
        appScope.launch {
            power.profile.collect { p -> presence.analysisIntervalMs = if (p.mode == PowerMode.ECO) 2_500 else 1_000 }
        }
    }

    /** Läuft nur, solange die Activity sichtbar ist (siehe MainActivity.repeatOnLifecycle). */
    suspend fun runWhileForeground(): Unit = coroutineScope {
        launch { idle.watch(power.profile) }
        launch { contentRefreshLoop() }
        launch { wakeWord.run() }
        launch {
            while (true) {
                if (account.configured && account.hasLocalSession && connectivity.currentlyOnline()) {
                    try {
                        account.overview()
                        if (account.syncEnabled) account.syncSettings()
                    } catch (_: com.aether.home.data.AccountError) {
                        // Kontofehler unterbrechen den Assistenten nicht.
                    }
                }
                delay(10 * 60_000L)
            }
        }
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

const val FASTDROP2_ID = "aether.fastdrop2"
