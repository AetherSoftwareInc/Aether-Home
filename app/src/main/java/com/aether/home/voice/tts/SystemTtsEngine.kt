package com.aether.home.voice.tts

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.aether.home.data.SYSTEM_VOICE_ID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Fallback-Stimme über die System-TTS. Wählt gezielt die HÖCHSTE verfügbare Qualität einer
 * installierten deutschen Offline-Stimme (statt der oft robotischen Standardstimme).
 * Wird erst beim ersten Sprechen initialisiert (spart Startzeit & RAM).
 */
/** Eine installierte Systemstimme (für die Auswahl in den Einstellungen). */
data class SystemVoice(val name: String, val label: String, val quality: Int, val offline: Boolean)

class SystemTtsEngine(context: Context) : VoiceEngine {

    /** Eigene Audio-Session für die Systemstimme, damit sie per LoudnessEnhancer lauter gemacht werden kann. */
    private val sessionId: Int = runCatching { context.getSystemService(android.media.AudioManager::class.java).generateAudioSessionId() }.getOrDefault(0)
    private val boost = if (sessionId > 0) runCatching {
        android.media.audiofx.LoudnessEnhancer(sessionId).apply { setTargetGain(VOICE_BOOST_MB); enabled = true }
    }.getOrNull() else null

    override val id: String = SYSTEM_VOICE_ID

    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var tts: TextToSpeech? = null
    private var ready: CompletableDeferred<Boolean>? = null
    private var voiceSelected = false

    /** Name der gewählten Systemstimme (für die Einstellungen). */
    var selectedVoiceName: String? = null
        private set

    /** Gewünschte Systemstimme (null = automatisch die beste deutsche Offline-Stimme). */
    @Volatile var preferredVoiceName: String? = null
        set(value) {
            if (field != value) {
                field = value
                voiceSelected = false
            }
        }

    @Volatile var pitch: Float = 1.0f

    override suspend fun prepare(): Boolean = mutex.withLock {
        val deferred = ready ?: CompletableDeferred<Boolean>().also { d ->
            ready = d
            withContext(Dispatchers.Main) {
                tts = TextToSpeech(appContext) { status -> d.complete(status == TextToSpeech.SUCCESS) }
            }
        }
        val ok = withTimeoutOrNull(5_000) { deferred.await() } ?: false
        // Ausgabe als Assistent/Sprache: läuft über den Medienweg (A2DP-Box in voller Qualität, nie Freisprech-SCO).
        if (ok) runCatching {
            tts?.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
        }
        if (ok && !voiceSelected) {
            selectVoice()
            voiceSelected = true
        }
        ok
    }

    /** Alle deutschen Stimmen der installierten TTS-Engine, beste zuerst. */
    suspend fun availableVoices(): List<SystemVoice> {
        if (!prepare()) return emptyList()
        val engine = tts ?: return emptyList()
        return runCatching { engine.voices }.getOrNull().orEmpty()
            .filter { it.locale.language == "de" && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features }
            .sortedWith(compareByDescending<android.speech.tts.Voice> { !it.isNetworkConnectionRequired }.thenByDescending { it.quality })
            .mapIndexed { i, v ->
                val region = v.locale.displayCountry.ifBlank { "Deutsch" }
                val q = when {
                    v.quality >= 400 -> "sehr hoch"
                    v.quality >= 300 -> "hoch"
                    v.quality >= 200 -> "normal"
                    else -> "einfach"
                }
                SystemVoice(v.name, "Stimme ${i + 1} · $region · Qualität $q", v.quality, !v.isNetworkConnectionRequired)
            }
    }

    private fun selectVoice() {
        val engine = tts ?: return
        engine.language = Locale.GERMANY
        val all = runCatching { engine.voices }.getOrNull().orEmpty()
        all.firstOrNull { it.name == preferredVoiceName }?.let {
            engine.voice = it
            selectedVoiceName = it.name
            return
        }
        val best = all
            .filter { v ->
                v.locale.language == "de" &&
                    !v.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features
            }
            .maxByOrNull { it.quality }
        if (best != null) {
            engine.voice = best
            selectedVoiceName = best.name
        }
    }

    override suspend fun speak(text: String, rate: Float) {
        val engine = tts ?: return
        suspendCancellableCoroutine { cont ->
            val utteranceId = UUID.randomUUID().toString()
            val finished = AtomicBoolean(false)
            fun finish(id: String?) {
                if (id == utteranceId && finished.compareAndSet(false, true)) cont.resume(Unit)
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = finish(id)

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) = finish(id)
                override fun onError(id: String?, errorCode: Int) = finish(id)
                override fun onStop(id: String?, interrupted: Boolean) = finish(id)
            })
            if (!voiceSelected) {
                selectVoice()
                voiceSelected = true
            }
            engine.setSpeechRate(rate)
            engine.setPitch(pitch)
            val params = android.os.Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f)
                if (sessionId > 0) putInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, sessionId)
            }
            if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId) != TextToSpeech.SUCCESS) {
                finish(utteranceId)
            }
            cont.invokeOnCancellation { engine.stop() }
        }
    }

    override fun stop() {
        tts?.stop()
    }

    override fun release() {
        tts?.shutdown()
        tts = null
        ready = null
        voiceSelected = false
    }
}
