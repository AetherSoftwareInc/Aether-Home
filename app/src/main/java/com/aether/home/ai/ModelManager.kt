package com.aether.home.ai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.aether.home.BuildConfig
import com.aether.home.core.ai.LocalModel
import com.aether.home.core.ai.ModelAdvisor
import com.aether.home.core.ai.ModelCatalog
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI

sealed interface ModelState {
    data object NotInstalled : ModelState
    data class Downloading(val progress: Float, val doneMb: Long, val totalMb: Long) : ModelState
    data object Installed : ModelState
    data class Failed(val message: String) : ModelState
}

/**
 * Lokale Sprachmodelle (GGUF für llama.cpp; .task für MediaPipe-Altmodelle): Katalog (eingebaut + online aktualisierbar unter store/models.json),
 * fortsetzbarer Download (bricht er ab, geht es beim nächsten Mal an derselben Stelle weiter),
 * Import einer eigenen Datei (z. B. Gemma nach Lizenz-Zustimmung) und Empfehlung nach Arbeitsspeicher.
 * Speicherort: files/models (App-privat, kein Backup) – bleibt bei App-Updates erhalten und wird bei der
 * Deinstallation von Android restlos gelöscht.
 */
class ModelManager(
    private val context: Context,
    private val http: HttpClient,
    private val connectivity: ConnectivityMonitor,
    private val scope: CoroutineScope,
) {
    private val root = File(context.filesDir, "models").apply { mkdirs() }
    private val jobs = mutableMapOf<String, Job>()

    private val _catalog = MutableStateFlow(loadBundled())
    val catalog: StateFlow<List<LocalModel>> = _catalog.asStateFlow()

    private val _states = MutableStateFlow<Map<String, ModelState>>(emptyMap())
    val states: StateFlow<Map<String, ModelState>> = _states.asStateFlow()

    /** Eigene, importierte Modelle (Dateien, die nicht im Katalog stehen). */
    private val _imported = MutableStateFlow<List<LocalModel>>(emptyList())
    val imported: StateFlow<List<LocalModel>> = _imported.asStateFlow()

    init { refreshStates() }

    val totalRamMb: Long by lazy {
        val mi = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
        mi.totalMem / (1024 * 1024)
    }

    fun freeStorageMb(): Long = runCatching { StatFs(root.path).availableBytes / (1024 * 1024) }.getOrDefault(0)

    fun recommended(): LocalModel? = ModelAdvisor.recommend(totalRamMb, _catalog.value, Runtime.getRuntime().availableProcessors())

    fun fits(m: LocalModel) = ModelAdvisor.fits(totalRamMb, m)

    fun fileFor(m: LocalModel) = File(root, m.fileName)

    fun all(): List<LocalModel> = _catalog.value + _imported.value

    fun byId(id: String): LocalModel? = all().firstOrNull { it.id == id }
        ?: LEGACY_FILES[id]?.let { f -> all().firstOrNull { it.fileName == f } } // Modelle aus Version 0.4/0.5

    fun isInstalled(m: LocalModel) = fileFor(m).let { it.exists() && it.length() > 1_000_000 }

    fun refreshStates() {
        val known = _catalog.value.map { it.fileName }.toSet()
        _imported.value = root.listFiles().orEmpty()
            .filter { it.isFile && (it.name.endsWith(".gguf") || it.name.endsWith(".task") || it.name.endsWith(".litertlm")) && it.name !in known && it.length() > 1_000_000 }
            .map { f ->
                val n = f.name.lowercase()
                LocalModel(
                    id = "custom:${f.name}", name = f.nameWithoutExtension, description = "Eigenes Modell (importiert)",
                    url = "", fileName = f.name, sizeMb = (f.length() / (1024 * 1024)).toInt(), minRamGb = 0.0,
                    template = when {
                        "gemma" in n -> "GEMMA"
                        "llama-3" in n || "llama3" in n -> "LLAMA3"
                        "llama" in n -> "LLAMA3"
                        else -> "CHATML"
                    },
                    commands = !("0.5b" in n || "135m" in n || "360m" in n),
                )
            }
        _states.update { old ->
            all().associate { m ->
                m.id to when {
                    old[m.id] is ModelState.Downloading && jobs[m.id]?.isActive == true -> old[m.id]!!
                    isInstalled(m) -> ModelState.Installed
                    old[m.id] is ModelState.Failed -> old[m.id]!!
                    else -> ModelState.NotInstalled
                }
            }
        }
    }

    private fun loadBundled(): List<LocalModel> =
        runCatching { context.assets.open("store/models.json").bufferedReader().readText() }.getOrNull()
            ?.let { ModelCatalog.parse(it)?.models }.orEmpty()

    /** Lädt den aktuellen Modellkatalog (gleiche Quelle wie der Konnektor-Store). */
    suspend fun refreshCatalog() {
        for (indexUrl in BuildConfig.STORE_INDEX_URLS) {
            val url = indexUrl.substringBeforeLast('/') + "/models.json"
            val r = http.getText(url, timeoutMs = 10_000)
            if (r is NetResult.Ok) {
                val parsed = ModelCatalog.parse(r.value)?.models
                if (!parsed.isNullOrEmpty()) {
                    _catalog.value = parsed
                    refreshStates()
                    return
                }
            }
        }
    }

    fun download(m: LocalModel, allowMetered: Boolean) {
        if (jobs[m.id]?.isActive == true) return
        if (m.url.isBlank()) return
        if (!connectivity.currentlyOnline()) return setState(m, ModelState.Failed("Keine Internetverbindung"))
        if (connectivity.isMetered() && !allowMetered) return setState(m, ModelState.Failed("Mobile Daten – Download nur im WLAN (siehe Einstellungen → Stimme)"))
        if (freeStorageMb() < m.sizeMb + 200) return setState(m, ModelState.Failed("Zu wenig Speicherplatz (${m.sizeMb} MB nötig)"))
        jobs[m.id] = scope.launch {
            val target = fileFor(m)
            val part = File(root, m.fileName + ".part")
            try {
                downloadResumable(m.url, part) { done, total ->
                    setState(m, ModelState.Downloading(if (total > 0) done.toFloat() / total else 0f, done / 1_048_576, total / 1_048_576))
                }
                if (part.length() < 1_000_000) error("Datei unvollständig")
                target.delete()
                if (!part.renameTo(target)) error("Konnte Modell nicht ablegen")
                setState(m, ModelState.Installed)
            } catch (e: kotlinx.coroutines.CancellationException) {
                setState(m, ModelState.NotInstalled)
                throw e
            } catch (e: Exception) {
                setState(m, ModelState.Failed("Download fehlgeschlagen: ${e.message ?: e.javaClass.simpleName} – erneut tippen setzt fort"))
            }
        }
    }

    fun cancel(m: LocalModel) {
        jobs.remove(m.id)?.cancel()
        setState(m, ModelState.NotInstalled)
    }

    fun delete(m: LocalModel) {
        cancel(m)
        // restlos: Modell, halbe Downloads und Import-Reste
        root.listFiles().orEmpty().filter { it.name == m.fileName || it.name.startsWith(m.fileName + ".") }.forEach { it.delete() }
        refreshStates()
    }

    /** Importiert eine GGUF- oder .task-Datei (Dateiauswahl) in den App-Speicher. Gibt die neue Modell-ID zurück. */
    suspend fun import(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "modell.task"
            val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            require(safe.endsWith(".gguf") || safe.endsWith(".task") || safe.endsWith(".litertlm")) { "Bitte eine .gguf-Datei (oder ein MediaPipe-.task-Modell) wählen" }
            val target = File(root, safe)
            val tmp = File(root, "$safe.import")
            context.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it, 256 * 1024) } }
                ?: error("Datei konnte nicht gelesen werden")
            target.delete()
            if (!tmp.renameTo(target)) error("Konnte Modell nicht ablegen")
            refreshStates()
            all().firstOrNull { it.fileName == safe }?.id ?: "custom:$safe"
        }
    }

    private fun setState(m: LocalModel, s: ModelState) = _states.update { it + (m.id to s) }

    private suspend fun downloadResumable(url: String, part: File, onProgress: (Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        var attempt = 0
        while (true) {
            ensureActive()
            val have = if (part.exists()) part.length() else 0L
            val conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "AetherHome/${BuildConfig.VERSION_NAME} (Android)")
                if (have > 0) setRequestProperty("Range", "bytes=$have-")
            }
            try {
                val code = conn.responseCode
                if (code == 416) return@withContext // schon vollständig
                if (code !in 200..299) error("HTTP $code")
                val resumed = code == 206
                val total = if (resumed) have + conn.contentLengthLong else conn.contentLengthLong
                RandomAccessFile(part, "rw").use { out ->
                    if (resumed) out.seek(have) else out.setLength(0)
                    var done = if (resumed) have else 0L
                    val buf = ByteArray(256 * 1024)
                    var lastReport = 0L
                    conn.inputStream.use { input ->
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (done - lastReport > 2_000_000) { onProgress(done, total); lastReport = done }
                        }
                    }
                    onProgress(done, total)
                    if (total > 0 && done < total) error("Verbindung abgebrochen")
                }
                return@withContext
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (++attempt >= 4) throw e
                kotlinx.coroutines.delay(3_000L * attempt) // kurz warten, dann ab der gleichen Stelle weiter
            } finally {
                conn.disconnect()
            }
        }
    }

    companion object {
        /** Alte Katalog-IDs (MediaPipe, bis 0.5) -> Dateiname; die Dateien laufen als „eigenes Modell“ weiter. */
        private val LEGACY_FILES = mapOf(
            "qwen2.5-1.5b" to "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            "qwen2.5-0.5b" to "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
        )
    }
}
