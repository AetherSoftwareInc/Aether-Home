package com.aether.home.voice.wakeword

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.MainThread

/**
 * Dünne Hülle um den Android-[SpeechRecognizer]. Bevorzugt die On-Device-Erkennung
 * (Android 13+), damit Audio das Gerät möglichst nicht verlässt.
 *
 * Alle Methoden MÜSSEN auf dem Main-Thread aufgerufen werden (Vorgabe von SpeechRecognizer).
 * Jede Sitzung bekommt ein Token: verspätete Callbacks/Abbrüche alter Sitzungen werden ignoriert.
 */
class AndroidSpeechSource(private val context: Context) {

    interface Callback {
        fun onPartial(text: String) {}
        fun onResults(alternatives: List<String>)
        fun onError(code: Int)
    }

    private var recognizer: SpeechRecognizer? = null
    /** Mit welcher Art Erkenner [recognizer] gebaut wurde (true = On-Device). */
    private var recognizerOnDevice: Boolean? = null
    private var session = 0
    private var active: Callback? = null

    val isAvailable: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    @MainThread
    fun listen(callback: Callback, languageTag: String = "de-DE", offlineOnly: Boolean = false): Int {
        // Online erkennt Googles Server-Erkennung deutlich besser als das On-Device-Modell –
        // die Offline-Erkennung nur ohne Netz oder im Lokal-Only-Modus.
        val onDevice = offlineOnly || !online()
        if (recognizer != null && recognizerOnDevice != onDevice) { recognizer?.destroy(); recognizer = null }
        val r = recognizer ?: create(onDevice).also { recognizer = it; recognizerOnDevice = onDevice }
        val token = ++session
        active = callback
        r.setRecognitionListener(object : RecognitionListener {
            private fun current() = if (token == session) active else null
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults.texts().firstOrNull()?.let { current()?.onPartial(it) }
            }

            override fun onResults(results: Bundle?) {
                val cb = current() ?: return
                active = null
                cb.onResults(results.texts())
            }

            override fun onError(error: Int) {
                val cb = current() ?: return
                active = null
                cb.onError(error)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5) // N-Best: alle Varianten prüfen
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
            // Kurze Denkpausen nicht als Satzende werten (sonst wird man mitten im Satz abgeschnitten).
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1_500L)
        }
        r.startListening(intent)
        return token
    }

    @MainThread
    fun cancel(token: Int) {
        if (token != session) return
        recognizer?.cancel()
        active?.onError(SpeechRecognizer.ERROR_CLIENT)
        active = null
    }

    @MainThread
    fun destroy() {
        recognizer?.destroy()
        recognizer = null
        recognizerOnDevice = null
        active?.onError(SpeechRecognizer.ERROR_CLIENT)
        active = null
        session++
    }

    private fun online(): Boolean = runCatching {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }.getOrDefault(false)

    private fun create(onDevice: Boolean): SpeechRecognizer =
        if (onDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
}

private fun Bundle?.texts(): List<String> =
    this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().filter { it.isNotBlank() }
