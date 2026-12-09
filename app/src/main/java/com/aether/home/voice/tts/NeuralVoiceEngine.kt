package com.aether.home.voice.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.aether.home.core.tts.VoicePack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/**
 * Neuronale Offline-Stimme aus einem heruntergeladenen Stimmpaket (Piper/VITS, ~20–120 MB).
 *
 * ┌─────────────────────────────────────────────────────────────────────────────┐
 * │ PLATZHALTER – externe Library: sherpa-onnx (Apache-2.0)                     │
 * │ https://github.com/k2-fsa/sherpa-onnx  → Android-AAR nach app/libs legen    │
 * │ und in app/build.gradle.kts einkommentieren.                                │
 * │ Benötigt pro Stimme: model.onnx + tokens.txt (+ gemeinsames espeak-ng-data). │
 * └─────────────────────────────────────────────────────────────────────────────┘
 *
 * Solange die Library fehlt, liefert [prepare] `false` und der [VoiceController]
 * nutzt automatisch die System-Stimme – die App bleibt voll funktionsfähig.
 */
class NeuralVoiceEngine(private val pack: VoicePack, private val modelDir: File) : VoiceEngine {

    override val id: String = pack.id
    private val player = PcmPlayer()

    // private var tts: com.k2fsa.sherpa.onnx.OfflineTts? = null

    override suspend fun prepare(): Boolean = withContext(Dispatchers.Default) {
        val model = File(modelDir, "model.onnx")
        if (!model.exists()) return@withContext false
        /*
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = model.absolutePath,
                    tokens = File(modelDir, "tokens.txt").absolutePath,
                    dataDir = File(modelDir.parentFile, "espeak-ng-data").absolutePath,
                ),
                numThreads = 2,          // bewusst wenig: lässt CPU für andere KI-Aufgaben frei
                provider = "cpu",
            ),
        )
        tts = OfflineTts(config = config)
        return@withContext true
        */
        false
    }

    override suspend fun speak(text: String, rate: Float) {
        /*
        val audio = withContext(Dispatchers.Default) { tts!!.generate(text = text, sid = 0, speed = rate) }
        player.play(audio.samples, audio.sampleRate)
        */
    }

    override fun stop() = player.stop()

    override fun release() {
        player.stop()
        // tts?.release(); tts = null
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
        try {
            t.play()
            t.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            while (isActive && t.playState == AudioTrack.PLAYSTATE_PLAYING && t.playbackHeadPosition < samples.size) {
                delay(20)
            }
        } finally {
            runCatching { t.stop() }
            t.release()
            track = null
        }
    }

    fun stop() {
        runCatching { track?.pause(); track?.flush() }
    }
}
