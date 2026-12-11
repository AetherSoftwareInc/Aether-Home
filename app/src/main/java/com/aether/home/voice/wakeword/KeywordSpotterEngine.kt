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
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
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
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    private val playbackModes = flow {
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
        // Kurzes Flackern (Titelwechsel, Bluetooth-Puffer) darf den Spotter nicht neu starten:
        // jeder Neustart öffnet das Mikrofon neu und schneidet ein gerade gesprochenes Wort ab.


    @OptIn(kotlinx.coroutines.FlowPreview::class)
    internal val playbackMode = flow {
        var initial = true
        emitAll(playbackModes.debounce {
            if (initial) {
                initial = false
                0L
            } else 4_000L
        }.distinctUntilChanged())
    }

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
        // VOICE_RECOGNITION ist auf manchen Samsung-Geräten (A13) extrem leise; MIC mit Geräte-AGC ist lauter.
        val record = if (echo != null) checkNotNull(communicationRecord) else (
            openRecord(MediaRecorder.AudioSource.MIC, minBuf, input)
                ?: openRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, minBuf, input)
        ) ?: return@withContext false
        val agc = if (android.media.audiofx.AutomaticGainControl.isAvailable()) {
            enableEffect { android.media.audiofx.AutomaticGainControl.create(record.audioSessionId) }
        } else null
        val suppression = if (mode != WakeAudio.QUIET && NoiseSuppressor.isAvailable()) {
            enableEffect { NoiseSuppressor.create(record.audioSessionId) }
        } else null
        Log.d(TAG, "Wake-Word $tag, Wiedergabe=$mode, Quelle=${record.audioSource}, Echo=${echo != null}, Rauschfilter=${suppression != null}, AGC=${agc != null}")

        val chunk = ShortArray(SAMPLE_RATE / 10) // 100 ms
        var gain = 4f
        val floats = FloatArray(chunk.size)
        // Nur Testbuilds: die letzten 12 s, die der Spotter hört, als WAV ablegen (zum Auswerten am PC).
        val debugTap = if (com.aether.home.BuildConfig.DEV_TOOLS) DebugTap(context, "$tag-$mode") else null
        var streamToRelease: com.k2fsa.sherpa.onnx.OnlineStream? = null
        try {
            val stream = kws.createStream("").also { streamToRelease = it }
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                Log.w(TAG, "Mikrofon startet nicht (belegt?)"); return@withContext false
            }
            while (currentCoroutineContext().isActive) {
                val n = record.read(chunk, 0, chunk.size)
                if (n < 0) { Log.w(TAG, "Mikrofon-Lesefehler $n"); return@withContext false }
                if (n == 0) continue
                // Software-Verstärkung: leises Mikro auf eine brauchbare Lautstärke anheben (max. 8×, langsam nachgeführt).
                var sum = 0.0
                for (i in 0 until n) { val v = chunk[i] / 32768f; sum += v * v }
                val rms = kotlin.math.sqrt(sum / n).toFloat()
                if (rms > 0.0005f) {
                    val want = (TARGET_RMS / rms).coerceIn(1f, MAX_GAIN)
                    gain += (want - gain) * (if (want < gain) 0.5f else 0.08f) // schnell runter, langsam hoch
                }
                for (i in 0 until n) floats[i] = (chunk[i] / 32768f * gain).coerceIn(-0.99f, 0.99f)
                debugTap?.add(chunk, n)
                stream.acceptWaveform(if (n == floats.size) floats else floats.copyOf(n), SAMPLE_RATE)
                while (kws.isReady(stream)) {
                    kws.decode(stream)
                    val keyword = kws.getResult(stream).keyword
                    if (keyword.isNotBlank()) {
                        kws.reset(stream)
                        // Die Datei enthält alle wählbaren Wörter; nur das eingestellte löst aus.
                        if (keyword.equals(tag, ignoreCase = true)) {
                            Log.d(TAG, "Aktivierungswort erkannt: $tag; Wiedergabe=$mode")
                            debugTap?.flush("hit")
                            return@withContext true
                        }
                    }
                }
            }
            false
        } finally {
            debugTap?.flush("last")
            runCatching { record.stop() }
            suppression?.release()
            agc?.release()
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
        // Rundum hören statt gerichtet: Man spricht das Gerät nicht immer von vorn an.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            runCatching { record.setPreferredMicrophoneFieldDimension(-1f) }
        }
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
        private const val TARGET_RMS = 0.03f
        private const val MAX_GAIN = 8f
        private val externalOutputTypes = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }
}

/**
 * Testbuild-Hilfe: Ringpuffer der letzten 12 s Mikrofon-Audio, so wie der Spotter es bekommt
 * (nach Echo-/Rauschfilter). Schreibt files/kws_debug/last.wav alle 5 s und hit_*.wav bei Treffern.
 * Bleibt auf dem Gerät; abholen mit adb run-as. In Release-Builds nie aktiv.
 */
private class DebugTap(context: Context, private val label: String) {
    private val dir = java.io.File(context.filesDir, "kws_debug").apply { mkdirs() }
    private val ring = ShortArray(KeywordSpotterEngine.SAMPLE_RATE * 12)
    private var pos = 0
    private var filled = 0
    private var sinceFlush = 0

    fun add(chunk: ShortArray, n: Int) {
        for (i in 0 until n) { ring[pos] = chunk[i]; pos = (pos + 1) % ring.size }
        filled = minOf(ring.size, filled + n)
        sinceFlush += n
        if (sinceFlush >= KeywordSpotterEngine.SAMPLE_RATE * 5) flush("last")
    }

    fun flush(kind: String) {
        sinceFlush = 0
        if (filled == 0) return
        val name = if (kind == "hit") "hit_${System.currentTimeMillis()}_$label.wav" else "last_$label.wav"
        runCatching {
            val data = java.nio.ByteBuffer.allocate(filled * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val start = (pos - filled + ring.size) % ring.size
            for (i in 0 until filled) data.putShort(ring[(start + i) % ring.size])
            java.io.File(dir, name).outputStream().use { out ->
                val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                h.put("RIFF".toByteArray()); h.putInt(36 + filled * 2); h.put("WAVEfmt ".toByteArray())
                h.putInt(16); h.putShort(1); h.putShort(1); h.putInt(KeywordSpotterEngine.SAMPLE_RATE)
                h.putInt(KeywordSpotterEngine.SAMPLE_RATE * 2); h.putShort(2); h.putShort(16)
                h.put("data".toByteArray()); h.putInt(filled * 2)
                out.write(h.array()); out.write(data.array())
            }
            // höchstens 10 Treffer-Dateien behalten
            dir.listFiles { f -> f.name.startsWith("hit_") }?.sortedBy { it.name }?.dropLast(10)?.forEach { it.delete() }
        }
    }
}
