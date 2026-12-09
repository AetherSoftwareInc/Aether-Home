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
class SystemTtsEngine(context: Context) : VoiceEngine {

    override val id: String = SYSTEM_VOICE_ID

    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private var tts: TextToSpeech? = null
    private var ready: CompletableDeferred<Boolean>? = null
    private var voiceSelected = false

    /** Name der gewählten Systemstimme (für die Einstellungen). */
    var selectedVoiceName: String? = null
        private set

    override suspend fun prepare(): Boolean = mutex.withLock {
        val deferred = ready ?: CompletableDeferred<Boolean>().also { d ->
            ready = d
            withContext(Dispatchers.Main) {
                tts = TextToSpeech(appContext) { status -> d.complete(status == TextToSpeech.SUCCESS) }
            }
        }
        val ok = withTimeoutOrNull(5_000) { deferred.await() } ?: false
        if (ok && !voiceSelected) {
            selectBestGermanVoice()
            voiceSelected = true
        }
        ok
    }

    private fun selectBestGermanVoice() {
        val engine = tts ?: return
        engine.language = Locale.GERMANY
        val best = runCatching { engine.voices }.getOrNull().orEmpty()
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
            engine.setSpeechRate(rate)
            if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) != TextToSpeech.SUCCESS) {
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
