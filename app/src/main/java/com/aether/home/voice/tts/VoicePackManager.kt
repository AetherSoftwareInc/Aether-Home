package com.aether.home.voice.tts

import android.content.Context
import com.aether.home.core.tts.VoiceEngineType
import com.aether.home.core.tts.VoicePack
import com.aether.home.core.tts.VoicePackFile
import com.aether.home.data.network.ConnectivityMonitor
import com.aether.home.data.network.HttpClient
import com.aether.home.data.network.NetResult
import com.aether.home.data.network.userMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

sealed interface PackState {
    data object NotInstalled : PackState
    data class Downloading(val progress: Float) : PackState
    data object Installed : PackState
    data class Failed(val message: String) : PackState
}

/**
 * Verwaltet herunterladbare Stimmpakete: Katalog, Download (nur WLAN, außer erlaubt),
 * SHA-256-Prüfung, Löschen. Pakete liegen in filesDir/voices/<id>/ – nicht im APK,
 * damit die App selbst klein bleibt.
 */
class VoicePackManager(
    private val context: Context,
    private val http: HttpClient,
    private val connectivity: ConnectivityMonitor,
) {
    private val root = File(context.filesDir, "voices")

    /** PLATZHALTER: Katalog aus den Assets; alternativ von eigenem Server laden (dann signieren!). */
    val catalog: List<VoicePack> by lazy { loadCatalog() }

    private val _states = MutableStateFlow<Map<String, PackState>>(emptyMap())
    val states: StateFlow<Map<String, PackState>> = _states.asStateFlow()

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

    fun isInstalled(pack: VoicePack): Boolean = pack.files.all { File(dirFor(pack), it.name).exists() }

    suspend fun install(pack: VoicePack, allowMetered: Boolean): Boolean {
        if (!connectivity.currentlyOnline()) return fail(pack, "Keine Internetverbindung")
        if (!allowMetered && connectivity.isMetered()) {
            return fail(pack, "Mobile Verbindung – Download nur über WLAN (in den Einstellungen änderbar)")
        }
        val dir = dirFor(pack).apply { mkdirs() }
        pack.files.forEachIndexed { index, file ->
            setState(pack, PackState.Downloading(index.toFloat() / pack.files.size))
            val target = File(dir, file.name)
            when (val r = http.download(file.url, target) { p -> setState(pack, PackState.Downloading((index + p) / pack.files.size)) }) {
                is NetResult.Err -> {
                    dir.deleteRecursively()
                    return fail(pack, r.error.userMessage())
                }
                is NetResult.Ok -> if (!verify(target, file)) {
                    dir.deleteRecursively()
                    return fail(pack, "Prüfsumme stimmt nicht – Download verworfen")
                }
            }
        }
        setState(pack, PackState.Installed)
        return true
    }

    fun delete(pack: VoicePack) {
        dirFor(pack).deleteRecursively()
        setState(pack, PackState.NotInstalled)
    }

    fun createEngine(packId: String): VoiceEngine? {
        val pack = catalog.firstOrNull { it.id == packId } ?: return null
        if (!isInstalled(pack)) return null
        return when (pack.engine) {
            VoiceEngineType.PIPER_VITS -> NeuralVoiceEngine(pack, dirFor(pack))
            VoiceEngineType.SYSTEM -> null
        }
    }

    private fun dirFor(pack: VoicePack) = File(root, pack.id)

    private fun setState(pack: VoicePack, state: PackState) = _states.update { it + (pack.id to state) }

    private fun fail(pack: VoicePack, message: String): Boolean {
        setState(pack, PackState.Failed(message))
        return false
    }

    private suspend fun verify(file: File, spec: VoicePackFile): Boolean = withContext(Dispatchers.IO) {
        val expected = spec.sha256?.trim()?.lowercase().orEmpty()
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
            val files = p.getJSONArray("files")
            VoicePack(
                id = p.getString("id"),
                displayName = p.getString("displayName"),
                language = p.getString("language"),
                engine = VoiceEngineType.valueOf(p.getString("engine")),
                quality = p.optString("quality"),
                sizeBytes = p.optLong("sizeBytes"),
                license = p.optString("license"),
                files = (0 until files.length()).map { j ->
                    val f = files.getJSONObject(j)
                    VoicePackFile(f.getString("name"), f.getString("url"), f.optString("sha256").ifBlank { null })
                },
            )
        }
    }.getOrDefault(emptyList())
}
