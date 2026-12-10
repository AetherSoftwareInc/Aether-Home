package com.aether.home.voice.tts

import android.content.Context
import android.os.StatFs
import com.aether.home.core.tts.VoiceEngineType
import com.aether.home.core.tts.VoicePack
import com.aether.home.core.tts.VoicePackFile
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

sealed interface PackState {
    data object NotInstalled : PackState
    data class Downloading(val progress: Float, val phase: String = "Lädt") : PackState
    data object Installed : PackState
    data class Failed(val message: String) : PackState
}

/** Aufgelöste Dateien eines installierten neuronalen Stimmpakets. */
data class InstalledVoice(val model: File, val tokens: File, val dataDir: File?)

/**
 * Verwaltet herunterladbare Stimmpakete: Katalog, Download (nur WLAN, außer erlaubt),
 * SHA-256-Prüfung, Entpacken (.tar.bz2), Löschen. Pakete liegen in filesDir/voices/<id>/ –
 * nicht im APK, damit die App klein bleibt. Sie bleiben bei App-Updates erhalten.
 */
class VoicePackManager(
    private val context: Context,
    private val http: HttpClient,
    private val connectivity: ConnectivityMonitor,
) {
    private val root = File(context.filesDir, "voices")

    /** PLATZHALTER: Katalog aus den Assets; alternativ später als Konnektor/Store-Eintrag laden. */
    val catalog: List<VoicePack> by lazy { loadCatalog() }

    private val _states = MutableStateFlow<Map<String, PackState>>(emptyMap())
    val states: StateFlow<Map<String, PackState>> = _states.asStateFlow()

    /** Zählt bei jeder Installation hoch – der VoiceController lädt die gewählte Stimme dann neu. */
    private val _installGeneration = MutableStateFlow(0)
    val installGeneration: StateFlow<Int> = _installGeneration.asStateFlow()

    /** Ist die neuronale Laufzeit (sherpa-onnx) in diesem Build enthalten? Wird einmalig geprüft. */
    val neuralRuntimeAvailable: Boolean by lazy {
        runCatching { System.loadLibrary("sherpa-onnx-jni"); true }.getOrDefault(false)
    }

    fun refreshStates() {
        _states.update { old ->
            catalog.associate { pack ->
                val previous = old[pack.id]
                pack.id to when {
                    previous is PackState.Downloading -> previous
                    isInstalled(pack) -> PackState.Installed
                    previous is PackState.Failed -> previous
                    else -> PackState.NotInstalled
                }
            }
        }
    }

    fun isInstalled(pack: VoicePack): Boolean = resolve(pack) != null

    fun resolve(pack: VoicePack): InstalledVoice? {
        val dir = dirFor(pack)
        val info = File(dir, "pack.json").takeIf { it.exists() } ?: return null
        return runCatching {
            val j = JSONObject(info.readText())
            val model = File(dir, j.getString("model"))
            val tokens = File(dir, j.getString("tokens"))
            val data = j.optString("dataDir").takeIf { it.isNotEmpty() }?.let { File(dir, it) }
            if (model.exists() && tokens.exists() && (data == null || data.isDirectory)) InstalledVoice(model, tokens, data) else null
        }.getOrNull()
    }

    suspend fun install(pack: VoicePack, allowMetered: Boolean): Boolean {
        if (!connectivity.currentlyOnline()) return fail(pack, "Keine Internetverbindung")
        if (!allowMetered && connectivity.isMetered()) {
            return fail(pack, "Mobile Verbindung – Download nur über WLAN (unter „Stimme“ änderbar)")
        }
        val free = runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (pack.sizeBytes > 0 && free < pack.sizeBytes * 3) {
            return fail(pack, "Zu wenig Speicher frei (benötigt ca. ${pack.sizeBytes * 3 / 1_000_000} MB)")
        }
        val archive = pack.archiveUrl
        val ok = if (archive != null) installArchive(pack, archive) else installFiles(pack)
        if (ok) {
            setState(pack, PackState.Installed)
            _installGeneration.update { it + 1 }
        }
        return ok
    }

    private suspend fun installArchive(pack: VoicePack, url: String): Boolean {
        val archive = File(context.cacheDir, "voices/${pack.id}.tar.bz2")
        setState(pack, PackState.Downloading(0f))
        when (val r = http.download(url, archive) { p -> setState(pack, PackState.Downloading(p * 0.75f)) }) {
            is NetResult.Err -> return fail(pack, r.error.userMessage())
            is NetResult.Ok -> Unit
        }
        if (!verify(archive, pack.archiveSha256)) {
            archive.delete()
            return fail(pack, "Prüfsumme stimmt nicht – Download verworfen")
        }
        setState(pack, PackState.Downloading(0.8f, "Entpackt"))
        val staging = File(root, "${pack.id}.staging")
        return try {
            withContext(Dispatchers.IO) {
                staging.deleteRecursively()
                extractTarBz2(archive, staging)
                val model = staging.walkTopDown().filter { it.isFile && it.name.endsWith(".onnx") }.maxByOrNull { it.length() }
                    ?: error("Kein Modell (.onnx) im Paket")
                val tokens = staging.walkTopDown().firstOrNull { it.isFile && it.name == "tokens.txt" }
                    ?: error("tokens.txt fehlt im Paket")
                val data = staging.walkTopDown().firstOrNull { it.isDirectory && it.name == "espeak-ng-data" }
                val target = dirFor(pack)
                target.deleteRecursively()
                if (!staging.renameTo(target)) error("Konnte Paket nicht ablegen")
                fun rel(f: File) = f.relativeTo(staging).path
                File(target, "pack.json").writeText(
                    JSONObject()
                        .put("model", rel(model))
                        .put("tokens", rel(tokens))
                        .put("dataDir", data?.let { rel(it) } ?: "")
                        .toString(),
                )
            }
            true
        } catch (e: Exception) {
            staging.deleteRecursively()
            fail(pack, "Entpacken fehlgeschlagen: ${e.message}")
        } finally {
            archive.delete()
        }
    }

    /** Älteres Format: einzelne Dateien (ohne Archiv). */
    private suspend fun installFiles(pack: VoicePack): Boolean {
        val dir = dirFor(pack).apply { mkdirs() }
        pack.files.forEachIndexed { index, file ->
            setState(pack, PackState.Downloading(index.toFloat() / pack.files.size))
            val target = File(dir, file.name)
            when (val r = http.download(file.url, target) { p -> setState(pack, PackState.Downloading((index + p) / pack.files.size)) }) {
                is NetResult.Err -> {
                    dir.deleteRecursively()
                    return fail(pack, r.error.userMessage())
                }
                is NetResult.Ok -> if (!verify(target, file.sha256)) {
                    dir.deleteRecursively()
                    return fail(pack, "Prüfsumme stimmt nicht – Download verworfen")
                }
            }
        }
        File(dir, "pack.json").writeText(JSONObject().put("model", "model.onnx").put("tokens", "tokens.txt").put("dataDir", "").toString())
        return true
    }

    fun delete(pack: VoicePack) {
        dirFor(pack).deleteRecursively()
        setState(pack, PackState.NotInstalled)
    }

    fun createEngine(packId: String, threads: Int): VoiceEngine? {
        val pack = catalog.firstOrNull { it.id == packId } ?: return null
        val installed = resolve(pack) ?: return null
        return when (pack.engine) {
            VoiceEngineType.PIPER_VITS -> NeuralVoiceEngine(pack, installed, threads)
            VoiceEngineType.SYSTEM -> null
        }
    }

    fun packFor(id: String): VoicePack? = catalog.firstOrNull { it.id == id }

    private fun dirFor(pack: VoicePack) = File(root, pack.id)

    private fun setState(pack: VoicePack, state: PackState) = _states.update { it + (pack.id to state) }

    private fun fail(pack: VoicePack, message: String): Boolean {
        setState(pack, PackState.Failed(message))
        return false
    }

    private suspend fun extractTarBz2(archive: File, into: File) {
        val base = into.canonicalFile.apply { mkdirs() }
        TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered(256 * 1024))).use { tar ->
            while (true) {
                coroutineContext.ensureActive()
                val entry = tar.nextEntry ?: break
                val out = File(base, entry.name).canonicalFile
                // Schutz vor manipulierten Archiven ("../../" im Pfad)
                if (!out.path.startsWith(base.path + File.separator) && out != base) error("Ungültiger Pfad im Archiv")
                if (entry.isDirectory) {
                    out.mkdirs()
                } else if (entry.isFile) {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { tar.copyTo(it, 256 * 1024) }
                }
            }
        }
    }

    private suspend fun verify(file: File, sha256: String?): Boolean = withContext(Dispatchers.IO) {
        val expected = sha256?.trim()?.lowercase().orEmpty()
        if (expected.isEmpty()) return@withContext true // PLATZHALTER: in Produktion Prüfsummen hinterlegen
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) } == expected
    }

    private fun loadCatalog(): List<VoicePack> = runCatching {
        val json = context.assets.open("voices/catalog.json").bufferedReader().use { it.readText() }
        val packs = JSONObject(json).getJSONArray("packs")
        (0 until packs.length()).map { i ->
            val p = packs.getJSONObject(i)
            val files = p.optJSONArray("files")
            VoicePack(
                id = p.getString("id"),
                displayName = p.getString("displayName"),
                language = p.getString("language"),
                engine = VoiceEngineType.valueOf(p.getString("engine")),
                quality = p.optString("quality"),
                sizeBytes = p.optLong("sizeBytes"),
                license = p.optString("license"),
                description = p.optString("description"),
                archiveUrl = p.optString("archive").ifBlank { null },
                archiveSha256 = p.optString("sha256").ifBlank { null },
                files = if (files == null) emptyList() else (0 until files.length()).map { j ->
                    val f = files.getJSONObject(j)
                    VoicePackFile(f.getString("name"), f.getString("url"), f.optString("sha256").ifBlank { null })
                },
            )
        }
    }.getOrDefault(emptyList())
}
