package com.aether.home.ai

import android.content.Context
import android.util.Log
import com.aether.home.core.ai.LlmTuning
import com.aether.home.core.ai.LocalModel
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.resume

sealed interface LlmStatus {
    data object Off : LlmStatus
    data object Loading : LlmStatus
    data class Ready(val modelName: String) : LlmStatus
    data object Thinking : LlmStatus
    data class Error(val message: String) : LlmStatus
}

/** Eine geladene Modell-Laufzeit. */
private interface LlmEngine {
    /** Blockiert bis zum Ende; [onPiece] erhält neue Textstücke. */
    fun generate(prompt: String, maxTokens: Int, temperature: Float, onPiece: (String) -> Unit): String
    fun cancel()
    fun close()
}

/** GGUF über llama.cpp – Standard für alle Katalogmodelle. */
private class LlamaEngine(private val handle: Long) : LlmEngine {
    override fun generate(prompt: String, maxTokens: Int, temperature: Float, onPiece: (String) -> Unit): String {
        val out = ByteArrayOutputStream()
        val n = LlamaNative.nativeGenerate(handle, prompt.toByteArray(Charsets.UTF_8), maxTokens, temperature, 40, 0.9f) { bytes ->
            out.write(bytes)
            onPiece(String(bytes, Charsets.UTF_8))
        }
        if (n < 0) throw IllegalStateException(LlamaNative.nativeLastError().ifBlank { "Antwort fehlgeschlagen" })
        return out.toString(Charsets.UTF_8.name())
    }

    override fun cancel() = LlamaNative.nativeCancel(handle)
    override fun close() = LlamaNative.nativeFree(handle)
}

/** MediaPipe (.task) – nur noch für selbst importierte Altmodelle. */
private class MediaPipeEngine(private val engine: LlmInference) : LlmEngine {
    @Volatile private var session: LlmInferenceSession? = null
    @Volatile private var cancelled = false

    override fun generate(prompt: String, maxTokens: Int, temperature: Float, onPiece: (String) -> Unit): String {
        cancelled = false
        val s = LlmInferenceSession.createFromOptions(
            engine,
            LlmInferenceSession.LlmInferenceSessionOptions.builder().setTopK(40).setTemperature(temperature).build(),
        )
        session = s
        try {
            s.addQueryChunk(prompt)
            val text = StringBuilder()
            val lock = Object()
            var done = false
            s.generateResponseAsync { partial, finished ->
                if (!cancelled && partial != null) { text.append(partial); onPiece(partial) }
                if (finished) synchronized(lock) { done = true; lock.notifyAll() }
            }
            synchronized(lock) { while (!done) lock.wait(250) }
            return if (cancelled) "" else text.toString()
        } finally {
            session = null
            runCatching { s.close() }
        }
    }

    override fun cancel() {
        cancelled = true
        val s = session ?: return
        runCatching { s.javaClass.getMethod("cancelGenerateResponseAsync").invoke(s) }
    }

    override fun close() { runCatching { engine.close() } }
}

/**
 * Lokales Sprachmodell (komplett auf dem Gerät).
 *  - GGUF-Modelle laufen über llama.cpp mit geräteabhängiger Kontextgröße und Thread-Zahl.
 *  - Lädt bei Bedarf, hält das Modell warm (z. B. solange jemand im Raum ist) und gibt es nach
 *    [idleUnloadMs] ohne Nutzung bzw. bei Speichernot wieder frei.
 */
class LocalLlm(private val context: Context, private val scope: CoroutineScope) {

    private val mutex = Mutex()
    private var engine: LlmEngine? = null
    private var loadedKey: String? = null
    private var loadedName: String = ""
    private var unloadJob: Job? = null
    @Volatile private var cancelled = false

    var idleUnloadMs: Long = 10 * 60_000L

    /** Solange true, wird das Modell nicht automatisch entladen (Pre-Warming bei Anwesenheit). */
    @Volatile var keepWarm: Boolean = false
        set(value) {
            field = value
            if (!value && engine != null) scheduleUnload()
        }

    private val _status = MutableStateFlow<LlmStatus>(LlmStatus.Off)
    val status: StateFlow<LlmStatus> = _status.asStateFlow()

    val isLoaded: Boolean get() = engine != null

    /** Lädt das Modell vor (Wake-Word erkannt, Person im Raum …). */
    fun preload(model: LocalModel, file: File, tuning: LlmTuning) {
        scope.launch(Dispatchers.Default) {
            runCatching { mutex.withLock { ensureLoaded(model, file, tuning) } }
            if (!keepWarm) scheduleUnload()
        }
    }

    private fun key(file: File, t: LlmTuning) = "${file.path}|${t.contextSize}|${t.threads}|${t.batchSize}"

    private fun ensureLoaded(model: LocalModel, file: File, tuning: LlmTuning): LlmEngine {
        val k = key(file, tuning)
        engine?.let { if (loadedKey == k) return it }
        release()
        _status.value = LlmStatus.Loading
        try {
            val e: LlmEngine = if (model.isGguf) {
                LlamaNative.unavailableReason?.let { throw IllegalStateException(it) }
                val h = LlamaNative.nativeLoad(file.path, tuning.contextSize, tuning.threads, tuning.batchSize)
                if (h == 0L) throw IllegalStateException(LlamaNative.nativeLastError())
                LlamaEngine(h)
            } else {
                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(file.path)
                    .setMaxTokens(model.maxTokens)
                    .build()
                MediaPipeEngine(LlmInference.createFromOptions(context, options))
            }
            engine = e
            loadedKey = k
            loadedName = model.name
            _status.value = LlmStatus.Ready(model.name)
            return e
        } catch (t: Throwable) {
            val msg = t.message ?: t.javaClass.simpleName
            Log.w(TAG, "Modell konnte nicht geladen werden: $msg")
            _status.value = LlmStatus.Error("Modell konnte nicht geladen werden: $msg")
            throw IllegalStateException(msg, t)
        }
    }

    /**
     * Erzeugt eine Antwort auf den fertig formatierten [prompt]. [onPartial] erhält den bisherigen Gesamttext.
     * Gibt den vollständigen Text zurück (leer bei Abbruch).
     */
    suspend fun generate(
        model: LocalModel,
        file: File,
        prompt: String,
        tuning: LlmTuning,
        temperature: Float = 0.6f,
        onPartial: (String) -> Unit,
    ): String = mutex.withLock {
        unloadJob?.cancel()
        val e = withContext(Dispatchers.Default) { ensureLoaded(model, file, tuning) }
        cancelled = false
        _status.value = LlmStatus.Thinking
        try {
            suspendCancellableCoroutine { cont ->
                cont.invokeOnCancellation { cancel() }
                scope.launch(Dispatchers.Default) {
                    val text = StringBuilder()
                    val result = runCatching {
                        e.generate(prompt, tuning.maxResponseTokens, temperature) { piece ->
                            if (!cancelled) { text.append(piece); onPartial(text.toString()) }
                        }
                    }
                    if (cont.isActive) {
                        result.exceptionOrNull()?.let { Log.w(TAG, "Antwort fehlgeschlagen: ${it.message}") }
                        cont.resume(if (cancelled) "" else result.getOrDefault(text.toString()))
                    }
                }
            }
        } finally {
            _status.value = if (engine != null) LlmStatus.Ready(loadedName) else LlmStatus.Off
            scheduleUnload()
        }
    }

    /** Bricht die laufende Antwort sofort ab (Barge-In). */
    fun cancel() {
        cancelled = true
        engine?.cancel()
    }

    private fun scheduleUnload() {
        unloadJob?.cancel()
        if (keepWarm) return
        unloadJob = scope.launch {
            delay(idleUnloadMs)
            if (!keepWarm) mutex.withLock { release() }
        }
    }

    /** Gibt den Arbeitsspeicher sofort frei (Energiesparmodus, Modellwechsel, Speicherknappheit). */
    fun unloadNow() {
        cancel()
        scope.launch { mutex.withLock { release() } }
    }

    private fun release() {
        engine?.let { runCatching { it.close() } }
        engine = null
        loadedKey = null
        if (_status.value !is LlmStatus.Error) _status.value = LlmStatus.Off
    }

    companion object { private const val TAG = "AetherLlm" }
}
