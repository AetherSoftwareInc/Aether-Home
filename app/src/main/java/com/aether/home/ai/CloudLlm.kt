package com.aether.home.ai

import android.util.Log
import com.aether.home.BuildConfig
import com.aether.home.core.cloud.AiRouter
import com.aether.home.core.cloud.CloudErrors
import com.aether.home.core.cloud.CloudFailure
import com.aether.home.core.cloud.CloudHealth
import com.aether.home.core.cloud.CloudMessage
import com.aether.home.core.cloud.RouteDecision
import com.aether.home.core.cloud.RouteInput
import com.aether.home.core.cloud.CloudApi
import com.aether.home.core.cloud.CloudProvider
import com.aether.home.data.AppSettings
import com.aether.home.data.SettingsRepository
import com.aether.home.data.network.ConnectivityMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/** Fehler der Cloud-Anfrage – der Aufrufer fällt dann auf das lokale Modell zurück. */
class CloudException(val failure: CloudFailure, message: String) : IOException(message)

/** Was die Oberfläche über die KI-Route anzeigt. */
data class CloudUi(
    val decision: RouteDecision? = null,
    val lastError: String? = null,
    val lastModel: String? = null,
    val active: Boolean = false,
)

/**
 * Cloud-KI (Groq, xAI Grok oder Google Gemini – alle OpenAI-kompatibel) mit Token-Streaming.
 *  - Kein SDK, kein OkHttp: eine HttpURLConnection, Zeilen werden direkt gelesen (kaum RAM).
 *  - Fehler/Rate-Limit pausieren die Cloud kurz ([CloudHealth]); sobald wieder Netz da ist, geht es zurück zur Cloud.
 *  - Lehnt der Server ein Modell ab, probiert Aether die nächsten aus der Fallback-Liste und merkt sich das funktionierende.
 */
class CloudLlm(
    private val settings: SettingsRepository,
    private val connectivity: ConnectivityMonitor,
    private val scope: CoroutineScope,
) {
    val health = CloudHealth()

    private val _ui = MutableStateFlow(CloudUi())
    val ui: StateFlow<CloudUi> = _ui.asStateFlow()

    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var cancelled = false
    @Volatile private var workingText: String? = null
    @Volatile private var workingVision: String? = null

    /** true, solange Cloud laut Einstellungen und Netz bevorzugt wird (für das Entladen des lokalen Modells). */
    val preferred: Flow<Boolean> = combine(settings.settings, connectivity.isOnline) { s, online ->
        s.cloudAiEnabled && CloudApi.looksLikeKey(s.cloudApiKey) && !s.privacyMode && !s.aiLocalOnly && online
    }.distinctUntilChanged()

    fun start() {
        scope.launch {
            settings.seedCloudKeys(
                mapOf(
                    CloudProvider.GROQ to BuildConfig.GROQ_DEFAULT_KEY,
                    CloudProvider.XAI to BuildConfig.XAI_DEFAULT_KEY,
                    CloudProvider.GOOGLE to BuildConfig.GOOGLE_DEFAULT_KEY,
                ),
            )
        }
        // Netz zurück → Pause aufheben, sofort wieder Cloud.
        scope.launch {
            var wasOnline = connectivity.currentlyOnline()
            connectivity.isOnline.collect { online ->
                if (online && !wasOnline) health.onNetworkBack()
                wasOnline = online
            }
        }
        // Neuer Key / neues Modell → Fehlerzustand zurücksetzen.
        scope.launch {
            settings.settings.map { listOf(it.cloudProvider.id, it.cloudApiKey, it.cloudModel, it.cloudVisionModel) }.distinctUntilChanged().collect {
                health.reset(); workingText = null; workingVision = null
                _ui.value = _ui.value.copy(lastError = null)
            }
        }
    }

    /** Route für die nächste Anfrage: Cloud zuerst, lokal nur als Ausweichlösung. */
    suspend fun decide(localAvailable: Boolean, s: AppSettings? = null): RouteDecision {
        val st = s ?: settings.current()
        val d = AiRouter.decide(
            RouteInput(
                cloudEnabled = st.cloudAiEnabled,
                hasKey = CloudApi.looksLikeKey(st.cloudApiKey),
                online = connectivity.currentlyOnline(),
                privacy = st.privacyMode,
                localOnly = st.aiLocalOnly,
                cloudBlocked = health.blocked(),
                localAvailable = localAvailable,
            ),
        )
        if (_ui.value.decision != d) {
            Log.d(TAG, "Anbieter=${st.cloudProvider.id}, Route=${d.route}, Grund=${d.reason}")
        }
        _ui.value = _ui.value.copy(decision = d)
        return d
    }

    /** Darf überhaupt ein Bild/Text das Gerät verlassen (ohne Fehler-Pausen)? */
    suspend fun cloudAllowed(): Boolean = decide(localAvailable = false).cloud

    /**
     * Streamt eine Antwort. [onPiece] bekommt jedes neue Textstück. Wirft [CloudException] bei Fehlern
     * (nur wenn noch kein Text kam – sonst wird der bisherige Text zurückgegeben).
     */
    suspend fun stream(
        messages: List<CloudMessage>,
        vision: Boolean = false,
        maxTokens: Int = 512,
        temperature: Float = 0.6f,
        firstTokenTimeoutMs: Int = if (vision) 30_000 else 15_000,
        onPiece: (String) -> Unit,
    ): String {
        val s = settings.current()
        val key = s.cloudApiKey.trim()
        if (!CloudApi.looksLikeKey(key)) throw CloudException(CloudFailure.AUTH, "Kein API-Key")
        val p = s.cloudProvider
        val preferredModel = if (vision) workingVision ?: s.cloudVisionModel else workingText ?: s.cloudModel
        val candidates = (listOf(preferredModel) + if (vision) p.visionFallbacks else p.textFallbacks).distinct().take(3).toMutableList()
        var last: CloudException? = null
        _ui.value = _ui.value.copy(active = true)
        try {
            var discovered = false
            var i = 0
            while (i < candidates.size) {
                val model = candidates[i++]
                try {
                    val text = streamOnce(p, key, model, messages, maxTokens, temperature, firstTokenTimeoutMs, onPiece)
                    health.onSuccess()
                    if (vision) workingVision = model else workingText = model
                    _ui.value = _ui.value.copy(lastError = null, lastModel = model)
                    return text
                } catch (e: CloudException) {
                    last = e
                    if (e.failure != CloudFailure.MODEL) break
                    Log.w(TAG, "Anbieter=${p.id}, Modell abgelehnt – nächstes")
                    // Alle bekannten Modelle abgelehnt → einmal die aktuelle Modell-Liste des Anbieters fragen.
                    if (i >= candidates.size && !discovered) {
                        discovered = true
                        discoverModel(p, key, vision, exclude = candidates)?.let { candidates += it }
                    }
                }
            }
            val e = last ?: CloudException(CloudFailure.BAD_RESPONSE, "Keine Antwort")
            if (!cancelled) {
                Log.w(TAG, "Anbieter=${p.id}, Anfrage fehlgeschlagen: ${e.failure}")
                health.onFailure(e.failure, retryAfter)
                _ui.value = _ui.value.copy(lastError = "${CloudErrors.describe(e.failure)}: ${e.message}".take(160))
            }
            throw e
        } finally {
            _ui.value = _ui.value.copy(active = false)
        }
    }

    /** Kurze Antwort ohne Streaming (Prompt-Übersetzung o. Ä.). null bei Fehler. */
    suspend fun complete(messages: List<CloudMessage>, maxTokens: Int = 160, timeoutMs: Int = 8_000): String? = runCatching {
        val sb = StringBuilder()
        stream(messages, maxTokens = maxTokens, temperature = 0.4f, firstTokenTimeoutMs = timeoutMs) { sb.append(it) }
        sb.toString().trim()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    @Volatile private var retryAfter: Int? = null

    /** Fragt `GET /models` und wählt ein passendes Modell (für den Fall, dass die eingebauten IDs veraltet sind). */
    private suspend fun discoverModel(p: CloudProvider, key: String, vision: Boolean, exclude: Collection<String>): String? = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(p.modelsUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000; readTimeout = 8_000; instanceFollowRedirects = false
                setRequestProperty("Authorization", "Bearer $key")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val ids = CloudApi.parseModelIds(conn.inputStream.bufferedReader().use { it.readText().take(200_000) })
                CloudApi.pickModel(ids, if (vision) p.visionHints else p.textHints, exclude)
            } finally { conn.disconnect() }
        }.getOrNull()?.also { Log.i(TAG, "Modell per Liste gefunden: $it") }
    }

    private suspend fun streamOnce(
        p: CloudProvider,
        key: String,
        model: String,
        messages: List<CloudMessage>,
        maxTokens: Int,
        temperature: Float,
        firstTokenTimeoutMs: Int,
        onPiece: (String) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        cancelled = false
        retryAfter = null
        val out = StringBuilder()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(p.chatUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 6_000
                readTimeout = firstTokenTimeoutMs
                instanceFollowRedirects = false
                useCaches = false
                doOutput = true
                setRequestProperty("Authorization", "Bearer $key")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "text/event-stream")
                setRequestProperty("User-Agent", "AetherHome/${BuildConfig.VERSION_NAME} (Android)")
            }
            connection = conn
            val body = CloudApi.requestBody(model, messages, maxTokens, temperature, stream = true, lowReasoning = p.lowReasoning)
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText().take(4_000) }.orEmpty()
                retryAfter = conn.getHeaderField("Retry-After")?.trim()?.toIntOrNull()
                val msg = CloudApi.errorMessage(err) ?: "HTTP $code"
                // 400 nur dann als „Modell“ werten, wenn es wirklich ums Modell geht.
                val failure = CloudErrors.classify(code).let { f ->
                    if (code == 400 && !msg.contains("model", ignoreCase = true)) CloudFailure.BAD_RESPONSE else f
                }
                throw CloudException(failure, msg)
            }
            conn.readTimeout = 20_000 // zwischen den Tokens
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    ensureActive()
                    if (cancelled) break
                    val line = reader.readLine() ?: break
                    when (val c = CloudApi.parseSseLine(line)) {
                        is CloudApi.Chunk.Text -> { out.append(c.text); onPiece(c.text) }
                        CloudApi.Chunk.Done -> break
                        is CloudApi.Chunk.Error -> if (out.isEmpty()) throw CloudException(CloudFailure.SERVER, c.message) else break
                        null -> Unit
                    }
                }
            }
            if (out.isEmpty() && !cancelled) throw CloudException(CloudFailure.BAD_RESPONSE, "Leere Antwort")
            out.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudException) {
            throw e
        } catch (e: Exception) {
            if (cancelled) return@withContext out.toString()
            // Abbruch mitten im Satz: Bisheriges behalten, statt doppelt (lokal) zu antworten.
            if (out.isNotEmpty()) return@withContext out.toString()
            val f = when (e) {
                is UnknownHostException, is ConnectException -> CloudFailure.OFFLINE
                is SocketTimeoutException -> CloudFailure.TIMEOUT
                else -> CloudFailure.SERVER
            }
            throw CloudException(f, e.message ?: e.javaClass.simpleName)
        } finally {
            connection = null
            runCatching { conn?.disconnect() }
        }
    }

    /** Barge-In / „Stopp“: laufende Antwort sofort abbrechen. */
    fun cancel() {
        cancelled = true
        connection?.let { c -> scope.launch(Dispatchers.IO) { runCatching { c.disconnect() } } }
    }

    /** „Verbindung testen“ in den Einstellungen. */
    suspend fun test(): String = try {
        val t = StringBuilder()
        stream(listOf(CloudMessage("user", "Antworte nur mit: OK")), maxTokens = 64, temperature = 0f) { t.append(it) }
        "Verbunden mit ${settings.current().cloudProvider.label} (${_ui.value.lastModel ?: "?"}) – Antwort: ${t.toString().trim().take(40)}"
    } catch (e: CloudException) {
        "Fehler: ${CloudErrors.describe(e.failure)} (${e.message})"
    }

    companion object { private const val TAG = "AetherCloud" }
}
