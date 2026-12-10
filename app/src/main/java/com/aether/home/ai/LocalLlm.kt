package com.aether.home.ai

import android.content.Context
import android.util.Log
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
import java.io.File
import kotlin.coroutines.resume

sealed interface LlmStatus {
    data object Off : LlmStatus
    data object Loading : LlmStatus
    data class Ready(val modelName: String) : LlmStatus
    data object Thinking : LlmStatus
    data class Error(val message: String) : LlmStatus
}

/**
 * Lokales Sprachmodell über MediaPipe LLM Inference (läuft komplett auf dem Gerät).
 * Lädt das Modell bei Bedarf und gibt es nach [idleUnloadMs] ohne Nutzung wieder frei,
 * damit auf Geräten mit wenig RAM (z. B. 4 GB) andere Apps nicht verdrängt werden.
 */
class LocalLlm(private val context: Context, private val scope: CoroutineScope) {

    private val mutex = Mutex()
    private var engine: LlmInference? = null
    private var loadedPath: String? = null
    private var loadedName: String = ""
    private var unloadJob: Job? = null
    @Volatile private var cancelled = false
    @Volatile private var activeSession: LlmInferenceSession? = null

    var idleUnloadMs: Long = 10 * 60_000L

    private val _status = MutableStateFlow<LlmStatus>(LlmStatus.Off)
    val status: StateFlow<LlmStatus> = _status.asStateFlow()

    val isLoaded: Boolean get() = engine != null

    /** Lädt das Modell vor (z. B. sobald jemand „Aether“ sagt – parallel zum Sprechen des Befehls). */
    fun preload(model: LocalModel, file: File) {
        scope.launch(Dispatchers.Default) { runCatching { mutex.withLock { ensureLoaded(model, file) } } }
    }

    private fun ensureLoaded(model: LocalModel, file: File): LlmInference {
        engine?.let { if (loadedPath == file.path) return it }
        release()
        _status.value = LlmStatus.Loading
        try {
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(file.path)
                .setMaxTokens(model.maxTokens)
                .build()
            val e = LlmInference.createFromOptions(context, options)
            engine = e
            loadedPath = file.path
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
        temperature: Float = 0.6f,
        onPartial: (String) -> Unit,
    ): String = mutex.withLock {
        unloadJob?.cancel()
        val e = withContext(Dispatchers.Default) { ensureLoaded(model, file) }
        cancelled = false
        _status.value = LlmStatus.Thinking
        try {
            val session = LlmInferenceSession.createFromOptions(
                e,
                LlmInferenceSession.LlmInferenceSessionOptions.builder()
                    .setTopK(40)
                    .setTemperature(temperature)
                    .build(),
            )
            activeSession = session
            try {
                session.addQueryChunk(prompt)
                suspendCancellableCoroutine { cont ->
                    val text = StringBuilder()
                    cont.invokeOnCancellation { cancel() }
                    session.generateResponseAsync { partial, done ->
                        if (!cancelled && partial != null) {
                            text.append(partial)
                            onPartial(text.toString())
                        }
                        if (done && cont.isActive) cont.resume(if (cancelled) "" else text.toString())
                    }
                }
            } finally {
                activeSession = null
                runCatching { session.close() }
            }
        } finally {
            _status.value = if (engine != null) LlmStatus.Ready(loadedName) else LlmStatus.Off
            scheduleUnload()
        }
    }

    /** Bricht die laufende Antwort ab (z. B. wenn der Nutzer dazwischen spricht). */
    fun cancel() {
        cancelled = true
        val s = activeSession ?: return
        // Ab MediaPipe 0.10.24 verfügbar; bei älteren Versionen läuft die Antwort im Hintergrund zu Ende und wird verworfen.
        runCatching { s.javaClass.getMethod("cancelGenerateResponseAsync").invoke(s) }
    }

    private fun scheduleUnload() {
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(idleUnloadMs)
            mutex.withLock { release() }
        }
    }

    /** Gibt den Arbeitsspeicher sofort frei (Energiesparmodus, Modellwechsel, Speicherknappheit). */
    fun unloadNow() {
        scope.launch { mutex.withLock { release() } }
    }

    private fun release() {
        engine?.let { runCatching { it.close() } }
        engine = null
        loadedPath = null
        if (_status.value !is LlmStatus.Error) _status.value = LlmStatus.Off
    }

    companion object { private const val TAG = "AetherLlm" }
}
