package com.aether.home.voice.wakeword

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.NoiseSuppressor
import com.aether.home.voice.outputsFor
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Stufe 1 des Wake-Words: Offline-Keyword-Spotter (sherpa-onnx, Zipformer, ~3 M Parameter).
 * Hört dauerhaft mit sehr wenig Rechenlast auf „Aether“ – komplett auf dem Gerät, nichts wird
 * gespeichert oder gesendet. Bei einem Treffer übernimmt die normale Spracherkennung den Befehl.
 *
 * Das Modell liegt in den Assets (assets/kws, beim Build eingebunden). Fehlt es oder die native
 * Bibliothek, meldet [isAvailable] false und Aether nutzt die bisherige Erkennung.
 */
internal enum class WakeAudio { QUIET, SPEAKER_MUSIC, EXTERNAL_MUSIC }

class KeywordSpotterEngine(private val context: Context) {

    private val audioManager = context.getSystemService(AudioManager::class.java)

    /** Unterscheidet den tatsächlichen Medienausgang von bloß verbundenen Geräten. */
    internal val playbackMode = flow {
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        while (currentCoroutineContext().isActive) {
            val mode = if (!audioManager.isMusicActive) WakeAudio.QUIET else {
                val outputs = audioManager.outputsFor(attributes)
                val usesSpeaker = if (outputs.isNotEmpty()) outputs.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    else audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in externalOutputTypes }
                if (usesSpeaker) WakeAudio.SPEAKER_MUSIC else WakeAudio.EXTERNAL_MUSIC
            }
            emit(mode)
            delay(600)
        }
    }.distinctUntilChanged()

    /** Bevorzugtes Mikrofon (Box-Modus: immer das eingebaute, siehe AudioRouter). */
    @Volatile var preferredInput: () -> android.media.AudioDeviceInfo? = { null }

    @Volatile private var spotter: KeywordSpotter? = null
    @Volatile private var failed: String? = null
    private var builtThreshold = -1f

    val failureReason: String? get() = failed

    private val assetsPresent: Boolean by lazy {
        runCatching { context.assets.list("kws")?.contains("encoder.onnx") == true }.getOrDefault(false)
    }

    /** true, wenn das Modell vorhanden ist und die Bibliothek (bisher) nicht versagt hat. */
    val isAvailable: Boolean get() = failed == null && assetsPresent

    private fun thresholdFor(sensitivity: Int): Float = when (sensitivity.coerceIn(1, 5)) {
        1 -> 0.35f
        2 -> 0.28f
        3 -> 0.22f
        4 -> 0.16f
        else -> 0.11f
    }

    private fun scoreFor(sensitivity: Int): Float = 1.0f + sensitivity.coerceIn(1, 5) * 0.4f

    @Synchronized
    private fun obtain(sensitivity: Int, tag: String, mode: WakeAudio): KeywordSpotter? {
        if (!isAvailable) return null
        // Bei maximaler Empfindlichkeit „Computer“ unter Musik etwas toleranter prüfen.
        val threshold = if (tag == "COMPUTER" && sensitivity == 5 && mode != WakeAudio.QUIET) 0.09f
            else thresholdFor(sensitivity)
        spotter?.let { if (builtThreshold == threshold) return it; runCatching { it.release() }; spotter = null }
        return try {
            val config = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(encoder = "kws/encoder.onnx", decoder = "kws/decoder.onnx", joiner = "kws/joiner.onnx"),
                    tokens = "kws/tokens.txt",
                    numThreads = 1,
                    modelType = "zipformer2",
                    debug = false,
                ),
                maxActivePaths = 4,
                keywordsFile = "kws/keywords.txt",
                keywordsScore = scoreFor(sensitivity),
                keywordsThreshold = threshold,
                numTrailingBlanks = 1,
            )
            KeywordSpotter(context.assets, config).also { spotter = it; builtThreshold = threshold }
        } catch (t: Throwable) { // auch UnsatisfiedLinkError / Platzhalter
            failed = t.message ?: t.javaClass.simpleName
            Log.w(TAG, "Keyword-Spotter nicht verfügbar: $failed")
            null
        }
    }

    /**
     * Hört, bis „Aether“ erkannt wurde (true) oder die Coroutine abgebrochen wird.
     * Gibt false zurück, wenn das Mikrofon nicht geöffnet werden konnte oder kein Modell verfügbar ist.
     */
    @SuppressLint("MissingPermission") // wird vom Aufrufer geprüft
    internal suspend fun awaitKeyword(sensitivity: Int, mode: WakeAudio, input: AudioDeviceInfo?, tag: String): Boolean = withContext(Dispatchers.Default) {
        val kws = obtain(sensitivity, tag, mode) ?: return@withContext false
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return@withContext false
        val cancelEcho = mode == WakeAudio.SPEAKER_MUSIC && input?.type == AudioDeviceInfo.TYPE_BUILTIN_MIC && AcousticEchoCanceler.isAvailable()
        val communicationRecord = if (cancelEcho) openRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, minBuf, input) else null
        val echo = communicationRecord?.let { record ->
            enableEffect { AcousticEchoCanceler.create(record.audioSessionId) }
        }
        if (echo == null) communicationRecord?.release()
        val record = if (echo != null) checkNotNull(communicationRecord) else openRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, minBuf, input,
        ) ?: return@withContext false
        val suppression = if (mode != WakeAudio.QUIET && NoiseSuppressor.isAvailable()) {
            enableEffect { NoiseSuppressor.create(record.audioSessionId) }
        } else null
        Log.d(TAG, "Wake-Word $tag, Wiedergabe=$mode, Echo=${echo != null}, Rauschfilter=${suppression != null}")

        val chunk = ShortArray(SAMPLE_RATE / 10) // 100 ms
        val floats = FloatArray(chunk.size)
        var streamToRelease: com.k2fsa.sherpa.onnx.OnlineStream? = null
        try {
            val stream = kws.createStream("").also { streamToRelease = it }
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) return@withContext false
            while (currentCoroutineContext().isActive) {
                val n = record.read(chunk, 0, chunk.size)
                if (n < 0) return@withContext false
                if (n == 0) continue
                for (i in 0 until n) floats[i] = chunk[i] / 32768f
                stream.acceptWaveform(if (n == floats.size) floats else floats.copyOf(n), SAMPLE_RATE)
                while (kws.isReady(stream)) {
                    kws.decode(stream)
                    val keyword = kws.getResult(stream).keyword
                    if (keyword.isNotBlank()) {
                        kws.reset(stream)
                        // Die Datei enthält alle wählbaren Wörter; nur das eingestellte löst aus.
                        if (keyword.equals(tag, ignoreCase = true)) {
                            Log.d(TAG, "Aktivierungswort erkannt: $tag; Wiedergabe=$mode")
                            return@withContext true
                        }
                    }
                }
            }
            false
        } finally {
            runCatching { record.stop() }
            suppression?.release()
            echo?.release()
            record.release()
            streamToRelease?.release()
        }
    }

    private fun <T : AudioEffect> enableEffect(create: () -> T?): T? {
        val effect = runCatching { create() }.getOrNull() ?: return null
        if (runCatching { effect.setEnabled(true) == AudioEffect.SUCCESS && effect.enabled }.getOrDefault(false)) return effect
        effect.release()
        return null
    }

    @SuppressLint("MissingPermission")
    private fun openRecord(source: Int, minBuffer: Int, input: AudioDeviceInfo?): AudioRecord? {
        val record = try {
            AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        input?.let { runCatching { record.setPreferredDevice(it) } }
        return record
    }

    fun release() {
        synchronized(this) {
            spotter?.let { runCatching { it.release() } }
            spotter = null
        }
    }

    companion object {
        private const val TAG = "AetherKws"
        const val SAMPLE_RATE = 16_000
        private val externalOutputTypes = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }
}
