package com.aether.home.voice.wakeword

import android.util.Log
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.aether.home.core.wakeword.WakeWordDecision
import com.aether.home.core.wakeword.WakeWordMatcher
import com.aether.home.core.wakeword.WakeWordProfile
import com.aether.home.data.SettingsRepository
import com.aether.home.system.PowerModeController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

enum class WakeState(val label: String) {
    DISABLED("Aus"),
    PRIVACY("Privatsphäre – Mikrofon aus"),
    NO_PERMISSION("Mikrofon-Berechtigung fehlt"),
    UNAVAILABLE("Keine Spracherkennung auf dem Gerät"),
    PAUSED_BY_POWER_MODE("Pausiert (Akku sparen) – Mikrofon antippen"),
    LISTENING("Hört auf „Aether“"),
    LISTENING_OFFLINE("Hört auf „Aether“ (offline)"),
    CAPTURING("Hört zu …"),
    ;

    /** Label mit dem gewählten Aktivierungswort statt fest „Aether“. */
    fun labelFor(wakeWord: String): String = label.replace("„Aether“", "„$wakeWord“")
}

sealed interface CaptureResult {
    data class Heard(val alternatives: List<String>) : CaptureResult
    data object NoPermission : CaptureResult
    data object Unavailable : CaptureResult
    data object Privacy : CaptureResult
    data class Error(val code: Int) : CaptureResult
}

fun CaptureResult.describe(): String = when (this) {
    is CaptureResult.Heard -> "Gehört: „${alternatives.firstOrNull().orEmpty()}“"
    CaptureResult.NoPermission -> "Mikrofon-Berechtigung fehlt – bitte in den Einstellungen freigeben."
    CaptureResult.Unavailable -> "Auf diesem Gerät ist keine Spracherkennung verfügbar."
    CaptureResult.Privacy -> "Privatsphäre-Modus ist an – das Mikrofon bleibt aus. Zum Beenden den roten Knopf antippen."
    is CaptureResult.Error -> when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Nichts verstanden – bitte noch einmal."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Spracherkennung benötigt gerade eine Internetverbindung."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Spracherkennung ist beschäftigt – kurz warten."
        else -> "Spracherkennung fehlgeschlagen (Code $code)."
    }
}

/** Erkanntes Wake-Word inkl. evtl. direkt angehängtem Befehl ("Aether, wie spät ist es?"). */
data class WakeEvent(val decision: WakeWordDecision, val command: String?)

/**
 * Zweistufige Aktivierung:
 *   Stufe 1 (Audio -> Kandidat):  bevorzugt der Offline-Keyword-Spotter ([KeywordSpotterEngine], sherpa-onnx);
 *           ist er nicht verfügbar, der Android-SpeechRecognizer in einer Schleife.
 *   Stufe 2 (Kandidat -> Entscheidung): [WakeWordMatcher] mit persönlichem Profil (Aliase, Gegenbeispiele).
 *
 * Läuft im Vordergrund ([run] über repeatOnLifecycle) – oder dauerhaft über den [ListeningService] – und nur, wenn
 * Nutzer es aktiviert hat, die Berechtigung erteilt ist und das Energieprofil es erlaubt.
 */
class WakeWordController(
    private val context: Context,
    private val settings: SettingsRepository,
    private val power: PowerModeController,
    scope: CoroutineScope,
) {
    private val source = AndroidSpeechSource(context)
    val spotter = KeywordSpotterEngine(context)

    /** Mikrofon-Routing (Box-/Kopfhörer-Modus); wird vom AppContainer gesetzt. */
    @Volatile var audioRouter: com.aether.home.voice.AudioRouter? = null
        set(value) { field = value; spotter.preferredInput = { value?.preferredInput() } }
    private val runLock = Mutex()

    /** Privatsphäre-Modus (hart): keine Aufnahme, kein Wake-Word – vom AppContainer gesetzt. */
    @Volatile var privacy = false

    /** Wird aufgerufen, wenn das Wake-Word erkannt wurde, während Aether nicht sichtbar ist. */
    @Volatile var isAppVisible: () -> Boolean = { true }
    @Volatile var onWakeInBackground: () -> Unit = {}
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutex = Mutex()
    private val paused = MutableStateFlow(false)
    private val updatingApp = MutableStateFlow(false)

    fun setUpdatingApp(updating: Boolean) {
        updatingApp.value = updating
    }
    private val micGranted = MutableStateFlow(hasMicPermission())

    val profile: StateFlow<WakeWordProfile> = settings.settings
        .map { WakeWordProfile.decode(it.wakeWordProfile) }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, WakeWordProfile())

    private val _state = MutableStateFlow(WakeState.DISABLED)
    val state: StateFlow<WakeState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<WakeEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<WakeEvent> = _events.asSharedFlow()

    private val _lastHeard = MutableStateFlow<String?>(null)
    val lastHeard: StateFlow<String?> = _lastHeard.asStateFlow()

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun refreshPermission() {
        micGranted.value = hasMicPermission()
    }

    /** Läuft höchstens einmal gleichzeitig (Activity im Vordergrund ODER Dauer-Dienst im Hintergrund). */
    suspend fun run() = runLock.withLock { runInternal() }

    private suspend fun runInternal() {
        refreshPermission()
        try {
            combine(
                combine(settings.settings, updatingApp) { config, updating ->
                    config.wakeWordEnabled && !config.privacyMode && !updating
                }.distinctUntilChanged(),
                micGranted,
                power.profile.map { it.wakeWordAlwaysOn }.distinctUntilChanged(),
                paused,
                settings.settings.map { it.wakeSensitivity }.distinctUntilChanged(),
            ) { enabled, mic, allowedByPower, isPaused, sensitivity -> Conditions(enabled, mic, allowedByPower, isPaused, sensitivity) }
                .collectLatest { c ->
                    when {
                        c.paused -> _state.value = WakeState.CAPTURING
                        !c.enabled -> _state.value = if (privacy) WakeState.PRIVACY else WakeState.DISABLED
                        !c.mic -> _state.value = WakeState.NO_PERMISSION
                        !c.allowedByPower -> _state.value = WakeState.PAUSED_BY_POWER_MODE
                        spotter.isAvailable -> {
                            val input = (audioRouter?.input ?: kotlinx.coroutines.flow.flowOf(null))
                                .distinctUntilChanged { a, b -> a?.id == b?.id }
                            val keyword = profile.map { it.spotterTag }.distinctUntilChanged()
                            combine(spotter.playbackMode, input, keyword, ::Triple)
                                .collectLatest { (mode, device, tag) ->
                                Log.d("AetherKws", "Spotter (neu) gestartet: $tag, $mode, Mikro=${device?.type}")
                                _state.value = WakeState.LISTENING_OFFLINE
                                spotterLoop(c.sensitivity, mode, device, tag)
                                if (source.isAvailable) {
                                    _state.value = WakeState.LISTENING
                                    listenLoop()
                                } else _state.value = WakeState.UNAVAILABLE
                            }
                        }
                        source.isAvailable -> {
                            _state.value = WakeState.LISTENING
                            listenLoop()
                        }
                        else -> _state.value = WakeState.UNAVAILABLE
                    }
                }
        } finally {
            mainHandler.post { source.destroy() } // Mikrofon-Dienst beim Verlassen freigeben
        }
    }

    /**
     * Nur Testbuilds: nimmt [seconds] Sekunden Rohaudio vom eingebauten Mikro auf (für das Training
     * eines eigenen Aktivierungswort-Modells). Datei bleibt auf dem Gerät: files/kws_train/.
     * Gibt die Datei zurück oder null (keine Berechtigung / Mikro belegt).
     */
    suspend fun recordTrainingClip(seconds: Int, label: String): java.io.File? {
        val wav = recordWav(seconds) ?: return null
        return withContext(Dispatchers.IO) {
            val dir = java.io.File(context.filesDir, "kws_train").apply { mkdirs() }
            java.io.File(dir, "${label}_${System.currentTimeMillis()}.wav").also { it.writeBytes(wav) }
        }
    }

    /**
     * Nimmt [seconds] Sekunden vom Mikro als WAV (16 kHz, mono) NUR im Speicher auf, z. B. für die Musikerkennung.
     * Pausiert dafür die Wake-Word-Schleife. null = Privatsphäre, keine Freigabe oder Mikro belegt.
     */
    @android.annotation.SuppressLint("MissingPermission")
    suspend fun recordWav(seconds: Int): ByteArray? {
        if (privacy || !hasMicPermission()) return null
        paused.value = true
        try {
            delay(300) // Spotter gibt das Mikro frei
            return withContext(Dispatchers.IO) {
                val sr = KeywordSpotterEngine.SAMPLE_RATE
                val minBuf = android.media.AudioRecord.getMinBufferSize(sr, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT)
                val rec = runCatching {
                    android.media.AudioRecord(android.media.MediaRecorder.AudioSource.MIC, sr, android.media.AudioFormat.CHANNEL_IN_MONO, android.media.AudioFormat.ENCODING_PCM_16BIT, minBuf * 4)
                }.getOrNull() ?: return@withContext null
                if (rec.state != android.media.AudioRecord.STATE_INITIALIZED) { rec.release(); return@withContext null }
                val pcm = ShortArray(sr * seconds)
                var off = 0
                try {
                    rec.startRecording()
                    while (off < pcm.size && currentCoroutineContext().isActive) {
                        val n = rec.read(pcm, off, minOf(1600, pcm.size - off))
                        if (n < 0) break
                        off += n
                    }
                } finally { runCatching { rec.stop() }; rec.release() }
                if (off == 0) return@withContext null
                val bb = java.nio.ByteBuffer.allocate(44 + off * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                bb.put("RIFF".toByteArray()); bb.putInt(36 + off * 2); bb.put("WAVEfmt ".toByteArray())
                bb.putInt(16); bb.putShort(1); bb.putShort(1); bb.putInt(sr); bb.putInt(sr * 2); bb.putShort(2); bb.putShort(16)
                bb.put("data".toByteArray()); bb.putInt(off * 2)
                for (i in 0 until off) bb.putShort(pcm[i])
                bb.array()
            }
        } finally {
            paused.value = false
        }
    }

    /**
     * Nimmt EINE Äußerung auf (Push-to-Talk, Befehl nach dem Wake-Word, Kalibrierung).
     * Pausiert dafür die Wake-Word-Schleife.
     */
    suspend fun captureUtterance(): CaptureResult {
        if (privacy) return CaptureResult.Privacy
        if (!hasMicPermission()) return CaptureResult.NoPermission
        if (!withContext(Dispatchers.Main) { source.isAvailable }) return CaptureResult.Unavailable
        paused.value = true
        val router = audioRouter
        val focus = router?.requestCommandFocus() == true
        router?.beginCapture()
        try {
            return mutex.withLock {
                delay(150) // dem Recognizer nach einem Abbruch kurz Zeit geben
                when (val r = listenOnce()) {
                    is ListenResult.Heard -> CaptureResult.Heard(r.alternatives).also { _lastHeard.value = r.alternatives.firstOrNull() }
                    is ListenResult.Failed -> CaptureResult.Error(r.code)
                }
            }
        } finally {
            router?.endCapture()
            if (focus) router?.releaseCommandFocus()
            paused.value = false
        }
    }

    private suspend fun listenLoop() {
        var backoff = 300L
        while (currentCoroutineContext().isActive) {
            val matcher = WakeWordMatcher(profile.value)
            when (val r = mutex.withLock { listenOnce() }) {
                is ListenResult.Heard -> {
                    backoff = 300L
                    _lastHeard.value = r.alternatives.firstOrNull()
                    val decision = matcher.evaluate(r.alternatives)
                    if (decision.detected) {
                        val command = r.alternatives.firstNotNullOfOrNull { matcher.remainderAfterWakeWord(it) }
                        _events.tryEmit(WakeEvent(decision, command))
                    }
                }
                is ListenResult.Failed -> backoff = when (r.code) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 300L
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        micGranted.value = false
                        return
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_CLIENT -> 1_500L
                    else -> (backoff * 2).coerceAtMost(30_000L) // z. B. Netzwerkfehler: exponentiell zurückhalten
                }
            }
            delay(backoff)
        }
    }

    /**
     * Stufe 1 offline: wartet auf „Aether“; danach nimmt der Assistent den Befehl über
     * [captureUtterance] auf (das pausiert diese Schleife und gibt das Mikrofon frei).
     * Kehrt zurück, wenn der Spotter dauerhaft nicht funktioniert.
     */
    private suspend fun spotterLoop(sensitivity: Int, mode: WakeAudio, device: android.media.AudioDeviceInfo?, tag: String) {
        var failures = 0
        while (currentCoroutineContext().isActive) {
            val hit = spotter.awaitKeyword(sensitivity, mode, device, tag)
            if (!hit) {
                if (!spotter.isAvailable || ++failures >= 5) return
                delay(2_000L * failures) // Mikrofon evtl. kurz von einer anderen App belegt
                continue
            }
            failures = 0
            val word = profile.value.wakeWord
            if (tag != profile.value.spotterTag) continue
            _lastHeard.value = word
            _events.tryEmit(WakeEvent(WakeWordDecision(true, 1.0, word.lowercase(), "Offline-Erkennung"), null))
            if (!isAppVisible()) onWakeInBackground()
            delay(1_500) // dem Assistenten Zeit geben, die Befehlsaufnahme zu starten
        }
    }

    private sealed interface ListenResult {
        data class Heard(val alternatives: List<String>) : ListenResult
        data class Failed(val code: Int) : ListenResult
    }

    private suspend fun listenOnce(): ListenResult {
        val offlineOnly = settings.current().aiLocalOnly
        val input = audioRouter?.commandInput()
        return kotlinx.coroutines.withTimeoutOrNull(if (input == null) 25_000L else 16_000L) {
            listenOnce(offlineOnly, input, settings.current().recognitionLanguage)
        } ?: ListenResult.Failed(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
    }

    private suspend fun listenOnce(offlineOnly: Boolean, input: android.media.AudioDeviceInfo?, language: String): ListenResult = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val finished = AtomicBoolean(false)
            fun finish(result: ListenResult) {
                if (finished.compareAndSet(false, true)) cont.resume(result)
            }
            val token = source.listen(object : AndroidSpeechSource.Callback {
                override fun onResults(alternatives: List<String>) =
                    finish(if (alternatives.isEmpty()) ListenResult.Failed(SpeechRecognizer.ERROR_NO_MATCH) else ListenResult.Heard(alternatives))

                override fun onError(code: Int) = finish(ListenResult.Failed(code))
            }, languageTag = language, offlineOnly = offlineOnly, input = input)
            cont.invokeOnCancellation { mainHandler.post { source.cancel(token) } }
        }
    }

    private data class Conditions(val enabled: Boolean, val mic: Boolean, val allowedByPower: Boolean, val paused: Boolean, val sensitivity: Int)
}
