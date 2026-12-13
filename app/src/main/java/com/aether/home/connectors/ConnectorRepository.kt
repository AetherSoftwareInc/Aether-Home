package com.aether.home.connectors

import android.content.Context
import com.aether.home.BuildConfig
import com.aether.home.core.connectors.AppCapabilities
import com.aether.home.core.connectors.CommandMatcher
import com.aether.home.core.connectors.ConnectorAction
import com.aether.home.core.connectors.ConnectorManifest
import com.aether.home.core.connectors.HandlerTypes
import com.aether.home.core.connectors.ManifestCompatibility
import com.aether.home.core.connectors.ManifestDiff
import com.aether.home.core.connectors.ManifestException
import com.aether.home.core.connectors.ManifestParser
import com.aether.home.core.connectors.StoreEntry
import com.aether.home.core.connectors.StoreIndex
import com.aether.home.core.connectors.StoreSearch
import com.aether.home.core.settings.ConnectorUpdateMode
import com.aether.home.data.SettingsRepository
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI
import java.security.MessageDigest

/** Gespeicherter Zustand eines installierten Konnektors (ohne Manifest). */
@Serializable
data class ConnectorState(
    val enabled: Boolean = true,
    val settings: Map<String, String> = emptyMap(),
    /** Aktionen, die mit dem letzten Update neu dazukamen („Neu“-Abzeichen, bis der Nutzer sie ansieht). */
    val newActions: Set<String> = emptySet(),
    val lastChange: String? = null,
    val installedAtMs: Long = 0,
    val updatedAtMs: Long = 0,
)

@Serializable
private data class StateFile(val version: Int = 1, val connectors: Map<String, ConnectorState> = emptyMap())

data class InstalledConnector(val manifest: ConnectorManifest, val state: ConnectorState) {
    val id get() = manifest.id
    /** Wert einer Einstellung (gespeichert oder Standard aus dem Manifest). */
    fun setting(key: String): String = state.settings[key]?.let(com.aether.home.system.SecretBox::open)
        ?: manifest.settings.firstOrNull { it.key == key }?.default.orEmpty()
    fun settingValues(): Map<String, String> =
        manifest.settings.associate { "setting.${it.key}" to setting(it.key) } +
            state.settings.mapValues { com.aether.home.system.SecretBox.open(it.value) }.mapKeys { "setting.${it.key}" }
    fun missingRequiredSettings() = manifest.settings.filter { it.required && setting(it.key).isBlank() }
}

/** Eintrag im Store: Katalogdaten + ob/welche Version installiert ist. */
data class StoreItem(
    val entry: StoreEntry,
    val installed: InstalledConnector?,
    val fromNetwork: Boolean,
) {
    val updateAvailable get() = installed != null && entry.versionCode > installed.manifest.versionCode
}

data class StoreUi(
    val items: List<StoreItem> = emptyList(),
    val refreshing: Boolean = false,
    val online: Boolean = false,
    val message: String? = null,
    val lastCheckMs: Long = 0,
    val busy: Set<String> = emptySet(),
)

sealed interface ConnectorEvent {
    data class Updated(val name: String, val version: String, val summary: String, val newActions: List<ConnectorAction>) : ConnectorEvent
    data class Installed(val name: String) : ConnectorEvent
    data class InstalledMany(val names: List<String>) : ConnectorEvent
    data class Failed(val name: String, val reason: String) : ConnectorEvent
}

/**
 * KONNEKTOREN-STORE
 *  - Katalog: eingebaute Offline-Kopie (assets/store) + Online-Index (BuildConfig.STORE_INDEX_URLS).
 *  - Installiert = Manifest liegt in filesDir/connectors/<id>/manifest.json, Zustand in state.json.
 *  - Jedes Manifest wird per SHA-256 aus dem Index geprüft und vor Verwendung validiert.
 *  - Updates: Manifest wird neu eingelesen, [ManifestDiff] erkennt neue Aktionen -> sofort nutzbar,
 *    sofern die App die Handler-Typen kennt (sonst „benötigt App-Update“).
 */
class ConnectorRepository(
    private val context: Context,
    private val http: HttpClient,
    private val connectivity: ConnectivityMonitor,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val root = File(context.filesDir, "connectors")
    private val stateFile = File(root, "state.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()

    val capabilities = AppCapabilities(
        appVersionCode = BuildConfig.VERSION_CODE,
        handlerTypes = setOf(HandlerTypes.INTENT, HandlerTypes.HTTP, HandlerTypes.BUILTIN),
        builtins = Builtins.SUPPORTED,
    )

    private val _installed = MutableStateFlow<List<InstalledConnector>>(emptyList())
    val installed: StateFlow<List<InstalledConnector>> = _installed.asStateFlow()

    private val _initialized = MutableStateFlow(false)
    val initialized: StateFlow<Boolean> = _initialized.asStateFlow()

    private val _store = MutableStateFlow(StoreUi())
    val store: StateFlow<StoreUi> = _store.asStateFlow()

    private val _events = MutableSharedFlow<ConnectorEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<ConnectorEvent> = _events.asSharedFlow()

    @Volatile private var matcher = CommandMatcher(emptyList())

    private var bundledIndex: StoreIndex? = null
    private var remoteIndex: Pair<String, StoreIndex>? = null

    // ───────────────────────────── Laden ─────────────────────────────

    suspend fun init() = mutex.withLock {
        withContext(Dispatchers.IO) {
            root.mkdirs()
            bundledIndex = runCatching { ManifestParser.parseIndex(asset("store/index.json")) }.getOrNull()
            val states = readStates()
            val list = states.mapNotNull { (id, st) ->
                val f = File(root, "$id/manifest.json")
                runCatching { InstalledConnector(ManifestParser.parseManifest(f.readText()), st) }.getOrNull()
            }
            _installed.value = list.sortedBy { it.manifest.name }
            // Erststart: Wetter ist vorinstalliert (keine Berechtigungen, kein Konto nötig).
            if (states.isEmpty() && !File(root, ".initialized").exists()) {
                File(root, ".initialized").writeText("1")
                installBundledLocked("aether.weather")
            }
            for (id in listOf("aether.music", "aether.spotify")) {
                val current = get(id) ?: continue
                val bundled = bundledEntry(id) ?: continue
                if (bundled.versionCode > current.manifest.versionCode) installBundledLocked(id)
            }
            rebuild()
            _initialized.value = true
        }
    }

    private fun asset(path: String): String = context.assets.open(path).bufferedReader().use { it.readText() }

    private fun readStates(): Map<String, ConnectorState> =
        runCatching { json.decodeFromString(StateFile.serializer(), stateFile.readText()).connectors }.getOrDefault(emptyMap())

    private fun writeStates() {
        val data = StateFile(connectors = _installed.value.associate { it.id to it.state })
        val tmp = File(root, "state.json.tmp")
        tmp.writeText(json.encodeToString(StateFile.serializer(), data))
        if (!tmp.renameTo(stateFile)) {
            stateFile.writeText(tmp.readText()); tmp.delete()
        }
    }

    /**
     * HOT-RELOAD: wird nach jeder Installation, Aktivierung, Deaktivierung und jedem Update aufgerufen.
     * Die Befehls-Registry wird im laufenden Betrieb neu aufgebaut – neue Befehle sind sofort nutzbar,
     * die App startet nie neu.
     */
    private fun rebuild() {
        val entries = _installed.value.filter { it.state.enabled }.flatMap { c ->
            ManifestCompatibility.supportedActions(c.manifest, capabilities).flatMap { a ->
                a.utterances.map { CommandMatcher.Entry(c.id, a.id, it) }
            }
        }
        matcher = CommandMatcher(entries)
        // „Schlafende“ Skills: im Katalog, aber nicht installiert oder ausgeschaltet → für Vorschläge.
        val active = _installed.value.filter { it.state.enabled }.map { it.id }.toSet()
        val dormant = (bundledManifests().filterKeys { it !in active } +
            _installed.value.filter { !it.state.enabled }.associate { it.id to it.manifest })
        dormantNames = dormant.mapValues { it.value.name }
        dormantMatcher = CommandMatcher(
            dormant.values.flatMap { m ->
                ManifestCompatibility.supportedActions(m, capabilities).flatMap { a -> a.utterances.map { CommandMatcher.Entry(m.id, a.id, it) } }
            },
        )
        val remote = remoteIndex?.second?.connectors.orEmpty().associateBy { it.id }
        val bundled = bundledIndex?.connectors.orEmpty().associateBy { it.id }
        val catalog = (bundled.keys + remote.keys).mapNotNull { id ->
            val online = remote[id]
            val local = bundled[id]
            if (online != null && (local == null || online.versionCode >= local.versionCode)) online else local
        }
        val installedById = _installed.value.associateBy { it.id }
        val items = catalog.map { StoreItem(it, installedById[it.id], remote[it.id]?.versionCode == it.versionCode) } +
            // Installierte Konnektoren, die (nicht mehr) im Katalog stehen, bleiben sichtbar.
            _installed.value.filter { c -> catalog.none { it.id == c.id } }.map { c -> StoreItem(c.manifest.toEntry(), c, false) }
        _store.update { it.copy(items = items, online = remoteIndex != null) }
    }

    fun get(id: String): InstalledConnector? = _installed.value.firstOrNull { it.id == id }

    // ───────────────────── Fehlende Skills vorschlagen ─────────────────────

    @Volatile private var dormantMatcher = CommandMatcher(emptyList())
    @Volatile private var dormantNames: Map<String, String> = emptyMap()
    private var bundledCache: Map<String, ConnectorManifest>? = null

    /** Manifeste des eingebauten Katalogs (einmal gelesen und geprüft). */
    private fun bundledManifests(): Map<String, ConnectorManifest> = bundledCache ?: run {
        bundledIndex?.connectors.orEmpty().mapNotNull { e ->
            runCatching { asset("store/" + e.manifest).also { verify(e, it) }.let(ManifestParser::parseManifest) }.getOrNull()
        }.associateBy { it.id }.also { bundledCache = it }
    }

    data class SkillSuggestion(val connectorId: String, val name: String, val installed: Boolean)

    /** Passt [input] zu einem Skill, der fehlt oder ausgeschaltet ist? */
    fun suggestSkill(input: String): SkillSuggestion? {
        val m = dormantMatcher.match(input)?.takeIf { it.confidence >= 0.35 } ?: return null
        return SkillSuggestion(m.connectorId, dormantNames[m.connectorId] ?: m.connectorId, installed = get(m.connectorId) != null)
    }

    /** Installiert (falls nötig) und aktiviert einen Skill – ohne Neustart. null = ok, sonst Fehlertext. */
    suspend fun activate(id: String): String? {
        if (get(id) == null) install(id)?.let { return it }
        if (get(id)?.state?.enabled == false) setEnabled(id, true)
        return if (get(id) != null) null else "Installation fehlgeschlagen"
    }

    fun match(input: String): CommandMatcher.Match? = matcher.match(input)

    fun unsupportedReason(c: InstalledConnector, a: ConnectorAction): String? = ManifestCompatibility.unsupportedReason(c.manifest, a, capabilities)

    // ───────────────────────────── Suche ─────────────────────────────

    fun search(query: String, category: com.aether.home.core.connectors.ConnectorCategory?): List<StoreItem> {
        val items = _store.value.items
        val docs = items.map {
            StoreSearch.Doc(
                it.entry.id, it.entry.name, com.aether.home.core.connectors.ConnectorCategory.fromId(it.entry.category), it.entry.tags, it.entry.description,
                it.installed?.manifest?.actions?.map { a -> a.title } ?: it.entry.actions,
            )
        }
        val byId = items.associateBy { it.entry.id }
        val hits = StoreSearch.search(query, docs, category)
        return if (query.isBlank()) hits.mapNotNull { byId[it.id] }.sortedBy { it.entry.name } else hits.mapNotNull { byId[it.id] }
    }

    // ─────────────────────── Katalog aktualisieren ───────────────────────

    private fun indexUrls(override: String): List<String> =
        listOf(override.trim()).filter { it.startsWith("https://") } + BuildConfig.STORE_INDEX_URLS.toList()

    /** Lädt den Online-Index. Ohne Netz bleibt die eingebaute Kopie aktiv. */
    suspend fun refreshCatalog(): String? {
        if (!connectivity.currentlyOnline()) {
            _store.update { it.copy(message = "Offline – eingebauter Katalog wird angezeigt") }
            return "offline"
        }
        _store.update { it.copy(refreshing = true, message = null) }
        var error: String? = null
        for (url in indexUrls(settings.current().storeUrlOverride)) {
            when (val r = http.getText(url, timeoutMs = 10_000)) {
                is NetResult.Ok -> try {
                    val idx = ManifestParser.parseIndex(r.value)
                    mutex.withLock { remoteIndex = url to idx; rebuild() }
                    error = null
                    break
                } catch (e: ManifestException) {
                    error = e.message
                }
                is NetResult.Err -> error = r.error.userMessage()
            }
        }
        val now = System.currentTimeMillis()
        settings.markConnectorCheck(now)
        _store.update { it.copy(refreshing = false, lastCheckMs = now, message = error?.let { e -> "Store nicht erreichbar ($e) – eingebauter Katalog aktiv" }) }
        return error
    }

    /** Manifest holen: online (mit Prüfsumme) bevorzugt, sonst eingebaute Kopie. */
    private suspend fun fetchManifest(entry: StoreEntry): ConnectorManifest {
        val remote = remoteIndex
        if (remote != null && entry in remote.second.connectors) {
            val url = resolve(remote.first, entry.manifest)
            when (val r = http.getText(url, timeoutMs = 10_000)) {
                is NetResult.Ok -> {
                    verify(entry, r.value)
                    return ManifestParser.parseManifest(r.value)
                }
                is NetResult.Err -> if (bundledEntry(entry.id)?.versionCode != entry.versionCode) {
                    throw ManifestException("Download fehlgeschlagen: ${r.error.userMessage()}")
                }
            }
        }
        val bundled = bundledEntry(entry.id) ?: throw ManifestException("Konnektor nicht im eingebauten Katalog")
        val text = withContext(Dispatchers.IO) { asset("store/" + bundled.manifest) }
        verify(bundled, text)
        return ManifestParser.parseManifest(text)
    }

    private fun bundledEntry(id: String) = bundledIndex?.connectors?.firstOrNull { it.id == id }

    private fun resolve(indexUrl: String, path: String): String =
        if (path.startsWith("https://")) path else URI(indexUrl).resolve(path).toString()

    private fun verify(entry: StoreEntry, text: String) {
        if (entry.sha256.isBlank()) return
        val actual = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        if (!actual.equals(entry.sha256, ignoreCase = true)) throw ManifestException("Prüfsumme stimmt nicht – Manifest wurde abgelehnt")
    }

    // ───────────────────── Installieren / Aktualisieren ─────────────────────

    suspend fun install(id: String, silent: Boolean = false): String? = busy(id) {
        val item = _store.value.items.firstOrNull { it.entry.id == id } ?: return@busy "Unbekannter Konnektor"
        try {
            val manifest = fetchManifest(item.entry)
            mutex.withLock { withContext(Dispatchers.IO) { saveLocked(manifest, isUpdate = get(id) != null, silent = silent) } }
            null
        } catch (e: Exception) {
            _events.tryEmit(ConnectorEvent.Failed(item.entry.name, e.message ?: "Fehler"))
            e.message ?: "Installation fehlgeschlagen"
        }
    }

    suspend fun installStudioManifest(raw: String) = mutex.withLock {
        val manifest = ManifestParser.parseManifest(raw)
        require(manifest.id.startsWith("custom.")) { "Eigene Skills brauchen eine custom.-ID" }
        require(manifest.actions.all { ManifestCompatibility.unsupportedReason(manifest, it, capabilities) == null }) { "Skill braucht unbekannte Aktionen" }
        withContext(Dispatchers.IO) { saveLocked(manifest, isUpdate = get(manifest.id) != null) }
    }

    private fun installBundledLocked(id: String) {
        val entry = bundledEntry(id) ?: return
        runCatching {
            val text = asset("store/" + entry.manifest)
            verify(entry, text)
            saveLocked(ManifestParser.parseManifest(text), isUpdate = get(id) != null, silent = true)
        }
    }

    /** Muss unter [mutex] laufen. */
    private fun saveLocked(manifest: ConnectorManifest, isUpdate: Boolean, silent: Boolean = false) {
        val dir = File(root, manifest.id).apply { mkdirs() }
        File(dir, "manifest.json").writeText(ManifestParser.encodeManifest(manifest))
        val old = get(manifest.id)
        val now = System.currentTimeMillis()
        val diff = ManifestDiff.between(old?.manifest, manifest)
        val state = if (old == null) {
            ConnectorState(installedAtMs = now, updatedAtMs = now)
        } else {
            old.state.copy(
                newActions = old.state.newActions + diff.addedActions.map { it.id },
                lastChange = diff.summary(),
                updatedAtMs = now,
                // Einstellungen, die es nicht mehr gibt, werden entfernt
                settings = old.state.settings.filterKeys { k -> manifest.settings.any { it.key == k } },
            )
        }
        _installed.value = (_installed.value.filter { it.id != manifest.id } + InstalledConnector(manifest, state)).sortedBy { it.manifest.name }
        writeStates()
        rebuild()
        if (silent) return
        _events.tryEmit(
            if (isUpdate && old != null) ConnectorEvent.Updated(manifest.name, manifest.version, diff.summary(), diff.addedActions)
            else ConnectorEvent.Installed(manifest.name),
        )
    }

    suspend fun uninstall(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            File(root, id).deleteRecursively()
            _installed.value = _installed.value.filter { it.id != id }
            writeStates()
            rebuild()
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = updateState(id) { it.copy(enabled = enabled) }

    /** Geheime Einstellungen (Passwörter, API-Schlüssel) werden verschlüsselt gespeichert. */
    suspend fun setSetting(id: String, key: String, value: String) {
        val secret = get(id)?.manifest?.settings?.firstOrNull { it.key == key }?.type == com.aether.home.core.connectors.SettingType.SECRET
        val stored = if (secret) com.aether.home.system.SecretBox.seal(value) else value
        updateState(id) { it.copy(settings = it.settings + (key to stored)) }
    }

    suspend fun markActionsSeen(id: String) = updateState(id) { it.copy(newActions = emptySet()) }

    private suspend fun updateState(id: String, change: (ConnectorState) -> ConnectorState) = mutex.withLock {
        withContext(Dispatchers.IO) {
            _installed.value = _installed.value.map { if (it.id == id) it.copy(state = change(it.state)) else it }
            writeStates()
            rebuild()
        }
    }

    /**
     * Installiert mehrere Konnektoren nacheinander (z. B. „Alle installieren“ oder eine Auswahl).
     * Statt vieler Einzelmeldungen gibt es eine Sammelmeldung. Rückgabe: Anzahl erfolgreich installiert.
     */
    suspend fun installMany(ids: Collection<String>): Int {
        val todo = ids.filter { id -> _store.value.items.any { it.entry.id == id && (it.installed == null || it.updateAvailable) } }
        _store.update { it.copy(busy = it.busy + todo) }
        val done = mutableListOf<String>()
        try {
            for (id in todo) {
                if (install(id, silent = true) == null) get(id)?.let { done += it.manifest.name }
                _store.update { it.copy(busy = it.busy - id) }
            }
        } finally {
            _store.update { it.copy(busy = it.busy - todo.toSet()) }
        }
        if (done.isNotEmpty()) _events.tryEmit(ConnectorEvent.InstalledMany(done))
        return done.size
    }

    /** Prüft den Katalog und aktualisiert alle installierten Konnektoren mit neuer Version. */
    suspend fun updateAll(): Int {
        refreshCatalog()
        val updates = _store.value.items.filter { it.updateAvailable }
        var count = 0
        for (u in updates) if (install(u.entry.id) == null) count++
        return count
    }

    /** Automatische Updates gemäß Einstellung (alle 6 Stunden, auf Wunsch nur im WLAN). */
    fun startAutoUpdates() = scope.launch {
        delay(20_000) // App-Start nicht ausbremsen
        while (true) {
            val s = settings.current()
            val due = System.currentTimeMillis() - s.lastConnectorCheckMs > AUTO_INTERVAL_MS
            val networkOk = when (s.connectorUpdateMode) {
                ConnectorUpdateMode.OFF -> false
                ConnectorUpdateMode.WIFI -> connectivity.currentlyOnline() && !connectivity.isMetered()
                ConnectorUpdateMode.ANY -> connectivity.currentlyOnline()
            }
            if (due && networkOk) updateAll()
            delay(30 * 60_000L)
        }
    }

    private suspend fun <T> busy(id: String, block: suspend () -> T): T {
        _store.update { it.copy(busy = it.busy + id) }
        try {
            return block()
        } finally {
            _store.update { it.copy(busy = it.busy - id) }
        }
    }

    private fun ConnectorManifest.toEntry() = StoreEntry(
        id = id, name = name, version = version, versionCode = versionCode, category = category, description = description,
        icon = icon, tags = tags, manifest = "", minAppVersionCode = minAppVersionCode, actions = actions.map { it.title },
    )

    companion object {
        const val AUTO_INTERVAL_MS = 6 * 60 * 60_000L
    }
}
