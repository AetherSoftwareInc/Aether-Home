package com.aether.home.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.aether.home.core.messaging.FileRequests
import com.aether.home.core.sync.Announcement
import com.aether.home.core.sync.DropItem
import com.aether.home.core.sync.DropKind
import com.aether.home.core.sync.DropLogic
import com.aether.home.core.sync.DropPayload
import com.aether.home.core.sync.LinkPing
import com.aether.home.core.sync.LinkedDeviceSettings
import com.aether.home.core.wakeword.WakeWordProfile
import com.aether.home.core.ai.DeviceMode
import com.aether.home.core.sync.LinkProtocol
import com.aether.home.data.SettingsRepository
import com.aether.home.media.SharedFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

/** Ein anderes Aether-Gerät im Heimnetz. */
/** [paired] = false: im WLAN gefunden, aber noch nicht verbunden (dann reicht ein Tipp auf „Verbinden“). */
data class LinkPeer(val name: String, val host: String, val port: Int, val mode: String = "", val settingsAllowed: Boolean = false, val paired: Boolean = true, val drop2: Boolean = false)

/** Etwas zum Senden (Fast Drop v2). */
sealed interface Outgoing {
    val label: String
    data class Text(val text: String) : Outgoing { override val label get() = text.take(60) }
    data class FileItem(val file: SharedFile) : Outgoing { override val label get() = file.name }
}

enum class TransferStatus { WAITING, SENDING, DONE, FAILED }

data class Transfer(val id: String, val label: String, val peer: String, val progress: Float, val status: TransferStatus, val error: String? = null, val v2: Boolean = false)

/** Ein Gerät möchte sich verbinden – am Dashboard bestätigen. */
data class PairPrompt(val name: String, val pin: String)

data class LinkUi(
    val enabled: Boolean = false,
    val running: Boolean = false,
    val port: Int = 0,
    val name: String = "",
    val peers: List<LinkPeer> = emptyList(),
    val searching: Boolean = false,
    val error: String? = null,
)

/** Eingehende Ereignisse für die Oberfläche/Sprachausgabe. */
sealed interface LinkEvent {
    data class Announce(val from: String, val text: String) : LinkEvent
    data class Audio(val from: String, val file: File) : LinkEvent
    data class Dropped(val item: DropItem) : LinkEvent
    data class PairAsked(val name: String) : LinkEvent
}

/**
 * Intercom & Aether Fast Drop zwischen zwei Aether-Geräten im Heimnetz – ohne Cloud.
 *
 *  - Server: ein ServerSocket mit kleinem HTTP-Parser (keine zusätzliche Bibliothek, ~0 RAM im Leerlauf,
 *    1 wartender Thread). Läuft nur, wenn „Lokale Kopplung“ eingeschaltet und ein Kopplungscode gesetzt ist.
 *  - Erkennung: NSD (mDNS) – Registrierung, solange der Server läuft; Suche nur auf Anforderung (max. 8 s).
 *  - Sicherheit: nur private IP-Adressen, HMAC-Signatur mit dem Kopplungscode, Größenlimits,
 *    Dateien landen ausschließlich in filesDir/drop/ (App-privat).
 */
class LocalLink(
    private val context: Context,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val dropDir get() = File(context.filesDir, "drop").apply { mkdirs() }
    private val indexFile get() = File(dropDir, "index.json")

    private val _ui = MutableStateFlow(LinkUi())
    val ui: StateFlow<LinkUi> = _ui.asStateFlow()

    private val _inbox = MutableStateFlow<List<DropItem>>(emptyList())
    val inbox: StateFlow<List<DropItem>> = _inbox.asStateFlow()

    private val _events = MutableSharedFlow<LinkEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<LinkEvent> = _events.asSharedFlow()

    @Volatile private var code = ""
    @Volatile private var deviceName = defaultName()
    @Volatile private var deviceMode = ""
    private var server: ServerSocket? = null
    private var serverJob: Job? = null
    private var registration: NsdManager.RegistrationListener? = null
    private val connections = Semaphore(4)
    private val serviceSuffix = UUID.randomUUID().toString().take(8)
    private val known = context.getSharedPreferences("aether_link_peers", Context.MODE_PRIVATE)
    private var keepAlive: Job? = null

    /** Fast Drop v2 aktiv? Handy: immer. Dashboard: nur mit installiertem Skill „Fast Drop v2“ (vom AppContainer gesetzt). */
    @Volatile var dropV2Active: () -> Boolean = { true }
    private val seenV2: MutableSet<String> = java.util.Collections.synchronizedSet(LinkedHashSet())
    private fun features(): List<String> = listOf("studio1", "studio2") + if (dropV2Active()) listOf(LinkProtocol.FEATURE_DROP2) else emptyList()

    private val _transfers = MutableStateFlow<List<Transfer>>(emptyList())
    /** Laufende und letzte Übertragungen (für die Fast-Drop-v2-Ansicht). */
    val transfers: StateFlow<List<Transfer>> = _transfers.asStateFlow()
    private val outgoing = java.util.concurrent.ConcurrentHashMap<String, Pair<String?, Outgoing>>()

    private fun setTransfer(t: Transfer) = _transfers.update { list -> (listOf(t) + list.filterNot { it.id == t.id }).take(30) }

    /**
     * Fast Drop v2: schickt mehrere Elemente nacheinander an [peerName] (null = bevorzugtes Gerät).
     * Jedes Element wird bestätigt (Prüfsumme), bei Abbruch bis zu 3× wiederholt; Geräte ohne v2 bekommen es per v1.
     */
    fun sendItems(peerName: String?, items: List<Outgoing>) {
        val ids = items.map { item ->
            val id = UUID.randomUUID().toString()
            outgoing[id] = peerName to item
            setTransfer(Transfer(id, item.label, peerName ?: "…", 0f, TransferStatus.WAITING))
            id
        }
        scope.launch(Dispatchers.IO) { ids.forEach { deliver(it) } }
    }

    fun retry(id: String) { if (outgoing.containsKey(id)) scope.launch(Dispatchers.IO) { deliver(id) } }

    fun clearFinished() = _transfers.update { list -> list.filter { it.status == TransferStatus.SENDING || it.status == TransferStatus.WAITING } }

    private suspend fun deliver(id: String) {
        val (peerName, item) = outgoing[id] ?: return
        var last = "nicht erreichbar"
        for (attempt in 1..3) {
            val peers = livePeers()
            val peer = peers.firstOrNull { it.name == peerName } ?: if (peerName == null) (peers.firstOrNull { it.mode == "STATIONARY" } ?: peers.firstOrNull()) else null
            if (peer == null) { last = if (peerName != null) "$peerName ist nicht erreichbar" else "kein Gerät gefunden"; kotlinx.coroutines.delay(1_500L * attempt); continue }
            setTransfer(Transfer(id, item.label, peer.name, 0f, TransferStatus.SENDING, v2 = peer.drop2))
            val ok = if (peer.drop2) sendV2(peer, id, item) else sendV1(peer, item)
            if (ok == null) {
                setTransfer(Transfer(id, item.label, peer.name, 1f, TransferStatus.DONE, v2 = peer.drop2))
                outgoing.remove(id)
                return
            }
            last = ok
            if (ok.contains("Kopplungscode")) break
            kotlinx.coroutines.delay(1_500L * attempt)
        }
        setTransfer(Transfer(id, item.label, peerName ?: "Gerät", 0f, TransferStatus.FAILED, error = last))
    }

    /** null = angekommen, sonst Fehlermeldung. */
    private suspend fun sendV1(peer: LinkPeer, item: Outgoing): String? = when (item) {
        is Outgoing.Text -> {
            val body = LinkProtocol.json.encodeToString(DropPayload.serializer(), DropPayload(deviceName, item.text.take(LinkProtocol.MAX_TEXT))).toByteArray()
            when (post(peer, LinkProtocol.PATH_DROP, emptyMap(), body, "application/json")?.first) { 200 -> null; 401 -> "Kopplungscode passt nicht"; else -> "Abbruch" }
        }
        is Outgoing.FileItem -> {
            val tmp = cacheCopy(item.file) ?: return "Datei nicht lesbar"
            try {
                when (postFile(peer, LinkProtocol.PATH_FILE, mapOf("name" to item.file.name, "mime" to item.file.mime), tmp, item.file.mime)) { 200 -> null; 401 -> "Kopplungscode passt nicht"; 413 -> "zu groß"; else -> "Abbruch" }
            } finally { tmp.delete() }
        }
    }

    private suspend fun sendV2(peer: LinkPeer, id: String, item: Outgoing): String? = withContext(Dispatchers.IO) {
        val tmp: File; val q: Map<String, String>; val mime: String
        when (item) {
            is Outgoing.Text -> {
                tmp = File.createTempFile("v2", ".txt", context.cacheDir).apply { writeText(item.text.take(LinkProtocol.MAX_TEXT)) }
                q = mapOf("id" to id, "kind" to "text"); mime = "text/plain"
            }
            is Outgoing.FileItem -> {
                tmp = cacheCopy(item.file) ?: return@withContext "Datei nicht lesbar"
                if (tmp.length() > LinkProtocol.MAX_FILE_BYTES) { tmp.delete(); return@withContext "zu groß (max. 25 MB)" }
                q = mapOf("id" to id, "kind" to "file", "name" to item.file.name, "mime" to item.file.mime); mime = item.file.mime
            }
        }
        try {
            val sha = tmp.inputStream().use { i ->
                val md = MessageDigest.getInstance("SHA-256"); val b = ByteArray(64 * 1024)
                while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) }
                hex(md.digest())
            }
            val (u, signed) = url(peer, LinkProtocol.PATH_V2_ITEM, q)
            runCatching {
                val c = (URL(u).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 4_000; readTimeout = 60_000; doOutput = true; useCaches = false
                    instanceFollowRedirects = false
                    setRequestProperty("Content-Type", mime)
                    headers(signed, sha).forEach { (k, v) -> setRequestProperty(k, v) }
                    setFixedLengthStreamingMode(tmp.length())
                }
                try {
                    val total = tmp.length().coerceAtLeast(1)
                    var sent = 0L; var lastShown = 0f
                    c.outputStream.use { o ->
                        tmp.inputStream().use { i ->
                            val b = ByteArray(64 * 1024)
                            while (true) {
                                val n = i.read(b); if (n < 0) break
                                o.write(b, 0, n); sent += n
                                val p = sent.toFloat() / total
                                if (p - lastShown > 0.04f) { lastShown = p; setTransfer(Transfer(id, item.label, peer.name, p, TransferStatus.SENDING, v2 = true)) }
                            }
                        }
                    }
                    val code = c.responseCode
                    val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                    when {
                        code == 200 && text.contains("\"sha\":\"$sha\"") -> null
                        code == 200 -> "Prüfsumme passt nicht"
                        code == 401 -> "Kopplungscode passt nicht"
                        code == 404 -> "Gegenstelle ohne v2"
                        else -> "Fehler $code"
                    }
                } finally { c.disconnect() }
            }.getOrElse { "Verbindung abgebrochen" }
        } finally { tmp.delete() }
    }

    private suspend fun cacheCopy(file: SharedFile): File? = withContext(Dispatchers.IO) {
        val f = File.createTempFile("send", ".part", context.cacheDir)
        val ok = runCatching { context.contentResolver.openInputStream(file.uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } } != null }.getOrDefault(false)
        if (!ok || f.length() == 0L) { f.delete(); null } else f
    }

    private val _pairPrompt = MutableStateFlow<PairPrompt?>(null)
    /** Offene Kopplungs-Anfrage (Dialog „… möchte sich verbinden“). */
    val pairPrompt: StateFlow<PairPrompt?> = _pairPrompt.asStateFlow()
    private var pairDecision: kotlinx.coroutines.CompletableDeferred<Boolean>? = null

    /** Antwort aufs Dialogfeld am Dashboard. */
    fun answerPair(allow: Boolean) { pairDecision?.complete(allow) }

    private suspend fun handlePair(out: OutputStream, req: Request) {
        val ask = runCatching { LinkProtocol.json.decodeFromString(com.aether.home.core.sync.PairRequest.serializer(), String(req.body ?: ByteArray(0))) }.getOrNull()
            ?: return respond(out, 400, "{\"error\":\"ungültig\"}")
        if (pairDecision?.isActive == true) return respond(out, 409, "{\"error\":\"Es läuft schon eine Anfrage\"}")
        val decision = kotlinx.coroutines.CompletableDeferred<Boolean>()
        pairDecision = decision
        _pairPrompt.value = PairPrompt(ask.name.take(40).ifBlank { "Ein Gerät" }, ask.pin.filter { it.isDigit() }.take(4))
        _events.tryEmit(LinkEvent.PairAsked(ask.name.take(40)))
        val allowed = kotlinx.coroutines.withTimeoutOrNull(45_000) { decision.await() } == true
        _pairPrompt.value = null
        pairDecision = null
        if (!allowed) return respond(out, 403, "{\"error\":\"abgelehnt\"}")
        var current = settings.current().linkCode
        if (!LinkProtocol.isValidCode(current)) { current = newCode(); settings.setLinkCode(current) }
        settings.setLinkEnabled(true)
        if (settings.current().deviceMode == DeviceMode.STATIONARY) settings.setLinkManage(true)
        respond(out, 200, LinkProtocol.json.encodeToString(com.aether.home.core.sync.PairResponse.serializer(), com.aether.home.core.sync.PairResponse(current, deviceName, deviceMode)))
    }

    private fun newCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        val rnd = java.security.SecureRandom()
        return (1..10).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }

    /**
     * Tap & Connect: fragt das Gerät, ob wir uns verbinden dürfen. Dort erscheint ein Dialog mit [pin];
     * nach „Erlauben“ übernehmen wir dessen Kopplungscode. Ergebnis: Meldung für die Oberfläche.
     */
    suspend fun connect(peer: LinkPeer, pin: String): String {
        val body = LinkProtocol.json.encodeToString(com.aether.home.core.sync.PairRequest.serializer(), com.aether.home.core.sync.PairRequest(deviceName, pin)).toByteArray()
        val r = postPlain(peer, LinkProtocol.PATH_PAIR, body, readTimeoutMs = 50_000) ?: return "${peer.name} ist nicht erreichbar."
        return when (r.first) {
            200 -> {
                val ok = runCatching { LinkProtocol.json.decodeFromString(com.aether.home.core.sync.PairResponse.serializer(), r.second) }.getOrNull()
                    ?: return "Unerwartete Antwort."
                settings.setLinkCode(ok.code)
                settings.setLinkEnabled(true)
                // kurz warten, bis der neue Code aktiv ist, dann Liste auffrischen
                kotlinx.coroutines.delay(600)
                discover()
                "Verbunden mit ${ok.name}."
            }
            403 -> "${peer.name} hat abgelehnt oder nicht rechtzeitig bestätigt."
            409 -> "Auf ${peer.name} wartet schon eine Anfrage."
            else -> "Verbinden hat nicht geklappt (${r.first})."
        }
    }

    private suspend fun hello(p: LinkPeer): LinkPeer? {
        val r = postPlain(p, LinkProtocol.PATH_HELLO, ByteArray(0), 4_000) ?: return null
        if (r.first != 200) return null
        val info = runCatching { LinkProtocol.json.decodeFromString(LinkPing.serializer(), r.second) }.getOrNull() ?: return null
        return p.copy(name = info.name, mode = info.mode.trim().uppercase(java.util.Locale.ROOT).ifEmpty { p.mode }, paired = false)
    }

    private suspend fun postPlain(p: LinkPeer, path: String, body: ByteArray, readTimeoutMs: Int): Pair<Int, String>? = withContext(Dispatchers.IO) {
        val (u, _) = url(p, path, emptyMap())
        runCatching {
            val c = (URL(u).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 4_000; readTimeout = readTimeoutMs; doOutput = true; useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty(LinkProtocol.HEADER_FROM, URLEncoder.encode(deviceName, "UTF-8"))
                setFixedLengthStreamingMode(body.size)
            }
            try {
                c.outputStream.use { it.write(body) }
                val code = c.responseCode
                code to ((if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText().take(4096) }.orEmpty())
            } finally { c.disconnect() }
        }.getOrNull()
    }

    /** Führt Fernbedienungs-Befehle auf dem Dashboard aus (vom AppContainer gesetzt). */
    @Volatile var remoteHandler: (suspend (com.aether.home.core.sync.RemoteRequest, String) -> com.aether.home.core.sync.RemoteState)? = null

    /** Fernbedienung: Befehl ans Dashboard schicken, aktuellen Zustand zurück (null = nicht erreichbar/freigegeben). */
    suspend fun remote(peer: LinkPeer, action: String, args: Map<String, String> = emptyMap()): com.aether.home.core.sync.RemoteState? {
        val body = LinkProtocol.json.encodeToString(com.aether.home.core.sync.RemoteRequest.serializer(), com.aether.home.core.sync.RemoteRequest(action, args)).toByteArray()
        val r = post(peer, LinkProtocol.PATH_REMOTE, emptyMap(), body, "application/json") ?: return null
        if (r.first != 200) return null
        return runCatching { LinkProtocol.json.decodeFromString(com.aether.home.core.sync.RemoteState.serializer(), r.second) }.getOrNull()
    }

    fun start() {
        scope.launch(Dispatchers.IO) { _inbox.value = loadIndex() }
        scope.launch {
            settings.settings
                .map { Triple(it.linkEnabled && LinkProtocol.isValidCode(it.linkCode), it.linkCode, it.linkName.ifBlank { defaultName() }) to (it.deviceMode?.name ?: "") }
                .distinctUntilChanged()
                .collect { (cfg, mode) ->
                    val (on, c, name) = cfg
                    code = c
                    deviceMode = mode
                    val renamed = name != deviceName
                    deviceName = name
                    _ui.update { it.copy(enabled = on, name = name) }
                    // Der Empfänger läuft immer, damit andere Geräte uns zum Verbinden finden (Tap & Connect).
                    // Ohne Kopplung beantwortet er nur „Wer bist du?“ und Kopplungs-Anfragen, die hier bestätigt werden müssen.
                    if (server == null || renamed) { stopServer(); startServer() }
                    keepAlive?.cancel()
                    keepAlive = if (on) scope.launch { keepPeersFresh() } else null
                }
        }
    }

    private fun defaultName(): String = (Build.MODEL ?: "Aether").let { if (it.startsWith("SM-")) "Galaxy ${it.removePrefix("SM-")}" else it }

    // ─────────────────────────────── Server ───────────────────────────────

    private fun startServer() {
        // Fester Port, damit die Gegenstelle uns nach einem Neustart unter derselben Adresse wiederfindet.
        val socket = (runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(FIXED_PORT)) } }.getOrNull()
            ?: runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(0)) } }.getOrNull())
            ?: run {
                _ui.update { s -> s.copy(running = false, error = "Server konnte nicht starten") }
                return
            }
        server = socket
        _ui.update { it.copy(running = true, port = socket.localPort, error = null) }
        register(socket.localPort)
        serverJob = scope.launch(Dispatchers.IO) {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch { connections.withPermit { runCatching { handle(client) }; runCatching { client.close() } } }
            }
        }
    }

    private fun stopServer() {
        unregister()
        runCatching { server?.close() }
        server = null
        serverJob?.cancel()
        serverJob = null
        _ui.update { it.copy(running = false, port = 0) }
    }

    var studioHandler: (suspend (String, ByteArray, Map<String, String>) -> String)? = null

    private class Request(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: ByteArray?, val bodyFile: File?, val bodySha: String)

    private suspend fun handle(client: Socket) {
        client.soTimeout = 15_000
        val remote = client.inetAddress?.hostAddress.orEmpty()
        val out = client.getOutputStream()
        if (!LinkProtocol.isPrivateAddress(remote)) return respond(out, 403, "{\"error\":\"nur Heimnetz\"}")
        val input = BufferedInputStream(client.getInputStream())
        val parsed: Request? = try {
            readRequest(input)
        } catch (e: SizeException) {
            return respond(out, 413, "{\"error\":\"zu groß\"}")
        } catch (e: Exception) {
            return respond(out, 400, "{\"error\":\"ungültig\"}")
        }
        val req = parsed ?: return respond(out, 400, "{\"error\":\"ungültig\"}")
        try {
            when (req.path) {
                LinkProtocol.PATH_HELLO -> return respond(out, 200, LinkProtocol.json.encodeToString(LinkPing.serializer(), LinkPing(deviceName, deviceMode)))
                LinkProtocol.PATH_PAIR -> return handlePair(out, req)
            }
            if (!_ui.value.enabled) return respond(out, 401, "{\"error\":\"nicht gekoppelt\"}")
            val pairingCode = code
            val ok = LinkProtocol.verify(pairingCode, req.headers[LinkProtocol.HEADER_TIME.lowercase()], req.headers[LinkProtocol.HEADER_SIG.lowercase()], req.path + rawQuery(req.query), req.bodySha, System.currentTimeMillis())
            if (!ok) return respond(out, 401, "{\"error\":\"Kopplungscode passt nicht\"}")
            val from = req.headers[LinkProtocol.HEADER_FROM.lowercase()]?.let { URLDecoder.decode(it, "UTF-8") }?.take(40) ?: "Aether"
            if (req.path.startsWith("/v1/studio")) {
                val current = settings.current()
                if (!current.linkManage || current.deviceMode != DeviceMode.STATIONARY || current.linkCode != pairingCode) {
                    return respond(out, 403, """{"error":"Geräteverwaltung nicht freigegeben"}""")
                }
                val handler = studioHandler ?: return respond(out, 404, """{"error":"Studio fehlt"}""")
                return respond(out, 200, handler(req.path, req.body ?: ByteArray(0), req.query))
            }
            when (req.path) {
                LinkProtocol.PATH_PING -> {
                    val current = settings.current()
                    val allowed = current.linkManage && current.deviceMode == DeviceMode.STATIONARY
                    respond(out, 200, LinkProtocol.json.encodeToString(LinkPing.serializer(), LinkPing(deviceName, deviceMode, settingsAllowed = allowed, features = features())))
                }
                LinkProtocol.PATH_DEVICE_SETTINGS -> {
                    val current = settings.current()
                    if (!current.linkEnabled || !current.linkManage || current.deviceMode != DeviceMode.STATIONARY || current.linkCode != pairingCode) {
                        return respond(out, 403, """{"error":"Geräteverwaltung nicht freigegeben"}""")
                    }
                    val body = req.body ?: ByteArray(0)
                    if (body.isNotEmpty()) {
                        val change = LinkProtocol.json.decodeFromString(LinkedDeviceSettings.serializer(), body.toString(Charsets.UTF_8))
                        if (!settings.applyLinkedDeviceSettings(change, pairingCode)) {
                            return respond(out, 400, """{"error":"Einstellungen konnten nicht übernommen werden"}""")
                        }
                    }
                    val saved = settings.current()
                    val result = LinkedDeviceSettings(
                        WakeWordProfile.decode(saved.wakeWordProfile).wakeWord,
                        saved.wakeSensitivity, saved.micSource.name, saved.speakReplies,
                    )
                    respond(out, 200, LinkProtocol.json.encodeToString(LinkedDeviceSettings.serializer(), result))
                }
                LinkProtocol.PATH_REMOTE -> {
                    val current = settings.current()
                    val handler = remoteHandler
                    if (handler == null || !current.linkEnabled || !current.linkManage || current.deviceMode != DeviceMode.STATIONARY || current.linkCode != pairingCode) {
                        return respond(out, 403, """{"error":"Fernbedienung nicht freigegeben"}""")
                    }
                    val r = LinkProtocol.json.decodeFromString(com.aether.home.core.sync.RemoteRequest.serializer(), String(req.body ?: ByteArray(0)))
                    val state = handler(r, from)
                    respond(out, 200, LinkProtocol.json.encodeToString(com.aether.home.core.sync.RemoteState.serializer(), state))
                }
                LinkProtocol.PATH_ANNOUNCE -> {
                    val a = LinkProtocol.json.decodeFromString(Announcement.serializer(), String(req.body ?: ByteArray(0)))
                    _events.tryEmit(LinkEvent.Announce(from, a.text.take(LinkProtocol.MAX_TEXT)))
                    respond(out, 200, "{\"ok\":true}")
                }
                LinkProtocol.PATH_V2_ITEM -> {
                    if (!dropV2Active()) return respond(out, 404, "{\"error\":\"v2 aus\"}")
                    val id = req.query["id"]?.filter { it.isLetterOrDigit() || it == '-' }?.take(40)?.ifBlank { null } ?: return respond(out, 400, "{\"error\":\"id\"}")
                    // Schon da (Wiederholung nach Abbruch)? Dann nur bestätigen.
                    if (!seenV2.add(id)) return respond(out, 200, """{"ok":true,"id":"$id","sha":"${req.bodySha}","duplicate":true}""")
                    if (seenV2.size > 300) seenV2.remove(seenV2.first())
                    val short = id.take(8)
                    if (req.query["kind"] == "text") {
                        val text = String(req.body ?: ByteArray(0), Charsets.UTF_8).take(LinkProtocol.MAX_TEXT)
                        val item = DropItem(short, DropLogic.kindOf(text), from, text = text, receivedAt = System.currentTimeMillis())
                        addToInbox(item); copyToClipboard(text); _events.tryEmit(LinkEvent.Dropped(item))
                    } else {
                        val tmp = req.bodyFile ?: return respond(out, 400, "{\"error\":\"leer\"}")
                        val name = LinkProtocol.safeFileName(req.query["name"] ?: "datei")
                        val target = File(dropDir, "${short}_$name")
                        if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
                        val mime = req.query["mime"]?.takeIf { it.matches(Regex("^[\\w.+-]+/[\\w.+-]+$")) } ?: FileRequests.mimeForName(name)
                        val item = DropItem(short, DropKind.FILE, from, fileName = target.name, mime = mime, size = target.length(), receivedAt = System.currentTimeMillis())
                        addToInbox(item); _events.tryEmit(LinkEvent.Dropped(item))
                    }
                    respond(out, 200, """{"ok":true,"id":"$id","sha":"${req.bodySha}"}""")
                }
                LinkProtocol.PATH_DROP -> {
                    val d = LinkProtocol.json.decodeFromString(DropPayload.serializer(), String(req.body ?: ByteArray(0)))
                    val text = d.text.take(LinkProtocol.MAX_TEXT)
                    val item = DropItem(UUID.randomUUID().toString().take(8), DropLogic.kindOf(text), from, text = text, receivedAt = System.currentTimeMillis())
                    addToInbox(item)
                    copyToClipboard(text)
                    _events.tryEmit(LinkEvent.Dropped(item))
                    respond(out, 200, "{\"ok\":true}")
                }
                LinkProtocol.PATH_FILE, LinkProtocol.PATH_AUDIO -> {
                    val tmp = req.bodyFile ?: return respond(out, 400, "{\"error\":\"leer\"}")
                    val audio = req.path == LinkProtocol.PATH_AUDIO
                    val name = LinkProtocol.safeFileName(req.query["name"] ?: if (audio) "durchsage.m4a" else "datei")
                    val id = UUID.randomUUID().toString().take(8)
                    val target = File(dropDir, "${id}_$name")
                    if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
                    val mime = req.query["mime"]?.takeIf { it.matches(Regex("^[\\w.+-]+/[\\w.+-]+$")) } ?: FileRequests.mimeForName(name)
                    if (audio) {
                        _events.tryEmit(LinkEvent.Audio(from, target))
                    } else {
                        val item = DropItem(id, DropKind.FILE, from, fileName = target.name, mime = mime, size = target.length(), receivedAt = System.currentTimeMillis())
                        addToInbox(item)
                        _events.tryEmit(LinkEvent.Dropped(item))
                    }
                    respond(out, 200, "{\"ok\":true}")
                }
                else -> respond(out, 404, "{\"error\":\"unbekannt\"}")
            }
        } catch (e: Exception) {
            respond(out, 400, "{\"error\":\"ungültige Daten\"}")
        } finally {
            req.bodyFile?.takeIf { it.exists() && it.parentFile == context.cacheDir }?.delete()
        }
    }

    private class SizeException : Exception()

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 4096) throw SizeException()
        }
    }

    private fun readRequest(input: InputStream): Request? {
        val first = readLine(input) ?: return null
        val parts = first.split(' ')
        if (parts.size < 2) return null
        val method = parts[0]
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { it.contains('=') }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            if (headers.size > 40) throw SizeException()
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val len = headers["content-length"]?.toLongOrNull() ?: 0L
        val limit = when (path) {
            LinkProtocol.PATH_FILE, LinkProtocol.PATH_V2_ITEM -> LinkProtocol.MAX_FILE_BYTES
            "/v1/studio-asset" -> 12L * 1024 * 1024
            LinkProtocol.PATH_AUDIO -> LinkProtocol.MAX_AUDIO_BYTES
            else -> 16_384L
        }
        if (len < 0 || len > limit) throw SizeException()
        val md = MessageDigest.getInstance("SHA-256")
        return if (path == LinkProtocol.PATH_FILE || path == LinkProtocol.PATH_AUDIO || (path == LinkProtocol.PATH_V2_ITEM && query["kind"] != "text")) {
            // Große Inhalte direkt auf den Datenträger (App-Cache) – nie komplett in den RAM.
            val tmp = File.createTempFile("drop", ".part", context.cacheDir)
            tmp.outputStream().use { o -> copyExact(input, o, len, md) }
            Request(method, path, query, headers, null, tmp, hex(md.digest()))
        } else {
            val buf = ByteArrayOutputStream(len.toInt())
            copyExact(input, buf, len, md)
            Request(method, path, query, headers, buf.toByteArray(), null, hex(md.digest()))
        }
    }

    private fun copyExact(input: InputStream, out: OutputStream, len: Long, md: MessageDigest) {
        val buf = ByteArray(16 * 1024)
        var left = len
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) throw java.io.EOFException()
            out.write(buf, 0, n)
            md.update(buf, 0, n)
            left -= n
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    private fun rawQuery(q: Map<String, String>): String =
        if (q.isEmpty()) "" else "?" + q.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }

    private fun respond(out: OutputStream, code: Int, json: String) {
        val body = json.toByteArray()
        val head = "HTTP/1.1 $code ${if (code == 200) "OK" else "Error"}\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        runCatching { out.write(head.toByteArray()); out.write(body); out.flush() }
    }

    // ─────────────────────────────── NSD ───────────────────────────────

    private fun register(listenPort: Int) {
        val info = NsdServiceInfo()
        info.serviceName = "Aether ${deviceName.take(42)} $serviceSuffix"
        info.serviceType = LinkProtocol.SERVICE_TYPE
        info.port = listenPort
        info.setAttribute("mode", deviceMode)
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) { _ui.update { it.copy(error = "Im Heimnetz nicht sichtbar (Fehler $e)") } }
            override fun onServiceUnregistered(i: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) = Unit
        }
        registration = l
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }
    }

    private fun unregister() {
        registration?.let { l -> runCatching { nsd.unregisterService(l) } }
        registration = null
    }

    /** Sucht andere Aether-Geräte (höchstens [timeoutMs]). Eigene Instanz wird herausgefiltert. */
    suspend fun discover(timeoutMs: Long = 6_000): List<LinkPeer> {
        _ui.update { it.copy(searching = true) }
        val found = java.util.concurrent.ConcurrentHashMap<String, LinkPeer>()
        val resolveLock = Semaphore(1)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) = Unit
            override fun onDiscoveryStopped(t: String) = Unit
            override fun onStartDiscoveryFailed(t: String, e: Int) = Unit
            override fun onStopDiscoveryFailed(t: String, e: Int) = Unit
            override fun onServiceLost(i: NsdServiceInfo) = Unit
            override fun onServiceFound(i: NsdServiceInfo) {
                if (i.serviceName.endsWith(" $serviceSuffix")) return
                scope.launch(Dispatchers.IO) {
                    resolveLock.withPermit {
                        // resolveService erlaubt nur eine Auflösung gleichzeitig
                        val done = kotlinx.coroutines.CompletableDeferred<NsdServiceInfo?>()
                        @Suppress("DEPRECATION")
                        runCatching {
                            nsd.resolveService(i, object : NsdManager.ResolveListener {
                                override fun onResolveFailed(s: NsdServiceInfo, e: Int) { done.complete(null) }
                                override fun onServiceResolved(s: NsdServiceInfo) { done.complete(s) }
                            })
                        }.onFailure { done.complete(null) }
                        val r = kotlinx.coroutines.withTimeoutOrNull(3_000) { done.await() } ?: return@withPermit
                        @Suppress("DEPRECATION")
                        val addresses = if (Build.VERSION.SDK_INT >= 34) r.hostAddresses else listOfNotNull(r.host)
                        val host = addresses.sortedBy { it !is java.net.Inet4Address }
                            .mapNotNull { it.hostAddress }
                            .firstOrNull(LinkProtocol::isPrivateAddress) ?: return@withPermit
                        if (r.port == _ui.value.port && isOwnAddress(host)) return@withPermit
                        val name = r.serviceName.removePrefix("Aether ").ifBlank { host }
                        val mode = r.attributes["mode"]?.decodeToString()?.trim()?.uppercase(java.util.Locale.ROOT).orEmpty()
                        found["$host:${r.port}"] = LinkPeer(name, host, r.port, mode = mode)
                    }
                }
            }
        }
        // Samsung & Co. filtern Multicast (mDNS) im Energiesparmodus – während der Suche durchlassen.
        val lock = runCatching {
            context.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                .createMulticastLock("aether-link").apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        try {
            runCatching { nsd.discoverServices(LinkProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onFailure { _ui.update { s -> s.copy(searching = false, error = "Suche nicht möglich: ${it.message}") }; return emptyList() }
            kotlinx.coroutines.delay(timeoutMs)
            runCatching { nsd.stopServiceDiscovery(listener) }
        } finally {
            runCatching { lock?.release() }
        }
        // Zuletzt bekannte Geräte direkt anfragen – mDNS ist im WLAN oft unzuverlässig.
        remembered().forEach { p -> found.putIfAbsent("${p.host}:${p.port}", p) }
        // Erreichbarkeit + Name/Modus bestätigen (Ping mit Signatur = gleicher Kopplungscode).
        val all = found.values.toList()
        val paired = if (_ui.value.enabled) pingAll(all) else emptyList()
        val rest = all.filter { f -> paired.none { it.host == f.host } }
        val unpaired = kotlinx.coroutines.coroutineScope { rest.map { async { hello(it) } }.mapNotNull { it.await() } }
        val peers = paired + unpaired
        _ui.update { it.copy(peers = peers, searching = false) }
        remember(paired)
        return peers
    }

    private suspend fun pingAll(list: List<LinkPeer>): List<LinkPeer> = kotlinx.coroutines.coroutineScope {
        list.map { p -> async { ping(p) } }.mapNotNull { it.await() }.distinctBy { it.name + it.host }
    }

    private fun remembered(): List<LinkPeer> = known.all.values.mapNotNull { v ->
        (v as? String)?.split('|')?.takeIf { it.size >= 3 }?.let { LinkPeer(it[2], it[0], it[1].toIntOrNull() ?: return@let null, it.getOrElse(3) { "" }) }
    }.filterNot { isOwnAddress(it.host) }

    private fun remember(peers: List<LinkPeer>) {
        if (peers.isEmpty()) return
        known.edit().apply { peers.forEach { p -> putString(p.name, "${p.host}|${p.port}|${p.name}|${p.mode}") } }.apply()
    }

    /**
     * Erreichbare Geräte: erst die bekannten kurz anpingen (schnell, kein mDNS nötig),
     * nur wenn keins antwortet, neu im WLAN suchen.
     */
    suspend fun livePeers(): List<LinkPeer> {
        if (!_ui.value.enabled) return discover().filter { it.paired }
        val cached = (_ui.value.peers.filter { it.paired } + remembered()).distinctBy { "${it.host}:${it.port}" }
        val alive = if (cached.isEmpty()) emptyList() else pingAll(cached)
        if (alive.isNotEmpty()) {
            _ui.update { it.copy(peers = alive) }
            remember(alive)
            return alive
        }
        return discover().filter { it.paired }
    }

    /** Hält die Geräteliste frisch, solange die Kopplung an ist (Ping jede Minute, Suche alle 5 Min. wenn leer). */
    private suspend fun keepPeersFresh() {
        var round = 0
        while (true) {
            kotlinx.coroutines.delay(60_000)
            round++
            val cached = (_ui.value.peers.filter { it.paired } + remembered()).distinctBy { "${it.host}:${it.port}" }
            val alive = if (cached.isEmpty()) emptyList() else pingAll(cached)
            if (alive.isNotEmpty()) { _ui.update { it.copy(peers = alive) }; remember(alive) }
            else if (round % 5 == 0) discover()
            else _ui.update { it.copy(peers = emptyList()) }
        }
    }

    private fun isOwnAddress(host: String): Boolean = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.any { it.hostAddress == host }
    }.getOrDefault(false)

    private suspend fun ping(p: LinkPeer): LinkPeer? {
        val r = post(p, LinkProtocol.PATH_PING, emptyMap(), ByteArray(0), "application/json") ?: return null
        if (r.first != 200) return null
        val info = runCatching { LinkProtocol.json.decodeFromString(LinkPing.serializer(), r.second) }.getOrNull() ?: return null
        return p.copy(name = info.name, mode = info.mode.trim().uppercase(java.util.Locale.ROOT).ifEmpty { p.mode }, settingsAllowed = info.settingsAllowed, drop2 = LinkProtocol.FEATURE_DROP2 in info.features)
    }

    // ─────────────────────────────── Client ───────────────────────────────

    /** Ziel: bevorzugt das stationäre Gerät; sonst das erste gefundene. */
    suspend fun target(): LinkPeer? {
        val peers = livePeers()
        return peers.firstOrNull { it.mode == "STATIONARY" } ?: peers.firstOrNull()
    }

    suspend fun studioRequest(peer: LinkPeer, path: String, body: String = ""): Result<String> {
        if (!_ui.value.enabled || !peer.settingsAllowed) return Result.failure(IllegalStateException("Geräteverwaltung fehlt."))
        val response = post(peer, path, emptyMap(), body.encodeToByteArray(), "application/json", responseLimit = 1024 * 1024)
            ?: return Result.failure(IllegalStateException("Home ist nicht erreichbar."))
        return if (response.first == 200) Result.success(response.second)
        else Result.failure(IllegalStateException("Home meldet Fehler ${response.first}."))
    }

    suspend fun uploadStudioPhoto(peer: LinkPeer, bytes: ByteArray): String {
        check(_ui.value.enabled && peer.settingsAllowed) { "Geräteverwaltung fehlt." }
        val name = LinkProtocol.sha256Hex(bytes) + ".jpg"
        val response = post(peer, "/v1/studio-asset", mapOf("name" to name), bytes, "image/jpeg")
        check(response?.first == 200 && response.second.contains("\"ok\":true")) { "Foto konnte nicht übertragen werden." }
        return name
    }

    suspend fun deviceSettings(peer: LinkPeer, change: LinkedDeviceSettings? = null): LinkedDeviceSettings? {
        if (!_ui.value.enabled || !peer.settingsAllowed) return null
        val body = change?.let { LinkProtocol.json.encodeToString(LinkedDeviceSettings.serializer(), it).toByteArray() } ?: ByteArray(0)
        val response = post(peer, LinkProtocol.PATH_DEVICE_SETTINGS, emptyMap(), body, "application/json") ?: return null
        if (response.first != 200) return null
        return runCatching { LinkProtocol.json.decodeFromString(LinkedDeviceSettings.serializer(), response.second) }.getOrNull()
    }

    suspend fun announce(text: String): String {
        if (!_ui.value.enabled) return "Die lokale Kopplung ist aus (Einstellungen → Intercom & Aether Fast Drop)."
        val peers = livePeers()
        if (peers.isEmpty()) return "Ich finde kein anderes Aether-Gerät im WLAN."
        val body = LinkProtocol.json.encodeToString(Announcement.serializer(), Announcement(deviceName, text.take(LinkProtocol.MAX_TEXT))).toByteArray()
        val ok = peers.count { post(it, LinkProtocol.PATH_ANNOUNCE, emptyMap(), body, "application/json")?.first == 200 }
        return if (ok > 0) "Durchsage an ${peers.filterIndexed { i, _ -> i < ok }.joinToString { it.name }} gesendet." else "Die Durchsage kam nicht an – stimmt der Kopplungscode?"
    }

    suspend fun sendText(text: String): String {
        val peer = target() ?: return noPeer()
        val body = LinkProtocol.json.encodeToString(DropPayload.serializer(), DropPayload(deviceName, text.take(LinkProtocol.MAX_TEXT))).toByteArray()
        return when (post(peer, LinkProtocol.PATH_DROP, emptyMap(), body, "application/json")?.first) {
            200 -> "An ${peer.name} geschickt."
            401 -> "${peer.name} lehnt ab – der Kopplungscode stimmt nicht überein."
            else -> "${peer.name} ist gerade nicht erreichbar."
        }
    }

    suspend fun sendFile(file: SharedFile): String {
        val peer = target() ?: return noPeer()
        if (file.size > LinkProtocol.MAX_FILE_BYTES) return "Die Datei ist zu groß (max. 25 MB)."
        // Inhalt einmal in den Cache kopieren (Hash für die Signatur), dann streamen.
        val tmp = withContext(Dispatchers.IO) {
            val f = File.createTempFile("send", ".part", context.cacheDir)
            runCatching { context.contentResolver.openInputStream(file.uri)?.use { i -> f.outputStream().use { o -> i.copyTo(o) } } }
            f
        }
        try {
            if (tmp.length() == 0L || tmp.length() > LinkProtocol.MAX_FILE_BYTES) return "Die Datei konnte nicht gelesen werden oder ist zu groß."
            val q = mapOf("name" to file.name, "mime" to file.mime)
            return when (postFile(peer, LinkProtocol.PATH_FILE, q, tmp, file.mime)) {
                200 -> "„${file.name}“ an ${peer.name} geschickt."
                401 -> "${peer.name} lehnt ab – der Kopplungscode stimmt nicht überein."
                413 -> "Die Datei ist zu groß."
                else -> "${peer.name} ist gerade nicht erreichbar."
            }
        } finally {
            tmp.delete()
        }
    }

    suspend fun sendAudio(file: File): String {
        if (!_ui.value.enabled) return "Die lokale Kopplung ist aus (Einstellungen → Intercom & Aether Fast Drop)."
        val peers = livePeers()
        if (peers.isEmpty()) return noPeer()
        val ok = peers.count { postFile(it, LinkProtocol.PATH_AUDIO, mapOf("name" to "durchsage.m4a", "mime" to "audio/mp4"), file, "audio/mp4") == 200 }
        return if (ok > 0) "Sprach-Durchsage gesendet." else "Die Durchsage kam nicht an."
    }

    private fun noPeer() = if (!_ui.value.enabled) "Die lokale Kopplung ist aus (Einstellungen → Intercom & Aether Fast Drop)." else "Ich finde kein anderes Aether-Gerät im WLAN."

    private fun headers(path: String, sha: String): Map<String, String> {
        val t = System.currentTimeMillis()
        return mapOf(
            LinkProtocol.HEADER_TIME to t.toString(),
            LinkProtocol.HEADER_SIG to LinkProtocol.sign(code, t, path, sha),
            LinkProtocol.HEADER_FROM to URLEncoder.encode(deviceName, "UTF-8"),
        )
    }

    private fun url(p: LinkPeer, path: String, q: Map<String, String>): Pair<String, String> {
        val raw = rawQuery(q)
        val enc = if (q.isEmpty()) "" else "?" + q.entries.sortedBy { it.key }.joinToString("&") { "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val host = if (p.host.contains(':')) "[${p.host}]" else p.host
        return "http://$host:${p.port}$path$enc" to (path + raw)
    }

    private suspend fun post(p: LinkPeer, path: String, q: Map<String, String>, body: ByteArray, mime: String, responseLimit: Int = 4096): Pair<Int, String>? = withContext(Dispatchers.IO) {
        val (u, signed) = url(p, path, q)
        runCatching {
            val c = (URL(u).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 4_000; readTimeout = 8_000; doOutput = true; useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", mime)
                headers(signed, LinkProtocol.sha256Hex(body)).forEach { (k, v) -> setRequestProperty(k, v) }
                setFixedLengthStreamingMode(body.size)
            }
            try {
                c.outputStream.use { it.write(body) }
                val code = c.responseCode
                val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText().take(responseLimit) }.orEmpty()
                code to text
            } finally { c.disconnect() }
        }.getOrNull()
    }

    private suspend fun postFile(p: LinkPeer, path: String, q: Map<String, String>, file: File, mime: String): Int? = withContext(Dispatchers.IO) {
        val (u, signed) = url(p, path, q)
        val sha = file.inputStream().use { i ->
            val md = MessageDigest.getInstance("SHA-256"); val b = ByteArray(16 * 1024)
            while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) }
            hex(md.digest())
        }
        runCatching {
            val c = (URL(u).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 4_000; readTimeout = 60_000; doOutput = true; useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", mime)
                headers(signed, sha).forEach { (k, v) -> setRequestProperty(k, v) }
                setFixedLengthStreamingMode(file.length())
            }
            try {
                c.outputStream.use { o -> file.inputStream().use { it.copyTo(o) } }
                c.responseCode
            } finally { c.disconnect() }
        }.getOrNull()
    }

    // ─────────────────────────────── Posteingang ───────────────────────────────

    private fun addToInbox(item: DropItem) {
        val (keep, drop) = DropLogic.trim(listOf(item) + _inbox.value)
        drop.filter { it.fileName.isNotEmpty() }.forEach { File(dropDir, it.fileName).delete() }
        _inbox.value = keep
        saveIndex(keep)
    }

    fun remove(id: String) {
        val item = _inbox.value.firstOrNull { it.id == id } ?: return
        if (item.fileName.isNotEmpty()) File(dropDir, item.fileName).delete()
        _inbox.value = _inbox.value.filterNot { it.id == id }
        saveIndex(_inbox.value)
    }

    fun clearInbox() {
        dropDir.listFiles()?.forEach { it.delete() }
        _inbox.value = emptyList()
    }

    fun fileOf(item: DropItem): File? = item.fileName.takeIf { it.isNotEmpty() }?.let { File(dropDir, it) }?.takeIf { it.exists() }

    /** Neueste empfangene Datei passender Art (für „schick das Bild an …“). */
    fun latestFile(kindMatches: (String) -> Boolean): Pair<DropItem, File>? =
        _inbox.value.filter { it.kind == DropKind.FILE && kindMatches(it.mime) }.firstNotNullOfOrNull { i -> fileOf(i)?.let { i to it } }

    private fun copyToClipboard(text: String) {
        scope.launch(Dispatchers.Main) {
            runCatching { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Aether Fast Drop", text)) }
        }
    }

    private val listSer = ListSerializer(DropItem.serializer())

    private fun loadIndex(): List<DropItem> = runCatching {
        LinkProtocol.json.decodeFromString(listSer, indexFile.readText())
    }.getOrDefault(emptyList())

    private fun saveIndex(list: List<DropItem>) {
        scope.launch(Dispatchers.IO) { runCatching { indexFile.writeText(LinkProtocol.json.encodeToString(listSer, list)) } }
    }
}

private const val FIXED_PORT = 47820
