package com.aether.home.voice.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.aether.home.core.tts.VoicePack
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.max

/**
 * Neuronale Offline-Stimme aus einem heruntergeladenen Stimmpaket (Piper/VITS).
 *
 * Externe Bibliothek: sherpa-onnx (Apache-2.0) – wird beim Build automatisch eingebunden
 * (siehe app/build.gradle.kts, Task „prepareSherpaOnnx“). Fehlt sie, liefert [prepare] `false`
 * mit einer verständlichen [lastError]-Meldung und der [VoiceController] nutzt die System-Stimme.
 */
class NeuralVoiceEngine(
    private val pack: VoicePack,
    private val files: InstalledVoice,
    /** Bewusst wenige Threads: lässt CPU für andere KI-Aufgaben frei. */
    private val threads: Int,
) : VoiceEngine {

    override val id: String = pack.id
    private val player = PcmPlayer()
    @Volatile private var tts: OfflineTts? = null

    var lastError: String? = null
        private set

    override suspend fun prepare(): Boolean = withContext(Dispatchers.Default) {
        if (tts != null) return@withContext true
        try {
            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = files.model.absolutePath,
                        tokens = files.tokens.absolutePath,
                        dataDir = files.dataDir?.absolutePath ?: "",
                    ),
                    numThreads = threads,
                    debug = false,
                    provider = "cpu",
                ),
            )
            tts = OfflineTts(assetManager = null, config = config)
            lastError = null
            true
        } catch (t: Throwable) {
            // UnsatisfiedLinkError (Bibliothek fehlt), UnsupportedOperationException (Platzhalter-Build), defektes Modell …
            lastError = when (t) {
                is UnsatisfiedLinkError, is UnsupportedOperationException -> "Neuronale Sprach-Engine ist in diesem Build nicht enthalten"
                is OutOfMemoryError -> "Zu wenig Arbeitsspeicher für diese Stimme – eine kleinere wählen"
                else -> "Stimme konnte nicht geladen werden (${t.javaClass.simpleName})"
            }
            tts = null
            false
        }
    }

    override suspend fun speak(text: String, rate: Float) {
        val engine = tts ?: return
        val audio = withContext(Dispatchers.Default) { engine.generate(text = text, sid = 0, speed = rate) }
        if (audio.samples.isNotEmpty()) player.play(audio.samples, audio.sampleRate)
    }

    override fun stop() = player.stop()

    override fun release() {
        player.stop()
        runCatching { tts?.release() }
        tts = null
    }
}

/** Spielt Float-PCM (Ausgabe neuronaler TTS-Modelle) über AudioTrack ab. */
class PcmPlayer {
    @Volatile private var track: AudioTrack? = null

    suspend fun play(samples: FloatArray, sampleRate: Int) = withContext(Dispatchers.IO) {
        val minBuffer = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(max(minBuffer, 4 * sampleRate / 5))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        // Stimme lauter als die Systemlautstärke allein (≈ +8 dB), damit Aether über Musik/Raum gut hörbar ist.
        val boost = runCatching { android.media.audiofx.LoudnessEnhancer(t.audioSessionId).apply { setTargetGain(VOICE_BOOST_MB); enabled = true } }.getOrNull()
        try {
            t.play()
            t.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            while (isActive && t.playState == AudioTrack.PLAYSTATE_PLAYING && t.playbackHeadPosition < samples.size) {
                delay(20)
            }
        } finally {
            runCatching { t.stop() }
            boost?.release()
            t.release()
            track = null
        }
    }

    fun stop() {
        runCatching {
            track?.pause()
            track?.flush()
        }
    }
}

/** Lautstärke-Anhebung der Sprachausgabe in Millibel (800 = +8 dB). */
internal const val VOICE_BOOST_MB = 800
