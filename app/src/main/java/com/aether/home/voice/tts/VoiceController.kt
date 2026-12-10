package com.aether.home.voice.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import com.aether.home.core.tts.SpeechTextPreprocessor
import com.aether.home.data.SYSTEM_VOICE_ID
import com.aether.home.data.SYSTEM_VOICE_PREFIX
import com.aether.home.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Was gerade wirklich spricht – inkl. Grund, falls die gewünschte Stimme nicht geladen werden konnte. */
data class VoiceStatus(
    val requestedId: String = SYSTEM_VOICE_ID,
    val activeId: String = SYSTEM_VOICE_ID,
    val activeLabel: String = "System-Stimme",
    /** Gesetzt, wenn die gewünschte Stimme nicht aktiv ist (wird in den Einstellungen angezeigt). */
    val problem: String? = null,
    val loading: Boolean = false,
)

/**
 * Zentrale Sprachausgabe: wählt die Engine anhand der GESPEICHERTEN Einstellung, fällt bei
 * Problemen auf die System-Stimme zurück (mit sichtbarem Grund) und spricht satzweise.
 *
 * Bugfix 0.2.0: Früher blieb die App immer bei der Standardstimme, weil die neuronale Engine
 * nur ein Platzhalter war und die Pakete unvollständig geladen wurden. Jetzt:
 *  - echte sherpa-onnx-Engine + vollständige Pakete (Modell, tokens.txt, espeak-ng-data)
 *  - die Auswahl wird gespeichert und nach jedem Start und nach jeder Paket-Installation neu angewendet
 *  - schlägt das Laden fehl, steht der Grund in [status] statt stillschweigend umzuschalten
 */
class VoiceController(
    context: Context,
    private val packs: VoicePackManager,
    settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val threads: () -> Int = { 2 },
) {
    val system = SystemTtsEngine(context)
    private var engine: VoiceEngine = system
    private val engineMutex = Mutex()
    @Volatile private var rate = 1.0f
    @Volatile private var desiredId = SYSTEM_VOICE_ID
    private val queueLock = Any()
    private var job: Job? = null
    private val queued = mutableListOf<Job>()
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var hasSpeechFocus = false
    // Musik für die Dauer anhalten statt nur leiser machen (Spotify u. a. senken sonst kaum ab).
    private val speechFocus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .build()

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    private val _status = MutableStateFlow(VoiceStatus())
    val status: StateFlow<VoiceStatus> = _status.asStateFlow()

    init {
        scope.launch {
            var first = true
            combine(
                settings.settings.map { Triple(it.voiceId, it.speechRate, it.speechPitch) }.distinctUntilChanged(),
                packs.installGeneration,
            ) { (id, r, p), _ -> Triple(id, r, p) }
                .collect { (id, r, p) ->
                    rate = r
                    system.pitch = p
                    desiredId = id
                    // Beim Start lazy (spart RAM bis zum ersten Sprechen), danach sofort laden.
                    apply(id, eager = !first)
                    first = false
                }
        }
    }

    /** Wendet [voiceId] an. eager = Modell sofort laden (z. B. direkt nach der Auswahl). */
    suspend fun apply(voiceId: String, eager: Boolean = true) = engineMutex.withLock {
        _status.value = _status.value.copy(requestedId = voiceId, loading = eager)
        if (voiceId == SYSTEM_VOICE_ID || voiceId.startsWith(SYSTEM_VOICE_PREFIX)) {
            system.preferredVoiceName = voiceId.removePrefix(SYSTEM_VOICE_PREFIX).takeIf { voiceId.startsWith(SYSTEM_VOICE_PREFIX) }
            swap(system)
            _status.value = VoiceStatus(voiceId, voiceId, if (voiceId == SYSTEM_VOICE_ID) "System-Stimme (automatisch)" else "System-Stimme (gewählt)")
            return@withLock
        }
        val pack = packs.packFor(voiceId)
        val label = pack?.displayName ?: voiceId
        val current = engine
        if (current !== system && current.id == voiceId && (!eager || current.prepare())) {
            _status.value = VoiceStatus(voiceId, voiceId, label)
            return@withLock
        }
        val candidate = packs.createEngine(voiceId, threads())
        when {
            pack == null -> fallback(voiceId, "Diese Stimme gibt es nicht mehr – bitte neu wählen")
            candidate == null -> fallback(voiceId, "„$label“ ist nicht (vollständig) installiert – bitte herunterladen")
            !packs.neuralRuntimeAvailable -> fallback(voiceId, "Neuronale Sprach-Engine ist in diesem Build nicht enthalten")
            !eager -> {
                // Engine merken, Modell erst beim ersten Sprechen laden.
                swap(candidate)
                _status.value = VoiceStatus(voiceId, voiceId, label)
            }
            candidate.prepare() -> {
                swap(candidate)
                _status.value = VoiceStatus(voiceId, voiceId, label)
            }
            else -> fallback(voiceId, (candidate as? NeuralVoiceEngine)?.lastError ?: "„$label“ konnte nicht geladen werden")
        }
    }

    private fun swap(next: VoiceEngine) {
        if (next === engine) return
        engine.stop()
        if (engine !== system) engine.release()
        engine = next
    }

    private fun fallback(requested: String, reason: String) {
        swap(system)
        _status.value = VoiceStatus(requested, SYSTEM_VOICE_ID, "System-Stimme (Ersatz)", problem = reason)
    }

    fun say(text: String) = synchronized(queueLock) {
        stop()
        enqueue(text)
    }

    /**
     * Hängt [text] an die Warteschlange an (z. B. Satz für Satz, während die KI noch schreibt).
     * [speaking] bleibt true, bis die ganze Warteschlange gesprochen ist.
     */
    fun enqueue(text: String) = synchronized(queueLock) {
        if (text.isBlank()) return
        val previous = job
        _speaking.value = true
        lateinit var self: Job
        self = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                previous?.join()
                speakNow(text)
            } finally {
                synchronized(queueLock) {
                    if (job === self) {
                        job = null
                        releaseSpeechFocus()
                        _speaking.value = false
                    }
                }
            }
        }
        job = self
        queued += self
        queued.removeAll { it.isCompleted }
        self.start()
        Unit
    }

    private suspend fun speakNow(text: String) {
        engineMutex.withLock {
            var e = engine
            if (!e.prepare()) {
                if (e !== system) {
                    val reason = (e as? NeuralVoiceEngine)?.lastError ?: "Stimme konnte nicht geladen werden"
                    fallback(desiredId, reason)
                    e = system
                }
                if (!system.prepare()) return@withLock
            }
            val prepared = SpeechTextPreprocessor.prepare(text)
            val chunks = SpeechTextPreprocessor.chunks(prepared)
            if (chunks.isEmpty()) return@withLock
            val coroutine = currentCoroutineContext()
            synchronized(queueLock) {
                coroutine.ensureActive()
                if (!hasSpeechFocus) {
                    hasSpeechFocus = audioManager.requestAudioFocus(speechFocus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                }
            }
            for (chunk in chunks) {
                coroutine.ensureActive()
                e.speak(chunk, rate)
            }
        }
    }

    fun stop() = synchronized(queueLock) {
        queued.forEach { it.cancel() }
        queued.clear()
        job?.cancel()
        job = null
        engine.stop()
        releaseSpeechFocus()
        _speaking.value = false
    }

    private fun releaseSpeechFocus() {
        if (!hasSpeechFocus) return
        hasSpeechFocus = false
        audioManager.abandonAudioFocusRequest(speechFocus)
    }

    /** Gibt das neuronale Modell frei (z. B. im Energiesparmodus); wird beim nächsten Sprechen neu geladen. */
    fun trimMemory() {
        if (engine !== system && !_speaking.value) engine.release()
    }
}
