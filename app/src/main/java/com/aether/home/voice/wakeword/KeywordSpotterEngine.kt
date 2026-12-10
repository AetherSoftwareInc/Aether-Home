package com.aether.home.voice.wakeword

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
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
class KeywordSpotterEngine(private val context: Context) {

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
    private fun obtain(sensitivity: Int): KeywordSpotter? {
        if (!isAvailable) return null
        val threshold = thresholdFor(sensitivity)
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
    suspend fun awaitKeyword(sensitivity: Int, accept: (String) -> Boolean = { true }): Boolean = withContext(Dispatchers.Default) {
        val kws = obtain(sensitivity) ?: return@withContext false
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return@withContext false
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
        } catch (e: Exception) {
            return@withContext false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) { record.release(); return@withContext false }
        // Eingebautes Mikrofon erzwingen, auch wenn eine Bluetooth-Box verbunden ist (kein SCO/HFP).
        preferredInput()?.let { runCatching { record.setPreferredDevice(it) } }
        val stream = kws.createStream("")
        val chunk = ShortArray(SAMPLE_RATE / 10) // 100 ms
        val floats = FloatArray(chunk.size)
        try {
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
                        if (accept(keyword)) return@withContext true
                    }
                }
            }
            false
        } finally {
            runCatching { record.stop() }
            record.release()
            stream.release()
        }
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
    }
}
